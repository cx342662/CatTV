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

    static func enabled(_ value: Any?) -> Bool {
        ["1", "true"].contains(ConfigurationImport.clean(String(describing: value ?? "")).lowercased())
    }

    // These two reserved HTTP modules represent the service settings entry.
    // indexs controls card actions, not whether this entry exists.
    static func settingsModule(_ url: URL) -> Bool {
        guard base(url), url.host?.isEmpty == false else { return false }
        return ["baseset", "panconfig"].contains(url.deletingLastPathComponent().lastPathComponent.lowercased())
    }

    // Keep inference and CSP auto-matching restricted to the canonical /3 shape.
    // The service's own manifest can also declare alternate versions and paths.
    static func declaredBase(_ url: URL) -> Bool {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host?.isEmpty == false,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              url.path.utf8.count <= 1024, !url.path.contains(".."),
              !["js","mjs","cjs","py","jar","dex","so","apk","zip","md5"].contains(url.pathExtension.lowercased()) else { return false }
        return url.path.range(of: #"^/(?:[\p{L}0-9_-]+/)*spider/[\p{L}0-9_-][\p{L}0-9_.-]{0,95}(?:/[\p{L}0-9_-][\p{L}0-9_.-]{0,95})*/?$"#, options: .regularExpression) != nil
    }

    private static func endpoint(_ row: [String: Any], origin: URL) -> URL? {
        guard let address = row["api"] as? String else { return nil }
        let raw = ConfigurationImport.clean(address)
        guard raw.hasPrefix("/") || raw.hasPrefix("./") || raw.hasPrefix("spider/") || raw.contains("://"),
              !raw.contains("\\"), !raw.contains(".."),
              !raw.lowercased().contains("%2e"), !raw.lowercased().contains("%2f"),
              let url = URL(string: raw, relativeTo: origin)?.absoluteURL,
              SourceConfiguration.sameServer(url, as: origin), declaredBase(url) else { return nil }
        return url
    }

    // Android passes the module's ext as a string to /init. Restrict it to
    // short profile identifiers and flat, non-credential catalog options.
    // Reject an entire unsupported value instead of forwarding part of it.
    private static let optionNames: Set<String> = [
        "config", "mode", "type", "channel", "category", "area", "region", "lang",
        "language", "year", "sort", "filter", "quality", "pageSize", "limit", "line"
    ]

    private static func profileValue(_ value: Any) -> Bool {
        if let number = value as? NSNumber {
            let n = number.doubleValue
            return (0...9999).contains(n) && n.rounded() == n
        }
        guard let text = value as? String, text.utf8.count <= 48,
              text.range(of: #"^(?:[0-9]{1,4}|\p{L}[\p{L}0-9_-]{0,15})\z"#, options: .regularExpression) != nil
        else { return false }
        let lower = text.lowercased()
        return !["token", "secret", "bearer", "cookie", "auth", "pass", "key", "credential",
                 "localhost", "script", "session", "eyj"].contains(where: { lower.contains($0) })
            && lower.range(of: #"^[0-9a-f]{12,}$"#, options: .regularExpression) == nil
    }

    private static func initValue(_ input: Any?) -> String? {
        guard var value = input else { return nil }
        if let text = value as? String {
            guard text.utf8.count <= 1024 else { return nil }
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if profileValue(trimmed) { return trimmed }
            guard trimmed.hasPrefix("{"),
                  let decoded = try? JSONSerialization.jsonObject(with: Data(trimmed.utf8)) else { return nil }
            value = decoded
        }
        if let options = value as? [String: Any] {
            guard (1...12).contains(options.count),
                  options.allSatisfy({ optionNames.contains($0.key) && profileValue($0.value) }) else { return nil }
        } else if !profileValue(value) { return nil }
        guard let data = try? JSONSerialization.data(withJSONObject: value, options: [.sortedKeys, .fragmentsAllowed]),
              data.count <= 1024 else { return nil }
        return String(decoding: data, as: UTF8.self)
    }

    private static func acceptsInit(_ url: URL) -> Bool {
        url.scheme?.lowercased() == "https" && CatPawDirectory.external(url) &&
            declaredBase(url) && !settingsModule(url)
    }

    static func initializationExtension(_ site: SourceSite) -> String {
        guard site.isCatPawServer, site.isCatPawDeclared,
              case .object(let fields) = site.ext,
              fields["initEndpoint"] == .string(site.api), case .string(let value)? = fields["initExt"],
              let endpoint = URL(string: site.api), acceptsInit(endpoint) else { return "" }
        return initValue(value) ?? ""
    }

    // Local actions are identified by a reserved same-origin module, never
    // by site name. Do not forward the module's header or ext to a drive.
    static func localAction(_ row: [String: Any], origin: URL?) -> [String: Any]? {
        guard enabled(row["indexs"]), let origin, let key = row["key"] as? String, !key.isEmpty,
              let url = endpoint(row, origin: origin), base(url) else { return nil }
        let action: String
        switch url.deletingLastPathComponent().lastPathComponent.lowercased() {
        case "douban": action = "csp_Douban"
        case "mypan": action = "csp_MyPanGuard"
        default: return nil
        }
        var item: [String: Any] = ["key":key, "name":row["name"] as? String ?? key, "type":3,
                                   "api":action, "searchable":0, "catpawDeclared":true]
        item["hide"] = row["hide"]
        return item
    }

    static func module(_ row: [String: Any], origin: URL?, flags: [String]?) -> [String: Any]? {
        guard let origin, let url = endpoint(row, origin: origin) else { return nil }
        // A service may supply a module route and display name without a key.
        // Use the validated same-origin route, not the name or array position.
        var row = row
        if row["key"] == nil || row["key"] is NSNull {
            row["key"] = "catpaw.http." + url.path.split(separator: "/").joined(separator: "/")
        }
        guard let id = row["key"] as? String else { return nil }
        let key = ConfigurationImport.clean(id)
        guard !key.isEmpty else { return nil }
        if let action = localAction(row, origin: origin) { return action }
        let module = url.deletingLastPathComponent().lastPathComponent.lowercased()
        let settings = settingsModule(url)
        let utility = settings || (base(url) && module == "mypan")
        var runtime: [String: Any] = ["format":"catpaw-http"]
        let previous = row["ext"] as? [String: Any]
        if acceptsInit(url), origin.user == nil, origin.password == nil {
            // Reimporting a normalized manifest must not send the runtime
            // metadata itself or move a previous profile to another module.
            let input: Any?
            if previous?["format"] as? String == "catpaw-http" {
                input = previous?["initEndpoint"] as? String == url.absoluteString ? previous?["initExt"] : nil
            } else {
                input = row["ext"]
            }
            if let value = initValue(input) {
                runtime["initExt"] = value
                runtime["initEndpoint"] = url.absoluteString
            }
        }
        if let declared = row["vipFlags"] as? [String] ?? flags ?? previous?["vipFlags"] as? [String] {
            runtime["vipFlags"] = declared
        }
        var item: [String: Any] = [
            "key":key, "name":row["name"] as? String ?? key, "type":4, "api":url.absoluteString,
            "searchable":row["searchable"] ?? (utility ? 0 : 1), "ext":runtime, "catpawDeclared":true
        ]
        // Never attach arbitrary plugin extensions or copy credentials to local actions.
        for field in ["indexs", "hide"] { item[field] = row[field] }
        if settings {
            item["searchable"] = 0
        } else {
            for field in ["header", "headers"] { item[field] = row[field] }
        }
        return item
    }

    static func unique(_ rows: [[String: Any]]) -> [[String: Any]] {
        var sites = [[String: Any]]()
        var positions = [String: Int]()
        for row in rows {
            guard let id = row["key"] as? String else { continue }
            let key = ConfigurationImport.clean(id)
            guard !key.isEmpty else { continue }
            if let index = positions[key] {
                sites[index] = row
            } else {
                positions[key] = sites.count
                sites.append(row)
            }
        }
        return sites
    }

    static func sites(_ entries: [Any], origin: URL?, flags: [String]? = nil) throws -> [[String: Any]] {
        guard let origin else { throw SourceError.invalidConfiguration("请用猫爪服务的 /config 地址导入，才能连接相对路径。") }
        var sites = [[String: Any]]()
        for case let row as [String: Any] in entries {
            if let item = module(row, origin: origin, flags: flags) {
                sites.append(item)
                continue
            }
            // Preserve explicitly typed same-origin collectors. They use the
            // existing XML/JSON/T4 transports, never the CatPaw POST protocol.
            guard let type = Int(String(describing: row["type"] ?? "")), [0,1,4].contains(type),
                  let raw = row["api"] as? String, raw.hasPrefix("/") || raw.hasPrefix("./") || raw.contains("://"),
                  let url = try? ConfigurationImport.address(raw, relativeTo: origin),
                  SourceConfiguration.sameServer(url, as: origin), url.fragment == nil,
                  !url.path.contains("/spider/"), !raw.contains(".."), !raw.contains("\\"),
                  !["js","mjs","cjs","py","jar","dex","so","apk","zip","md5"].contains(url.pathExtension.lowercased())
            else { continue }
            var entry = row.filter { ["key","name","type","searchable","indexs","hide","header","headers"].contains($0.key) }
            entry["api"] = url.absoluteString
            entry["catpawDeclared"] = true
            sites.append(entry)
        }
        let result = unique(sites)
        guard !result.isEmpty else { throw SourceError.invalidConfiguration("未发现同一猫爪服务下的点播接口。") }
        return result
    }

    enum Variant { case standard, alternateDetail, homeVod, homeVideo }

    static func request(site: SourceSite, parameters: [String: String]?, variant: Variant = .standard) throws -> URLRequest {
        guard site.isCatPawServer, site.drivePanel == nil, let baseURL = URL(string: site.api),
              base(baseURL) || (site.isCatPawDeclared && declaredBase(baseURL)) else { throw SourceError.invalidURL }
        let route: String
        var body = [String: Any]()
        if let p = parameters {
            let page = max(Int(p["pg"] ?? "") ?? 1, 1)
            if let key = p["play"] {
                route = "play"
                body = ["id":key, "flag":p["flag"] ?? ""]
                if site.isCatPawDeclared {
                    body["vipFlags"] = [String]()
                    if case .object(let runtime) = site.ext, case .array(let flags) = runtime["vipFlags"] {
                        body["vipFlags"] = flags.compactMap(\.text)
                    }
                }
            } else if let id = p["ids"] {
                route = "detail"
                // Android's Node bridge takes one array of IDs. Older saved
                // HTTP modules used a scalar. Never split an opaque ID on ','.
                let array = site.isCatPawDeclared != (variant == .alternateDetail)
                if array { body["id"] = [id] } else { body["id"] = id }
            } else if let keyword = p["wd"] {
                route = "search"
                body = ["wd":keyword, "page":page, "quick":enabled(p["quick"])]
            } else if let category = p["t"] {
                route = "category"
                let filters = p["ext"].flatMap { Data(base64Encoded: $0) }
                    .flatMap { try? JSONDecoder().decode([String: String].self, from: $0) } ?? [:]
                body = ["id":category, "page":page, "filter":enabled(p["filter"] ?? "true"), "filters":filters]
            } else if variant == .homeVod || variant == .homeVideo {
                route = variant == .homeVod ? "homeVod" : "homeVideo"
            } else {
                route = "home"
                body["filter"] = enabled(p["filter"] ?? "true")
            }
        } else {
            route = "init"
            body["ext"] = initializationExtension(site)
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

    // Some servers expose the catalog without an init endpoint. Ignore only
    // transport HTTP 404, never an error in an HTTP 200 service envelope.
    static func initialize(_ site: SourceSite, read: (URLRequest) async throws -> Data) async throws -> Data? {
        let bytes: Data
        do { bytes = try await read(request(site: site, parameters: nil)) }
        catch SourceError.httpStatus(404) { return nil }
        try checkStatus(bytes)
        return bytes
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
