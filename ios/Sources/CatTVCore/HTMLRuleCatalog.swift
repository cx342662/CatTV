import Foundation

public extension SourceSite {
    var htmlRuleSource: Bool {
        type == 3 && ["csp_xbpq", "csp_xbpqguard"].contains(api.lowercased())
    }

    var htmlRuleURL: URL? {
        guard htmlRuleSource, case .string(let raw) = ext, let url = URL(string: raw),
              ["json","txt"].contains(url.pathExtension.lowercased()), HTMLRuleCatalog.valid(url) else { return nil }
        return url
    }

    var inlineHTMLRules: HTMLRuleCatalog? {
        guard htmlRuleSource, let ext else { return nil }
        if case .object(let fields) = ext { return try? HTMLRuleCatalog(fields) }
        if case .string(let source) = ext, ConfigurationImport.clean(source).hasPrefix("{") {
            return try? HTMLRuleCatalog(data: Data(source.utf8))
        }
        return nil
    }
}

public struct HTMLRuleCatalog: Sendable {
    private let fields: [String: String]
    let home: URL
    private static let badRule = SourceError.invalidConfiguration("该网页规则缺少有效的主页、列表或播放字段。")
    private static let noMedia = SourceError.invalidConfiguration("网页未返回符合规则的播放线路。")

    static func valid(_ url: URL) -> Bool {
        ["http", "https"].contains(url.scheme?.lowercased() ?? "") && url.host?.isEmpty == false &&
        url.user == nil && url.password == nil
    }

    init(data: Data) throws {
        guard data.count <= 512_000 else { throw Self.badRule }
        let decoder = JSONDecoder()
        decoder.allowsJSON5 = true
        try self.init(decoder.decode([String: JSONValue].self, from: data))
    }

    init(_ values: [String: JSONValue]) throws {
        let fields = values.compactMapValues(\.text)
        guard let raw = fields["主页url"] ?? fields["主页URL"], let home = URL(string: ConfigurationImport.clean(raw)),
              Self.valid(home), fields.values.allSatisfy({ $0.utf8.count <= 8192 }),
              ["数组","标题","链接","播放列表","播放链接"].allSatisfy({ fields[$0]?.contains("&&") == true })
        else { throw Self.badRule }
        self.fields = fields
        self.home = home
    }

    private func slices(_ text: String, pattern: String?, limit: Int) -> [String] {
        guard let pattern, let split = pattern.range(of: "&&"), !pattern.contains("[替换:") else { return [] }
        let start = String(pattern[..<split.lowerBound])
        let end = String(pattern[split.upperBound...])
        guard !start.isEmpty, !end.isEmpty else { return [] }
        var result = [String]()
        var cursor = text.startIndex
        while cursor < text.endIndex, result.count < limit,
              let left = text.range(of: start, options: .literal, range: cursor..<text.endIndex),
              let right = text.range(of: end, options: .literal, range: left.upperBound..<text.endIndex) {
            result.append(String(text[left.upperBound..<right.lowerBound]))
            cursor = right.upperBound
        }
        return result
    }

    private func field(_ key: String, in text: String, search: Bool = false) -> String {
        let rule = search ? fields["搜索" + key] ?? fields[key] : fields[key]
        guard let raw = slices(text, pattern: rule, limit: 1).first else { return "" }
        return HTMLSummary.plainText(raw)
    }

    private func resolve(_ value: String, from page: URL, prefix: String = "") -> URL? {
        guard !value.isEmpty, !value.hasPrefix("#"),
              let url = URL(string: prefix + value, relativeTo: page)?.absoluteURL, Self.valid(url) else { return nil }
        return url
    }

    private var categories: [[String: String]] {
        (fields["分类"] ?? "").split(separator: "#").compactMap { item in
            let parts = item.split(separator: "$", maxSplits: 1)
            guard parts.count == 2 else { return nil }
            return ["type_id": String(parts[1]), "type_name": String(parts[0])]
        }
    }

    func request(_ parameters: [String: String]) throws -> URLRequest {
        let url: URL
        var form: String?
        if let id = parameters["ids"] {
            guard let target = URL(string: id), SourceConfiguration.sameServer(target, as: home) else { throw SourceError.invalidURL }
            url = target
        } else if parameters["wd"] != nil || parameters["t"] != nil {
            let word = parameters["wd"]
            let page = String(min(1000, max(1, Int(parameters["pg"] ?? "") ?? 1)))
            guard let template = fields[word == nil ? "分类url" : "搜索url"] else {
                throw SourceError.invalidConfiguration("该网页规则没有提供对应的分类或搜索地址。")
            }
            let allowed = CharacterSet.alphanumerics.union(CharacterSet(charactersIn: "-._~"))
            let term = word ?? parameters["t"] ?? ""
            guard let escaped = term.addingPercentEncoding(withAllowedCharacters: allowed) else { throw SourceError.invalidURL }
            let raw = template.replacingOccurrences(of: word == nil ? "{cateId}" : "{wd}", with: escaped)
                .replacingOccurrences(of: "{catePg}", with: page).replacingOccurrences(of: "{pg}", with: page)
            let segments = raw.components(separatedBy: ";post;")
            guard segments.count <= 2, !raw.contains("{"), let first = segments.first,
                  let target = resolve(first, from: home), SourceConfiguration.sameServer(target, as: home) else {
                throw SourceError.invalidConfiguration("网页规则仅支持同站地址及基本搜索、分类参数。")
            }
            if segments.count == 2 { form = segments[1] }
            url = target
        } else { url = home }
        var request = URLRequest(url: url, timeoutInterval: 12)
        request.httpShouldHandleCookies = false
        if let form {
            request.httpMethod = "POST"
            request.httpBody = Data(form.utf8)
            request.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        return request
    }

    private func list(_ text: String, page: URL, search: Bool) -> [[String: String]] {
        let selector = search ? fields["搜索数组"] ?? fields["数组"] : fields["数组"]
        let subset = fieldRegion(search ? "搜索二次截取" : "二次截取", in: text)
        var seen = Set<String>()
        return slices(subset, pattern: selector, limit: 400).compactMap { item in
            let link = field("链接", in: item, search: search)
            let prefix = fields[search ? "搜索链接前缀" : "链接前缀"] ?? ""
            let title = field("标题", in: item, search: search)
            guard !title.isEmpty, let target = resolve(link, from: page, prefix: prefix),
                  SourceConfiguration.sameServer(target, as: home), seen.insert(target.absoluteString).inserted else { return nil }
            let image = field("图片", in: item, search: search)
            let poster = resolve(image, from: page, prefix: fields["图片前缀"] ?? "")?.absoluteString ?? ""
            return ["vod_id": target.absoluteString, "vod_name": title, "vod_pic": poster,
                    "vod_remarks": field("副标题", in: item, search: search)]
        }
    }

    private func fieldRegion(_ key: String, in text: String) -> String {
        guard fields[key] != nil else { return text }
        return slices(text, pattern: fields[key], limit: 1).first ?? ""
    }

    private func clean(_ text: String) -> String {
        text.replacingOccurrences(of: "$", with: "＄").replacingOccurrences(of: "#", with: "＃")
    }

    private func detail(_ html: String, url: URL) throws -> [String: String] {
        let titles = slices(html, pattern: fields["线路数组"], limit: 48)
        let groups = fields["播放数组"] == nil ? [html] : slices(html, pattern: fields["播放数组"], limit: 48)
        var names: [String] = []
        var lines: [String] = []
        for (index, group) in groups.enumerated() {
            var episodes = [String]()
            for item in slices(group, pattern: fields["播放列表"], limit: 1200) {
                let address = field("播放链接", in: item)
                guard let target = resolve(address, from: url, prefix: fields["播放链接前缀"] ?? "") else { continue }
                let label = clean(field("播放标题", in: item + "<"))
                let name = label.isEmpty ? "第\(episodes.count + 1)集" : label
                let absolute = target.absoluteString.replacingOccurrences(of: "#", with: "%23").replacingOccurrences(of: "$$$", with: "%24%24%24")
                episodes.append(name + "$" + absolute)
            }
            guard !episodes.isEmpty else { continue }
            let label = titles.indices.contains(index) ? clean(field("线路标题", in: titles[index])) : ""
            names.append(label.isEmpty ? "线路\(index + 1)" : label)
            lines.append(episodes.joined(separator: "#"))
        }
        guard !lines.isEmpty else { throw Self.noMedia }
        return ["vod_id": url.absoluteString, "vod_name": field("影片标题", in: html),
                "vod_content": field("简介", in: html), "vod_actor": field("主演", in: html),
                "vod_director": field("导演", in: html), "vod_year": field("影片年代", in: html),
                "vod_area": field("影片地区", in: html), "type_name": field("影片类型", in: html),
                "vod_play_from": names.joined(separator: "$$$"), "vod_play_url": lines.joined(separator: "$$$")]
    }

    func decode(_ data: Data, page: URL, parameters: [String: String]) throws -> CatalogResponse {
        guard data.count <= 4_000_000, SourceConfiguration.sameServer(page, as: home) else { throw Self.badRule }
        let html = try LiveCatalog.decodeText(data)
        let number = max(1, min(1000, Int(parameters["pg"] ?? "") ?? 1))
        let entries: [[String: String]]
        if parameters["ids"] != nil { entries = [try detail(html, url: page)] }
        else { entries = list(html, page: page, search: parameters["wd"] != nil) }
        let template = parameters["wd"] != nil ? fields["搜索url"] : (parameters["t"] != nil ? fields["分类url"] : nil)
        let pageable = template?.contains("{catePg}") == true || template?.contains("{pg}") == true
        let result: [String: Any] = ["class": categories, "list": entries, "page": number,
                                     "pagecount": pageable && !entries.isEmpty && number < 1000 ? number + 1 : number]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
    }
}
