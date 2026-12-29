import Foundation
#if canImport(JavaScriptCore)
import JavaScriptCore
#endif

public extension SourceSite {
    var isPythonSource: Bool {
        if localPython != nil || pythonOrigin || hasPythonPlan { return true }
        guard type == 3, let path = URLComponents(string: api)?.path else { return false }
        return (path as NSString).pathExtension.lowercased() == "py"
    }

    var isPythonCatalog: Bool {
        isPythonSource && [0, 1, 4].contains(type) && canLoadCatalog &&
            (!isCatPawServer || isCatPawCatalog)
    }

    func pythonScriptURL(origin: URL?) -> URL? {
        guard type == 3, isPythonSource, !canLoadCatalog,
              ext == nil || ext == .null || ext == .string("") || ext == .object([:]),
              let url = try? ConfigurationImport.address(api, relativeTo: origin),
              url.scheme?.lowercased() == "https", CatPawDirectory.external(url),
              url.pathExtension.lowercased() == "py",
              origin.map({ SourceConfiguration.sameServer(url, as: $0) }) ?? true
        else { return nil }
        return url
    }
}

extension SourceSite {
    var hasPythonPlan: Bool {
        guard type == 4, case .object(let fields) = ext else { return false }
        return fields["format"]?.text == PythonSpiderPlan.format
    }

    var pythonHomeVideos: Bool {
        if localPython != nil { return true }
        guard hasPythonPlan, case .object(let fields) = ext,
              case .object(let routes) = fields["routes"] else { return false }
        return routes["homeVideoContent"] != nil
    }
}

// The optional identifier comes from a static declaration, not an
// authenticated binding. It may only suggest an existing catalog for
// explicit user selection, never supply a host, a header or script data.
public struct PythonClientRequired: LocalizedError, Sendable {
    private let module: CatPawSite?
    init(hint: String) { module = CatPawSite(rawValue: hint) }

    public var errorDescription: String? {
        "此 PY 依赖自定义 Python 客户端，静态导入无法执行。可通过「导入配置文件」选择受信任的本地 .py 文件。文件未运行，原配置已保留。"
    }

    public func alternative(in sites: [SourceSite]) -> SourceSite? {
        guard let module else { return nil }
        let options = sites.filter { site in
            guard !site.isHidden, !site.isIndexSource, site.drivePanel == nil, site.canLoadCatalog,
                  !site.isCompanion, site.isCatPawCatalog else { return false }
            if site.isCatPawDirectory {
                return site.catPawKind == module && site.catPawHasEpisodes &&
                    site.catPawHomes.allSatisfy { $0.scheme?.lowercased() == "https" }
            }
            return site.isCatPawDeclared && site.isCatPawServer && site.usesPlayerEndpoint &&
                site.moduleKey == module.rawValue && URL(string: site.api)?.scheme?.lowercased() == "https"
        }
        return options.count == 1 ? options.first : nil
    }
}

// Translate a small, auditable set of forwarding methods to data, never
// evaluate subscription code. Only the app's parser is JavaScript.
struct PythonSpiderPlan {
    static let format = "cattv-py-http-v1"
    // Source includes comments and documentation, while a validated plan
    // contains only a small number of routes and their bounded parameters.
    static let maxBytes = 2 * 1024 * 1024
    private static let maxPlanBytes = 96 * 1024
    private static let required: [String: String] = [
        "categoryContent":"$t", "detailContent":"$ids", "searchContent":"$wd", "playerContent":"$play"
    ]
    private static let allowed: [String: Set<String>] = [
        "homeContent":["$filter"], "homeVideoContent":[],
        "categoryContent":["$t","$pg","$filter"], "detailContent":["$ids"],
        "searchContent":["$wd","$quick","$pg"], "playerContent":["$play","$flag"]
    ]
    private struct Route: Codable {
        let url: String
        let method: String
        let params: [String: String]
    }
    private let routes: [String: Route]

    private static var invalid: SourceError {
        .invalidConfiguration("PY 规则不受支持。当前仅适配同源 HTTPS 的简单 JSON 转发和明确的媒体直链。")
    }

    static func recognizes(_ source: String) -> Bool {
        // Even an oversized paste must reach the Python size error, not the
        // fallback for an unrecognized JSON subscription.
        source.range(of: #"(?m)^class +Spider *[(:]"#, options: .regularExpression) != nil
    }

    static func load(_ url: URL) async throws -> Data {
        // A URL explicitly entered as a subscription. Never batch-fetch
        // plugin files just because they appeared in a sites array.
        guard url.pathExtension.lowercased() == "py", url.scheme?.lowercased() == "https",
              CatPawDirectory.external(url) else { throw invalid }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpShouldHandleCookies = false
        let body: Data
        do {
            body = try await FileLibrary.fetch(request, limit: maxBytes)
        } catch SourceError.invalidConfiguration("响应内容过大。") {
            throw ConfigurationImport.pythonTooLarge
        }
        try Task.checkCancellation()
        return try ConfigurationImport.prepare(body, origin: url).data
    }

    static func configuration(_ source: String, origin: URL?) throws -> Data {
        guard source.utf8.count <= maxBytes else { throw ConfigurationImport.pythonTooLarge }
        guard !source.isEmpty else { throw invalid }
        #if canImport(JavaScriptCore)
        guard let context = JSContext() else { throw invalid }
        context.evaluateScript(PythonSpiderParser.program)
        guard context.exception == nil,
              let parse = context.objectForKeyedSubscript("parsePythonSpider"),
              let result = parse.call(withArguments: [source, NSNumber(value: maxBytes)]), context.exception == nil, result.isString,
              let text = result.toString(), text.utf8.count <= maxPlanBytes,
              let resultObject = try JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any]
        else { throw invalid }
        if let reason = resultObject["error"] as? String {
            if let hint = resultObject["moduleHint"] as? String { throw PythonClientRequired(hint: hint) }
            throw SourceError.invalidConfiguration("PY 规则无法导入。" + String(reason.prefix(100)))
        }
        guard let routes = resultObject["routes"] as? [String: [String: Any]],
              let home = routes["homeContent"]?["url"] as? String else { throw invalid }
        let label = (resultObject["name"] as? String).map(ConfigurationImport.clean) ?? ""
        let name = label.isEmpty ? (origin?.deletingPathExtension().lastPathComponent ?? "PY 源") : String(label.prefix(64))
        let row: [String: Any] = ["name":name, "key":"py.http", "type":4, "api":home,
            "searchable":routes["searchContent"] == nil ? 0 : 1,
            "ext":["format":format, "routes":routes] as [String: Any]]
        let data = try JSONSerialization.data(withJSONObject: ["sites":[row]], options: [.sortedKeys,.withoutEscapingSlashes])
        _ = try SourceConfiguration.decode(data, baseURL: origin)
        return data
        #else
        throw SourceError.invalidConfiguration("当前构建缺少 PY 静态规则读取器。")
        #endif
    }

    // Revalidate saved plans and direct JSON imports as untrusted input.
    init(site: SourceSite, origin: URL? = nil) throws {
        guard site.hasPythonPlan, site.headers.isEmpty, (site.playUrl ?? "").isEmpty,
              let home = URL(string: site.api), home.scheme?.lowercased() == "https",
              CatPawDirectory.external(home),
              origin.map({ SourceConfiguration.sameServer(home, as: $0) }) ?? true,
              case .object(let fields) = site.ext, let raw = fields["routes"],
              case .object(let items) = raw, items.count <= Self.allowed.count else { throw Self.invalid }
        let bytes = try JSONEncoder().encode(raw)
        guard bytes.count <= Self.maxPlanBytes,
              let values = try? JSONDecoder().decode([String: Route].self, from: bytes),
              values["homeContent"]?.url == site.api, values["detailContent"] != nil,
              values["playerContent"] != nil else { throw Self.invalid }
        for (op, route) in values {
            guard let permitted = Self.allowed[op] else { throw Self.invalid }
            if route.method == "DIRECT" {
                guard op == "playerContent", route.url.isEmpty, route.params.isEmpty else { throw Self.invalid }
                continue
            }
            guard ["GET","POST"].contains(route.method),
                  let url = URL(string: route.url), CatPawDirectory.external(url), url.query == nil,
                  SourceConfiguration.sameServer(url, as: home),
                  !["py","js","jar","dex","zip","mjs"].contains(url.pathExtension.lowercased()),
                  route.params.count <= 24 else { throw Self.invalid }
            if let required = Self.required[op], !route.params.values.contains(required) { throw Self.invalid }
            for (key, value) in route.params {
                guard key.range(of: #"^[a-zA-Z][a-zA-Z0-9_]{0,63}$"#, options: .regularExpression) != nil,
                      key.replacingOccurrences(of: "_", with: "").range(
                        of: #"(?i)^(?:constructor|prototype|cookie|authorization|headers?|token|password|pwd|passcode|(?:is|need)?(?:vip|trial|preview|drm|pay|login|paid|locked))$"#,
                        options: .regularExpression) == nil,
                      value.utf8.count <= 1024, value.hasPrefix("=") || permitted.contains(value)
                else { throw Self.invalid }
            }
        }
        self.routes = values
    }

    enum Action {
        case fetch(URLRequest)
        case direct(URL)
    }

    func action(_ op: SourceOperation, parameters: [String: String]) throws -> Action {
        guard let route = routes[op.rawValue] else {
            throw SourceError.invalidConfiguration("PY 规则未提供 \(op.rawValue) 接口。")
        }
        if route.method == "DIRECT" {
            guard let value = parameters["play"], let url = URL(string: value),
                  CatPawDirectory.external(url), url.scheme?.lowercased() == "https",
                  ["m3u8","mp4","mkv","m4v","mov","webm","flv","ts"].contains(url.pathExtension.lowercased()),
                  CloudShare(value) == nil, !PlaybackLine.isPreview(url.lastPathComponent) else {
                throw SourceError.invalidConfiguration("PY 站点返回的播放 ID 不是明确的视频直链。")
            }
            return .direct(url)
        }
        var args = [String:String]()
        for (key, token) in route.params {
            let value: String
            switch token {
            case "$filter": value = parameters["filter"] == "false" ? "False" : "True"
            case "$quick": value = "False"
            case "$pg": value = parameters["pg"] ?? "1"
            case "$flag": value = parameters["flag"] ?? ""
            default:
                if token.hasPrefix("=") { value = String(token.dropFirst()) }
                else {
                    guard let input = parameters[String(token.dropFirst())], !input.isEmpty else { throw Self.invalid }
                    value = input
                }
            }
            guard value.utf8.count <= 8192 else { throw Self.invalid }
            args[key] = value
        }
        guard var components = URLComponents(string: route.url) else { throw Self.invalid }
        var body: Data?
        if route.method == "POST" {
            var payload: [String:Any] = args
            for (key, token) in route.params where ["$filter","$quick"].contains(token) {
                payload[key] = args[key] == "True"
            }
            body = try JSONSerialization.data(withJSONObject: payload, options: [.sortedKeys])
        } else if !args.isEmpty {
            var added = URLComponents()
            added.queryItems = args.keys.sorted().map { URLQueryItem(name: $0, value: args[$0]) }
            let encoded = (added.percentEncodedQuery ?? "").replacingOccurrences(of: "+", with: "%2B")
            components.percentEncodedQuery = [components.percentEncodedQuery ?? "", encoded].filter { !$0.isEmpty }.joined(separator: "&")
        }
        guard let url = components.url, url.absoluteString.utf8.count <= 16384 else { throw Self.invalid }
        var request = URLRequest(url: url, timeoutInterval: 18)
        request.httpMethod = route.method
        request.httpShouldHandleCookies = true
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if let body {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
        }
        return .fetch(request)
    }
}

// Stored separately from the subscription. An edited source must opt in
// again, and no Python file, module state or drive cookie is persisted here.
struct PythonBinding: Codable, Equatable, Sendable {
    let script: URL
    let target: SourceSite

    func resolve(_ source: SourceSite, origin: URL?) -> SourceSite? {
        guard source.pythonScriptURL(origin: origin) == script,
              (try? PythonSpiderPlan(site: target, origin: script)) != nil else { return nil }
        var copy = target
        copy.key = source.key
        copy.name = source.name
        copy.searchable = .number(source.permitsSearch && target.permitsSearch ? 1 : 0)
        return copy
    }
}

public extension ConfigurationDocument {
    mutating func bindPython(_ source: SourceSite, configuration: Data) throws {
        guard let script = source.pythonScriptURL(origin: origin),
              let raw = try SourceConfiguration.decode(data, baseURL: origin).sites.first(where: { $0.key == source.key }),
              raw.api == source.api, raw.pythonScriptURL(origin: origin) == script else {
            throw SourceError.invalidConfiguration("PY 站点已变化，请重新选择。")
        }
        let parsed = try SourceConfiguration.decode(configuration, baseURL: script)
        guard parsed.sites.count == 1, let target = parsed.sites.first, target.hasPythonPlan else {
            throw SourceError.invalidConfiguration("未读取到有效的 PY 转发规则。")
        }
        var bindings = pythonBindings ?? [:]
        bindings[source.key] = PythonBinding(script: script, target: target)
        pythonBindings = bindings
    }
}
