import Foundation

public struct CSPRoute: Codable, Sendable, Equatable {
    let api: String
    let name: String
    let target: SourceSite

    init(source: SourceSite, target: SourceSite) throws {
        guard source.supportsEndpointBinding, target.isCSPEndpoint else { throw SourceError.invalidURL }
        self.api = source.api
        self.name = source.name
        self.target = target
    }

    func resolved(_ site: SourceSite) -> SourceSite? {
        guard site.supportsEndpointBinding, api == site.api, name == site.name, target.isCSPEndpoint else { return nil }
        var replacement = target
        replacement.key = site.key
        replacement.name = site.name
        if site.isCatPawDeclared { replacement.catpawDeclared = true }
        if let hide = site.hide { replacement.hide = hide }
        if site.isIndexSource { replacement.indexs = site.indexs }
        replacement.searchable = .number(site.permitsSearch && target.permitsSearch ? 1 : 0)
        return replacement
    }
}

public extension SourceSite {
    var supportsEndpointBinding: Bool { isCSP || isCatPawModule }

    var isCSPEndpoint: Bool {
        guard [0,1,4].contains(type), canLoadCatalog, !isCompanion, !isWidgetFeed, !hasPythonPlan, localPython == nil,
              let url = URL(string: api), url.user == nil, url.password == nil, url.fragment == nil else { return false }
        return !isCatPawServer || CatPawAPI.base(url)
    }

    // WexAppV7 uses one Spider class for multiple unrelated services.
    // Match the declared config code before considering a display name.
    internal static let appV7Modules = [
        "appv7dsx":"appv7dashixiong", "appv7fz":"appv7fenzhu",
        "appv7zjdr":"appv7zhuijudaren", "appv7xyz":"appv7xiaoyouzi",
        "appv7mtq":"appv7mengtaiqi", "appv7xhr":"appv7xiaohuangren"
    ]

    internal var moduleKey: String? {
        if isCatPawServer, let url = URL(string: api), CatPawAPI.base(url) {
            let module = url.deletingLastPathComponent().lastPathComponent.lowercased()
            if module.hasPrefix("csp_") {
                var value = String(module.dropFirst(4))
                if value.hasSuffix("guard") { value.removeLast(5) }
                // This class serves multiple different catalogs. A class name alone
                // cannot identify which AppV7 config a server exposes.
                guard value != "wexappv7" else { return nil }
                return Self.directoryModule(Self.cspModule(value))
            }
            return Self.directoryModule(module)
        }
        if api.hasPrefix("catpaw:"), isCatPawDirectory || isCatPawModule {
            let module = String(api.dropFirst(7)).lowercased()
            return Self.appV7Modules[module] ?? module
        }
        guard isCSP else { return nil }
        var value = String(api.dropFirst(4)).lowercased()
        if value.hasSuffix("guard") { value.removeLast(5) }
        if value == "wexappv7" {
            if case .object(let fields) = ext, let code = fields["config"] {
                guard let value = code.text?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() else { return nil }
                return Self.appV7Modules[value]
            }
            let label = name.filter { $0.isLetter }
            let names = ["师兄":"dashixiong","粉猪":"fenzhu","追剧":"zhuijudaren","柚子":"xiaoyouzi","太奇":"mengtaiqi","黄人":"xiaohuangren"]
            guard let suffix = names.first(where: { label.hasPrefix($0.key) })?.value else { return nil }
            return "appv7" + suffix
        }
        return Self.directoryModule(Self.cspModule(value))
    }

    static func directoryModule(_ value: String) -> String {
        // A service may publish /spider/csp_AppV7DsxGuard/3 or the short
        // /spider/AppV7Dsx/3. Resolve only the six known config codes.
        if let canonical = appV7Modules[value] { return canonical }
        switch value {
        case "qiwei", "aiqwmkv": return "qwmkv"
        case "panku": return "pianku"
        case "123pan", "aipan1me": return "pan123ziyuan"
        default: return value
        }
    }

    internal static func cspModule(_ value: String) -> String {
        let names = [
            "newdouban":"douban","panconfig":"baseset","aipan1me":"pan123ziyuan",
            "wexaiduboku":"wexduboku","wexaiyueyue":"wexyueyue","wexaiyiys":"yiyingshi",
            "manjuaihema":"hema","duanjuaihaokan":"baiduduanju","bookyunting":"yunting",
            "manjuaihongguo":"manjuhongguo","manjuaihuolong":"manjuhuolong",
            "manjuaiqimao":"manjuqimao","manjuaixifan":"manjuxifan",
            "duanjuaiqimiao":"duanjuqimiao","duanjuaixingya":"duanjuxingya",
            "duanjuaiweiguan":"duanjuweiguan","animeaigongheguo":"animegongheguo",
            "animeaimodu":"animemodu","fakeai115share":"fake115share"
        ]
        if let name = names[value] { return name }
        for prefix in ["ainew","wexai","liveai","ai"] where value.hasPrefix(prefix) && value.count > prefix.count {
            return String(value.dropFirst(prefix.count))
        }
        return value
    }
}

public struct CSPMatch: Identifiable, Sendable {
    public let source: SourceSite
    public let target: SourceSite
    public var id: String { source.key }
}

public enum CSPRouting {
    public static func matches(sources: [SourceSite], targets: [SourceSite]) -> [CSPMatch] {
        let candidates = targets.filter(\.isCSPEndpoint)
        let keys = Dictionary(grouping: candidates, by: \.key)
        let modules = Dictionary(grouping: candidates.filter { $0.moduleKey != nil }, by: { $0.moduleKey ?? "" })
        let counts = Dictionary(grouping: sources.filter(\.supportsEndpointBinding), by: { $0.moduleKey ?? "" })
        var result = [CSPMatch]()
        for site in sources where site.supportsEndpointBinding {
            // An exact key/name match cannot disambiguate AppV7 services.
            let api = site.api.lowercased()
            let appV7 = api == "csp_wexappv7guard" || api == "csp_wexappv7" ||
                SourceSite.appV7Modules.values.contains(site.moduleKey ?? "")
            if let options = keys[site.key], options.count == 1, let remote = options.first,
               remote.name == site.name,
                !site.isCatPawModule || site.moduleKey == remote.moduleKey,
               !remote.isCatPawServer || !appV7 ||
                   (site.moduleKey != nil && site.moduleKey == remote.moduleKey) {
                result.append(CSPMatch(source: site, target: remote))
                continue
            }
            guard let key = site.moduleKey, !key.isEmpty, counts[key]?.count == 1,
                  let options = modules[key], options.count == 1, let remote = options.first else { continue }
            result.append(CSPMatch(source: site, target: remote))
        }
        let multiplicity = Dictionary(grouping: result, by: { $0.target.key })
        return result.filter { multiplicity[$0.target.key]?.count == 1 }
    }

    public static func direct(_ url: URL, type: Int, name: String) throws -> SourceSite {
        guard [0,1,4].contains(type), url.user == nil, url.password == nil, url.fragment == nil,
              url.host != nil, ["http","https"].contains(url.scheme?.lowercased() ?? ""),
              !["js","py","mjs","dex","jar","zip","apk","so","md5"].contains(url.pathExtension.lowercased()) else {
            throw SourceError.invalidConfiguration("请填写可访问的点播接口地址。")
        }
        var row: [String:Any] = ["api":url.absoluteString, "type":type, "name":name, "key":"endpoint"]
        if CatPawAPI.base(url) {
            row["type"] = 4
            row["ext"] = ["format":"catpaw-http"]
        }
        return try JSONDecoder().decode(SourceSite.self, from: JSONSerialization.data(withJSONObject: row))
    }
}

public extension ConfigurationDocument {
    func originalCSP() throws -> [SourceSite] {
        try SourceConfiguration.validated(data).sites.filter(\.supportsEndpointBinding)
    }

    func boundEndpoint(for site: SourceSite) -> SourceSite? {
        guard let route = cspRoutes?[site.key], route.resolved(site) != nil else { return nil }
        return route.target
    }

    mutating func bindCSP(_ matches: [CSPMatch]) throws {
        let originals = try originalCSP()
        let byKey = Dictionary(uniqueKeysWithValues: originals.map { ($0.key,$0) })
        var links = cspRoutes ?? [:]
        for match in matches {
            guard let source = byKey[match.source.key], source == match.source else {
                throw SourceError.invalidConfiguration("订阅已变更，请重新匹配。")
            }
            links[source.key] = try CSPRoute(source: source, target: match.target)
        }
        cspRoutes = links.isEmpty ? nil : links
    }

    mutating func bindCSP(_ source: SourceSite, to target: SourceSite?) throws {
        if let target { try bindCSP([CSPMatch(source:source, target:target)]) }
        else { cspRoutes?.removeValue(forKey: source.key) }
    }

    mutating func resetCSP() { cspRoutes = nil }
}

public extension ConfigurationCollection {
    // Match within each saved subscription. Never combine unrelated server keys
    // or silently pick one of several subscriptions with the same module.
    func savedEndpoints(for source: SourceSite) -> [(document: ConfigurationDocument, match: CSPMatch)] {
        guard source.needsPlugin, let active, let originals = try? active.originalCSP(),
              originals.contains(where: { $0.key == source.key && $0.api == source.api && $0.name == source.name })
        else { return [] }
        return documents.compactMap { document in
            guard document.id != active.id, let sites = try? document.configuration().sites,
                  let match = CSPRouting.matches(sources: originals, targets: sites).first(where: { $0.id == source.key })
            else { return nil }
            return (document, match)
        }
    }
}
