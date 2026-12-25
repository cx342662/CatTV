import Foundation
import CryptoKit

public enum SegmentCache {
    public static let store = URLCache(memoryCapacity: 4 * 1024 * 1024, diskCapacity: 256 * 1024 * 1024, directory: FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("CatTVSegments"))
    static func partition(_ scope: String) -> URLCache { ScopedCache(scope: scope) }

    private final class ScopedCache: URLCache, @unchecked Sendable {
        private let prefix: String
        init(scope: String) {
            prefix = SHA256.hash(data: Data(scope.utf8)).map { String(format: "%02x", $0) }.joined()
            super.init(memoryCapacity: 0, diskCapacity: 0, diskPath: nil)
        }
        private func key(_ request: URLRequest) -> URLRequest? {
            guard SegmentCache.eligible(request), let url = request.url else { return nil }
            var value = request
            value.url = url.appendingPathComponent(prefix)
            return value
        }
        override func cachedResponse(for request: URLRequest) -> CachedURLResponse? {
            guard let key = key(request) else { return nil }
            return SegmentCache.store.cachedResponse(for: key)
        }
        override func storeCachedResponse(_ cached: CachedURLResponse, for request: URLRequest) {
            guard let key = key(request), let response = cached.response as? HTTPURLResponse,
                  response.url == request.url, SegmentCache.accepts(response) else { return }
            SegmentCache.store.storeCachedResponse(cached, for: key)
        }
        override func removeCachedResponse(for request: URLRequest) {
            if let key = key(request) { SegmentCache.store.removeCachedResponse(for: key) }
        }
        override func getCachedResponse(for dataTask: URLSessionDataTask, completionHandler: @escaping @Sendable (CachedURLResponse?) -> Void) {
            completionHandler(dataTask.originalRequest.flatMap { cachedResponse(for: $0) })
        }
        override func storeCachedResponse(_ cached: CachedURLResponse, for dataTask: URLSessionDataTask) {
            if let request = dataTask.originalRequest { storeCachedResponse(cached, for: request) }
        }
    }

    public static func eligible(_ request: URLRequest) -> Bool {
        guard let url = request.url, ["ts", "m4s"].contains(url.pathExtension.lowercased()),
              url.query == nil, url.user == nil, url.password == nil, request.httpMethod == "GET" else { return false }
        return (request.allHTTPHeaderFields ?? [:]).keys.allSatisfy { ["accept-encoding", "user-agent"].contains($0.lowercased()) }
    }
    public static func accepts(_ response: HTTPURLResponse) -> Bool {
        guard response.statusCode == 200, response.value(forHTTPHeaderField: "Set-Cookie") == nil,
              let type = response.mimeType?.lowercased(), type.hasPrefix("video/") || type.hasPrefix("audio/") else { return false }
        let policy = response.value(forHTTPHeaderField: "Cache-Control")?.lowercased() ?? ""
        return !["no-store", "no-cache", "private"].contains(where: { policy.contains($0) })
    }
}

final class SegmentCachePolicy: NSObject, URLSessionDataDelegate {
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, willCacheResponse proposedResponse: CachedURLResponse, completionHandler: @escaping (CachedURLResponse?) -> Void) {
        guard let request = dataTask.originalRequest, SegmentCache.eligible(request),
              let response = proposedResponse.response as? HTTPURLResponse,
              request.url == response.url, SegmentCache.accepts(response) else { completionHandler(nil); return }
        completionHandler(proposedResponse)
    }
}
