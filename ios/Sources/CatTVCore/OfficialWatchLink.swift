import Foundation

public struct OfficialWatchLink: Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let url: URL
    public let paid: Bool
    let season: String?
    let episode: String?

    static func decode(_ value: Any?, subject: String) -> [Self] {
        guard let rows = value as? [Any] else { return [] }
        var seen = Set<String>()
        return rows.prefix(64).compactMap { value -> Self? in
            guard let row = value as? [String: Any], let id = row["id"] as? String,
                  !seen.contains(id), row["accessible"] as? Bool != false, row["is_ad"] as? Bool != true else { return nil }
            if let raw = row["subject_id"] {
                let number = (raw as? NSNumber)?.stringValue ?? raw as? String
                guard number == subject else { return nil }
            }
            func components(_ key: String) -> URLComponents? {
                guard let raw = row[key] as? String, raw.utf8.count < 8192,
                      let c = URLComponents(string: raw), c.user == nil, c.password == nil, c.port == nil else { return nil }
                return c
            }
            func matches(_ text: String, _ pattern: String) -> Bool {
                text.range(of: pattern, options: .regularExpression) != nil
            }
            let web = components("url")
            let uri = components("uri")
            let http = ["http", "https"].contains(web?.scheme?.lowercased() ?? "")
            func parameter(_ key: String) -> String? {
                let values = uri?.queryItems?.filter { $0.name == key } ?? []
                guard values.count == 1, let result = values.first?.value,
                      matches(result, #"\A[A-Za-z0-9]{1,64}\z"#) else { return nil }
                return result
            }
            var season: String?
            var episode: String?
            let name: String
            let target: String
            switch id {
            case "bilibili":
                guard http, let web, ["m.bilibili.com", "www.bilibili.com"].contains(web.host ?? ""),
                      matches(web.percentEncodedPath, #"\A/bangumi/play/(ep|ss)[1-9][0-9]{0,18}/?\z"#),
                      let entry = web.path.split(separator: "/").last else { return nil }
                name = "哔哩哔哩"
                target = "https://www.bilibili.com/bangumi/play/" + String(entry)
                if entry.hasPrefix("ep") { episode = String(entry.dropFirst(2)) }
                else { season = String(entry.dropFirst(2)) }
                if let uri, uri.scheme == "bilibili", uri.host == "pgc",
                   matches(uri.percentEncodedPath, #"\A/season/[1-9][0-9]{0,18}\z"#) {
                    let identifier = String(uri.path.dropFirst("/season/".count))
                    guard season == nil || season == identifier else { return nil }
                    season = identifier
                }
            case "iqiyi":
                guard http, let web, ["www.iqiyi.com", "m.iqiyi.com"].contains(web.host ?? ""),
                      matches(web.percentEncodedPath, #"\A/v_[A-Za-z0-9]{1,64}\.html\z"#) else { return nil }
                name = "爱奇艺"
                target = "https://www.iqiyi.com" + web.percentEncodedPath
            case "qq":
                guard uri?.scheme == "txvideo", uri?.host == "v.qq.com", uri?.path == "/VideoDetailActivity",
                      let cover = parameter("cid") else { return nil }
                name = "腾讯视频"
                target = "https://v.qq.com/x/cover/" + cover + (parameter("vid").map { "/" + $0 } ?? "") + ".html"
            case "youku":
                guard uri?.scheme == "youku", uri?.host == "play", let show = parameter("showid"),
                      matches(show, #"\A[0-9a-fA-F]{20,32}\z"#) else { return nil }
                name = "优酷"
                target = "https://www.youku.com/show_page/id_z" + show + ".html"
            default: return nil
            }
            guard let url = URL(string: target) else { return nil }
            seen.insert(id)
            return Self(id: id, name: name, url: url, paid: row["is_paid"] as? Bool == true, season: season, episode: episode)
        }
    }
}
