import Foundation

enum VODResponse {
    private typealias Row = [String: Any]

    private static func canonical(_ row: Row) -> Row {
        var value = row
        let fields = ["tmdbId":"tmdb_id", "vod_tmdb_id":"tmdb_id", "tmdbID":"tmdb_id", "mediaType":"media_type",
                      "seasonNumber":"season_number", "season":"season_number", "vod_season":"season_number", "vodId":"vod_id", "vodName":"vod_name", "vodPic":"vod_pic", "vodRemarks":"vod_remarks",
                      "vodContent":"vod_content", "vodYear":"vod_year", "vodActor":"vod_actor", "vodDirector":"vod_director",
                      "vodPlayFrom":"vod_play_from", "vodPlayUrl":"vod_play_url", "vodPlayList":"vod_play_list",
                      "vodPlayListMap":"vod_play_list", "vod_play_url_list":"vod_play_list", "vodList":"vod_list"]
        for (alias, key) in fields.sorted(by: { $0.key < $1.key }) where value[key] == nil || value[key] is NSNull {
            if let field = row[alias] { value[key] = field }
        }
        return value
    }

    static func normalize(_ data: Data) throws -> Data {
        guard data.count <= 16_000_000 else { throw SourceError.invalidConfiguration("目录数据超过大小限制。") }
        let decoded = try JSONSerialization.jsonObject(with: data)
        var root: Row
        if let object = decoded as? Row { root = canonical(object) }
        else if let items = decoded as? [Any] { root = ["list": items] }
        else { throw SourceError.invalidConfiguration("片单必须是 JSON 数组或对象。") }
        if root["list"] == nil, root["vod_list"] == nil {
            if let nested = (root["data"] as? Row).map(canonical), nested["list"] != nil || nested["vod_list"] != nil || nested["vod_id"] != nil || nested["class"] != nil {
                root.removeValue(forKey: "data")
                root.merge(nested) { _, new in new }
            } else if let rows = (root["data"] ?? root["items"]) as? [Any], rows.isEmpty || rows.contains(where: { ($0 as? Row)?["vod_id"] != nil || ($0 as? Row)?["vodId"] != nil }) {
                root["list"] = rows
                root.removeValue(forKey: "data")
            }
        }
        if let single = root["list"] as? Row { root["list"] = [single] }
        if root["list"] == nil, root["vod_id"] != nil { root = ["list": [root]] }
        if root["list"] == nil, let alias = root.removeValue(forKey: "vod_list") { root["list"] = alias }
        guard let raw = root["list"] as? [Any] else {
            if root["list"] == nil, root["class"] == nil { throw SourceError.invalidConfiguration("接口没有返回片单或分类。") }
            return try JSONSerialization.data(withJSONObject: root)
        }
        var rows: [Row] = []
        for case let original as Row in raw {
            var item = canonical(original)
            guard item["vod_id"] is String || item["vod_id"] is NSNumber, let name = item["vod_name"] as? String, !name.isEmpty else { continue }
            if string(item["vod_pic"]).isEmpty { item["vod_pic"] = string(item["vod_pic_thumb"]) }
            for key in ["vod_remarks", "vod_content", "vod_pic", "vod_play_from"] where item[key] != nil {
                item[key] = string(item[key])
            }
            if string(item["vod_play_url"]).isEmpty {
                let nested = item["vod_play_list"] ?? item["vod_all_play_list"] ?? item["vod_play_url"]
                let groups: [Row]
                if let lines = nested as? [String: [Any]] {
                    groups = lines.keys.sorted().map { ["from": $0, "urls": lines[$0] ?? []] }
                } else if let entries = nested as? [Row], entries.first?["url"] != nil,
                          entries.first?["from"] == nil && entries.first?["player_info"] == nil {
                    groups = [["name": string(item["vod_play_from"]), "urls": entries]]
                } else { groups = nested as? [Row] ?? [] }
                var names: [String] = []
                var playlists: [String] = []
                for group in groups {
                    let player = (group["player_info"] ?? group["playerInfo"]) as? Row
                    let label = [group["from"], player?["from"], group["name"], player?["show"]].map { string($0) }.first { !$0.isEmpty }
                    var episodes = [String]()
                    if let entries = (group["urls"] ?? group["list"] ?? group["episodes"] ?? group["urlList"]) as? [Any] {
                        for raw in entries {
                            if let text = raw as? String, !text.isEmpty, !text.contains("$$$") {
                                episodes.append(text)
                                continue
                            }
                            guard let entry = raw as? Row else { continue }
                            let value = string(entry["url"] ?? entry["play_url"] ?? entry["playUrl"] ?? entry["shareUrl"])
                            guard !value.isEmpty else { continue }
                            let title = episodeTitle(entry, group: group, position: episodes.count + 1)
                            episodes.append(title + "$" + value.replacingOccurrences(of: "#", with: "%23").replacingOccurrences(of: "$$$", with: "%24%24%24"))
                        }
                    } else {
                        let value = string(group["url"] ?? group["urls"])
                        if !value.isEmpty, !value.contains("$$$") { episodes = [value] }
                    }
                    guard !episodes.isEmpty else { continue }
                    names.append(cleanLabel(label ?? "线路\(names.count + 1)"))
                    playlists.append(episodes.joined(separator: "#"))
                }
                if !playlists.isEmpty { item["vod_play_from"] = names.joined(separator: "$$$") }
                item["vod_play_url"] = playlists.joined(separator: "$$$")
            }
            let extra = CloudShare.explicitFields(in: item)
            if !extra.isEmpty {
                let current = string(item["vod_play_url"])
                var seen = Set(CloudShare.extract(current).map(\.url))
                var groups: [CloudShare.Provider: [CloudShare]] = [:]
                var order: [CloudShare.Provider] = []
                for share in extra where seen.insert(share.url).inserted {
                    if groups[share.provider] == nil { order.append(share.provider) }
                    groups[share.provider, default: []].append(share)
                }
                var lists = current.isEmpty ? [] : current.components(separatedBy: "$$$")
                var labels = Array(string(item["vod_play_from"]).components(separatedBy: "$$$").prefix(lists.count))
                while labels.count < lists.count { labels.append("线路\(labels.count + 1)") }
                for provider in order {
                    let episodes = (groups[provider] ?? []).enumerated().map { "分享 \($0.offset + 1)$" + $0.element.url.absoluteString }
                    lists.append(episodes.joined(separator: "#"))
                    labels.append(provider.rawValue)
                }
                if !lists.isEmpty {
                    item["vod_play_from"] = labels.joined(separator: "$$$")
                    item["vod_play_url"] = lists.joined(separator: "$$$")
                }
            }
            rows.append(item)
        }
        guard raw.isEmpty || !rows.isEmpty else { throw SourceError.invalidConfiguration("片单中没有可识别的视频条目。") }
        root["list"] = rows
        return try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes])
    }

    private static func episodeTitle(_ entry: Row, group: Row, position: Int) -> String {
        let file = cleanLabel(string(entry["fileName"] ?? entry["filename"]))
        let caption = [entry["name"], entry["title"], file].map { cleanLabel(string($0)) }.first { !$0.isEmpty }
        let part = Int(string(entry["episode_number"] ?? entry["episodeNumber"]))
        let index = part.flatMap { (1...9999).contains($0) ? $0 : nil } ?? position
        let title = caption ?? "第\(index)集"
        if MediaSeason.number(title) != nil { return title }
        let season = rowSeason(entry) ?? MediaSeason.number(file) ?? rowSeason(group)
        guard let season else { return title }
        if file != title, let number = MediaSeason.part(file), MediaSeason.number(file) == season,
           MediaSeason.part(title) != number {
            return String(format: "S%02dE%02d · ", season, number) + title
        }
        return MediaSeason.caption(season) + " · " + title
    }

    private static func rowSeason(_ item: Row) -> Int? {
        for key in ["season_number", "seasonNumber", "season", "vod_season"] {
            let raw = string(item[key])
            if let season = Int(raw) ?? MediaSeason.number(raw), (0...999).contains(season) { return season }
        }
        return nil
    }

    private static func cleanLabel(_ text: String) -> String {
        text.replacingOccurrences(of: "#", with: "＃").replacingOccurrences(of: "$", with: "＄")
    }

    private static func string(_ value: Any?) -> String {
        if let text = value as? String { return text }
        return (value as? NSNumber)?.stringValue ?? ""
    }
}
