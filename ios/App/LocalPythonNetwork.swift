import Foundation
import CatTVCore

// Per-invocation, cookie-free HTTPS. Do not share the app's URLSession,
// credentials, resolver headers, WKWebsiteDataStore or drive accounts.
struct LocalPythonRequest: Decodable, Sendable {
    let method: String
    let url: String
    let headers: [String:String]
    let body: String

    func request(permitted: Set<String>) throws -> URLRequest {
        guard ["GET", "POST"].contains(method), url.utf8.count <= 8192,
              !url.contains("\\"), let address = URL(string: url),
              address.scheme?.lowercased() == "https", let host = address.host?.lowercased(),
              LocalPythonStorage.valid(host), permitted.contains(host),
              address.user == nil, address.password == nil, address.port == nil, address.fragment == nil,
              body.utf8.count <= 360_000, let data = Data(base64Encoded: body),
              data.count <= 256 * 1024, method == "POST" || data.isEmpty else {
            throw SourceError.invalidURL
        }
        var req = URLRequest(url: address, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 10)
        req.httpMethod = method
        req.httpShouldHandleCookies = false
        if !data.isEmpty { req.httpBody = data }
        for (key,value) in headers {
            guard ["content-type","accept","accept-language","user-agent"].contains(key.lowercased()),
                  value.utf8.count <= 512, value.rangeOfCharacter(from: .controlCharacters) == nil else { continue }
            req.setValue(value, forHTTPHeaderField: key)
        }
        return req
    }

    func perform(permitted: Set<String>) async throws -> String {
        let req = try request(permitted: permitted)
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForResource = 12
        let session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let (bytes, reply) = try await session.bytes(for: req)
        let limit = 2 * 1024 * 1024
        guard let response = reply as? HTTPURLResponse, response.url == req.url,
              !(300...399).contains(response.statusCode), response.expectedContentLength <= Int64(limit) else {
            throw SourceError.invalidURL
        }
        var data = Data()
        for try await byte in bytes {
            guard data.count < limit else { throw SourceError.invalidURL }
            data.append(byte)
        }
        let result: [String:Any] = ["status": response.statusCode, "body": data.base64EncodedString(),
                                    "mime": response.mimeType ?? ""]
        return String(decoding: try JSONSerialization.data(withJSONObject: result), as: UTF8.self)
    }

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }
}
