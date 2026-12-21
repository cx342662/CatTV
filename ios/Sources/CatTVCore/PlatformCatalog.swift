import Foundation

public extension SourceSite {
    var platform: PlatformCatalog? {
        guard type == 3 else { return nil }
        switch api.lowercased() {
        case "csp_biliysguard", "csp_biliys": return .series
        case "csp_liveaidouyuguard", "csp_liveaidouyu": return .douyu
        case "csp_liveaihuyaguard", "csp_liveaihuya": return .huya
        default: return nil
        }
    }
}

public enum PlatformCatalog: String, Sendable {
    case series = "哔哩影视"
    case douyu = "斗鱼直播"
    case huya = "虎牙直播"

    private typealias Row = [String: Any]
    static let channels = [("2", "电影"), ("5", "电视剧"), ("7", "综艺"), ("3", "纪录片"), ("1", "番剧"), ("4", "国创")]

    private static func numeric(_ value: String) -> Bool {
        (1...19).contains(value.utf8.count) && value.first != "0" && value.utf8.allSatisfy { (48...57).contains($0) }
    }

    public func watch(_ id: String, episode: String? = nil) -> URL? {
        guard Self.numeric(id) else { return nil }
        switch self {
        case .series:
            if let episode {
                guard Self.numeric(episode) else { return nil }
                return URL(string: "https://www.bilibili.com/bangumi/play/ep" + episode)
            }
            return URL(string: "https://www.bilibili.com/bangumi/play/ss" + id)
        case .douyu: return URL(string: "https://m.douyu.com/" + id)
        case .huya: return URL(string: "https://m.huya.com/" + id)
        }
    }

    public static func searchPage(_ text: String) -> URL? {
        var parts = URLComponents(string: "https://search.bilibili.com/all")
        parts?.queryItems = [URLQueryItem(name: "keyword", value: text)]
        let encoded = parts?.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        parts?.percentEncodedQuery = encoded
        return parts?.url
    }

    func request(_ parameters: [String: String]) throws -> URLRequest {
        let page = max(1, min(1000, Int(parameters["pg"] ?? "") ?? 1))
        let address: String
        let referer: String
        switch self {
        case .series:
            referer = "https://www.bilibili.com/"
            if let episode = parameters["ep_id"] {
                guard Self.numeric(episode), parameters["ids"] == nil else { throw SourceError.invalidURL }
                address = "https://api.bilibili.com/pgc/view/web/season?ep_id=" + episode
            } else if let id = parameters["ids"] {
                guard Self.numeric(id) else { throw SourceError.invalidURL }
                address = "https://api.bilibili.com/pgc/view/web/season?season_id=" + id
            } else if let word = parameters["wd"] {
                var parts = URLComponents(string: "https://api.bilibili.com/x/web-interface/search/type")
                parts?.queryItems = [URLQueryItem(name: "search_type", value: "media_ft"),
                                     URLQueryItem(name: "keyword", value: word),
                                     URLQueryItem(name: "page", value: String(page))]
                guard let encoded = parts?.string else { throw SourceError.invalidURL }
                address = encoded.replacingOccurrences(of: "+", with: "%2B")
            } else {
                let category = parameters["t"] ?? "2"
                guard Self.channels.contains(where: { $0.0 == category }) else { throw SourceError.invalidURL }
                address = "https://api.bilibili.com/pgc/season/index/result?season_type=\(category)&page=\(page)&pagesize=18&order=2&sort=0&type=1"
            }
        case .huya:
            referer = "https://www.huya.com/"
            address = referer + "cache.php?m=LiveList&do=getLiveListByPage&gameId=0&tagAll=0&page=\(page)"
        case .douyu:
            referer = "https://www.douyu.com/"
            address = referer + "gapi/rkc/directory/mixList/0_0/\(page)"
        }
        guard let url = URL(string: address) else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: 14)
        request.httpShouldHandleCookies = false
        request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        request.setValue(referer, forHTTPHeaderField: "Referer")
        return request
    }

    private static func string(_ row: Row, _ key: String) -> String {
        if let string = row[key] as? String { return string.trimmingCharacters(in: .whitespacesAndNewlines) }
        return (row[key] as? NSNumber)?.stringValue ?? ""
    }

    private func poster(_ raw: String) -> String {
        let candidate = raw.hasPrefix("//") ? "https:" + raw : raw
        guard var url = URLComponents(string: candidate), let host = url.host?.lowercased(),
              url.user == nil, url.password == nil, url.port == nil, ["http", "https"].contains(url.scheme ?? ""),
              [".hdslb.com", ".biliimg.com", ".bilibili.com", ".douyucdn.cn", ".douyu.com", ".msstatic.com", ".huya.com"].contains(where: { host.hasSuffix($0) })
        else { return "" }
        url.scheme = "https"
        return url.string ?? ""
    }

    private func video(_ row: Row) -> [String: String]? {
        let id: String, title: String, image: String, info: String, content: String
        switch self {
        case .series:
            id = Self.string(row, "season_id")
            title = HTMLSummary.plainText(Self.string(row, "title"))
            image = Self.string(row, "cover")
            info = ["badge", "index_show", "subtitle"].map { Self.string(row, $0) }.filter { !$0.isEmpty }.joined(separator: " · ")
            content = Self.string(row, "evaluate")
        case .huya:
            id = Self.string(row, "profileRoom")
            title = Self.string(row, "introduction").isEmpty ? Self.string(row, "roomName") : Self.string(row, "introduction")
            image = Self.string(row, "screenshot")
            info = Self.string(row, "nick")
            content = Self.string(row, "gameFullName")
        case .douyu:
            id = Self.string(row, "rid")
            title = Self.string(row, "rn")
            image = Self.string(row, "rs16")
            info = Self.string(row, "nn")
            content = Self.string(row, "c2name")
        }
        guard Self.numeric(id), !title.isEmpty else { return nil }
        return ["vod_id": id, "vod_name": title, "vod_pic": poster(image), "vod_remarks": info, "vod_content": content]
    }

    func decode(_ data: Data, parameters: [String: String]) throws -> CatalogResponse {
        let invalid = SourceError.invalidConfiguration(rawValue + " 暂未返回可用的目录。")
        guard data.count <= 8_000_000, let root = try JSONSerialization.jsonObject(with: data) as? Row else { throw invalid }
        var items = [[String: String]]()
        var durations = [String: Int]()
        let page = max(1, min(1000, Int(parameters["pg"] ?? "") ?? 1))
        var pages = page
        var categories = [[String: String]]()
        let isDetail = parameters["ids"] != nil || parameters["ep_id"] != nil
        if isDetail {
            guard self == .series, Self.string(root, "code") == "0", let result = root["result"] as? Row,
                  var detail = video(result) else { throw invalid }
            if let id = parameters["ids"], detail["vod_id"] != id { throw invalid }
            var seen = Set<String>()
            let episodes = (result["episodes"] as? [Row] ?? []).compactMap { row -> String? in
                let ep = Self.string(row, "id")
                guard Self.numeric(ep), seen.insert(ep).inserted else { return nil }
                let text = ["show_title", "long_title", "title"].map { Self.string(row, $0) }.first { !$0.isEmpty } ?? "第\(seen.count)集"
                let badge = Self.string(row, "badge")
                let preview = Self.string(row, "pv") == "1" || badge.contains("预告") || text.contains("预告")
                let prefix = preview ? "预告" : badge
                if !preview && Self.string(row, "status") == "2",
                   ["", "限免", "免费", "限时免费"].contains(badge),
                   let length = Int(Self.string(row, "duration")), length > 0 {
                    durations[ep] = length
                }
                let label = [prefix, text].filter { !$0.isEmpty }.joined(separator: " · ")
                return label.replacingOccurrences(of: "#", with: "＃").replacingOccurrences(of: "$", with: "＄") + "$" + ep
            }
            if let episode = parameters["ep_id"], !seen.contains(episode) { throw invalid }
            detail["vod_play_from"] = rawValue
            detail["vod_play_url"] = episodes.joined(separator: "#")
            items = [detail]
        } else {
            guard let result = root["data"] as? Row else { throw invalid }
            let key: String
            switch self {
            case .series:
                guard Self.string(root, "code") == "0" else { throw invalid }
                key = parameters["wd"] == nil ? "list" : "result"
                pages = Int(Self.string(result, "numPages")) ?? (Self.string(result, "has_next") == "1" ? page + 1 : page)
                categories = Self.channels.map { ["type_id": $0.0, "type_name": $0.1] }
            case .douyu:
                key = "rl"
                pages = Int(Self.string(result, "pgcnt")) ?? page
            case .huya:
                key = "datas"
                pages = Int(Self.string(result, "totalPage")) ?? page
            }
            guard let rows = result[key] as? [Row] else { throw invalid }
            var seen = Set<String>()
            items = rows.compactMap(video).filter { seen.insert($0["vod_id"] ?? "").inserted }
            if !rows.isEmpty && items.isEmpty { throw invalid }
            if items.isEmpty { pages = page }
        }
        var output: Row = ["list": items, "class": categories, "page": page, "pagecount": min(1000, max(page, pages))]
        if isDetail, let first = items.first {
            var detail: Row = first
            detail["cattv_public_durations"] = durations
            output["list"] = [detail]
        }
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: output))
    }
}
