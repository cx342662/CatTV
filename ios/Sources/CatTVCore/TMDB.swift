import Foundation

public struct TMDBRef: Codable, Equatable, Hashable, Sendable {
    public enum Kind: String, Codable, Sendable {
        case tv, movie
        public var label: String { self == .movie ? "电影" : "剧集" }
    }
    public let kind: Kind
    public let number: Int
    public init(kind: Kind, number: Int) { self.kind = kind; self.number = number }
}

private enum TMDBArtwork {
    static func url(_ path: Any?, size: String) -> URL? {
        guard let value = path as? String, value.utf8.count < 180,
              value.range(of: #"\A/[a-zA-Z0-9_-]+\.(jpg|jpeg|png|webp)\z"#, options: .regularExpression) != nil else { return nil }
        return URL(string: "https://image.tmdb.org/t/p/" + size + value)
    }
}

public struct TMDBEpisode: Sendable {
    public let number: Int
    public let name: String
    public let still: URL?
    public let airDay: Date?

    init?(_ row: [String: Any], season: Int) {
        guard let part = row["episode_number"] as? Int, (1...9999).contains(part) else { return nil }
        if let actual = row["season_number"] as? Int, actual != season { return nil }
        airDay = BroadcastMonth.day(row["air_date"] as? String)
        number = part
        name = row["name"] as? String ?? ""
        still = TMDBArtwork.url(row["still_path"], size: "w300")
    }
}

public struct TMDBItem: Identifiable, Sendable {
    public struct Season: Identifiable, Sendable {
        public let id: Int
        public let name: String
        public let count: Int
        public let overview: String
    }
    public let id: TMDBRef
    public let title: String
    public let original: String
    public let year: String
    public let overview: String
    public let poster: URL?
    public let seasons: [Season]
    public var page: URL? { URL(string: "https://www.themoviedb.org/\(id.kind.rawValue)/\(id.number)") }

    init?(_ row: [String: Any], kind: TMDBRef.Kind? = nil) {
        guard let type = kind ?? TMDBRef.Kind(rawValue: row["media_type"] as? String ?? ""),
              let number = row["id"] as? Int, number > 0 else { return nil }
        id = TMDBRef(kind: type, number: number)
        title = row[type == .movie ? "title" : "name"] as? String ?? ""
        original = row[type == .movie ? "original_title" : "original_name"] as? String ?? ""
        guard !title.isEmpty else { return nil }
        year = String((row[type == .movie ? "release_date" : "first_air_date"] as? String ?? "").prefix(4))
        overview = row["overview"] as? String ?? ""
        poster = TMDBArtwork.url(row["poster_path"], size: "w185")
        var seen = Set<Int>()
        let groups = row["seasons"] as? [[String: Any]] ?? []
        seasons = groups.compactMap { group -> Season? in
            guard let id = group["season_number"] as? Int, (0...999).contains(id), seen.insert(id).inserted else { return nil }
            return Season(id: id, name: group["name"] as? String ?? MediaSeason.caption(id),
                          count: group["episode_count"] as? Int ?? 0, overview: group["overview"] as? String ?? "")
        }.sorted { $0.id < $1.id }
    }
}

public extension Video {
    var suggestedKind: TMDBRef.Kind? {
        let type = (mediaKind ?? "").lowercased()
        if !availableSeasons.isEmpty || name.contains("分季版") { return .tv }
        if ["movie", "film"].contains(type) || id.hasPrefix("movie:") { return .movie }
        if ["tv", "series", "show"].contains(type) || id.hasPrefix("tv:") { return .tv }
        if genre.contains("剧集") || genre.contains("电视剧") || genre.contains("综艺") { return .tv }
        if genre.contains("电影") { return .movie }
        return nil
    }

    func automaticTMDB(_ results: [TMDBItem]) -> TMDBRef? {
        let type = suggestedKind
        if let tmdbID, let type { return TMDBRef(kind: type, number: tmdbID) }
        func normalized(_ title: String) -> String {
            MediaSeason.title(title).lowercased().filter { !$0.isWhitespace && !"·・:：,，!！?？-—".contains($0) }
        }
        let wanted = normalized(name)
        let release = Int(year.prefix(4))
        guard !wanted.isEmpty else { return nil }
        let matches = results.filter { result in
            if let type, result.id.kind != type { return false }
            if let tmdbID, result.id.number != tmdbID { return false }
            if let release, release >= 1800, Int(result.year) != release { return false }
            return normalized(result.title) == wanted || normalized(result.original) == wanted
        }
        if name.contains("分季版") {
            let separated = matches.filter { $0.title.contains("分季版") || $0.original.contains("分季版") }
            return separated.count == 1 ? separated.first?.id : nil
        }
        guard matches.count == 1, type != nil || (release ?? 0) >= 1800 else { return nil }
        return matches.first?.id
    }
}

public struct TMDBClient: Sendable {
    private let token: String
    private let session: URLSession

    public init(token: String, session: URLSession? = nil) {
        self.token = token.trimmingCharacters(in: .whitespacesAndNewlines)
        if let session { self.session = session }
        else {
            let config = URLSessionConfiguration.ephemeral
            config.timeoutIntervalForResource = 16
            config.urlCache = nil
            config.httpCookieStorage = nil
            config.urlCredentialStorage = nil
            self.session = URLSession(configuration: config, delegate: NoTMDBRedirect(), delegateQueue: nil)
        }
    }

    func request(_ path: String, search: String? = nil) throws -> URLRequest {
        guard !token.isEmpty, token.utf8.count < 4096, HeaderPolicy.isSendable(name: "Authorization", value: token) else {
            throw SourceError.invalidConfiguration("请设置有效的 TMDB API 读取访问令牌。")
        }
        var parts = URLComponents()
        parts.scheme = "https"
        parts.host = "api.themoviedb.org"
        parts.path = "/3/" + path
        var values = [URLQueryItem(name: "language", value: "zh-CN")]
        if let search {
            values.append(URLQueryItem(name: "query", value: search))
            values.append(URLQueryItem(name: "include_adult", value: "false"))
        }
        parts.queryItems = values
        guard let url = parts.url else { throw SourceError.invalidURL }
        var result = URLRequest(url: url, timeoutInterval: 12)
        result.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        result.setValue("application/json", forHTTPHeaderField: "Accept")
        return result
    }

    private func get(_ path: String, search: String? = nil) async throws -> [String: Any] {
        let (body, response) = try await session.data(for: request(path, search: search))
        try Task.checkCancellation()
        guard let http = response as? HTTPURLResponse else { throw SourceError.invalidURL }
        if http.statusCode == 401 { throw SourceError.invalidConfiguration("TMDB 拒绝了读取令牌，请重新设置。") }
        if http.statusCode == 429 { throw SourceError.invalidConfiguration("TMDB 请求过多，请稍后重试。") }
        guard http.statusCode == 200 else { throw SourceError.httpStatus(http.statusCode) }
        guard body.count <= 6_000_000, let root = try JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            throw SourceError.invalidConfiguration("TMDB 信息格式无效。")
        }
        return root
    }

    public func search(_ title: String) async throws -> [TMDBItem] {
        let word = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !word.isEmpty else { return [] }
        let root = try await get("search/multi", search: String(word.prefix(150)))
        let rows = root["results"] as? [[String: Any]] ?? []
        return rows.compactMap { TMDBItem($0) }
    }

    public func detail(_ ref: TMDBRef) async throws -> TMDBItem {
        let root = try await get("\(ref.kind.rawValue)/\(ref.number)")
        guard let item = TMDBItem(root, kind: ref.kind), item.id == ref else {
            throw SourceError.invalidConfiguration("未找到所选的 TMDB 条目。")
        }
        return item
    }

    public func episodes(series: Int, season: Int) async throws -> [Int: String] {
        let entries = try await episodeInfo(series: series, season: season)
        return entries.mapValues(\.name).filter { !$0.value.isEmpty }
    }

    public func episodeInfo(series: Int, season: Int) async throws -> [Int: TMDBEpisode] {
        guard series > 0, (0...999).contains(season) else { throw SourceError.invalidURL }
        let item = try await get("tv/\(series)/season/\(season)")
        guard (item["season_number"] as? Int) == season else { return [:] }
        var entries = [Int: TMDBEpisode]()
        for row in item["episodes"] as? [[String: Any]] ?? [] {
            if let entry = TMDBEpisode(row, season: season) { entries[entry.number] = entry }
        }
        return entries
    }
}

private final class NoTMDBRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
