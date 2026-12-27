import Foundation

public enum StaticMedia {
    // Only for a link explicitly tapped on the provider's own public page.
    // Do not import page credentials or put signed query strings in Referer.
    public static func publicLink(_ url: URL, page: URL, home: URL) -> ResolvedPlayback? {
        guard CatPawDirectory.external(url), CatPawDirectory.external(page),
              SourceConfiguration.sameServer(page, as: home),
              SourceConfiguration.sameServer(url, as: home),
              CloudShare(url.absoluteString) == nil,
              ["mp4", "m4v", "mkv", "mov", "m3u8", "webm"].contains(url.pathExtension.lowercased()),
              var ref = URLComponents(url: page, resolvingAgainstBaseURL: true) else { return nil }
        ref.query = nil
        ref.fragment = nil
        guard let safe = ref.url else { return nil }
        return ResolvedPlayback(url: url, headers: ["Referer": safe.absoluteString, "User-Agent": "CatTV/0.1.0 (iOS)"])
    }

    public static func source(in html: String, page: URL) -> URL? {
        guard let expression = try? NSRegularExpression(pattern: #"<(?:video|audio|source)\b[^<>]*?\ssrc\s*=\s*["']([^"'<>]+)["']"#, options: .caseInsensitive) else { return nil }
        for match in expression.matches(in: html, range: NSRange(html.startIndex..., in: html)) {
            guard let range = Range(match.range(at: 1), in: html) else { continue }
            let value = String(html[range]).replacingOccurrences(of: "&amp;", with: "&")
            guard let url = URL(string: value, relativeTo: page)?.absoluteURL,
                  url.scheme == page.scheme, url.host == page.host, url.port == page.port,
                  url.user == nil, url.password == nil,
                  ["m3u8", "mp4", "mov", "m4v", "mp3", "m4a", "aac"].contains(url.pathExtension.lowercased()) else { continue }
            return url
        }
        return nil
    }

    public static func plainSource(in html: String, page: URL) -> URL? {
        guard html.range(of: #"<(?:script|iframe|base|template|noscript)\b|<!--|\son[a-z]+\s*="#,
                         options: [.regularExpression, .caseInsensitive]) == nil,
              let tags = try? NSRegularExpression(pattern: #"<(?:video|audio|source)\b[^<>]*?\ssrc\s*="#, options: .caseInsensitive),
              tags.numberOfMatches(in: html, range: NSRange(html.startIndex..., in: html)) == 1 else { return nil }
        return source(in: html, page: page)
    }

    // A simple parser page with a bare (non-URL) selection ID can still
    // use the static HTML path. Never prefetch links with auth/signature
    // parameters or nested URLs that might expire after one request.
    public static func canInspectPage(_ url: URL) -> Bool {
        guard url.user == nil, url.password == nil, url.fragment == nil,
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: true) else { return false }
        if parts.percentEncodedQuery == nil {
            return ["html","htm"].contains(url.pathExtension.lowercased())
        }
        guard let items = parts.queryItems, items.count == 1, let param = items.first,
              ["id","url","vid"].contains(param.name.lowercased()), let value = param.value else { return false }
        return value.range(of: #"^[a-zA-Z0-9_-]{1,48}$"#, options: .regularExpression) != nil
    }

    public static func fallback(_ resource: ResolvedPlayback, timeout: TimeInterval = 3) async throws -> ResolvedPlayback? {
        guard resource.headers.isEmpty else { return nil }
        try Task.checkCancellation()
        let config = URLSessionConfiguration.ephemeral
        config.urlCredentialStorage = nil
        config.httpCookieStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForResource = max(1, min(timeout, 3))
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        var request = URLRequest(url: resource.url, timeoutInterval: config.timeoutIntervalForResource)
        request.httpShouldHandleCookies = false
        let (bytes, response) = try await session.bytes(for: request)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              http.mimeType == "text/html", http.url == resource.url, http.expectedContentLength <= 524288,
              http.value(forHTTPHeaderField: "Set-Cookie") == nil else { return nil }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 524288 else { return nil }
            data.append(byte)
        }
        try Task.checkCancellation()
        guard let url = plainSource(in: String(decoding: data, as: UTF8.self), page: resource.url) else { return nil }
        return ResolvedPlayback(url: url, headers: ["Referer": resource.url.absoluteString])
    }
}

public extension MediaPolicy {
    static func webMedia(_ url: URL, page: URL, confirmed: Bool) -> Bool {
        guard ["https","http"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
              url.user == nil, url.password == nil, url.absoluteString.utf8.count <= 16_384,
              !(page.scheme == "https" && url.scheme == "http"),
              SourceConfiguration.sameServer(url, as: page) || CatPawDirectory.external(url),
              CloudShare(url.absoluteString) == nil else { return false }
        let ext = url.pathExtension.lowercased()
        guard !["html","htm","js","css","jpg","jpeg","png","gif","webp","jar","py","ts","m4s","vtt","srt","key"].contains(ext) else { return false }
        return confirmed || MediaAddress.extensions.contains(ext)
    }
}
