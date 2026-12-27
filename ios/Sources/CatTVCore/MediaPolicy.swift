import Foundation

public enum MediaPolicy {
    static let transit = Set(["connection","host","proxy-authorization","transfer-encoding","content-length","keep-alive","upgrade","te","trailer","range","if-range","accept-encoding"])
    static let transferable = Set(["user-agent","accept","accept-language","origin","referer"])
    public static func fields(_ input: [String:String], from source: URL?, to target: URL) -> [String:String] {
        let same = source.map { SourceConfiguration.sameServer(target, as: $0) } ?? false
        var result = [String:String]()
        for (key, value) in input {
            let name = key.lowercased()
            guard same || transferable.contains(name) else { continue }
            var safe = value
            if !same && ["referer","origin"].contains(name) {
                guard var parts = URLComponents(string: value), parts.host != nil,
                      ["https","http"].contains(parts.scheme?.lowercased() ?? ""),
                      !(parts.scheme == "https" && target.scheme == "http") else { continue }
                parts.user = nil
                parts.password = nil
                parts.query = nil
                parts.fragment = nil
                parts.path = name == "referer" ? "/" : ""
                guard let cleaned = parts.string else { continue }
                safe = cleaned
            }
            put(key, safe, into: &result)
        }
        return result
    }

    public static func put(_ key: String, _ value: String, into fields: inout [String:String]) {
        guard !transit.contains(key.lowercased()), HeaderPolicy.isSendable(name: key, value: value) else { return }
        fields = fields.filter { $0.key.caseInsensitiveCompare(key) != .orderedSame }
        fields[key] = value
    }

    public static func matches(_ cookie: HTTPCookie, url: URL) -> Bool {
        let domain = cookie.domain.lowercased()
        let host = url.host?.lowercased() ?? ""
        let path = url.path.isEmpty ? "/" : url.path
        let prefix = cookie.path.hasSuffix("/") ? cookie.path : cookie.path + "/"
        return (domain == host || (domain.hasPrefix(".") && (host.hasSuffix(domain) || host == String(domain.dropFirst()))))
            && (path == cookie.path || path.hasPrefix(prefix)) && (!cookie.isSecure || url.scheme == "https")
            && (cookie.expiresDate.map { $0 > Date() } ?? true)
    }

    static func cookieHeader(_ raw: String?, updates: [HTTPCookie]) -> String? {
        let changed = Set(updates.map(\.name))
        var values = raw?.split(separator: ";").map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !changed.contains(String($0.prefix(while: { $0 != "=" }))) } ?? []
        values += updates.map { $0.name + "=" + $0.value }
        return values.isEmpty ? nil : values.joined(separator: "; ")
    }

    static func isLoop(_ url: URL, port: Int?, host: String) -> Bool {
        guard let port, (url.port ?? (url.scheme == "http" ? 80 : 443)) == port,
              let address = url.host?.lowercased() else { return false }
        return address == host || address.hasPrefix("127.") ||
            ["localhost","::1","[::1]","0.0.0.0","2130706433"].contains(address)
    }
}

final class MediaRedirectPolicy: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    let restricted: Bool
    let localPort: Int?
    let host: String
    private let trace: PlaybackTrace?
    private let address: UUID?

    init(restricted: Bool = false, localPort: Int? = nil, host: String = "127.0.0.1", trace: PlaybackTrace? = nil) {
        self.restricted = restricted
        self.localPort = localPort
        self.host = host
        self.trace = trace
        self.address = trace?.currentAddressID
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        let previous = task.currentRequest ?? task.originalRequest
        completionHandler(redirect(from: previous, response: response, to: request, storage: session.configuration.httpCookieStorage))
    }

    func redirect(from previous: URLRequest?, response: HTTPURLResponse, to request: URLRequest,
                  storage: HTTPCookieStorage?) -> URLRequest? {
        guard let dest = request.url, let source = response.url, dest.host != nil,
              ["http","https"].contains(dest.scheme?.lowercased() ?? ""), dest.user == nil, dest.password == nil,
              !(source.scheme?.lowercased() == "https" && dest.scheme?.lowercased() == "http"),
              !MediaPolicy.isLoop(dest, port: localPort, host: host),
              !restricted || CatPawDirectory.external(dest) else { return nil }
        let same = SourceConfiguration.sameServer(dest, as: source)
        // Never replay a POST or an upload stream at a different origin, even
        // if Foundation has already detached the body from the proposed request.
        let readOnly = request.httpMethod == "GET" || request.httpMethod == "HEAD"
        if !same {
            guard readOnly, request.httpBody == nil, request.httpBodyStream == nil else { return nil }
            if [307,308].contains(response.statusCode) {
                guard let previous, ["GET","HEAD"].contains(previous.httpMethod ?? ""),
                      previous.httpBody == nil, previous.httpBodyStream == nil else { return nil }
                // Some endpoints encode a plugin's configuration in the query
                // instead of a body. Never replay that configuration elsewhere.
                for url in [source, dest] {
                    let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
                    if items.contains(where: { ["ext","extend","extension","config"].contains($0.name.lowercased()) }) { return nil }
                }
            }
        }
        let trusted = same && (previous?.url).map({ SourceConfiguration.sameServer($0, as: source) }) == true
        // Foundation may merge allHTTPHeaderFields with the redirect proposal.
        // Never base a cross-origin request on that credential-bearing object.
        var next = URLRequest(url: dest, cachePolicy: request.cachePolicy, timeoutInterval: request.timeoutInterval)
        next.httpMethod = request.httpMethod
        next.allowsCellularAccess = request.allowsCellularAccess
        next.networkServiceType = request.networkServiceType
        if !readOnly {
            guard trusted else { return nil }
            if let data = request.httpBody { next.httpBody = data }
            else if let stream = request.httpBodyStream { next.httpBodyStream = stream }
            else if [307,308].contains(response.statusCode) { next.httpBody = previous?.httpBody }
        }
        next.allHTTPHeaderFields = MediaPolicy.fields(previous?.allHTTPHeaderFields ?? [:], from: trusted ? source : nil, to: dest)
        if readOnly {
            for name in ["Range","If-Range","Accept-Encoding"] {
                next.setValue(previous?.value(forHTTPHeaderField: name), forHTTPHeaderField: name)
            }
        }
        next.httpShouldHandleCookies = previous?.httpShouldHandleCookies ?? false
        if next.httpShouldHandleCookies, let jar = storage {
            // Cookie fields flatten host/path scope. Remove the old jar values
            // before rebuilding from this destination, including cookie expiry.
            var managed = Set((jar.cookies(for: source) ?? []).map(\.name))
            if let field = response.value(forHTTPHeaderField: "Set-Cookie") {
                let received = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": field], for: source)
                managed.formUnion(received.map(\.name))
                jar.setCookies(received, for: source, mainDocumentURL: source)
            }
            let manual = next.value(forHTTPHeaderField: "Cookie")?.split(separator: ";")
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !managed.contains(String($0.prefix { $0 != "=" })) }
                .joined(separator: "; ")
            let updates = (jar.cookies(for: dest) ?? []).filter { MediaPolicy.matches($0, url: dest) }
            next.setValue(MediaPolicy.cookieHeader(manual, updates: updates), forHTTPHeaderField: "Cookie")
        }
        if let trace, address == trace.currentAddressID {
            trace.redirected(status: response.statusCode, sameOrigin: same)
        }
        return next
    }
}
