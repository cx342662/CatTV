import Foundation

public extension SourceSite {
    var isWidgetFeed: Bool {
        guard type == 1, case .object(let values) = ext else { return false }
        return values["format"]?.text == "widget-items"
    }
}

enum WidgetFeed {
    private typealias Row = [String: Any]

    private static func entries(_ value: Any) -> [Any]? {
        if let rows = value as? [Any] { return rows }
        guard let root = value as? Row else { return nil }
        let body = root["data"] as? Row ?? root
        return (body["items"] ?? body["list"] ?? root["data"]) as? [Any]
    }

    private static func scalar(_ value: Any?) -> String {
        if let text = value as? String { return text.trimmingCharacters(in: .whitespacesAndNewlines) }
        return (value as? NSNumber)?.stringValue ?? ""
    }

    private static func identifier(_ row: Row) -> String? {
        guard !scalar(row["title"]).isEmpty, row["vod_id"] == nil,
              row["mediaType"] != nil || row["posterUrl"] != nil || row["posterPath"] != nil else { return nil }
        for key in ["id", "doubanId", "bangumiId", "tmdbId"] {
            let value = scalar(row[key])
            if !value.isEmpty {
                return [key, scalar(row["mediaType"]), value].joined(separator: ":")
            }
        }
        return nil
    }

    private static let scoreFormatter: NumberFormatter = {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = false
        formatter.minimumFractionDigits = 0
        formatter.maximumFractionDigits = 2
        return formatter
    }()

    private static func score(_ value: Any?) -> String {
        let raw = scalar(value)
        guard let number = Double(raw), number.isFinite else { return raw }
        return "评分 " + (scoreFormatter.string(from: NSNumber(value: number)) ?? raw)
    }

    static func recognizes(_ value: Any) -> Bool {
        guard let raw = entries(value) else { return false }
        for case let row as Row in raw {
            if row["vod_id"] != nil { return false }
            if identifier(row) != nil { return true }
        }
        return false
    }

    private static func address(_ value: Any?, base: URL) -> String {
        let text = scalar(value)
        guard !text.isEmpty, let url = URL(string: text, relativeTo: base)?.absoluteURL,
              ["https","http"].contains(url.scheme?.lowercased() ?? ""),
              url.host != nil, url.user == nil, url.password == nil else { return "" }
        return url.absoluteString
    }

    static func decode(_ data: Data, base: URL, parameters: [String: String]) throws -> CatalogResponse {
        guard data.count <= 16_000_000, let raw = entries(try JSONSerialization.jsonObject(with: data)) else {
            throw SourceError.invalidConfiguration("没有找到可用的模块片单。")
        }
        let search = scalar(parameters["wd"])
        let requested = parameters["ids"]
        var videos = [Video]()
        var seen = Set<String>()
        let decoder = JSONDecoder()
        for case let row as Row in raw {
            guard let id = identifier(row), seen.insert(id).inserted else { continue }
            if let requested, requested != id { continue }
            let title = scalar(row["title"])
            guard search.isEmpty || title.localizedCaseInsensitiveContains(search) else { continue }
            let rating = score(row["rating"])
            let remark = scalar(row["remark"])
            let poster = [row["posterUrl"],row["posterPath"],row["backdropPath"]]
                .lazy.map { address($0, base: base) }.first { !$0.isEmpty } ?? ""
            var record = [
                "vod_id": id, "vod_name": title, "vod_pic": poster,
                "media_type": scalar(row["mediaType"]), "tmdb_id": scalar(row["tmdbId"] ?? row["tmdb_id"]),
                "season_number": scalar(row["seasonNumber"] ?? row["season_number"]),
                "vod_content": scalar(row["description"]), "type_name": scalar(row["genreTitle"]),
                "vod_year": scalar(row["year"] ?? row["releaseDate"]),
                "vod_remarks": remark.isEmpty ? rating : remark
            ]
            let link = address(row["videoUrl"], base: base)
            if !link.isEmpty {
                record["vod_play_from"] = "片单直链"
                record["vod_play_url"] = "播放$" + link.replacingOccurrences(of: "#", with: "%23").replacingOccurrences(of: "$$$", with: "%24%24%24")
            }
            videos.append(try decoder.decode(Video.self, from: JSONSerialization.data(withJSONObject: record)))
        }
        guard raw.isEmpty || !seen.isEmpty else { throw SourceError.invalidConfiguration("片单中没有可识别的模块条目。") }
        let page = min(100_000, max(1, Int(parameters["pg"] ?? "") ?? 1))
        let limit = 48
        let items = Array(videos.dropFirst((page - 1) * limit).prefix(limit))
        return CatalogResponse(videos: items, categories: [], page: page, pageCount: max(1, (videos.count + limit - 1) / limit))
    }
}
