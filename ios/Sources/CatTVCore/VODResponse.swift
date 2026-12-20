import Foundation

enum VODResponse {
    private typealias Row = [String: Any]

    static func normalize(_ data: Data) throws -> Data {
        guard data.count <= 16_000_000 else { throw SourceError.invalidConfiguration("目录数据超过大小限制。") }
        guard var root = try JSONSerialization.jsonObject(with: data) as? Row else { return data }
        if root["list"] == nil, root["vod_list"] == nil {
            if let nested = root["data"] as? Row, nested["list"] != nil || nested["vod_list"] != nil || nested["vod_id"] != nil {
                root.removeValue(forKey: "data")
                root.merge(nested) { _, new in new }
            } else if let rows = root["data"] as? [Row], rows.first?["vod_id"] != nil {
                root["list"] = rows
                root.removeValue(forKey: "data")
            }
        }
        if root["list"] == nil, root["vod_id"] != nil { root = ["list": [root]] }
        if root["list"] == nil, let alias = root.removeValue(forKey: "vod_list") { root["list"] = alias }
        guard let raw = root["list"] as? [Any] else {
            if root["list"] == nil, root["class"] == nil { throw SourceError.invalidConfiguration("接口没有返回片单或分类。") }
            return try JSONSerialization.data(withJSONObject: root)
        }
        var rows: [Row] = []
        for case let original as Row in raw {
            var item = original
            guard item["vod_id"] is String || item["vod_id"] is NSNumber, let name = item["vod_name"] as? String, !name.isEmpty else { continue }
            if string(item["vod_pic"]).isEmpty { item["vod_pic"] = string(item["vod_pic_thumb"]) }
            for key in ["vod_remarks", "vod_content", "vod_pic", "vod_play_from"] where item[key] != nil {
                item[key] = string(item[key])
            }
            if string(item["vod_play_url"]).isEmpty {
                let groups = (item["vod_play_list"] ?? item["vod_all_play_list"] ?? item["vod_play_url"]) as? [Row] ?? []
                var names: [String] = []
                var playlists: [String] = []
                for group in groups {
                    let player = group["player_info"] as? Row
                    let label = [group["from"], player?["from"], group["name"], player?["show"]].map { string($0) }.first { !$0.isEmpty }
                    var episodes = [String]()
                    if let entries = (group["urls"] ?? group["list"]) as? [Row] {
                        for entry in entries {
                            let value = string(entry["url"])
                            guard !value.isEmpty else { continue }
                            let caption = cleanLabel(string(entry["name"] ?? entry["title"]))
                            let title = caption.isEmpty ? "第\(episodes.count + 1)集" : caption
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
            rows.append(item)
        }
        guard raw.isEmpty || !rows.isEmpty else { throw SourceError.invalidConfiguration("片单中没有可识别的视频条目。") }
        root["list"] = rows
        return try JSONSerialization.data(withJSONObject: root, options: [.withoutEscapingSlashes])
    }

    private static func cleanLabel(_ text: String) -> String {
        text.replacingOccurrences(of: "#", with: "＃").replacingOccurrences(of: "$", with: "＄")
    }

    private static func string(_ value: Any?) -> String {
        if let text = value as? String { return text }
        return (value as? NSNumber)?.stringValue ?? ""
    }
}
