import Foundation

enum CatPawStream {
    private static let invalid = SourceError.invalidConfiguration("该线路未返回有效的视频播放列表，请换线重试。")

    private struct Playlist {
        let data: Data
        let variants: [URL]
    }

    private static func read(_ url: URL, resource: ResolvedPlayback, repository: CatalogRepository) async throws -> Playlist {
        try Task.checkCancellation()
        guard CatPawDirectory.external(url) else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpShouldHandleCookies = false
        for (key, value) in MediaPolicy.fields(resource.headers, from: resource.url, to: url) {
            request.setValue(value, forHTTPHeaderField: key)
        }
        let data = try await repository.directoryPage(request)
        try Task.checkCancellation()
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

    static func load(_ resource: ResolvedPlayback, using repository: CatalogRepository) async throws -> [URL: Data] {
        let root = resource.url
        let master = try await read(root, resource: resource, repository: repository)
        if master.variants.isEmpty { return [root: master.data] }
        var rejected = Set<URL>()
        for url in master.variants.prefix(3) where !rejected.contains(url) {
            do {
                let child = try await read(url, resource: resource, repository: repository)
                guard child.variants.isEmpty else { throw invalid }
                let body = rejected.isEmpty ? master.data : excluding(rejected, from: master.data, base: root)
                return [root: body, url: child.data]
            } catch {
                try Task.checkCancellation()
                rejected.insert(url)
            }
        }
        throw invalid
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
