import Foundation

public struct ParserEndpoint: Codable, Equatable, Identifiable, Sendable {
    public let name: String
    public var url: String
    public let type: Int
    public let ext: JSONValue?
    public var id: String { name + ":" + url }
    enum CodingKeys: String, CodingKey { case name, url, type, ext }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        url = try c.decode(String.self, forKey: .url)
        let raw = try c.decodeIfPresent(JSONValue.self, forKey: .type)
        type = raw?.text.flatMap(Int.init) ?? 0
        ext = try c.decodeIfPresent(JSONValue.self, forKey: .ext)
    }
}
public actor ParserRepository {
    private let session: URLSession
    private let ownsSession: Bool
    public init(session: URLSession = .shared) {
        ownsSession = session === URLSession.shared
        self.session = session === URLSession.shared ? FileLibrary.scopedSession(cookies: true) : session
    }
    deinit { if ownsSession { session.invalidateAndCancel() } }
    // Encode one query value, not the signed URL it contains. In particular
    // a literal %2F must be %252F on the wire so one form decode restores it.
    static func appending(input: String, to prefix: String) throws -> String {
        guard let parts = URLComponents(string: prefix),
              ["http","https"].contains(parts.scheme?.lowercased() ?? ""),
              parts.host != nil, parts.user == nil, parts.password == nil else { throw SourceError.invalidURL }
        guard parts.percentEncodedQuery != nil, parts.fragment == nil else { return prefix + input }
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "&=+%#;")
        guard let escaped = input.addingPercentEncoding(withAllowedCharacters: allowed) else { throw SourceError.invalidURL }
        return prefix + escaped
    }

    public static func makeRequest(endpoint: ParserEndpoint, input: String) throws -> URLRequest {
        guard var components = URLComponents(string: endpoint.url) else { throw SourceError.invalidURL }
        var metadata = endpoint.ext
        if let encoded = components.queryItems?.first(where: { $0.name == "cat_ext" })?.value {
            var normalized = encoded.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
            normalized += String(repeating: "=", count: (4 - normalized.count % 4) % 4)
            guard let data = Data(base64Encoded: normalized) else { throw SourceError.invalidConfiguration("解析器 cat_ext 无效") }
            metadata = try JSONDecoder().decode(JSONValue.self, from: data)
            let kept = (components.percentEncodedQuery ?? "").split(separator: "&", omittingEmptySubsequences: false)
                .filter { String($0.prefix { $0 != "=" }).removingPercentEncoding != "cat_ext" }
            components.percentEncodedQuery = kept.isEmpty ? nil : kept.joined(separator: "&")
        }
        guard let prefix = components.string, let url = URL(string: try appending(input: input, to: prefix)), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil else { throw SourceError.invalidURL }
        var request = URLRequest(url: url)
        request.timeoutInterval = 30
        if let current = metadata, case .string(let text) = current { metadata = try JSONDecoder().decode(JSONValue.self, from: Data(text.utf8)) }
        if let current = metadata, case .object(let object) = current, let rawHeaders = object["header"], case .object(let headers) = rawHeaders {
            for (name, value) in headers {
                if let text = value.text, HeaderPolicy.isSendable(name: name, value: text) { request.setValue(text, forHTTPHeaderField: name) }
            }
        }
        return request
    }
    public static func decode(_ data: Data, input: String, headers: [String: String], responseURL: URL? = nil) throws -> ResolvedPlayback {
        let descriptor = try JSONDecoder().decode(PlaybackDescriptor.self, from: data)
        if descriptor.choices.isEmpty, let share = descriptor.shares.first {
            throw DrivePlaybackRequest(share: share, alternatives: descriptor.shares)
        }
        var address = descriptor.url
        if address.hasPrefix("//") && responseURL == nil { address = "https:" + address }
        let target = String(address.prefix { $0 != "|" })
        guard let url = URL(string: target, relativeTo: responseURL)?.absoluteURL,
              ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil else { throw SourceError.invalidURL }
        if address == input && !["m3u8", "mp4", "m4a", "mp3", "mov", "mkv", "flv"].contains(url.pathExtension.lowercased()) { throw SourceError.invalidConfiguration("解析器原样返回了非媒体页面") }
        var merged = MediaPolicy.fields(headers, from: URL(string: input), to: url)
        for (name, value) in descriptor.headers ?? [:] {
            if let text = value.text { MediaPolicy.put(name, text, into: &merged) }
        }
        return try PlaybackResolver.direct(descriptor.choices, base: responseURL ?? url, headers: [:], declared: merged, web: descriptor.requiresParser)
    }
    public func resolve(endpoint: ParserEndpoint, input: String, headers: [String: String], trace: PlaybackTrace? = nil) async throws -> ResolvedPlayback {
        let request = try Self.makeRequest(endpoint: endpoint, input: input)
        if endpoint.type == 0 {
            guard let url = request.url else { throw SourceError.invalidURL }
            var merged = MediaPolicy.fields(headers, from: URL(string: input), to: url)
            for (key, value) in request.allHTTPHeaderFields ?? [:] { MediaPolicy.put(key, value, into: &merged) }
            return ResolvedPlayback(url: url, headers: merged, requiresWebParsing: true)
        }
        guard endpoint.type == 1 else { throw SourceError.invalidConfiguration("尚未移植解析器类型：\(endpoint.type)") }
        let (data, response) = try await session.data(for: request, delegate: MediaRedirectPolicy(trace: trace))
        try Task.checkCancellation()
        guard let response = response as? HTTPURLResponse else { throw SourceError.invalidURL }
        trace?.mark("JSON 解析器 HTTP " + String(response.statusCode) + " " + PlaybackTrace.mime(response.mimeType))
        guard (200..<300).contains(response.statusCode) else { throw SourceError.httpStatus(response.statusCode) }
        var result = try Self.decode(data, input: input, headers: headers, responseURL: response.url)
        if let origin = response.url, let jar = session.configuration.httpCookieStorage {
            func scoped(_ url: URL) -> [HTTPCookie] {
                guard SourceConfiguration.sameServer(url, as: origin) else { return [] }
                return (jar.cookies(for: url) ?? []).filter { MediaPolicy.matches($0, url: url) }
            }
            result.cookies = scoped(result.url)
            for index in result.backups.indices {
                let url = result.backups[index].url
                result.backups[index].cookies = scoped(url)
            }
        }
        return result
    }
    public func resolve(endpoints: [ParserEndpoint], input: String, headers: [String: String], trace: PlaybackTrace? = nil) async throws -> ResolvedPlayback {
        let json = endpoints.filter { $0.type == 1 }
        return try await withThrowingTaskGroup(of: Result<ResolvedPlayback, Error>.self) { group in
            var pending = json.makeIterator()
            @Sendable func run(_ endpoint: ParserEndpoint) async -> Result<ResolvedPlayback, Error> {
                do { return .success(try await self.resolve(endpoint: endpoint, input: input, headers: headers, trace: trace)) }
                catch { return .failure(error) }
            }
            for _ in 0..<min(json.count, 5) {
                if let endpoint = pending.next() { group.addTask { await run(endpoint) } }
            }
            var failure: Error?
            while let outcome = try await group.next() {
                try Task.checkCancellation()
                switch outcome {
                case .success(let value):
                    group.cancelAll()
                    return value
                case .failure(let error):
                    if error is DrivePlaybackRequest { group.cancelAll(); throw error }
                    trace?.failure("JSON 解析器", error: error)
                    failure = error
                    if let endpoint = pending.next() { group.addTask { await run(endpoint) } }
                }
            }
            try Task.checkCancellation()
            if let web = endpoints.first(where: { $0.type == 0 }) {
                return try await resolve(endpoint: web, input: input, headers: headers, trace: trace)
            }
            throw failure ?? SourceError.invalidConfiguration("未配置兼容的解析器")
        }
    }
}
