import Foundation
import CryptoKit

enum CatPawSite: String, CaseIterable, Sendable {
    case huajuan, wogg, duoduo, huban, muou, kuaiying, labi, pianku, jutou
    case pan123ziyuan, leijing, guanying, qwmkv, libvio, shayang, shandian

    case hanxiaoquan, guazi, gulu, wexduboku, wexyueyue, wencai, wexfengye4k, jianpian, pingguo, juzhi, juxiafan, yiyingshi, rebo, bobo

    case yidong4k, zhinan4k, woniu4k
    case appv7dashixiong, appv7fenzhu, appv7zhuijudaren, appv7xiaoyouzi, appv7mengtaiqi, appv7xiaohuangren

    var episodePages: Bool {
        switch self {
        case .appv7dashixiong, .appv7fenzhu, .appv7zhuijudaren, .appv7xiaoyouzi, .appv7mengtaiqi, .appv7xiaohuangren: return true
        case .qwmkv, .libvio, .pianku, .hanxiaoquan, .guazi, .gulu, .wexduboku, .wexyueyue, .wencai, .wexfengye4k, .jianpian, .pingguo, .juzhi, .juxiafan, .yiyingshi, .rebo, .bobo: return true
        default: return false
        }
    }

    var hasPublicCatalog: Bool { self == .qwmkv || self == .libvio }

    var webOnly: Bool {
        switch self {
        case .guanying, .qwmkv, .libvio, .shayang, .shandian: return true
        default: return false
        }
    }

    var label: String {
        switch self {
        case .yidong4k: return "逸动"
        case .zhinan4k: return "指南"
        case .woniu4k: return "蜗牛"
        case .appv7dashixiong: return "师兄"
        case .appv7fenzhu: return "粉猪"
        case .appv7zhuijudaren: return "追剧"
        case .appv7xiaoyouzi: return "柚子"
        case .appv7mengtaiqi: return "太奇"
        case .appv7xiaohuangren: return "黄人"
        case .hanxiaoquan: return "韩剧"
        case .guazi: return "瓜子"
        case .gulu: return "咕噜"
        case .wexduboku: return "独播"
        case .wexyueyue: return "闪电"
        case .wencai: return "文才"
        case .wexfengye4k: return "小枫"
        case .jianpian: return "贱片"
        case .pingguo: return "苹果"
        case .juzhi: return "橘汁"
        case .juxiafan: return "下饭"
        case .yiyingshi: return "伊影"
        case .rebo: return "热播"
        case .bobo: return "伯伯"
        case .huajuan: return "花卷"
        case .wogg: return "玩偶"
        case .duoduo: return "多多"
        case .huban: return "虎斑"
        case .muou: return "木偶"
        case .kuaiying: return "快影"
        case .labi: return "蜡笔"
        case .pianku: return "片库"
        case .jutou: return "剧透"
        case .pan123ziyuan: return "123 云盘分享"
        case .leijing: return "雷鲸"
        case .guanying: return "观影"
        case .qwmkv: return "七味"
        case .libvio: return "LIBVIO"
        case .shayang: return "沙洋"
        case .shandian: return "闪电"
        }
    }

    static func matching(_ api: String) -> Self? {
        let key = api.lowercased()
        for name in ["catpaw:", "csp_ainew", "csp_"] where key.hasPrefix(name) {
            var value = String(key.dropFirst(name.count))
            if value.hasSuffix("guard") { value.removeLast(5) }
            if value == "panku" { return .pianku }
            if ["aipan1me", "123pan"].contains(value) { return .pan123ziyuan }
            if ["aiqwmkv", "qiwei"].contains(value) { return .qwmkv }
            if let module = SourceSite.appV7Modules[value] { return Self(rawValue: module) }
            if let site = Self(rawValue: value) { return site }
            if value.hasPrefix("wexai"), let site = Self(rawValue: SourceSite.cspModule(value)), site.episodePages {
                return site
            }
        }
        return nil
    }
}

public extension SourceSite {
    // Index entries with no runnable implementation are not search targets.
    var isCatPawCatalog: Bool {
        if isCatPawServer {
            guard drivePanel == nil, let endpoint = URL(string: api) else { return false }
            return CatPawAPI.base(endpoint) || (isCatPawDeclared && CatPawAPI.declaredBase(endpoint))
        }
        return isDirectoryFeed || isCatPawDirectory
    }

    var isCatPawCandidate: Bool { catPawKind != nil && !canLoadCatalog && publicCSPHome == nil }
    var isCatPawDirectory: Bool {
        guard let kind = catPawKind, !catPawHomes.isEmpty else { return false }
        if !kind.webOnly { return true }
        guard kind.hasPublicCatalog, case .object(let fields) = ext else { return false }
        return fields["catpawCatalog"] == .bool(true)
    }
    var publicCSPHome: URL? { catPawKind?.webOnly == true && !isCatPawDirectory ? catPawHomes.first : nil }
    var cspBrowseHome: URL? { catPawHomes.first }
    var catPawHasEpisodes: Bool { isCatPawDirectory && catPawKind?.episodePages == true }

    internal var catPawKind: CatPawSite? {
        guard type == 3 else { return nil }
        if let known = CatPawSite.matching(api) { return known }
        guard isCSP, api.lowercased().hasPrefix("csp_wex"), let moduleKey,
              let kind = CatPawSite(rawValue: moduleKey), kind.episodePages else { return nil }
        return kind
    }

    internal var catPawHomes: [URL] {
        guard let kind = catPawKind, case .object(let fields) = ext else { return [] }
        let values: [JSONValue]
        if case .array(let homes) = fields["catpawHomes"] { values = homes }
        else if kind.episodePages || kind.webOnly { values = ["home", "baseUrl"].compactMap { fields[$0] } }
        else { return [] }
        return values.prefix(5).compactMap { value in
            guard let url = value.text.flatMap(HuBanCatalog.home), CatPawDirectory.external(url) else { return nil }
            return url
        }
    }
}

public struct CatPawDirectory: Codable, Sendable, Equatable {
    let homes: [String: [URL]]
    let hasCharts: Bool
    let hasDrives: Bool
    public static let currentSchema = 9
    var verifiedCatalogs: [String]? = nil
    public var schema: Int? = nil
    var feeds: [URL]? = nil
    var manifest: [CatPawManifest.Entry]? = nil
    var feedBindings: [String: URL]? = nil

    public static func recognizes(_ url: URL) -> Bool {
        let path = url.path.lowercased()
        return path.hasSuffix(".js.md5") || path.hasSuffix(".js") || path.hasSuffix(".cjs")
    }

    public static func sibling(for config: SourceConfiguration, origin: URL) -> URL? {
        let keys = Set(config.sites.compactMap { site -> CatPawSite? in
            guard site.api.lowercased().hasPrefix("csp_ainew"), !site.canLoadCatalog else { return nil }
            return site.catPawKind
        })
        guard keys.count >= 3, keys.contains(.huban), origin.pathExtension.lowercased() == "json",
              origin.query == nil, origin.fragment == nil, external(origin) else { return nil }
        return origin.deletingLastPathComponent().appendingPathComponent("cat").appendingPathComponent("index.js.md5")
    }

    static var driveSettings: [String: Any] {
        ["key":"catpaw.panconfig", "name":"配置中心", "type":3, "api":"csp_PanConfigGuard", "searchable":0]
    }

    public func configurationData() throws -> Data {
        var sites = [[String: Any]]()
        if hasCharts {
            sites.append(["key":"catpaw.douban","name":"豆瓣榜单","type":3,"api":"csp_Douban","searchable":0])
        }
        sites.append(contentsOf: feedEntries)
        for site in CatPawSite.allCases {
            guard let group = homes[site.rawValue], !group.isEmpty else { continue }
            let name = site.webOnly || (site.episodePages && site != .pianku) || site == .pan123ziyuan || site == .leijing ? site.label : site.label + "｜4K"
            var fields: [String: Any] = ["catpawHomes":group.map(\.absoluteString)]
            let verified = verifiedCatalogs?.contains(site.rawValue) == true
            if verified { fields["catpawCatalog"] = true }
            sites.append(["key":"catpaw." + site.rawValue,"name":name,"type":3,
                          "api":"catpaw:" + site.rawValue,"searchable":(site.webOnly && !verified) || site == .leijing ? 0 : 1,
                          "ext":fields])
        }
        if hasDrives {
            sites.append(Self.driveSettings)
            sites.append(["key":"catpaw.mypan","name":"我的网盘","type":3,"api":"csp_MyPanGuard","searchable":0])
        }
        let ordered = orderedSites(including: sites)
        return try JSONSerialization.data(withJSONObject: ["sites":ordered, "catpawSchema":Self.currentSchema], options: [.sortedKeys,.withoutEscapingSlashes])
    }

    func apply(to config: inout SourceConfiguration) {
        appendFeeds(to: &config)
        for i in config.sites.indices {
            let site = config.sites[i]
            guard let key = site.catPawKind, !site.canLoadCatalog,
                  let list = homes[key.rawValue], !list.isEmpty else { continue }
            var fields: [String: JSONValue] = [:]
            // WexAppV7 needs its config discriminator on subsequent lookups.
            if case .object(let original) = site.ext, let code = original["config"],
               let value = code.text, SourceSite.appV7Modules[value.lowercased()] != nil {
                fields["config"] = code
            }
            fields["catpawHomes"] = .array(list.map { .string($0.absoluteString) })
            if verifiedCatalogs?.contains(key.rawValue) == true { fields["catpawCatalog"] = .bool(true) }
            config.sites[i].ext = .object(fields)
            config.sites[i].header = nil
            config.sites[i].playUrl = nil
            config.sites[i].parsers = nil
        }
    }

    static func external(_ url: URL) -> Bool {
        guard let host = url.host?.lowercased(), host.contains("."), !host.hasSuffix("."),
              ["https","http"].contains(url.scheme?.lowercased() ?? ""),
              url.user == nil, url.password == nil, url.fragment == nil,
              !host.contains(":"), url.absoluteString.utf8.count <= 2048,
              ![".localhost",".local",".internal",".home.arpa"].contains(where: { host.hasSuffix($0) }) else { return false }
        let pieces = host.components(separatedBy: ".")
        if pieces.allSatisfy({ Int($0) != nil || $0.hasPrefix("0x") }) {
            let bytes = pieces.compactMap { UInt8($0) }
            guard bytes.count == 4, bytes.map({ String($0) }) == pieces else { return false }
            let a = bytes[0], b = bytes[1]
            return a > 0 && a != 10 && a != 127 && a < 224 && !(a == 169 && b == 254)
                && !(a == 192 && b == 168) && !(a == 172 && (16...31).contains(b))
                && !(a == 100 && (64...127).contains(b))
        }
        return host.range(of: #"^[a-z0-9.\-]+\.[a-z]{2,63}$"#, options: .regularExpression) != nil
            && !pieces.contains("")
    }

    static func digest(_ data: Data) -> String {
        Insecure.MD5.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    static func verified(_ script: Data, checksum: String) throws {
        let value = ConfigurationImport.clean(checksum).lowercased()
        guard value.range(of: #"^[a-f0-9]{32}$"#, options: .regularExpression) != nil else {
            throw SourceError.invalidConfiguration("猫源校验文件没有返回有效的 MD5，原配置已保留。")
        }
        guard digest(script) == value else {
            throw SourceError.invalidConfiguration("猫源内容与校验文件不匹配，请稍后更新。")
        }
    }

    private static func matches(_ pattern: String, in text: String, limit: Int = 1) -> [[String]] {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive) else { return [] }
        var results = [[String]]()
        regex.enumerateMatches(in: text, range: NSRange(text.startIndex..., in: text)) { hit, _, stop in
            guard let hit else { return }
            results.append((1..<hit.numberOfRanges).compactMap { index in
                Range(hit.range(at: index), in: text).map { String(text[$0]) }
            })
            if results.count >= limit { stop.pointee = true }
        }
        return results
    }

    typealias Reader = @Sendable (URL, Int) async throws -> Data

    public static func load(_ origin: URL, input: Data? = nil) async throws -> Self {
        try await resolve(origin, input: input) { url, limit in
            var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData,
                                     timeoutInterval: limit > 2_000_000 ? 22 : 8)
            request.httpShouldHandleCookies = false
            request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
            return try await FileLibrary.fetch(request, limit: limit)
        }
    }

    static func resolve(_ origin: URL, input: Data? = nil, read: Reader) async throws -> Self {
        func get(_ url: URL, _ limit: Int) async throws -> Data {
            try Task.checkCancellation()
            guard external(url) else { throw SourceError.invalidConfiguration("猫源目录包含受限的网络地址。") }
            let bytes = try await read(url, limit)
            try Task.checkCancellation()
            guard !bytes.isEmpty, bytes.count <= limit else {
                throw SourceError.invalidConfiguration("猫源文件为空或超过大小限制。")
            }
            return bytes
        }
        let maximum = 16 * 1024 * 1024
        let check = origin.path.lowercased().hasSuffix(".js.md5")
        let first: Data
        if let input { first = input }
        else { first = try await get(origin, check ? 256 : maximum) }
        var content = first
        if check {
            guard var parts = URLComponents(url: origin, resolvingAgainstBaseURL: true), first.count <= 256 else {
                throw SourceError.invalidConfiguration("猫源校验文件不正确。")
            }
            parts.percentEncodedPath = String(parts.percentEncodedPath.dropLast(4))
            guard let scriptURL = parts.url, SourceConfiguration.sameServer(scriptURL, as: origin) else { throw SourceError.invalidURL }
            content = try await get(scriptURL, maximum)
            try verified(content, checksum: String(decoding: first, as: UTF8.self))
        }
        guard content.count <= maximum else { throw SourceError.invalidConfiguration("猫源索引太大，暂时无法读取。") }
        let shell = String(decoding: content, as: UTF8.self)
        if shell.contains("catpaw"), shell.contains("module.exports"),
           let value = matches(#"\bCONFIG_URL\s*=\s*['"](https?://[^'"\s]{1,1600})['"]"#, in: shell).first?.first,
           let settings = URL(string: value) {
            let manifest: [String: Any]
            do {
                let bytes = try await get(settings, 128_000)
                guard let root = try JSONSerialization.jsonObject(with: bytes) as? [String: Any] else { throw SourceError.invalidURL }
                manifest = (root["catpaw"] as? [String: Any]) ?? root
            } catch {
                try Task.checkCancellation()
                guard let block = matches(#"\bFALLBACK\s*=\s*\{([^{}]{1,2400})\}"#, in: shell).first?.first,
                      let url = matches(#"\burl\s*:\s*['"](https?://[^'"\s]+)['"]"#, in: block).first?.first,
                      let md5 = matches(#"\bmd5\s*:\s*['"]([0-9a-f]{32})['"]"#, in: block).first?.first else {
                    throw SourceError.invalidConfiguration("已识别猫源，但更新清单暂时无法读取。")
                }
                manifest = ["url":url, "md5":md5]
            }
            guard let raw = manifest["url"] as? String, let url = URL(string: raw),
                  let md5 = manifest["md5"] as? String else {
                throw SourceError.invalidConfiguration("猫源清单缺少索引地址或校验值。")
            }
            if let size = manifest["size"] as? Int, size > maximum {
                throw SourceError.invalidConfiguration("猫源索引超过 16 MB。")
            }
            content = try await get(url, maximum)
            try verified(content, checksum: md5)
        }
        let script = String(decoding: content, as: UTF8.self)
        guard script.contains("/spider/") && script.contains("/config") else {
            throw SourceError.invalidConfiguration("这是脚本入口，未找到兼容的猫爪站点目录。可以导入服务端的 /config 地址。")
        }
        var groups = [String: [URL]]()
        func append(_ key: String, _ raw: String) {
            let name = key.lowercased()
            let identifier = name.hasPrefix("csp_") || name.hasPrefix("catpaw:") ? name : "catpaw:" + name
            guard let kind = CatPawSite.matching(identifier), let home = HuBanCatalog.home(raw), external(home) else { return }
            let id = kind.rawValue
            guard groups[id, default: []].count < 5, groups[id]?.contains(home) != true else { return }
            groups[id, default: []].append(home)
        }
        let pattern = #"['"](https?://[^'"\s/]{1,180}/[a-z0-9/_\-.]{0,240}ioswex\.txt)['"]"#
        let metadata = matches(pattern, in: script, limit: 12)
        var metadataURLs = Set<URL>()
        var hostLists = Set<URL>()
        for row in metadata {
            guard let raw = row.first, let index = URL(string: raw),
                  metadataURLs.count < 3, metadataURLs.insert(index).inserted else { continue }
            do {
                let bytes = try await get(index, 256_000)
                guard let info = try JSONSerialization.jsonObject(with: bytes) as? [String: Any],
                      let address = info["siteurl"] as? String, let url = URL(string: address, relativeTo: index)?.absoluteURL,
                      !hostLists.contains(url) else { continue }
                let hosts = try await get(url, 256_000)
                guard let data = try JSONSerialization.jsonObject(with: hosts) as? [String: Any] else { continue }
                hostLists.insert(url)
                for key in data.keys.sorted().prefix(2048) {
                    // Only read declared public home fields, never plugin URLs, login data or arbitrary keys.
                    let value = data[key]
                    if let row = value as? [String: Any] {
                        for field in ["home", "baseUrl", "defaultSite", "siteUrl", "url", "urls", "homes"] {
                            if let address = row[field] as? String { append(key, address) }
                            if let values = row[field] as? [Any] {
                                for case let address as String in values.prefix(5) { append(key, address) }
                            }
                        }
                    } else if let values = value as? [Any] {
                        for case let address as String in values.prefix(5) { append(key, address) }
                    } else if let address = value as? String { append(key, address) }
                }
            } catch { try Task.checkCancellation() }
        }
        let defaults = #"\bkey\s*:\s*['"]([a-z0-9_]{1,64})['"]\s*,\s*name\s*:\s*['"][^'"]{1,150}['"]\s*,\s*defaultSite\s*:\s*['"](https?://[^"'\s]{1,200})['"]"#
        for row in matches(defaults, in: script, limit: 48) where row.count == 2 { append(row[0], row[1]) }
        for (key, address) in declaredHomeDefaults(in: script) { append(key, address) }
        let feedPattern = #"['"](https://[a-z0-9.-]{3,180}/api\.php/provide/vod/?)['"]"#
        let candidates = matches(feedPattern, in: script, limit: 20).compactMap(\.first)
        try Task.checkCancellation()
        let registration = CatPawManifest.inspect(script)
        let manifest = registration.entries
        let declared = CatPawFeedBinding.candidates(in: script)
        let collectors: [String] = manifest.compactMap { entry in
            entry.isHidden ? nil : declared[entry.key.lowercased()]?.absoluteString
        }
        let feeds = try await discoverFeeds(collectors + candidates, read: read)
        try Task.checkCancellation()
        guard !groups.isEmpty || !feeds.isEmpty || !manifest.isEmpty else {
            throw SourceError.invalidConfiguration("已识别猫爪脚本，但未读到可用的公开站点地址。可以导入猫爪服务的 /config。")
        }
        let actions = Set(matches(#"(?:^|[,{])\s*(?:key|["']key["'])\s*:\s*["'](douban|mypan)["']\s*(?=[,}])"#,
                                  in: script, limit: 128).compactMap { $0.first?.lowercased() })
        let charts = manifest.isEmpty ? actions.contains("douban") : manifest.contains { $0.key.lowercased() == "douban" }
        let drives = manifest.isEmpty ? actions.contains("mypan") : manifest.contains { $0.key.lowercased() == "mypan" }
        // Keep the browser entry unless the declared host actually supplied a native catalogue.
        var verified = [String]()
        let htmlModule = CatPawSite.wexduboku.rawValue
        if groups[htmlModule] == nil, let home = registration.catalogHome {
            do {
                let catalog = HuBanCatalog(home: home, kind: .wexduboku, moduleRoutes: true)
                if let page = try catalog.request([:]).url {
                    let html = try await get(page, 2_000_000)
                    if try !catalog.decode(html, parameters: [:]).videos.isEmpty {
                        groups[htmlModule] = [home]
                        verified.append(htmlModule)
                    }
                }
            } catch { try Task.checkCancellation() }
        }
        for site in CatPawSite.allCases where site.hasPublicCatalog {
            guard let homes = groups[site.rawValue] else { continue }
            for home in homes.prefix(2) {
                do {
                    let html = try await get(home, 2_000_000)
                    let catalog = HuBanCatalog(home: home, kind: site)
                    guard try !catalog.decode(html, parameters: [:]).videos.isEmpty else { continue }
                    verified.append(site.rawValue)
                    groups[site.rawValue] = [home] + homes.filter { $0 != home }
                    break
                } catch { try Task.checkCancellation() }
            }
        }
        let bindings = declared.filter { feeds.contains($0.value) }
        return Self(homes: groups, hasCharts: charts, hasDrives: drives, verifiedCatalogs: verified,
                    schema: Self.currentSchema, feeds: feeds, manifest: manifest.isEmpty ? nil : manifest,
                    feedBindings: bindings.isEmpty ? nil : bindings)
    }
}
