import Foundation

enum CatPawStream {
    private static let invalid = SourceError.invalidConfiguration("该线路未返回有效的视频播放列表，请换线重试。")

    private struct Playlist {
        let data: Data
        let variants: [URL]
    }

    // Only classify a root response as MP4 with a complete, plausible ftyp
    // header. A media playlist child cannot be replaced by an arbitrary file.
    static func isMP4Prefix(_ data: Data) -> Bool {
        guard data.count >= 16 else { return false }
        let length = data.prefix(4).reduce(0) { ($0 << 8) | Int($1) }
        guard (16...4096).contains(length), length % 4 == 0,
              data.dropFirst(4).prefix(4).elementsEqual("ftyp".utf8) else { return false }
        let brand = String(decoding: data.dropFirst(8).prefix(4), as: UTF8.self)
        return ["isom","iso2","iso4","iso5","iso6","mp41","mp42","avc1","M4V ","dash"].contains(brand)
    }

    // Per resolution, never shared with the login session or another site.
    private final class Reader {
        let repository: CatalogRepository
        let resource: ResolvedPlayback
        let session: URLSession
        let trace: PlaybackTrace?
        var remaining = 7

        init(repository: CatalogRepository, resource: ResolvedPlayback, trace: PlaybackTrace?) {
            self.repository = repository
            self.resource = resource
            self.trace = trace
            let config = URLSessionConfiguration.ephemeral
            config.urlCredentialStorage = nil
            config.urlCache = nil
            config.timeoutIntervalForResource = 12
            for cookie in resource.cookies where MediaPolicy.matches(cookie, url: resource.url) {
                config.httpCookieStorage?.setCookie(cookie)
            }
            session = URLSession(configuration: config, delegate: MediaBlockDelegate(), delegateQueue: nil)
        }

        func read(_ url: URL, allowMP4: Bool) async throws -> Playlist? {
            try Task.checkCancellation()
            guard remaining > 0, CatPawDirectory.external(url) else { throw CatPawStream.invalid }
            remaining -= 1
            var request = URLRequest(url: url, timeoutInterval: 8)
            request.httpShouldHandleCookies = false
            for (key, value) in MediaPolicy.fields(resource.headers, from: resource.url, to: url) {
                request.setValue(value, forHTTPHeaderField: key)
            }
            let updates = (session.configuration.httpCookieStorage?.cookies(for: url) ?? [])
                .filter { MediaPolicy.matches($0, url: url) }
            request.setValue(MediaPolicy.cookieHeader(request.value(forHTTPHeaderField: "Cookie"), updates: updates),
                             forHTTPHeaderField: "Cookie")
            if let reader = repository.playlistReader {
                let data = try await reader(request)
                try Task.checkCancellation()
                if allowMP4 && CatPawStream.isMP4Prefix(data) { return nil }
                return try CatPawStream.parse(data, for: url, final: url)
            }
            request.httpShouldHandleCookies = true
            var body = try await MediaUpstream.open(request, session: session, policy: MediaRedirectPolicy(restricted: true, trace: trace))
            defer { body.task.cancel() }
            let http = body.response
            guard let final = http.url, CatPawDirectory.external(final) else { throw SourceError.invalidURL }
            // A rejected rendition must not mark the eventual healthy route as failed.
            trace?.mark((url == resource.url ? "HLS 入口预检 " : "HLS 子列表预检 ") + String(http.statusCode)
                        + " " + PlaybackTrace.mime(http.mimeType))
            guard http.statusCode == 200 else { throw SourceError.httpStatus(http.statusCode) }
            guard allowMP4 || http.expectedContentLength <= 2_000_000 else { throw CatPawStream.invalid }
            var data = Data()
            while let block = try await body.next(probing: data.count < 512) {
                if try CatPawStream.consume(block, in: &data, length: http.expectedContentLength, allowMP4: allowMP4) {
                    return nil
                }
            }
            try Task.checkCancellation()
            return try CatPawStream.parse(data, for: url, final: final)
        }

        func visit(_ url: URL, parents: Set<URL> = []) async throws -> [URL: Data] {
            guard parents.count < 4, !parents.contains(url) else { throw CatPawStream.invalid }
            guard let list = try await read(url, allowMP4: parents.isEmpty && resource.format != "m3u8") else {
                trace?.mark("入口文件头识别为 MP4")
                return [:]
            }
            if list.variants.isEmpty { return [url: list.data] }
            var rejected = Set<URL>()
            var failure: Error = CatPawStream.invalid
            for target in list.variants where remaining > 0 && rejected.count < 3 && !rejected.contains(target) {
                do {
                    var child = try await visit(target, parents: parents.union([url]))
                    let body = rejected.isEmpty ? list.data : CatPawStream.excluding(rejected, from: list.data, base: url)
                    // HLS variants must be media playlists. Collapse a redundant
                    // wrapper without discarding an external audio/subtitle group.
                    if let nested = child[target], nested.range(of: Data("#EXT-X-STREAM-INF:".utf8)) != nil,
                       body.range(of: Data("#EXT-X-MEDIA:".utf8)) == nil {
                        child[url] = try CatPawStream.absolute(nested, base: target)
                        child.removeValue(forKey: target)
                    } else { child[url] = body }
                    return child
                } catch {
                    try Task.checkCancellation()
                    if error is CancellationError { throw error }
                    failure = error
                    rejected.insert(target)
                }
            }
            throw failure
        }
    }

    // Check the first 16/512 bytes even when a callback straddles those
    // boundaries. Never append a full video block to the manifest buffer.
    static func consume(_ block: Data, in data: inout Data, length: Int64, allowMP4: Bool) throws -> Bool {
        let previous = data.count
        if allowMP4 && previous < 16 && block.count >= 16 - previous {
            var prefix = data
            prefix.append(contentsOf: block.prefix(16 - previous))
            if isMP4Prefix(prefix) { return true }
            if length > 2_000_000 { throw invalid }
        }
        guard block.count <= 2_000_000 - previous else { throw invalid }
        data.append(block)
        if previous < 512 && data.count >= 512 && !HLSPlaylistRewriter.isPlaylist(data.prefix(512)) {
            throw invalid
        }
        return false
    }

    private static func absolute(_ data: Data, base: URL) throws -> Data {
        try HLSPlaylistRewriter.rewrite(data, baseURL: base) { target in
            guard CatPawDirectory.external(target) else { throw SourceError.invalidURL }
            return target.absoluteString
        }
    }

    static func rebased(_ data: Data, for requested: URL, final: URL) throws -> Data {
        guard CatPawDirectory.external(final) else { throw SourceError.invalidURL }
        let resolved = try absolute(data, base: final)
        return requested == final ? data : resolved
    }

    private static func parse(_ input: Data, for url: URL, final: URL) throws -> Playlist {
        let data = try rebased(input, for: url, final: final)
        guard data.count <= 2_000_000, let raw = String(data: data, encoding: .utf8) else { throw invalid }
        let text = raw.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
        let rows = text.split(whereSeparator: { $0.isNewline })
        guard rows.first?.trimmingCharacters(in: .whitespaces) == "#EXTM3U" else { throw invalid }
        var variants = [URL]()
        var stream = false
        var segment = false
        for row in rows.dropFirst() {
            let value = row.trimmingCharacters(in: .whitespaces)
            if value.isEmpty { continue }
            if value.hasPrefix("#EXT-X-STREAM-INF:") { stream = true; continue }
            if value.hasPrefix("#EXTINF:") { segment = true; continue }
            if value.hasPrefix("#") { continue }
            guard let target = URL(string: value, relativeTo: url)?.absoluteURL,
                  CatPawDirectory.external(target), target != url else { throw invalid }
            if segment { return Playlist(data: data, variants: []) }
            guard stream else { throw invalid }
            variants.append(target)
            stream = false
        }
        guard !variants.isEmpty else { throw invalid }
        return Playlist(data: data, variants: variants)
    }

    static func load(_ resource: ResolvedPlayback, using repository: CatalogRepository,
                     trace: PlaybackTrace?) async throws -> (lists: [URL: Data], cookies: [HTTPCookie], isMP4: Bool) {
        let reader = Reader(repository: repository, resource: resource, trace: trace)
        defer { reader.session.invalidateAndCancel() }
        let lists = try await reader.visit(resource.url)
        try Task.checkCancellation()
        return (lists, reader.session.configuration.httpCookieStorage?.cookies ?? [], lists.isEmpty)
    }

    private static func excluding(_ urls: Set<URL>, from data: Data, base: URL) -> Data {
        var result = [String]()
        var stream: String?
        for row in String(decoding: data, as: UTF8.self).split(whereSeparator: { $0.isNewline }) {
            let value = row.trimmingCharacters(in: .whitespaces)
            if value.isEmpty { continue }
            if value.hasPrefix("#EXT-X-STREAM-INF:") { stream = value; continue }
            if let tag = stream, !value.hasPrefix("#") {
                stream = nil
                if let url = URL(string: value, relativeTo: base)?.absoluteURL, urls.contains(url) { continue }
                result.append(tag)
            }
            result.append(value)
        }
        return Data((result.joined(separator: "\n") + "\n").utf8)
    }
}
