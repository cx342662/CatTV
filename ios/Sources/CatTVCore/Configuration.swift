import Foundation

public enum JSONValue: Codable, Equatable, Sendable {
    case string(String), number(Double), bool(Bool), object([String: JSONValue]), array([JSONValue]), null
    public init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let v = try? c.decode(Bool.self) { self = .bool(v) }
        else if let v = try? c.decode(String.self) { self = .string(v) }
        else if let v = try? c.decode(Double.self) { self = .number(v) }
        else if let v = try? c.decode([String: JSONValue].self) { self = .object(v) }
        else { self = .array(try c.decode([JSONValue].self)) }
    }
    public func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .string(let v): try c.encode(v)
        case .number(let v): try c.encode(v)
        case .bool(let v): try c.encode(v)
        case .object(let v): try c.encode(v)
        case .array(let v): try c.encode(v)
        case .null: try c.encodeNil()
        }
    }
    public var text: String? {
        switch self {
        case .string(let s): return s
        case .number(let n): return n == n.rounded() ? String(format: "%.0f", n) : String(n)
        case .bool(let b): return b ? "true" : "false"
        default: return nil
        }
    }
    public var serialized: String {
        if case .string(let s) = self { return s }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        guard let data = try? encoder.encode(self), let text = String(data: data, encoding: .utf8) else { return "" }
        return text
    }
}

public struct SourceConfiguration: Codable, Equatable, Sendable {
    public var sites: [SourceSite]
    public var spider: String?
    public var parses: [ParserEndpoint]?
    public var lives: [JSONValue]?
    enum CodingKeys: String, CodingKey { case sites, spider, parses, lives }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sites = []
        if var entries = try? c.nestedUnkeyedContainer(forKey: .sites) {
            while !entries.isAtEnd {
                let entry = try entries.superDecoder()
                if let site = try? SourceSite(from: entry), !site.key.isEmpty, !site.api.isEmpty { sites.append(site) }
            }
        }
        spider = try c.decodeIfPresent(JSONValue.self, forKey: .spider)?.serialized
        if var entries = try? c.nestedUnkeyedContainer(forKey: .parses) {
            var parsers: [ParserEndpoint] = []
            while !entries.isAtEnd {
                let entry = try entries.superDecoder()
                if let parser = try? ParserEndpoint(from: entry), !parser.url.isEmpty { parsers.append(parser) }
            }
            parses = parsers
        } else { parses = nil }
        lives = try c.decodeIfPresent([JSONValue].self, forKey: .lives)
    }
    static func validated(_ data: Data) throws -> Self {
        let decoder = JSONDecoder()
        decoder.allowsJSON5 = true
        let configuration = try decoder.decode(Self.self, from: data)
        guard !configuration.sites.isEmpty || configuration.lives?.isEmpty == false else { throw SourceError.invalidConfiguration("配置没有影视源或直播源") }
        guard configuration.sites.allSatisfy({ !$0.key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !$0.api.isEmpty }) else { throw SourceError.invalidConfiguration("影视源缺少 key 或 api") }
        guard Set(configuration.sites.map(\.key)).count == configuration.sites.count else { throw SourceError.invalidConfiguration("影视源 key 重复") }
        return configuration
    }
    public static func decode(_ data: Data, baseURL: URL? = nil) throws -> Self {
        var configuration = try validated(data)
        if let baseURL {
            if var parsers = configuration.parses {
                for index in parsers.indices {
                    if let url = URL(string: parsers[index].url, relativeTo: baseURL)?.absoluteURL { parsers[index].url = url.absoluteString }
                }
                configuration.parses = parsers
            }
            for index in configuration.sites.indices where [0, 1, 4].contains(configuration.sites[index].type) {
                if let resolved = URL(string: configuration.sites[index].api, relativeTo: baseURL)?.absoluteURL {
                    configuration.sites[index].api = resolved.absoluteString
                }
            }
        }
        for index in configuration.sites.indices {
            if configuration.sites[index].htmlRuleSource, let baseURL,
               case .string(let raw) = configuration.sites[index].ext,
               !ConfigurationImport.clean(raw).hasPrefix("{"),
               let address = try? ConfigurationImport.address(raw, relativeTo: baseURL),
               ["json", "txt"].contains(address.pathExtension.lowercased()) {
                configuration.sites[index].ext = .string(address.absoluteString)
            }
            // Flat CatPaw manifests sometimes declare type 4 explicitly. A
            // /spider/<module>/3 base uses lifecycle POSTs, not generic T4 GETs.
            let extensionValue = configuration.sites[index].ext
            if configuration.sites[index].type == 4,
               extensionValue == nil || extensionValue == .object([:]) || extensionValue == .string(""),
               let baseURL, let endpoint = URL(string: configuration.sites[index].api),
               CatPawAPI.base(endpoint), sameServer(endpoint, as: baseURL) {
                configuration.sites[index].ext = .object(["format": .string("catpaw-http")])
            }
            if let direct = configuration.sites[index].directCatalog(baseURL: baseURL) {
                let original = configuration.sites[index]
                configuration.sites[index] = direct
                if original.isPythonSource { configuration.sites[index].pythonOrigin = true }
                configuration.sites[index].indexs = original.indexs
                configuration.sites[index].hide = original.hide
                configuration.sites[index].catpawDeclared = original.catpawDeclared
            }
            let resolved = configuration.sites[index]
            if resolved.isCatPawServer, case .object(var runtime) = resolved.ext,
               runtime["initExt"] != nil || runtime["initEndpoint"] != nil {
                let trusted = baseURL.flatMap { origin in
                    URL(string: resolved.api).map { sameServer($0, as: origin) && origin.user == nil && origin.password == nil }
                } ?? false
                if !trusted || CatPawAPI.initializationExtension(resolved).isEmpty {
                    runtime.removeValue(forKey: "initExt")
                    runtime.removeValue(forKey: "initEndpoint")
                    configuration.sites[index].ext = .object(runtime)
                }
            }
            // Recheck the service boundary on saved manifests as well as new
            // imports. A copied declaration cannot nominate a different host.
            if resolved.isCatPawServer, resolved.drivePanel == .configuration,
               let endpoint = URL(string: resolved.api) {
                if let baseURL, sameServer(endpoint, as: baseURL) {
                    configuration.sites[index].header = nil
                    configuration.sites[index].searchable = .number(0)
                } else {
                    configuration.sites[index].catpawDeclared = nil
                }
            }
            if resolved.hasPythonPlan {
                _ = try PythonSpiderPlan(site: resolved, origin: baseURL)
            }
            if configuration.sites[index].isHuBan {
                if let home = configuration.sites[index].huBanHome {
                    configuration.sites[index] = try configuration.sites[index].withHuBanHome(home)
                }
            } else if let parsers = configuration.parses { configuration.sites[index].parsers = parsers }
        }
        return configuration
    }
}

public struct SourceSite: Codable, Equatable, Identifiable, Sendable {
    public var key: String
    public var name: String
    public var type: Int
    public var api: String
    // Ephemeral transport namespace. Never serialize account/session state.
    var catPawScope: UUID? = nil
    // Only an app-created document can bind this capability. It is deliberately
    // absent from CodingKeys and must never be taken from a subscription.
    public internal(set) var localPython: LocalPythonReference? = nil
    // Derived from the original subscription on every load, never trusted
    // as a user-supplied capability flag.
    var pythonOrigin = false
    public var header: [String: JSONValue]?
    public var ext: JSONValue?
    public var playUrl: String?
    public var timeout: Int?
    public var searchable: JSONValue?
    // indexs redirects card taps to a title search. Only hide suppresses a row.
    var indexs: JSONValue?
    var hide: JSONValue?
    var catpawDeclared: Bool?
    public var isIndexSource: Bool { CatPawAPI.enabled(indexs?.text) }
    public var isHidden: Bool { CatPawAPI.enabled(hide?.text) }
    public var isCatPawDeclared: Bool { catpawDeclared == true }
    public var parsers: [ParserEndpoint]?
    public var id: String { key }
    enum CodingKeys: String, CodingKey { case key, name, type, api, header, ext, playUrl, timeout, searchable, indexs, hide, catpawDeclared, parsers }
    private enum HeaderAliases: String, CodingKey { case headers }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try c.decode(String.self, forKey: .key).trimmingCharacters(in: .whitespacesAndNewlines)
        if c.contains(.name) {
            guard let text = try c.decode(JSONValue.self, forKey: .name).text else { throw SourceError.invalidConfiguration("影视源 name 必须为文本值") }
            name = text.trimmingCharacters(in: .whitespacesAndNewlines)
        } else { name = key }
        api = try c.decode(String.self, forKey: .api).trimmingCharacters(in: .whitespacesAndNewlines)
        let rawType = try c.decode(JSONValue.self, forKey: .type)
        guard let raw = rawType.text, let value = Int(raw.trimmingCharacters(in: .whitespacesAndNewlines)) else { throw SourceError.invalidConfiguration("影视源 type 必须为整数") }
        type = value
        let aliases = try decoder.container(keyedBy: HeaderAliases.self)
        let plural = try aliases.decodeIfPresent(JSONValue.self, forKey: .headers)
        let primary = try c.decodeIfPresent(JSONValue.self, forKey: .header)
        var received = [String: JSONValue]()
        for item in [plural, primary] {
            let fields: [String: JSONValue]
            if case .object(let value)? = item { fields = value }
            else if case .string(let text)? = item, text.utf8.count <= 16_384,
                    let value = try? JSONDecoder().decode([String: JSONValue].self, from: Data(text.utf8)) {
                fields = value
            } else { continue }
            for key in fields.keys.sorted() {
                guard let value = fields[key]?.text, HeaderPolicy.isSendable(name: key, value: value),
                      !MediaPolicy.transit.contains(key.lowercased()) else { continue }
                received = received.filter { $0.key.lowercased() != key.lowercased() }
                received[key] = fields[key]
            }
        }
        header = received.isEmpty ? nil : received
        ext = try c.decodeIfPresent(JSONValue.self, forKey: .ext)
        playUrl = try? c.decode(String.self, forKey: .playUrl)
        timeout = try c.decodeIfPresent(JSONValue.self, forKey: .timeout)?.text.flatMap(Int.init)
        searchable = try c.decodeIfPresent(JSONValue.self, forKey: .searchable)
        indexs = try c.decodeIfPresent(JSONValue.self, forKey: .indexs)
        hide = try c.decodeIfPresent(JSONValue.self, forKey: .hide)
        catpawDeclared = try? c.decode(Bool.self, forKey: .catpawDeclared)
        parsers = try? c.decode([ParserEndpoint].self, forKey: .parsers)
    }
    public var canLoadCatalog: Bool {
        if localPython != nil { return validLocalPython }
        if isCatPawServer { return isCatPawCatalog }
        if isCatPawDirectory { return true }
        if isHuBan { return huBanHome != nil }
        if isCompanion { return companionProfile != nil && companionProfile == CompanionLink.shared.profile }
        if htmlRuleSource { return htmlRuleURL != nil || inlineHTMLRules != nil }
        guard [0, 1, 4].contains(type), let url = URL(string: api), url.host != nil else { return false }
        return ["http", "https"].contains(url.scheme?.lowercased() ?? "")
    }
    public var headers: [String: String] {
        (header ?? [:]).reduce(into: [:]) { result, pair in
            if let value = pair.value.text, HeaderPolicy.isSendable(name: pair.key, value: value) { result[pair.key] = value }
        }
    }
}

public enum HeaderPolicy {
    public static func isSendable(name: String, value: String) -> Bool {
        let separators = "()<>@,;:\\\"/[]?={} \t"
        return !name.isEmpty && name.unicodeScalars.allSatisfy { $0.value > 32 && $0.value < 127 && !separators.unicodeScalars.contains($0) }
            && value.unicodeScalars.allSatisfy { $0.value == 9 || ($0.value >= 32 && $0.value <= 126) }
    }
}

public enum SourceError: LocalizedError {
    case invalidConfiguration(String)
    case unsupportedSource(Int)
    case invalidURL
    case httpStatus(Int)
    public var errorDescription: String? {
        switch self {
        case .invalidConfiguration(let message): return message
        case .unsupportedSource(3): return "此插件尚未接入原生适配或配对服务，无法执行站点请求。"
        case .unsupportedSource(let type): return "尚未移植此源类型：\(type)，不能直接作为视频地址播放"
        case .invalidURL: return "需要有效的 HTTP 或 HTTPS 地址"
        case .httpStatus(let status): return "服务器返回 HTTP \(status)"
        }
    }
}

public actor ConfigurationRepository {
    private let session: URLSession
    private let retryTransientErrors: Bool
    public init(session: URLSession = .shared, retryTransientErrors: Bool = false) {
        self.session = session
        self.retryTransientErrors = retryTransientErrors
    }

    public static func subscriptions() -> ConfigurationRepository {
        let settings = URLSessionConfiguration.default
        settings.timeoutIntervalForRequest = 15
        settings.timeoutIntervalForResource = 22
        settings.requestCachePolicy = .reloadIgnoringLocalCacheData
        return ConfigurationRepository(session: URLSession(configuration: settings), retryTransientErrors: true)
    }

    public func load(from url: URL) async throws -> SourceConfiguration {
        let bytes = try await loadSubscription(from: url)
        let prepared = try ConfigurationImport.prepare(bytes, origin: url)
        return try SourceConfiguration.decode(prepared.data, baseURL: url)
    }

    public func loadSubscription(from url: URL) async throws -> Data {
        if url.pathExtension.lowercased() == "py" {
            return try await PythonSpiderPlan.load(url)
        }
        if url.path.lowercased().hasSuffix(".js.md5") {
            return try await CatPawDirectory.load(url).configurationData()
        }
        let data = try await loadData(from: url)
        if CatPawDirectory.recognizes(url), (try? ConfigurationImport.prepare(data, origin: url)) == nil {
            return try await CatPawDirectory.load(url, input: data).configurationData()
        }
        return data
    }
    public func loadData(from url: URL) async throws -> Data {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { throw SourceError.invalidURL }
        do { return try await download(url) }
        catch let error as URLError {
            guard retryTransientErrors, [.timedOut, .networkConnectionLost, .cannotConnectToHost].contains(error.code) else { throw error }
            try Task.checkCancellation()
            try await Task.sleep(nanoseconds: 400_000_000)
            return try await download(url)
        }
    }

    private func download(_ url: URL) async throws -> Data {
        try Task.checkCancellation()
        var request = URLRequest(url: url)
        request.timeoutInterval = session.configuration.timeoutIntervalForRequest
        let (data, response) = try await session.data(for: request)
        try Task.checkCancellation()
        guard let response = response as? HTTPURLResponse else { throw SourceError.invalidURL }
        guard (200..<300).contains(response.statusCode) else { throw SourceError.httpStatus(response.statusCode) }
        return data
    }
}
