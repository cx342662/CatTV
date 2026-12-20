import Foundation

public extension SourceSite {
    var biliCategories: URL? {
        guard type == 3, api.lowercased() == "csp_biliguard",
              case .object(let fields) = ext, let raw = fields["json"]?.text,
              let url = URL(string: raw), url.scheme == "https", url.host != nil,
              url.user == nil, url.password == nil else { return nil }
        return url
    }
    var nativePlugin: Bool { isDouban || biliCategories != nil || platform != nil }
}

public enum BiliCatalog {
    public static func player(_ id: String) -> URL? {
        guard id.range(of: #"^BV[0-9a-zA-Z]{10}$"#, options: .regularExpression) != nil else { return nil }
        return URL(string: "https://player.bilibili.com/player.html?bvid=\(id)&page=1&autoplay=0")
    }

    public static func search(_ word: String, page: Int = 1, web: Bool = false) -> URL? {
        var parts = URLComponents(string: web ? "https://search.bilibili.com/all" : "https://api.bilibili.com/x/web-interface/search/type")
        parts?.queryItems = [URLQueryItem(name: "search_type", value: "video"), URLQueryItem(name: "keyword", value: word), URLQueryItem(name: "page", value: String(page))]
        return parts?.url
    }

    static func categories(_ data: Data) throws -> [[String: String]] {
        let root = try JSONSerialization.jsonObject(with: data) as? [String: Any]
        var seen = Set<String>()
        let rows = root?["class"] as? [[String: Any]] ?? []
        return rows.compactMap { row in
            guard let id = row["type_id"] as? String, !id.isEmpty, seen.insert(id).inserted,
                  let name = row["type_name"] as? String else { return nil }
            return ["type_id": id, "type_name": name]
        }
    }

    static func decode(_ data: Data?, categories: [[String: String]]) throws -> CatalogResponse {
        typealias Row = [String: Any]
        var items: [[String: String]] = []
        var pages = 1
        if let data {
            guard let root = try JSONSerialization.jsonObject(with: data) as? Row,
                  root["code"] as? Int == 0, let result = root["data"] as? Row else {
                throw SourceError.invalidConfiguration("哔哩哔哩暂未提供搜索结果，请尝试官方网页。")
            }
            pages = result["numPages"] as? Int ?? 1
            for row in result["result"] as? [Row] ?? [] {
                guard let id = row["bvid"] as? String, player(id) != nil, let title = row["title"] as? String else { continue }
                let pic = row["pic"] as? String ?? ""
                items.append(["vod_id": id, "vod_name": HTMLSummary.plainText(title),
                              "vod_pic": pic.hasPrefix("//") ? "https:" + pic : pic,
                              "vod_remarks": row["author"] as? String ?? "",
                              "vod_content": row["description"] as? String ?? ""])
            }
        }
        let result: Row = ["list": items, "class": categories, "pagecount": pages]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: result))
    }
}
