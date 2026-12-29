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
    var kind: CatPawSite? = nil
    var moduleRoutes = false
    private static let fengYeLabels: Set<String> = ["qq", "youku", "bli", "duanju"]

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

    // A catalogue link may scroll to an episode panel or player. Its HTML
    // fragment is not sent over HTTP and must not become a second '#' episode.
    // Keep the query intact for the route-specific checks below.
    private func anchorURL(_ anchor: Element, relativeTo page: URL) throws -> URL? {
        let href = try anchor.attr("href").trimmingCharacters(in: .whitespacesAndNewlines)
        let address = href.prefix { $0 != "#" }
        guard !address.isEmpty, href.utf8.count <= 2048, !address.contains("\\"),
              let url = URL(string: String(address), relativeTo: page)?.absoluteURL,
              SourceConfiguration.sameServer(url, as: home) else { return nil }
        return url
    }

    private func detailURL(_ address: String) -> URL? {
        if kind == .pan123ziyuan || kind == .leijing {
            guard !address.isEmpty, address.utf8.count <= 2048, !address.contains("\\"),
                  let url = URL(string: address, relativeTo: home)?.absoluteURL,
                  SourceConfiguration.sameServer(url, as: home), url.fragment == nil,
                  let query = URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedQuery else { return nil }
            if kind == .pan123ziyuan {
                guard url.path == "/", query.range(of: #"^thread-[0-9]{1,12}\.htm$"#, options: .regularExpression) != nil else { return nil }
            } else {
                guard url.path == "/thread", query.range(of: #"^topicId=[0-9]{1,12}$"#, options: .regularExpression) != nil else { return nil }
            }
            return url
        }
        if kind == .qwmkv {
            guard let url = localURL(address),
                  url.path.range(of: #"^/mv/[0-9]{1,16}\.html$"#, options: .regularExpression) != nil else { return nil }
            return url
        }
        guard let url = localURL(address),
              (url.path.range(of: #"\A/(?:index\.php/)?(?:vod/detail/id/|voddetail/|detail/)[a-zA-Z0-9_-]{1,100}(?:\.html)?/?\z"#, options: .regularExpression) != nil ||
               (kind == .jutou && url.path.range(of: #"^/ju/[0-9]{1,12}\.html$"#, options: .regularExpression) != nil))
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
            switch kind {
            case .wexduboku where moduleRoutes:
                target = URL(string: "/vodsearch?wd=\(encoded)", relativeTo: home)?.absoluteURL
            case .pan123ziyuan:
                let tail = page == 1 ? "" : "-\(page)"
                target = URL(string: "/?search-\(encoded)-1\(tail).htm", relativeTo: home)?.absoluteURL
            case .leijing:
                target = URL(string: "/search?keyword=\(encoded)&page=\(page)", relativeTo: home)?.absoluteURL
            case .qwmkv, .wexfengye4k:
                let limit = kind == .qwmkv ? "&limit=20" : ""
                target = URL(string: "/index.php/ajax/suggest?mid=1\(limit)&wd=\(encoded)", relativeTo: home)?.absoluteURL
            case .libvio:
                target = URL(string: "/search/-------------.html?wd=\(encoded)", relativeTo: home)?.absoluteURL
            case .woniu4k:
                let path = page == 1 ? "/vodsearch/-------------.html?wd=\(encoded)" : "/vodsearch/\(encoded)----------\(page)---/"
                target = URL(string: path, relativeTo: home)?.absoluteURL
            case .wogg:
                target = localURL("/vodsearch/\(encoded)----------\(page)---.html")
            case .huajuan where page == 1:
                target = URL(string: "/index.php/vod/search.html?wd=\(encoded)", relativeTo: home)?.absoluteURL
            case let site? where site.episodePages:
                let path = page == 1 ? "/vodsearch/-------------.html?wd=\(encoded)" : "/vodsearch/\(encoded)----------\(page)---.html"
                target = URL(string: path, relativeTo: home)?.absoluteURL
            case .jutou:
                target = URL(string: "/search/?keyword=\(encoded)&page=\(page)", relativeTo: home)?.absoluteURL
            default:
                target = localURL("/index.php/vod/search/page/\(page)/wd/\(encoded).html")
            }
        } else if let category = parameters["t"], kind == .wexfengye4k, Self.fengYeLabels.contains(category) {
            target = localURL(page == 1 ? "/label/\(category).html" : "/label/\(category)/page/\(page).html")
        } else if let category = parameters["t"] {
            guard category.range(of: #"\A[0-9]{1,6}\z"#, options: .regularExpression) != nil else { throw SourceError.invalidURL }
            if kind == .qwmkv {
                target = localURL(page == 1 ? "/vt/\(category).html" : "/vt/\(category)-\(page).html")
            } else if kind == .woniu4k {
                target = localURL(page == 1 ? "/vodtype/\(category)/" : "/vodtype/\(category)-\(page)/")
            } else if kind == .wexfengye4k {
                target = localURL(page == 1 ? "/type/\(category).html" : "/type/\(category)/page/\(page).html")
            } else if kind == .wexduboku && moduleRoutes {
                target = localURL("/vodshow/\(category)--------\(page)---")
            } else if kind == .wogg || kind?.episodePages == true {
                target = localURL(page == 1 ? "/vodtype/\(category).html" : "/vodshow/\(category)--------\(page)---.html")
            } else {
                target = localURL("/index.php/vod/show/id/\(category)/page/\(page).html")
            }
        } else { target = kind == .wexduboku && moduleRoutes ? localURL("/home") : home }
        guard let target else { throw SourceError.invalidURL }
        var request = URLRequest(url: target, timeoutInterval: kind == nil ? 12 : 6)
        request.httpShouldHandleCookies = false
        if target.path == "/index.php/ajax/suggest" {
            request.setValue("application/json", forHTTPHeaderField: "Accept")
            request.setValue(home.absoluteString, forHTTPHeaderField: "Referer")
        } else {
            request.setValue("text/html", forHTTPHeaderField: "Accept")
        }
        request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        return request
    }

    private func categories(_ document: Document, page: URL) throws -> [[String: String]] {
        var seen = Set<String>()
        var result = [[String: String]]()
        let pattern: String
        switch kind {
        case .qwmkv: pattern = #"^/vt/[0-9]{1,6}\.html$"#
        case .wexfengye4k: pattern = #"^/type/[0-9]{1,6}\.html$"#
        case .wexduboku where moduleRoutes: pattern = #"^/vod(?:type|show)/[0-9]{1,6}(?:-{8}(?:1)?---)?(?:\.html)?/?$"#
        case .libvio: return []
        default: pattern = #"\A/(?:index\.php/)?(?:vod/(?:show|type)/id/|vodtype/)[0-9]{1,6}(?:\.html)?/?\z"#
        }
        for anchor in try document.select("a[href]").array().prefix(500) {
            guard let link = try anchorURL(anchor, relativeTo: page), link.query == nil,
                  let value = link.path.split(separator: "/").last?.split(separator: ".").first else { continue }
            let id: String
            if kind == .wexfengye4k, link.path == "/label/\(value).html", Self.fengYeLabels.contains(String(value)) {
                id = String(value)
            } else {
                guard link.path.range(of: pattern, options: .regularExpression) != nil else { continue }
                id = String(value.prefix(while: { $0.isNumber }))
            }
            let name = try anchor.text()
            guard !name.isEmpty, name.count < 24, seen.insert(id).inserted else { continue }
            result.append(["type_id": id, "type_name": name])
        }
        return result
    }

    private func cleanTitle(_ text: String) -> String {
        if kind == .pan123ziyuan || kind == .leijing {
            let title = text.replacingOccurrences(of: #"^(?:【[^】]{1,12}】\s*)+|(?:[\s（(]+(?:19|20)\d{2}[）)].*|[ +｜|]+(?:更新至|共\d+集|全\d+集|\d+集|4[Kk]|1080[Pp]?).*)$"#, with: "", options: .regularExpression)
                .trimmingCharacters(in: CharacterSet(charactersIn: "《》 "))
            return title.isEmpty ? text : title
        }
        if kind != .jutou { return text }
        return text.replacingOccurrences(of: #"^【[^】]{1,12}】\s*|[.。 ](?:全集|完结|更新至\d+集)$"#,
                                        with: "", options: .regularExpression)
    }

    private func poster(_ image: Element, base: URL) throws -> String? {
        for key in ["data-src", "data-original", "src"] {
            let raw = try image.attr(key).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !raw.isEmpty, raw.utf8.count < 4096, !raw.contains("\\"),
                  let url = URL(string: raw, relativeTo: base)?.absoluteURL,
                  HTMLRuleCatalog.valid(url), url.fragment == nil,
                  SourceConfiguration.sameServer(url, as: home) || CatPawDirectory.external(url) else { continue }
            return url.absoluteString
        }
        return nil
    }

    private func detailPoster(_ doc: Document, page: URL) throws -> String? {
        // The first image in a detail page is often a logo or a recommendation.
        // Only take artwork from the film's own cover, leaving the card as fallback.
        let selector = ".module-info-poster img, .view-heading .video-cover img, .view-heading .mobile-play img, .detail-hero .detail-poster img"
        for image in try doc.select(selector).array().prefix(8) {
            if let address = try poster(image, base: page) { return address }
        }
        return nil
    }

    private func cards(_ doc: Document, page: URL) throws -> [[String: String]] {
        let useAnchors = kind == .jutou || kind == .pan123ziyuan || kind == .leijing || moduleRoutes
            || kind?.hasPublicCatalog == true || kind == .woniu4k || kind == .wexfengye4k
        var selector = useAnchors ? "a[href]" : ".module-item, .module-search-item, .module-card-item, .module-item-pic, .vod-item, .stui-vodlist__box, .myui-vodlist__box"
        if kind != nil {
            selector += ", .module-poster-item, .vod-card, .video-card, .search-result-item, .stui-vodlist__thumb, .myui-vodlist__thumb"
        }
        let list = try doc.select(selector)
        var indices = [URL: Int]()
        var pendingPictures = [URL: String]()
        var rows = [[String: String]]()
        for node in list.array().prefix(800) {
            let anchors = try node.tagName() == "a" ? [node] : node.select("a[href]").array()
            var match: (Element, URL)?
            for anchor in anchors {
                guard let link = try anchorURL(anchor, relativeTo: page),
                      let url = detailURL(link.absoluteString) else { continue }
                match = (anchor, url)
                break
            }
            guard let (anchor, url) = match else { continue }
            if let index = indices[url] {
                // Some lists split the title and poster across two anchors.
                if rows[index]["vod_pic"] == "", let image = try node.select("img").first(),
                   let address = try poster(image, base: page) { rows[index]["vod_pic"] = address }
                continue
            }
            let image = try node.select("img").first()
            let spanTitle = kind == .wexfengye4k ? try anchor.select("span").first()?.text() : nil
            let names = try [anchor.attr("title"), image?.attr("alt") ?? "",
                             node.select(".module-card-item-title, .module-item-title, .module-poster-item-title, .vod-title, .video-title, .video-info-header h3, h3 a").first()?.text() ?? "",
                             spanTitle ?? "", anchor.text()]
            let imageAddress = try image.flatMap { try poster($0, base: page) }
            guard let name = names.map({ $0.trimmingCharacters(in: .whitespacesAndNewlines) }).first(where: { !$0.isEmpty && $0.count < 250 }) else {
                if pendingPictures[url] == nil { pendingPictures[url] = imageAddress }
                continue
            }
            let picture = imageAddress ?? pendingPictures[url] ?? ""
            let note = try node.select(".module-item-text, .module-item-note, .video-serial").first()?.text() ?? ""
            indices[url] = rows.count
            rows.append(["vod_id": url.absoluteString, "vod_name": cleanTitle(name), "vod_pic": picture, "vod_remarks": note])
        }
        return rows
    }

    private func episodeGroups(_ doc: Document, detail: URL) throws -> [(String, String)] {
        guard let id = Int(detail.deletingPathExtension().lastPathComponent) else { return [] }
        // Some templates flatten all lines into one panel, others split a line
        // across multiple panels. Use the validated SID/NID, not the CSS order.
        var order = [Int]()
        var groups = [Int: [Int: (label: String, page: URL, generic: Bool)]]()
        let actions: Set<String> = ["", "播放", "立即播放", "在线播放", "开始播放", "点击播放"]
        for anchor in try doc.select("a[href]").array().prefix(6000) {
            guard let page = try anchorURL(anchor, relativeTo: detail),
                  let parts = CatPawPlayer.identity(page), parts[0] == id else { continue }
            let sid = parts[1], nid = parts[2]
            guard sid > 0, nid > 0 else { continue }
            // A call-to-action above the list can point to its first episode.
            // Preserve route order, but let the actual episode label replace
            // “播放” for the exact same page so cross-line matching can work.
            let existing = groups[sid]?[nid]
            if let existing {
                guard existing.generic, existing.page == page else { continue }
            } else {
                if groups[sid] == nil {
                    guard order.count < 24 else { continue }
                    order.append(sid)
                }
                guard (groups[sid]?.count ?? 0) < 1500 else { continue }
            }
            let text = try anchor.text()
            // Icon-only preview links carry their label in a tooltip. Do not
            // invent a numbered feature for one beside the drive links.
            var value = text
            if actions.contains(text) {
                let hints = try [anchor.attr("title"), anchor.attr("aria-label")].map {
                    $0.trimmingCharacters(in: .whitespacesAndNewlines)
                }
                let hint = hints.first(where: PlaybackLine.isPreview) ?? hints.first {
                    !$0.isEmpty && $0.count <= 100 && (PlaybackLine.isMovieFeatureLabel($0)
                        || $0.range(of: #"(?i)^(?:(?:第|ep?|episode)?[0-9]{1,4}(?:集|话|話|期)?|s[0-9]{1,3}e[0-9]{1,4})$"#, options: .regularExpression) != nil)
                }
                value = hint ?? text
            }
            let label = value.replacingOccurrences(of: "#", with: "＃")
                .replacingOccurrences(of: "$", with: "＄")
            let generic = actions.contains(label)
            if existing != nil && generic { continue }
            let name = label.isEmpty ? "第\(nid)集" : String(label.prefix(100))
            groups[sid, default: [:]][nid] = (name, page, generic)
        }
        return order.enumerated().map { offset, sid in
            let entries = (groups[sid] ?? [:]).sorted { $0.key < $1.key }.map {
                $0.value.label + "$" + $0.value.page.absoluteString
            }
            return ("线路 \(offset + 1)", entries.joined(separator: "#"))
        }
    }

    private func detail(_ doc: Document, address: String) throws -> [String: String] {
        guard let url = detailURL(address) else { throw SourceError.invalidURL }
        let slide = try doc.select(".slide-info-title").first()
        let standard = try doc.select(".module-info-heading h1, .video-info-header h1, h1").first()
        let heading = kind == .wexfengye4k ? (slide ?? standard) : (standard ?? slide)
        let ownTitle = try heading?.ownText() ?? ""
        let fullTitle = try heading?.text() ?? ""
        let title = cleanTitle(kind?.episodePages == true && !ownTitle.isEmpty ? ownTitle : fullTitle)
        var intro = try doc.select(".module-info-introduction-content, .video-info-content, .movie-introduce").first()?.text() ?? ""
        if kind == .wexfengye4k, let text = try doc.select("#height_limit").first()?.text(), !text.isEmpty {
            intro = text.replacingOccurrences(of: #"^简介[:：]?\s*"#, with: "", options: .regularExpression)
        }
        // A drive directory can also advertise public episode pages. Keep both.
        let groups: [(String, String)] = kind == nil ? [] : try episodeGroups(doc, detail: url)
        var shares: [CloudShare] = []
        let selector: String
        switch kind {
        case .pan123ziyuan: selector = ".message[isfirst=1], .message[isfirst=1] a[href]"
        case .leijing: selector = ".topicContent, .topicContent a[href]"
        default: selector = ".module-row-info, .module-row-text, .module-pan-list, [data-clipboard-text], [data-clipboard], a[href*=/s/], a[href*=/t/], a[href*=/web/share]"
        }
        for node in try doc.select(selector).array().prefix(300) {
            let values = try [node.attr("data-clipboard-text"), node.attr("data-clipboard"), node.attr("href"), node.text()]
            for link in CloudShare.extract(values.joined(separator: "\n")) {
                CloudShare.include(link, in: &shares)
            }
            if shares.count >= 64 { break }
        }
        guard !shares.isEmpty || !groups.isEmpty else {
            if kind?.episodePages == true {
                throw SourceError.invalidConfiguration("详情页未提供可识别的公开选集或网盘分享。")
            }
            throw SourceError.invalidConfiguration("这部影片的详情页没有返回可识别的网盘分享。")
        }
        var providers = [CloudShare.Provider]()
        for link in shares where !providers.contains(link.provider) { providers.append(link.provider) }
        let lines = providers.map { provider in
            shares.filter { $0.provider == provider }.enumerated().map { index, link in
                "分享 \(index + 1)$" + link.url.absoluteString
            }.joined(separator: "#")
        }
        let picture = try detailPoster(doc, page: url) ?? ""
        return ["vod_id": url.absoluteString, "vod_name": title, "vod_content": intro, "vod_pic": picture,
                "vod_play_from": (groups.map { $0.0 } + providers.map(\.rawValue)).joined(separator: "$$$"),
                "vod_play_url": (groups.map { $0.1 } + lines).joined(separator: "$$$")]
    }

    private func suggestions(_ data: Data) throws -> CatalogResponse {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["list"] as? [[String: Any]] else {
            throw SourceError.invalidConfiguration("搜索接口未返回片单，请检查站点响应或登录要求。")
        }
        let base = kind == .qwmkv ? "/mv/" : "/detail/"
        var seen = Set<URL>()
        var rows = [[String: String]]()
        for item in list.prefix(200) {
            let id = String(describing: item["id"] ?? item["vod_id"] ?? "")
            guard id.range(of: #"^[0-9]{1,16}$"#, options: .regularExpression) != nil,
                  let url = detailURL(base + id + ".html"), !seen.contains(url),
                  let text = (item["name"] ?? item["vod_name"]) as? String else { continue }
            let title = text.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !title.isEmpty, title.count <= 250 else { continue }
            var row = ["vod_id": url.absoluteString, "vod_name": title]
            if let raw = (item["pic"] ?? item["vod_pic"]) as? String, !raw.isEmpty, raw.utf8.count < 4096,
               let pic = URL(string: raw, relativeTo: home)?.absoluteURL, CatPawDirectory.external(pic) {
                row["vod_pic"] = pic.absoluteString
            }
            seen.insert(url)
            rows.append(row)
        }
        if !list.isEmpty && rows.isEmpty { throw SourceError.invalidConfiguration("站点未返回可识别的影片编号。") }
        let result: [String: Any] = ["list": rows, "page": 1, "pagecount": 1]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
    }

    func decode(_ data: Data, parameters: [String: String]) throws -> CatalogResponse {
        guard data.count <= 4_000_000 else { throw SourceError.invalidConfiguration("网页内容过大。") }
        if parameters["ids"] == nil, parameters["wd"] != nil, kind == .qwmkv || kind == .wexfengye4k {
            return try suggestions(data)
        }
        let html = try LiveCatalog.decodeText(data)
        let doc = try SwiftSoup.parse(html)
        // Resolve relative links against the requested route. A nested
        // /index.php/vod/... search path is different from the site's root.
        guard let page = try request(parameters).url else { throw SourceError.invalidURL }
        let number = min(1000, max(1, Int(parameters["pg"] ?? "") ?? 1))
        let rows: [[String: String]]
        var more = false
        if let id = parameters["ids"] {
            rows = [try detail(doc, address: id)]
        } else {
            rows = try cards(doc, page: page)
            if parameters["wd"] == nil && parameters["t"] == nil {
                let heading = try doc.select("title, header .logo, .brand, .logo a").text()
                let logo = try doc.select(".logo img").first()?.attr("alt") ?? ""
                if kind == nil {
                    guard (heading + logo).contains("虎斑"), !rows.isEmpty else {
                        throw SourceError.invalidConfiguration("网页缺少虎斑站点标识或有效片单，未保存地址。")
                    }
                } else if rows.isEmpty {
                    throw SourceError.invalidConfiguration("猫源页面没有返回有效片单。")
                }
            } else if !rows.isEmpty, number < 1000 {
                var next = parameters
                next["pg"] = String(number + 1)
                let nextPage = try request(next).url
                more = try doc.select("a[href]").array().contains { node in
                    guard let nextPage, nextPage != page,
                          let link = try anchorURL(node, relativeTo: page) else { return false }
                    // Some providers encode the entire next-page route in
                    // the query. Only accept the exact request we would send.
                    if link == nextPage { return true }
                    guard link.query == nil, nextPage.query == nil else { return false }
                    let path = link.path
                    if kind == .qwmkv, let id = parameters["t"] { return path == "/vt/\(id)-\(number + 1).html" }
                    if kind == .woniu4k {
                        if let id = parameters["t"] { return path.trimmingCharacters(in: CharacterSet(charactersIn: "/")) == "vodtype/\(id)-\(number + 1)" }
                        return path.hasPrefix("/vodsearch/") && path.contains("----------\(number + 1)---")
                    }
                    if kind == .libvio { return false }
                    return path.contains("/page/\(number + 1)/") || path.hasSuffix("/page/\(number + 1).html")
                }
            }
        }
        let result: [String: Any] = ["list": rows, "class": try categories(doc, page: page), "page": number, "pagecount": more ? number + 1 : number]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
    }
}
