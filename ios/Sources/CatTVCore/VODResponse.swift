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

    // Only unwrap containers in declared response/playlist fields. Opaque
    // episode IDs, signed URLs and arbitrary text must survive unchanged.
    private static func container(_ raw: Any?) -> Any? {
        guard let raw, !(raw is NSNull) else { return nil }
        guard let text = raw as? String, text.utf8.count <= 4_000_000 else { return raw }
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.hasPrefix("{") || value.hasPrefix("["),
              let decoded = try? JSONSerialization.jsonObject(with: Data(value.utf8)) else { return raw }
        return decoded
    }

    private static func envelope(_ data: Data) throws -> Row {
        let original = try JSONSerialization.jsonObject(with: data, options: .fragmentsAllowed)
        var node = container(original)
        var metadata = Row()
        for _ in 0..<6 {
            if let rows = node as? [Any] {
                metadata["list"] = rows
                return metadata
            }
            guard let raw = node as? Row else { break }
            var row = canonical(raw)
            if let code = Int(string(row["code"] ?? row["status"])), (400...599).contains(code) {
                throw SourceError.httpStatus(code)
            }
            if row["success"] as? Bool == false {
                throw SourceError.invalidConfiguration("站点未允许此次目录请求。")
            }
            for key in ["page", "pagecount", "class", "filters", "limit", "total"] {
                if let field = row[key] { metadata[key] = field }
            }
            if let list = container(row["list"]) ?? container(row["vod_list"]) {
                if let single = list as? Row { row["list"] = [single] }
                else { row["list"] = list }
                return metadata.merging(row) { _, value in value }
            }
            if row["vod_id"] != nil {
                metadata["list"] = [row]
                return metadata
            }
            if let child = container(row["data"]) ?? container(row["items"]),
               child is Row || child is [Any] {
                node = child
                continue
            }
            if metadata["class"] != nil { return metadata }
            break
        }
        throw SourceError.invalidConfiguration("接口没有返回可识别的片单或分类。")
    }

    private static let episodeKeys = ["url", "play_url", "playUrl", "shareUrl", "videoUrl", "share_url", "panUrl", "pan_url"]

    private static func singleShareGroup(_ row: Row, allowMixed: Bool = false) -> Row? {
        guard ["urls", "episodes", "urlList", "list"].allSatisfy({ row[$0] == nil }) else { return nil }
        guard let address = episodeKeys.lazy.map({ string(row[$0]) }).first(where: { !$0.isEmpty }),
              CloudShare(address) != nil || (allowMixed && !address.contains("$") && !address.contains("#")) else { return nil }
        var entry = row
        entry["url"] = address
        var group = row
        if string(group["from"]).isEmpty { group["from"] = row["flag"] }
        group["name"] = nil // This is the episode caption, not a player flag.
        group["urls"] = [entry]
        return group
    }

    private static func playGroups(_ raw: Any?, names: String) -> [Row] {
        guard let nested = container(raw) else { return [] }
        if let map = nested as? Row {
            if let group = singleShareGroup(map) { return [group] }
            if map["urls"] != nil || map["episodes"] != nil || map["urlList"] != nil || map["list"] != nil {
                return [map]
            }
            if ["url", "play_url", "playUrl", "videoUrl", "shareUrl"].contains(where: { map[$0] is String }) {
                // A single episode can be a dictionary instead of a one-item list.
                // Keep the original line key for playerContent(flag, id).
                let field = string(map["from"])
                if let legacy = map["url"] as? String, legacy.contains("$") { return [map] }
                return [["from":field, "urls":[map]]]
            }
            // A dictionary has no stable route order. Honour a parallel
            // vod_play_from list and keep unlisted groups deterministic.
            var remaining = Set(map.keys)
            let ordered = names.components(separatedBy: "$$$").filter { remaining.remove($0) != nil }
            return (ordered + remaining.sorted()).compactMap { name -> Row? in
                let nestedValue = container(map[name])
                if let items = nestedValue as? [Any] { return ["from": name, "urls": items] }
                guard var group = nestedValue as? Row,
                      ["urls","episodes","urlList","list"].contains(where: { group[$0] != nil }) else { return nil }
                if group["from"] == nil { group["from"] = name }
                return group
            }
        }
        guard let rows = nested as? [Any], !rows.isEmpty else { return [] }
        let labels = names.components(separatedBy: "$$$")
        if let lines = rows as? [[Any]] {
            return lines.enumerated().map { i, episodes in
                ["from": labels.indices.contains(i) ? labels[i] : "", "urls": episodes]
            }
        }
        if let entries = rows as? [String] {
            if labels.count > 1 && labels.count == entries.count {
                return zip(labels, entries).map { ["from": $0.0, "url": $0.1] }
            }
            return [["name": names, "urls": entries]]
        }
        let entries = rows.compactMap { $0 as? Row }
        // A flat list can be episodes of one line or separate site routes.
        // Keep distinct flags (including positional ones) and the original
        // episode metadata together when wrapping a one-folder route.
        let perLine = rows.count == 1 || labels.count == rows.count
        let hasRoutes = entries.contains { entry in
            !string(entry["from"]).isEmpty || !string(entry["flag"]).isEmpty ||
                entry["player_info"] != nil || entry["playerInfo"] != nil
        }
        if (perLine || hasRoutes), entries.contains(where: { singleShareGroup($0) != nil }) {
            // Keep positional holes so a malformed neighboring row cannot
            // move a later source onto the wrong flag.
            return rows.map { raw -> Row in
                guard let entry = raw as? Row else { return [:] }
                return singleShareGroup(entry, allowMixed: true) ?? entry
            }
        }
        if let first = entries.first,
           episodeKeys.contains(where: { first[$0] != nil }),
           ["from","player_info","playerInfo","urls","episodes","urlList","list"].allSatisfy({ first[$0] == nil }) {
            return [["name": names, "urls": entries]]
        }
        return entries
    }

    private static func protectedShare(_ value: String, code: String?) -> String {
        guard let code else { return value }
        // Legacy entries can carry a caption in front of the address.
        let parts = value.components(separatedBy: "#")
        return parts.map { part -> String in
            let split = part.split(separator: "$", maxSplits: 1, omittingEmptySubsequences: false)
            guard split.count < 2 || !split[0].contains("://"),
                  let raw = split.last, let share = CloudShare(String(raw)) else { return part }
            let prefix = split.count == 2 ? String(split[0]) + "$" : ""
            return prefix + share.withExtractionCode(parts.count == 1 ? code : "").url.absoluteString
        }.joined(separator: "#")
    }

    static func normalize(_ data: Data) throws -> Data {
        guard data.count <= 16_000_000 else { throw SourceError.invalidConfiguration("目录数据超过大小限制。") }
        var root = try envelope(data)
        guard let raw = root["list"] as? [Any] else {
            if root["list"] == nil, root["class"] == nil { throw SourceError.invalidConfiguration("接口没有返回片单或分类。") }
            return try JSONSerialization.data(withJSONObject: root)
        }
        var rows: [Row] = []
        for case let original as Row in raw {
            var item = canonical(original)
            guard item["vod_id"] is String || item["vod_id"] is NSNumber, let name = item["vod_name"] as? String, !name.isEmpty else { continue }
            if string(item["vod_pic"]).isEmpty { item["vod_pic"] = string(item["vod_pic_thumb"]) }
            for key in ["vod_remarks", "vod_content", "vod_pic"] where item[key] != nil {
                item[key] = string(item[key])
            }
            let labels = (container(item["vod_play_from"]) as? [String])?.map { cleanLabel($0) }.joined(separator: "$$$")
                ?? string(item["vod_play_from"])
            item["vod_play_from"] = labels
            let direct = container(item["vod_play_url"])
            if let text = direct as? String, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                item["vod_play_url"] = text
            } else {
                var groups = playGroups(item["vod_play_list"], names: labels)
                if groups.isEmpty { groups = playGroups(item["vod_all_play_list"], names: labels) }
                if groups.isEmpty { groups = playGroups(direct, names: labels) }
                var names: [String] = []
                var playlists: [String] = []
                let flags = labels.components(separatedBy: "$$$")
                for (index, group) in groups.enumerated() {
                    guard usable(group) else { continue }
                    let player = (group["player_info"] ?? group["playerInfo"]) as? Row
                    let fallback = flags.indices.contains(index) ? flags[index] : ""
                    let label = [group["from"], player?["from"], fallback, group["name"], player?["show"]].map { string($0) }.first { !$0.isEmpty }
                    var episodes = [String]()
                    let values = group["urls"] ?? group["list"] ?? group["episodes"] ?? group["urlList"]
                    let groupCode = CloudShare.extractionCode(in: group)
                    if let entries = container(values) as? [Any] {
                        let inherited = entries.count == 1 ? groupCode : groupCode.map { _ in "" }
                        for raw in entries {
                            if let text = raw as? String, !text.isEmpty, !text.contains("$$$") {
                                episodes.append(protectedShare(text, code: inherited))
                                continue
                            }
                            guard let entry = raw as? Row, usable(entry) else { continue }
                            guard let address = episodeKeys.lazy.map({ string(entry[$0]) }).first(where: { !$0.isEmpty }) else { continue }
                            let code = CloudShare.extractionCode(in: entry) ?? inherited
                            let value = protectedShare(address, code: code)
                            let title = episodeTitle(entry, group: group, position: episodes.count + 1)
                            episodes.append(title + "$" + value.replacingOccurrences(of: "#", with: "%23").replacingOccurrences(of: "$$$", with: "%24%24%24"))
                        }
                    } else {
                        let value = string(group["url"] ?? group["urls"])
                        if !value.isEmpty, !value.contains("$$$") { episodes = [protectedShare(value, code: groupCode)] }
                    }
                    guard !episodes.isEmpty else { continue }
                    names.append(cleanLabel(label ?? "线路\(names.count + 1)"))
                    playlists.append(episodes.joined(separator: "#"))
                }
                if !playlists.isEmpty { item["vod_play_from"] = names.joined(separator: "$$$") }
                // Some modules use a JSON object as the opaque /play ID.
                // Keep it byte-for-byte when it is not an episode container.
                if groups.isEmpty, let raw = item["vod_play_url"] as? String,
                   let token = direct as? Row, !token.isEmpty,
                   !token.keys.contains(where: { ["success", "status", "error", "code", "parse", "jx", "url"].contains($0) }),
                   !raw.contains("#"), !raw.contains("$$$") {
                    item["vod_play_url"] = "第1集$" + raw
                } else {
                    item["vod_play_url"] = playlists.joined(separator: "$$$")
                }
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
                let flags = string(item["vod_play_from"]).components(separatedBy: "$$$")
                // A site can supply a single play flag and a folder array
                // without a legacy vod_play_url. Do not substitute a display
                // name for its API flag or guess how multiple groups align.
                let shareFlag = lists.isEmpty && order.count == 1 && flags.count == 1 &&
                    !flags[0].trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? flags[0] : nil
                var labels = Array(flags.prefix(lists.count))
                while labels.count < lists.count { labels.append("线路\(labels.count + 1)") }
                for provider in order {
                    let episodes = (groups[provider] ?? []).enumerated().map { "分享 \($0.offset + 1)$" + $0.element.url.absoluteString }
                    lists.append(episodes.joined(separator: "#"))
                    labels.append(shareFlag ?? provider.rawValue)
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

    private static func usable(_ row: Row) -> Bool {
        if let code = Int(string(row["code"] ?? row["status"])), code < 0 || (400...599).contains(code) { return false }
        if ["false","0"].contains(string(row["success"]).lowercased()) { return false }
        return !["preview", "trial"].contains { ["true","1"].contains(string(row[$0]).lowercased()) }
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
