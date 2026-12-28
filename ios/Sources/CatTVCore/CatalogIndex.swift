import Foundation

/// A URL explicitly supplied by one or more entries in the same subscription.
/// No execution of its contents, redirects, or recursive index traversal.
public struct CatalogIndex: Sendable {
    public let url: URL
    public internal(set) var sites: [SourceSite]

    public struct Match: Sendable {
        public let source: SourceSite
        public let target: SourceSite
        public let index: SourceConfiguration
    }

    func candidates(in index: SourceConfiguration) -> [(SourceSite, SourceSite)] {
        let eligible = index.sites.filter { candidate in
            guard candidate.isCSPEndpoint, !candidate.isDirectoryFeed, !candidate.nativePlugin,
                  let endpoint = URL(string: candidate.api),
                  SourceConfiguration.sameServer(endpoint, as: url),
                  !["js", "mjs", "jar", "py", "dex", "apk", "zip", "so", "md5"].contains(endpoint.pathExtension.lowercased())
            else { return false }
            // A remote type-4 extension is a second independent request.
            // Discovery must not fetch or forward an arbitrary file.
            if candidate.type == 4, case .string(let raw) = candidate.ext,
               let scheme = URL(string: raw)?.scheme?.lowercased(), ["http","https"].contains(scheme) {
                return false
            }
            return true
        }
        return sites.compactMap { source in
            let candidate: SourceSite?
            if let exact = eligible.first(where: { $0.key == source.key }) {
                candidate = exact
            } else if sites.count == 1 && index.sites.count == 1 {
                candidate = eligible.first
            } else if let module = source.moduleKey,
                      sites.filter({ $0.moduleKey == module }).count == 1 {
                let keys = Set(sites.map(\.key))
                let matches = eligible.filter {
                    $0.isCatPawServer && $0.moduleKey == module && !keys.contains($0.key)
                }
                candidate = matches.count == 1 ? matches.first : nil
            } else { candidate = nil }
            guard var target = candidate else { return nil }
            if target.isCatPawServer, source.supportsEndpointBinding {
                guard let key = source.moduleKey, key == target.moduleKey else { return nil }
            }
            target.key = source.key
            target.name = source.name
            if let hide = source.hide { target.hide = hide }
            if source.isIndexSource { target.indexs = source.indexs }
            if source.isCatPawDeclared { target.catpawDeclared = true }
            target.searchable = .number(source.permitsSearch && target.permitsSearch ? 1 : 0)
            target.catPawScope = source.catPawScope
            if source.isPythonSource { target.pythonOrigin = true }
            return (source, target)
        }
    }

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask,
                        willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
                        completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    private func session(cookies: Bool) -> URLSession {
        let options = URLSessionConfiguration.ephemeral
        options.timeoutIntervalForRequest = 5
        options.timeoutIntervalForResource = 8
        options.httpShouldSetCookies = cookies
        if !cookies { options.httpCookieStorage = nil }
        options.urlCredentialStorage = nil
        options.urlCache = nil
        return URLSession(configuration: options, delegate: NoRedirect(), delegateQueue: nil)
    }

    private func home(_ site: SourceSite, initialData: Data) async throws -> CatalogResponse {
        let session = session(cookies: true)
        defer { session.invalidateAndCancel() }
        func read(_ input: URLRequest) async throws -> Data {
            try Task.checkCancellation()
            var request = input
            request.timeoutInterval = 5
            request.httpShouldHandleCookies = true
            return try await FileLibrary.fetch(request, limit: 4_000_000, session: session)
        }
        var params = try CatalogQuery().parameters(type: site.type)
        let data: Data
        if site.isCatPawServer {
            _ = try await CatPawAPI.initialize(site, read: read)
            let bytes = try await read(CatPawAPI.request(site: site, parameters: params))
            try CatPawAPI.checkStatus(bytes)
            data = try CatPawAPI.response(bytes, parameters: params)
        } else if site.api == url.absoluteString && site.type != 4 {
            data = initialData
        } else {
            if site.type == 4, let ext = site.ext, !ext.serialized.isEmpty {
                params["extend"] = ext.serialized
            }
            data = try await read(CatalogRepository.makeRequest(site: site, address: site.api, parameters: params))
        }
        return try await CatalogRepository().decode(data, type: site.type)
    }

    public func verified(excluding: Set<String>, deadline: ContinuousClock.Instant) async throws -> [Match] {
        guard sites.contains(where: { !excluding.contains($0.key) }) else { return [] }
        let session = session(cookies: false)
        defer { session.invalidateAndCancel() }
        let data = try await FileLibrary.fetch(URLRequest(url: url, timeoutInterval: 5), limit: 4_000_000, session: session)
        try Task.checkCancellation()
        let parsed = try ConfigurationImport.prepare(data, origin: url)
        guard parsed.choices.isEmpty else { return [] }
        let index = try SourceConfiguration.decode(parsed.data, baseURL: url)
        var matches: [Match] = []
        let pending = candidates(in: index).filter { !excluding.contains($0.0.key) }
        for (source, target) in pending.prefix(8) {
            try Task.checkCancellation()
            if ContinuousClock.now >= deadline { break }
            // Isolate failures in a shared index. Never bind an unverified neighbor.
            guard let page = try? await home(target, initialData: data),
                  !page.videos.isEmpty || !page.categories.isEmpty else { continue }
            matches.append(Match(source: source, target: target, index: index))
        }
        try Task.checkCancellation()
        return matches
    }
}
