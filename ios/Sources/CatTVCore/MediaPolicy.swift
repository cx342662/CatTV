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
    init(restricted: Bool = false, localPort: Int? = nil, host: String = "127.0.0.1") {
        self.restricted = restricted
        self.localPort = localPort
        self.host = host
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        guard let dest = request.url, let source = response.url, dest.host != nil,
              ["http","https"].contains(dest.scheme?.lowercased() ?? ""), dest.user == nil, dest.password == nil,
              !(source.scheme == "https" && dest.scheme == "http"),
              !MediaPolicy.isLoop(dest, port: localPort, host: host),
              !restricted || CatPawDirectory.external(dest) else { completionHandler(nil); return }
        var next = request
        let previous = task.currentRequest ?? task.originalRequest
        let same = SourceConfiguration.sameServer(dest, as: source)
        if !same && request.httpBody != nil { completionHandler(nil); return }
        var fields = MediaPolicy.fields(previous?.allHTTPHeaderFields ?? [:], from: source, to: dest)
        if !same { fields = fields.filter { MediaPolicy.transferable.contains($0.key.lowercased()) } }
        next.allHTTPHeaderFields = fields
        if next.httpMethod == "GET" || next.httpMethod == "HEAD" {
            for name in ["Range","If-Range","Accept-Encoding"] {
                next.setValue(previous?.value(forHTTPHeaderField: name), forHTTPHeaderField: name)
            }
        }
        if let jar = session.configuration.httpCookieStorage {
            if let field = response.value(forHTTPHeaderField: "Set-Cookie") {
                let received = HTTPCookie.cookies(withResponseHeaderFields: ["Set-Cookie": field], for: source)
                jar.setCookies(received, for: source, mainDocumentURL: source)
            }
            let updates = (jar.cookies(for: dest) ?? []).filter { MediaPolicy.matches($0, url: dest) }
            next.setValue(MediaPolicy.cookieHeader(next.value(forHTTPHeaderField: "Cookie"), updates: updates), forHTTPHeaderField: "Cookie")
        }
        completionHandler(next)
    }
}
