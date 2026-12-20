import Foundation

public struct SubscriptionChoice: Identifiable, Sendable {
    public let name: String
    public let url: URL
    public var id: URL { url }
}

public enum ConfigurationImport {
    public static func editorInput(name: String, origin: String, text: String) throws -> (name: String, url: URL?, inline: Data?) {
        var title = clean(name)
        var source = clean(origin)
        var content = clean(text)
        func link(_ s: String) -> Bool {
            s.lowercased().hasPrefix("https://") || s.lowercased().hasPrefix("http://")
        }
        if content.isEmpty && source.hasPrefix("{") { content = source; source = "" }
        if link(content) { source = content; content = "" }
        if content.isEmpty && source.isEmpty && link(title) { source = title; title = "" }
        guard !content.isEmpty || !source.isEmpty else {
            throw SourceError.invalidConfiguration("请填写接口地址，或粘贴 JSON 配置。两者填写一项即可。")
        }
        let url = source.isEmpty ? nil : try address(source)
        return (title.isEmpty ? (url?.host ?? "本地配置") : title, url, content.isEmpty ? nil : Data(content.utf8))
    }

    public static func errorMessage(_ error: Error) -> String {
        if error is DecodingError { return "配置字段格式不正确，请检查 sites、lives 和 parses 是否为数组。" }
        if let error = error as? URLError {
            switch error.code {
            case .timedOut: return "请求超时，请检查接口地址或稍后重试。"
            case .notConnectedToInternet: return "网络未连接，请检查 CatTV 的联网权限。"
            case .cannotFindHost, .cannotConnectToHost: return "无法连接接口服务器，请检查域名、端口和网络。"
            case .secureConnectionFailed, .serverCertificateUntrusted: return "接口的 HTTPS 安全连接失败，请检查服务器证书。"
            default: return "接口下载失败（网络错误 \(error.code.rawValue)）。"
            }
        }
        return error.localizedDescription
    }
    public static func clean(_ input: String) -> String {
        input.trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{feff}\u{200b}")))
    }

    public static func address(_ input: String, relativeTo base: URL? = nil) throws -> URL {
        let value = clean(input)
        guard !value.isEmpty, let url = URL(string: value, relativeTo: base)?.absoluteURL,
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host?.isEmpty == false else { throw SourceError.invalidURL }
        return url
    }

    public static func prepare(_ data: Data, origin: URL?) throws -> (data: Data, choices: [SubscriptionChoice]) {
        guard !data.isEmpty, data.count <= 8 * 1024 * 1024 else { throw SourceError.invalidConfiguration("接口内容为空或超过 8 MB") }
        var text = clean(try LiveCatalog.decodeText(data))
        if !text.hasPrefix("{") && !text.hasPrefix("[") {
            let encoded = text.components(separatedBy: "**").last ?? text
            if let bytes = Data(base64Encoded: encoded.components(separatedBy: .whitespacesAndNewlines).joined()),
               let decoded = String(data: bytes, encoding: .utf8), clean(decoded).hasPrefix("{") {
                text = clean(decoded)
            }
        }
        func direct(_ type: Int, widget: Bool = false) throws -> Data {
            guard let origin else { throw SourceError.invalidConfiguration("这是采集接口返回的数据，请在配置地址中填写原接口网址") }
            var site: [String: Any] = ["key": "direct", "name": origin.host ?? "采集接口", "api": origin.absoluteString, "type": type]
            if widget { site["ext"] = ["format": "widget-items"] }
            return try JSONSerialization.data(withJSONObject: ["sites": [site]])
        }
        if text.hasPrefix("<") {
            if text.contains("<rss"), text.contains("<list") { return (try direct(0), []) }
            throw SourceError.invalidConfiguration("接口返回网页或非采集 XML，请检查登录、重定向及配置直链")
        }
        if let origin, !text.hasPrefix("{"), (text.hasPrefix("#EXTM3U") && text.contains("#EXTINF:") && !text.contains("#EXT-X-")) || text.contains(",#genre#") {
            let live = ["name": origin.host ?? "直播", "url": origin.absoluteString]
            return (try JSONSerialization.data(withJSONObject: ["lives": [live]]), [])
        }
        let bytes = Data(text.utf8)
        let decoder = JSONDecoder()
        decoder.allowsJSON5 = true
        let parsed = try? JSONSerialization.jsonObject(with: bytes)
        if let entries = parsed as? [Any], WidgetFeed.recognizes(entries) { return (try direct(1, widget: true), []) }
        let strict = parsed as? [String: Any]
        var fallback: [String: Any]?
        if strict == nil, let json = try? decoder.decode(JSONValue.self, from: bytes) {
            fallback = try? JSONSerialization.jsonObject(with: JSONEncoder().encode(json)) as? [String: Any]
        }
        guard var root = strict ?? fallback else {
            throw SourceError.invalidConfiguration("未识别到 JSON 配置、采集接口或直播列表。请检查地址是否为直链，或配置是否加密")
        }
        if root["sites"] == nil, root["lives"] == nil, let nested = root["data"] as? [String: Any], nested["sites"] != nil || nested["urls"] != nil || nested["lives"] != nil {
            root = nested
        }
        if root["sites"] == nil, root["lives"] == nil {
            if let entries = root["urls"] as? [Any] {
                var seen = Set<URL>()
                var choices: [SubscriptionChoice] = []
                for entry in entries {
                    let row = entry as? [String: Any]
                    guard let raw = (entry as? String) ?? (row?["url"] as? String),
                          let url = try? address(raw, relativeTo: origin), url != origin, seen.insert(url).inserted else { continue }
                    choices.append(SubscriptionChoice(name: row?["name"] as? String ?? url.host ?? "配置", url: url))
                }
                guard !choices.isEmpty else { throw SourceError.invalidConfiguration("多仓配置没有有效的 HTTP 子地址") }
                return (data, choices)
            }
            let body = root["data"] as? [String: Any] ?? root
            if let items = (body["list"] ?? body["vod_list"] ?? root["data"]) as? [Any],
               body["class"] is [Any] || (items.first as? [String: Any])?["vod_id"] != nil {
                return (try direct(1), [])
            }
            if root["api"] is String, root["type"] != nil {
                if root["key"] == nil { root["key"] = root["name"] as? String ?? "direct" }
                root = ["sites": [root]]
            } else if WidgetFeed.recognizes(root) {
                return (try direct(1, widget: true), [])
            }
        }
        return (try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes]), [])
    }
}
