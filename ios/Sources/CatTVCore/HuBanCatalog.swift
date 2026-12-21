import Foundation
import SwiftSoup

public extension SourceSite {
    var isHuBan: Bool {
        type == 3 && ["csp_ainewhubanguard", "csp_ainewhuban", "csp_huban", "csp_hubanguard"].contains(api.lowercased())
    }

    var huBanHome: URL? {
        guard isHuBan else { return nil }
        if case .string(let raw) = ext { return HuBanCatalog.home(raw) }
        if case .object(let fields) = ext {
            for key in ["home", "host", "baseUrl", "url"] {
                if let raw = fields[key]?.text, let url = HuBanCatalog.home(raw) { return url }
            }
        }
        return nil
    }

    func withHuBanHome(_ url: URL) throws -> SourceSite {
        guard isHuBan, let home = HuBanCatalog.home(url.absoluteString) else { throw SourceError.invalidURL }
        var site = self
        site.ext = .object(["home": .string(home.absoluteString)])
        site.header = nil
        site.playUrl = nil
        site.parsers = nil
        return site
    }
}

struct HuBanCatalog {
    let home: URL

    static func home(_ raw: String) -> URL? {
        let value = ConfigurationImport.clean(raw)
        guard value.utf8.count < 2048, var c = URLComponents(string: value),
              ["http","https"].contains(c.scheme?.lowercased() ?? ""),
              let host = c.host, !host.isEmpty, c.user == nil, c.password == nil,
              ["", "/", "/index.php", "/index.php/"].contains(c.percentEncodedPath),
              c.query == nil, c.fragment == nil else { return nil }
        c.path = "/"
        return c.url
    }

    private func localURL(_ address: String) -> URL? {
        guard !address.isEmpty, address.utf8.count <= 2048, !address.contains("\\"),
              let url = URL(string: address, relativeTo: home)?.absoluteURL,
              SourceConfiguration.sameServer(url, as: home), url.query == nil, url.fragment == nil else { return nil }
        return url
    }

    private func detailURL(_ address: String) -> URL? {
        guard let url = localURL(address),
              url.path.range(of: #"\A/(?:index\.php/)?(?:vod/detail/id/|voddetail/|detail/)[a-zA-Z0-9_-]{1,100}(?:\.html)?/?\z"#, options: .regularExpression) != nil
        else { return nil }
        return url
    }

    func request(_ parameters: [String: String]) throws -> URLRequest {
        let page = max(1, min(Int(parameters["pg"] ?? "") ?? 1, 1000))
        let target: URL?
        if let id = parameters["ids"] {
            target = detailURL(id)
        } else if let term = parameters["wd"] {
            let allowed = CharacterSet(charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-")
            guard !term.isEmpty, term.utf8.count <= 240, !term.contains("/"), !term.contains("\\"),
                  term != ".", term != "..", let encoded = term.addingPercentEncoding(withAllowedCharacters: allowed) else {
                throw SourceError.invalidConfiguration("请使用较短的片名搜索。")
            }
            target = localURL("/index.php/vod/search/page/\(page)/wd/\(encoded).html")
        } else if let category = parameters["t"] {
            guard category.range(of: #"\A[0-9]{1,6}\z"#, options: .regularExpression) != nil else { throw SourceError.invalidURL }
            target = localURL("/index.php/vod/show/id/\(category)/page/\(page).html")
        } else { target = home }
        guard let target else { throw SourceError.invalidURL }
        var request = URLRequest(url: target, timeoutInterval: 12)
        request.httpShouldHandleCookies = false
        request.setValue("text/html", forHTTPHeaderField: "Accept")
        request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        return request
    }

    private func categories(_ document: Document) throws -> [[String: String]] {
        var seen = Set<String>()
        var result = [[String: String]]()
        for anchor in try document.select("a[href]").array().prefix(500) {
            guard let path = localURL(try anchor.attr("href"))?.path,
                  path.range(of: #"\A/(?:index\.php/)?vod/(?:show|type)/id/[0-9]{1,6}(?:\.html)?/?\z"#, options: .regularExpression) != nil,
                  let id = path.split(separator: "/").last?.split(separator: ".").first else { continue }
            let name = try anchor.text()
            guard !name.isEmpty, name.count < 24, seen.insert(String(id)).inserted else { continue }
            result.append(["type_id": String(id), "type_name": name])
        }
        return result
    }

    private func cards(_ doc: Document) throws -> [[String: String]] {
        let list = try doc.select(".module-item, .module-search-item, .module-card-item, .module-item-pic")
        var seen = Set<URL>()
        var rows = [[String: String]]()
        for node in list.array().prefix(800) {
            guard let anchor = try node.select("a[href]").array().first(where: { a in
                guard let raw = try? a.attr("href") else { return false }
                return detailURL(raw) != nil
            }), let url = detailURL(try anchor.attr("href")), !seen.contains(url) else { continue }
            let image = try node.select("img").first()
            let names = try [anchor.attr("title"), image?.attr("alt") ?? "",
                             node.select(".module-card-item-title, .module-item-title, .video-info-header h3, h3 a").text(),
                             anchor.text()]
            guard let name = names.map({ $0.trimmingCharacters(in: .whitespacesAndNewlines) }).first(where: { !$0.isEmpty && $0.count < 250 }) else { continue }
            var poster = ""
            if let image {
                for key in ["data-src", "data-original", "src"] {
                    let raw = try image.attr(key)
                    if !raw.isEmpty, raw.utf8.count < 4096, let pic = URL(string: raw, relativeTo: home)?.absoluteURL,
                       HTMLRuleCatalog.valid(pic) {
                        poster = pic.absoluteString
                        break
                    }
                }
            }
            let note = try node.select(".module-item-text, .module-item-note, .video-serial").first()?.text() ?? ""
            seen.insert(url)
            rows.append(["vod_id": url.absoluteString, "vod_name": name, "vod_pic": poster, "vod_remarks": note])
        }
        return rows
    }

    private func detail(_ doc: Document, address: String) throws -> [String: String] {
        guard let url = detailURL(address) else { throw SourceError.invalidURL }
        let title = try doc.select(".module-info-heading h1, .video-info-header h1, h1").first()?.text() ?? ""
        let intro = try doc.select(".module-info-introduction-content, .video-info-content").first()?.text() ?? ""
        var shares: [CloudShare] = []
        var seen = Set<String>()
        for node in try doc.select(".module-row-info, .module-row-text, .module-pan-list, [data-clipboard-text], [data-clipboard], a[href*=/s/]").array().prefix(300) {
            let values = try [node.attr("data-clipboard-text"), node.attr("data-clipboard"), node.attr("href"), node.text()]
            for link in CloudShare.extract(values.joined(separator: "\n")) {
                let key = link.provider.rawValue + link.url.path
                if seen.insert(key).inserted { shares.append(link) }
            }
            if shares.count >= 64 { break }
        }
        guard !shares.isEmpty else {
            throw SourceError.invalidConfiguration("这部影片的详情页没有返回可识别的夸克、115 或阿里网盘分享。")
        }
        var providers = [CloudShare.Provider]()
        for link in shares where !providers.contains(link.provider) { providers.append(link.provider) }
        let lines = providers.map { provider in
            shares.filter { $0.provider == provider }.enumerated().map { index, link in
                "分享 \(index + 1)$" + link.url.absoluteString
            }.joined(separator: "#")
        }
        return ["vod_id": url.absoluteString, "vod_name": title, "vod_content": intro,
                "vod_play_from": providers.map(\.rawValue).joined(separator: "$$$"),
                "vod_play_url": lines.joined(separator: "$$$")]
    }

    func decode(_ data: Data, parameters: [String: String]) throws -> CatalogResponse {
        guard data.count <= 4_000_000 else { throw SourceError.invalidConfiguration("网页内容过大。") }
        let html = try LiveCatalog.decodeText(data)
        let doc = try SwiftSoup.parse(html)
        let number = min(1000, max(1, Int(parameters["pg"] ?? "") ?? 1))
        let rows: [[String: String]]
        var more = false
        if let id = parameters["ids"] {
            rows = [try detail(doc, address: id)]
        } else {
            rows = try cards(doc)
            if parameters["wd"] == nil && parameters["t"] == nil {
                let heading = try doc.select("title, header .logo, .brand, .logo a").text()
                let logo = try doc.select(".logo img").first()?.attr("alt") ?? ""
                guard (heading + logo).contains("虎斑"), !rows.isEmpty else {
                    throw SourceError.invalidConfiguration("网页缺少虎斑站点标识或有效片单，未保存地址。")
                }
            } else if !rows.isEmpty {
                more = try doc.select("a[href]").array().contains { node in
                    guard let raw = try? node.attr("href"), let path = localURL(raw)?.path else { return false }
                    return path.contains("/page/\(number + 1)/") || path.hasSuffix("/page/\(number + 1).html")
                }
            }
        }
        let result: [String: Any] = ["list": rows, "class": try categories(doc), "page": number, "pagecount": more ? number + 1 : number]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
    }
}
