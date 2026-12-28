import Foundation

public extension SourceSite {
    var isCatPawServer: Bool {
        guard type == 4, case .object(let fields) = ext else { return false }
        return fields["format"]?.text == "catpaw-http"
    }
}

enum CatPawAPI {
    static func base(_ url: URL) -> Bool {
        ["http","https"].contains(url.scheme?.lowercased() ?? "") && url.host != nil &&
        url.user == nil && url.password == nil && url.query == nil && url.fragment == nil &&
        url.path.range(of: #"^/(?:[\p{L}0-9_-]+/)*spider/[\p{L}0-9_-]{1,96}/3/?$"#, options: .regularExpression) != nil
    }

    private static func isIndex(_ row: [String: Any]) -> Bool {
        ["1", "true"].contains(String(describing: row["indexs"] ?? "").lowercased())
    }

    // Local actions are identified by a reserved same-origin module, never
    // by site name. Do not forward the module's header or ext to a drive.
    static func localAction(_ row: [String: Any], origin: URL?) -> [String: Any]? {
        guard isIndex(row), let origin, let key = row["key"] as? String, !key.isEmpty,
              let raw = row["api"] as? String, let url = URL(string: raw, relativeTo: origin)?.absoluteURL,
              base(url), SourceConfiguration.sameServer(url, as: origin) else { return nil }
        let action: String
        switch url.deletingLastPathComponent().lastPathComponent.lowercased() {
        case "douban": action = "csp_Douban"
        case "mypan": action = "csp_MyPanGuard"
        case "panconfig": action = "csp_PanConfigGuard"
        default: return nil
        }
        return ["key":key, "name":row["name"] as? String ?? key, "type":3, "api":action, "searchable":0]
    }

    static func sites(_ entries: [[String: Any]], origin: URL?) throws -> [[String: Any]] {
        guard let origin else { throw SourceError.invalidConfiguration("请用猫爪服务的 /config 地址导入，才能连接相对路径。") }
        var sites = [[String: Any]]()
        for row in entries {
            if isIndex(row) {
                if let action = localAction(row, origin: origin) { sites.append(action) }
                continue
            }
            guard let key = row["key"] as? String, !key.isEmpty,
                  let address = row["api"] as? String, let url = URL(string: address, relativeTo: origin)?.absoluteURL,
                  base(url), SourceConfiguration.sameServer(url, as: origin) else { continue }
            let name = row["name"] as? String ?? key
            var entry: [String: Any] = ["key":key, "name":name, "type":4, "api":url.absoluteString,
                                        "searchable":row["searchable"] ?? 1, "ext":["format":"catpaw-http"]]
            // SourceSite merges the two object/JSON-string spellings using
            // case-insensitive keys. Never attach the original plugin ext.
            for key in ["header", "headers"] {
                if let value = row[key], value is [String: Any] || value is String {
                    entry[key] = value
                }
            }
            sites.append(entry)
        }
        guard !sites.isEmpty else { throw SourceError.invalidConfiguration("未发现同一猫爪服务下的点播接口。") }
        return sites
    }

    static func request(site: SourceSite, parameters: [String: String]?) throws -> URLRequest {
        guard site.isCatPawServer, let baseURL = URL(string: site.api), base(baseURL) else { throw SourceError.invalidURL }
        let route: String
        var body = [String: Any]()
        if let p = parameters {
            let page = max(Int(p["pg"] ?? "") ?? 1, 1)
            if let key = p["play"] {
                route = "play"
                body = ["id":key, "flag":p["flag"] ?? ""]
            } else if let id = p["ids"] {
                route = "detail"
                body = ["id":id]
            } else if let keyword = p["wd"] {
                route = "search"
                body = ["wd":keyword, "page":page]
            } else if let category = p["t"] {
                route = "category"
                let filters = p["ext"].flatMap { Data(base64Encoded: $0) }
                    .flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? [:]
                body = ["id":category, "page":page, "filter":true, "filters":filters]
            } else {
                route = "home"
            }
        } else {
            route = "init"
        }
        var request = URLRequest(url: baseURL.appendingPathComponent(route), timeoutInterval: TimeInterval(site.timeout ?? 15))
        request.httpShouldHandleCookies = false
        request.httpMethod = "POST"
        for (name, value) in MediaPolicy.fields(site.headers, from: baseURL, to: baseURL) {
            request.setValue(value, forHTTPHeaderField: name)
        }
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)
        return request
    }

    static func checkStatus(_ data: Data) throws {
        guard data.count <= 16_000_000 else { throw SourceError.invalidConfiguration("猫爪接口数据超过大小限制。") }
        guard var value = try? JSONSerialization.jsonObject(with: data, options: .fragmentsAllowed) else { return }
        // Validate the service envelopes before lifting a nested URL or
        // synthesizing the missing ID for a single detail response.
        for _ in 0..<6 {
            if let row = value as? [String: Any] {
                try checkEnvelope(row)
                guard let child = row["data"] else { return }
                value = child
            } else if let text = value as? String, text.utf8.count <= 4_000_000,
                      let child = try? JSONSerialization.jsonObject(with: Data(text.utf8)) {
                value = child
            } else { return }
        }
    }

    static func checkEnvelope(_ row: [String: Any]) throws {
        let code = Int(String(describing: row["code"] ?? row["status"] ?? ""))
        if let code, (400...599).contains(code) { throw SourceError.httpStatus(code) }
        if row["success"] as? Bool == false || (code ?? 0) < 0 {
            throw SourceError.invalidConfiguration("猫爪服务拒绝了此次请求，请检查站点和授权状态。")
        }
    }

    static func response(_ data: Data, parameters: [String: String]) throws -> Data {
        guard let id = parameters["ids"] else { return data }
        guard data.count <= 16_000_000 else { throw SourceError.invalidConfiguration("详情数据超过大小限制。") }
        // Only add a missing ID to one unambiguous result. Don't overwrite
        // an existing ID (even when the title happens to match).
        typealias Row = [String: Any]
        var node = try JSONSerialization.jsonObject(with: data, options: .fragmentsAllowed)
        var wrapped = false
        for _ in 0..<6 {
            if let text = node as? String, text.utf8.count <= 4_000_000,
               let child = try? JSONSerialization.jsonObject(with: Data(text.utf8)) {
                node = child
                wrapped = true
            } else if let rows = node as? [Any] {
                guard rows.count == 1, let child = rows.first as? Row else { return data }
                node = child
            } else if let row = node as? Row {
                try checkEnvelope(row)
                if row["vod_name"] != nil || row["vodName"] != nil {
                    var movie = row
                    if row["vod_id"] == nil && row["vodId"] == nil { movie["vod_id"] = id }
                    else if !wrapped { return data }
                    return try JSONSerialization.data(withJSONObject: ["list": [movie]])
                }
                let keys = ["list", "vod_list", "vodList", "data", "items"].filter { row[$0] != nil }
                guard keys.count == 1, let key = keys.first, let child = row[key] else { return data }
                node = child
            } else { return data }
        }
        return data
    }
}
