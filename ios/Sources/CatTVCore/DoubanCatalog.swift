import Foundation

public extension SourceSite {
    var isDouban: Bool {
        type == 3 && ["csp_newdoubanguard", "csp_douban", "csp_newdouban", "csp_doubanguard"].contains(api.lowercased())
    }
}

enum DoubanCatalog {
    static let charts = [
        ("movie", "热门电影", "movie_hot_gaia"), ("tv", "热门剧集", "tv_hot"),
        ("variety", "综艺", "tv_variety_show"), ("animation", "动漫", "tv_animation"),
        ("documentary", "纪录片", "tv_documentary"), ("domestic", "国产剧", "tv_domestic"),
        ("american", "美剧", "tv_american"), ("korean", "韩剧", "tv_korean"),
        ("japanese", "日剧", "tv_japanese"), ("latest", "近期热门", "movie_latest"),
        ("score", "高分电影", "movie_score"), ("top250", "Top 250", "movie_top250"),
        ("showing", "影院热映", "movie_showing"), ("soon", "即将上映", "movie_soon"),
        ("weekly", "一周口碑", "movie_weekly_best"), ("trending", "实时热门", "movie_real_time_hotest")
    ]

    static func merge(_ pages: [CatalogResponse], page: Int) throws -> CatalogResponse {
        guard let first = pages.first else { throw SourceError.invalidConfiguration("豆瓣榜单暂时无法加载，请稍后重试") }
        var seen = Set<String>()
        var videos: [Video] = []
        for i in 0..<(pages.map { $0.videos.count }.max() ?? 0) {
            for section in pages where i < section.videos.count {
                let video = section.videos[i]
                if seen.insert(video.id).inserted { videos.append(video) }
            }
        }
        return CatalogResponse(videos: videos, categories: first.categories, page: page,
                               pageCount: pages.compactMap(\.pageCount).max() ?? page)
    }

    static func request(_ parameters: [String: String]) throws -> URLRequest {
        let page = min(1000, max(1, Int(parameters["pg"] ?? "") ?? 1))
        let chart = charts.first { $0.0 == (parameters["t"] ?? "movie") } ?? charts[0]
        var path = "subject_collection/\(chart.2)/items"
        var items = [URLQueryItem(name: "start", value: String((page - 1) * 20)), URLQueryItem(name: "count", value: "20")]
        if let id = parameters["ids"] {
            guard id.range(of: #"^(tv|movie):[0-9]+$"#, options: .regularExpression) != nil else { throw SourceError.invalidURL }
            path = id.replacingOccurrences(of: ":", with: "/")
            items = []
        } else if let word = parameters["wd"] {
            path = "search/movie"
            items.append(URLQueryItem(name: "q", value: word))
        }
        var components = URLComponents(string: "https://m.douban.com/rexxar/api/v2/" + path)
        if !items.isEmpty { components?.queryItems = items }
        guard let url = components?.url else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.timeoutInterval = parameters["ids"] == nil ? 15 : 8
        request.httpShouldHandleCookies = false
        request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        request.setValue("https://m.douban.com/movie/", forHTTPHeaderField: "Referer")
        return request
    }

    static func trailer(_ address: String) -> URL? {
        guard let url = URL(string: address), url.scheme == "https", url.host?.lowercased().hasSuffix(".doubanio.com") == true,
              url.user == nil, url.password == nil, url.pathExtension == "mp4" else { return nil }
        return url
    }

    static func decode(_ data: Data, detail: String?) throws -> CatalogResponse {
        typealias Row = [String: Any]
        guard let root = try JSONSerialization.jsonObject(with: data) as? Row else { throw SourceError.invalidConfiguration("豆瓣未返回榜单") }
        let rows: [Row]
        if detail != nil { rows = [root] }
        else if let list = root["subject_collection_items"] as? [Row] ?? root["items"] as? [Row] { rows = list }
        else { throw SourceError.invalidConfiguration("豆瓣暂未返回可用数据") }
        let list: [[String: String]] = rows.compactMap { row in
            let item = row["target"] as? Row ?? row
            let type = row["target_type"] as? String ?? item["type"] as? String ?? "movie"
            let kind = detail?.hasPrefix("tv:") == true ? "tv" : type
            let id = item["id"] as? String ?? (item["id"] as? NSNumber)?.stringValue ?? ""
            guard ["movie", "tv"].contains(kind), !id.isEmpty, id.allSatisfy(\.isNumber), let title = item["title"] as? String else { return nil }
            let pic = (item["pic"] as? Row)?["large"] as? String ?? (item["cover"] as? Row)?["url"] as? String ?? item["cover_url"] as? String ?? ""
            let rating = (item["rating"] as? Row)?["value"] as? NSNumber
            let clips = (item["trailers"] as? [Row] ?? []).compactMap { $0["video_url"] as? String }.compactMap(trailer)
            let episodes = clips.enumerated().map { "预告片\($0.offset + 1)$\($0.element.absoluteString)" }
            func people(_ key: String) -> String {
                (item[key] as? [Row] ?? []).compactMap { $0["name"] as? String }.joined(separator: " / ")
            }
            var video = ["vod_id": kind + ":" + id, "vod_name": title, "vod_pic": pic,
                         "vod_content": item["intro"] as? String ?? item["card_subtitle"] as? String ?? "",
                         "vod_year": item["year"] as? String ?? (item["year"] as? NSNumber)?.stringValue ?? ""]
            video["vod_remarks"] = (rating?.doubleValue ?? 0) > 0 ? "豆瓣 \(rating?.stringValue ?? "")" : "暂无评分"
            video["vod_actor"] = people("actors")
            video["vod_director"] = people("directors")
            video["vod_play_from"] = "预告片"
            video["vod_play_url"] = episodes.joined(separator: "#")
            return video
        }
        let categories = charts.map { ["type_id": $0.0, "type_name": $0.1] }
        let total = min(20000, max(0, root["total"] as? Int ?? list.count))
        let result: Row = ["class": categories, "list": list, "pagecount": (total + 19) / 20]
        var response = try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
        if let detail {
            guard response.videos.first?.id == detail, let subject = detail.split(separator: ":").last else {
                throw SourceError.invalidConfiguration("豆瓣返回的条目与所选影片不一致。")
            }
            response.videos[0].watchLinks = OfficialWatchLink.decode(root["vendors"], subject: String(subject))
        }
        return response
    }
}
