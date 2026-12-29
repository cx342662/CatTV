import Foundation

public struct SubscriptionChoice: Identifiable, Sendable {
    public let name: String
    public let url: URL
    public var id: URL { url }
}

public enum ConfigurationImport {
    public static let pythonFileLimit = PythonSpiderPlan.maxBytes
    public static var pythonTooLarge: SourceError {
        .invalidConfiguration("PY 文件超过 \(pythonFileLimit / (1024 * 1024)) MB。")
    }

    public static func pythonText(_ data: Data) throws -> String {
        guard data.count <= pythonFileLimit else { throw pythonTooLarge }
        guard let decoded = try? LiveCatalog.decodeText(data) else {
            throw SourceError.invalidConfiguration("无法读取 PY 文本，请另存为 UTF-8。")
        }
        return try pythonText(decoded)
    }

    private static func pythonText(_ decoded: String) throws -> String {
        guard decoded.utf8.count <= pythonFileLimit else { throw pythonTooLarge }
        guard !decoded.contains("\0") else {
            throw SourceError.invalidConfiguration("无法读取 PY 文本，请另存为 UTF-8。")
        }
        let source = clean(decoded).replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        guard !source.isEmpty else { throw SourceError.invalidConfiguration("PY 文件为空。") }
        guard !source.hasPrefix("{"), !source.hasPrefix("["), PythonSpiderPlan.recognizes(source) else {
            throw SourceError.invalidConfiguration("已读取 PY 文件，未找到可识别的 Spider 类。仅支持简单的 HTTPS 接口转发规则。")
        }
        return source
    }

    // Convert to the same validated data used by URL imports. No file path
    // becomes a network origin and the original script is never persisted.
    public static func localPythonConfiguration(_ source: String) throws -> Data {
        try PythonSpiderPlan.configuration(source, origin: nil)
    }

    public static func recognizesPythonText(_ text: String) -> Bool {
        PythonSpiderPlan.recognizes(clean(text))
    }

    public static func editorInput(name: String, origin: String, text: String) throws -> (name: String, url: URL?, inline: Data?) {
        var title = clean(name)
        var source = clean(origin)
        var content = clean(text)
        func link(_ s: String) -> Bool {
            s.lowercased().hasPrefix("https://") || s.lowercased().hasPrefix("http://")
        }
        if content.isEmpty && (source.hasPrefix("{") || source.hasPrefix("[")) { content = source; source = "" }
        if link(content) { source = content; content = "" }
        if content.isEmpty && source.isEmpty && link(title) { source = title; title = "" }
        guard !content.isEmpty || !source.isEmpty else {
            throw SourceError.invalidConfiguration("请填写接口地址，或粘贴 JSON 配置。两者填写一项即可。")
        }
        let url = source.isEmpty ? nil : try address(source)
        if text.utf8.count > pythonFileLimit, !content.hasPrefix("{"), !content.hasPrefix("["),
           PythonSpiderPlan.recognizes(content) {
            throw pythonTooLarge
        }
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
        let pythonURL = origin?.pathExtension.lowercased() == "py"
        if pythonURL && data.count > pythonFileLimit { throw pythonTooLarge }
        guard !data.isEmpty, data.count <= 8 * 1024 * 1024 else { throw SourceError.invalidConfiguration("接口内容为空或超过 8 MB") }
        let decoded = try LiveCatalog.decodeText(data)
        var text = clean(decoded)
        if !text.hasPrefix("{") && !text.hasPrefix("[") &&
            (pythonURL || PythonSpiderPlan.recognizes(text)) {
            guard data.count <= pythonFileLimit else { throw pythonTooLarge }
            return (try PythonSpiderPlan.configuration(pythonText(decoded), origin: origin), [])
        }
        if !text.hasPrefix("{") && !text.hasPrefix("[") {
            let encoded = text.components(separatedBy: "**").last ?? text
            if let bytes = Data(base64Encoded: encoded.components(separatedBy: .whitespacesAndNewlines).joined()),
               let decoded = String(data: bytes, encoding: .utf8), clean(decoded).hasPrefix("{") {
                text = clean(decoded)
            }
        }
        func direct(_ type: Int, widget: Bool = false) throws -> Data {
            guard let origin else { throw SourceError.invalidConfiguration("这是采集接口返回的数据，请在配置地址中填写原接口网址") }
            let effective = type == 1 && !widget && SourceSite.inferredType(origin) == 4 ? 4 : type
            var site: [String: Any] = ["key": "direct", "name": origin.host ?? "采集接口", "api": origin.absoluteString, "type": effective]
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
        func vodList(_ rows: [Any]) -> Bool {
            rows.contains {
                guard let row = $0 as? [String: Any] else { return false }
                return row["vod_id"] != nil && row["vod_name"] is String
            }
        }
        var strict = parsed as? [String: Any]
        if let entries = parsed as? [Any] {
            if vodList(entries) { return (try direct(1), []) }
            if entries.contains(where: { ($0 as? [String: Any])?["api"] is String }) { strict = ["sites": entries] }
        }
        var fallback: [String: Any]?
        if strict == nil, let json = try? decoder.decode(JSONValue.self, from: bytes) {
            fallback = try? JSONSerialization.jsonObject(with: JSONEncoder().encode(json)) as? [String: Any]
        }
        guard var root = strict ?? fallback else {
            throw SourceError.invalidConfiguration("未识别到 JSON 配置、采集接口或直播列表。请检查地址是否为直链，或配置是否加密")
        }
        var settings = CatPawWebSettings.declaredURL(in: root, origin: origin)
        var suppliedPage = CatPawWebSettings.hasPageField(root)
        // Some CatPaw /config services wrap the video manifest in a response
        // envelope. Validate it before extracting anything from the child.
        if (root["sites"] as? [Any])?.isEmpty != false, root["video"] == nil,
           let nested = root["data"] as? [String: Any],
           (nested["video"] as? [String: Any])?["sites"] is [Any] ||
            (origin?.lastPathComponent == "config" && nested["sites"] is [Any]) {
            try CatPawAPI.checkEnvelope(root)
            try CatPawAPI.checkEnvelope(nested)
            suppliedPage = suppliedPage || CatPawWebSettings.hasPageField(nested)
            settings = settings ?? CatPawWebSettings.declaredURL(in: nested, origin: origin)
            let lives = root["lives"]
            root = nested
            if root["lives"] == nil { root["lives"] = lives }
        }
        // Android reads video.sites ahead of sites. One null/malformed row
        // must not invalidate the rest of a manifest.
        let wrappedVideo: Bool
        if let video = root["video"] as? [String: Any],
           let entries = video["sites"] as? [Any], !entries.isEmpty || root["sites"] == nil {
            try CatPawAPI.checkEnvelope(root)
            try CatPawAPI.checkEnvelope(video)
            suppliedPage = suppliedPage || CatPawWebSettings.hasPageField(video)
            settings = settings ?? CatPawWebSettings.declaredURL(in: video, origin: origin)
            let flags = (video["vipFlags"] ?? video["flags"] ?? root["vipFlags"] ?? root["flags"]) as? [String]
            root["sites"] = try CatPawAPI.sites(entries, origin: origin, flags: flags)
            root.removeValue(forKey: "video")
            wrappedVideo = true
        } else { wrappedVideo = false }
        if root["sites"] == nil, root["lives"] == nil, let nested = root["data"] as? [String: Any], nested["sites"] != nil || nested["urls"] != nil || nested["lives"] != nil {
            try CatPawAPI.checkEnvelope(root)
            suppliedPage = suppliedPage || CatPawWebSettings.hasPageField(nested)
            settings = settings ?? CatPawWebSettings.declaredURL(in: nested, origin: origin)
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
            let items = (body["list"] ?? body["vod_list"] ?? body["items"] ?? root["data"]) as? [Any] ?? []
            let categories = body["class"] as? [[String: Any]] ?? []
            if vodList(items) || (body["vod_id"] != nil && body["vod_name"] is String) ||
                (body["class"] is [Any] && (body["list"] is [Any] || body["vod_list"] is [Any])) ||
                categories.contains(where: { $0["type_id"] != nil && $0["type_name"] != nil }) {
                return (try direct(1), [])
            }
            if root["api"] is String {
                if root["key"] == nil { root["key"] = root["name"] as? String ?? "direct" }
                root = ["sites": [root]]
            } else if WidgetFeed.recognizes(root) {
                return (try direct(1, widget: true), [])
            }
        }
        var hasModules = false
        if !wrappedVideo, let sites = root["sites"] as? [Any] {
            let flags = (root["vipFlags"] ?? root["flags"]) as? [String]
            let prepared = sites.enumerated().map { index, value -> Any in
                guard var site = value as? [String: Any], let raw = site["api"] as? String else { return value }
                let api = clean(raw)
                if site["type"] == nil {
                    let path = URLComponents(string: api)?.path.lowercased() ?? ""
                    if api.lowercased().hasPrefix("csp_") || [".js",".mjs",".py"].contains(where: { path.hasSuffix($0) }) {
                        site["type"] = 3
                    } else if let url = try? address(api, relativeTo: origin), url.user == nil, url.password == nil,
                              api.hasPrefix("/") || api.hasPrefix("./") || api.hasPrefix("../") || api.contains("://") {
                        if CatPawAPI.base(url) {
                            // Let directCatalog validate the origin and select the JSON POST runtime.
                            site["type"] = 3
                        } else {
                            site["type"] = SourceSite.inferredType(url) ?? 1
                        }
                    }
                }
                if site["key"] == nil, let name = site["name"] as? String, !name.isEmpty {
                    site["key"] = "site-\(index + 1)-" + name
                }
                if let module = CatPawAPI.module(site, origin: origin, flags: flags) {
                    hasModules = true
                    return module
                }
                return site
            }
            if hasModules {
                try CatPawAPI.checkEnvelope(root)
                root["sites"] = CatPawAPI.unique(prepared.compactMap { $0 as? [String: Any] })
            } else { root["sites"] = prepared }
        }
        // A rejected declaration must not survive as an alternate URL after
        // saving or get promoted from an unrelated data branch on reopen.
        if origin?.lastPathComponent == "config", wrappedVideo || hasModules {
            if !suppliedPage { settings = CatPawWebSettings.standardPage(root, origin: origin) }
            for field in CatPawWebSettings.pageKeys { root.removeValue(forKey: field) }
            if let settings { root["website"] = settings.absoluteString }
        }
        return (try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes]), [])
    }
}
