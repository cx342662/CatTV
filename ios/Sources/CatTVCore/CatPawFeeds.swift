import Foundation

public extension SourceSite {
    var isDirectoryFeed: Bool {
        guard type == 1, let url = URL(string: api), CatPawDirectory.acceptsFeed(url) else { return false }
        let expected = "catpaw.feed." + (url.host?.lowercased() ?? "")
        if key == expected { return true }
        let parts = key.split(separator: "/", maxSplits: 1)
        return parts.count == 2 && UUID(uuidString: String(parts[0])) != nil && parts[1] == expected
    }
}

extension CatPawDirectory {
    static func acceptsFeed(_ url: URL) -> Bool {
        guard external(url), url.scheme == "https", url.query == nil,
              url.port == nil, let host = url.host, !host.isEmpty,
              !host.allSatisfy({ $0.isNumber || $0 == "." }),
              let path = URLComponents(url: url, resolvingAgainstBaseURL: false)?.percentEncodedPath else {
            return false
        }
        return path == "/api.php/provide/vod/" || path == "/api.php/provide/vod"
    }

    static func discoverFeeds(_ candidates: [String], read: Reader) async throws -> [URL] {
        var seen = Set<String>()
        var verified = [URL]()
        for candidate in candidates {
            try Task.checkCancellation()
            guard let base = URL(string: candidate), acceptsFeed(base), let host = base.host,
                  seen.insert(host.lowercased()).inserted else { continue }
            if seen.count > 4 { break }
            do {
                guard var parts = URLComponents(url: base, resolvingAgainstBaseURL: false) else { continue }
                parts.queryItems = [URLQueryItem(name: "ac", value: "detail"), URLQueryItem(name: "pg", value: "1")]
                guard let address = parts.url else { continue }
                let data = try await read(address, 2_000_000)
                try Task.checkCancellation()
                guard data.count <= 2_000_000, let response = try? JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data)) else { continue }
                let found = response.videos.prefix(20).contains { video in
                    guard !video.name.isEmpty else { return false }
                    // A broken first rendition should not hide other direct lines.
                    return video.lines.prefix(24).contains { line in
                        line.featureEpisodes.prefix(8).contains { episode in
                            guard let url = URL(string: episode.address), external(url) else { return false }
                            return ["m3u8", "mp4", "m4v", "mov", "mkv"].contains(url.pathExtension.lowercased())
                        }
                    }
                }
                if found { verified.append(base) }
            } catch { try Task.checkCancellation() }
        }
        return verified
    }

    var feedEntries: [[String: Any]] {
        (feeds ?? []).prefix(4).compactMap { endpoint in
            guard Self.acceptsFeed(endpoint), let host = endpoint.host?.lowercased() else { return nil }
            return ["key": "catpaw.feed." + host, "name": "猫源直连 · " + host, "api": endpoint.absoluteString,
                    "searchable": 1, "timeout": 10, "type": 1]
        }
    }

    func appendFeeds(to config: inout SourceConfiguration) {
        var apis = Set(config.sites.map { $0.api.trimmingCharacters(in: CharacterSet(charactersIn: "/")) })
        var keys = Set(config.sites.map(\.key))
        for entry in feedEntries {
            guard let data = try? JSONSerialization.data(withJSONObject: entry),
                  let site = try? JSONDecoder().decode(SourceSite.self, from: data),
                  site.isDirectoryFeed, !keys.contains(site.key),
                  apis.insert(site.api.trimmingCharacters(in: CharacterSet(charactersIn: "/"))).inserted else { continue }
            keys.insert(site.key)
            config.sites.append(site)
        }
    }
}
