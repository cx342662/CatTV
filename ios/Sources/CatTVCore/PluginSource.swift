import Foundation

public extension SourceConfiguration {
    static func sameServer(_ url: URL, as origin: URL) -> Bool {
        url.scheme?.lowercased() == origin.scheme?.lowercased() &&
        url.host?.lowercased() == origin.host?.lowercased() &&
        url.port == origin.port && url.user == nil && url.password == nil
    }

    func automaticChecks(origin: URL) -> [(site: SourceSite, url: URL)] {
        automaticGroups(origin: origin).compactMap { group in
            guard let site = group.sites.first else { return nil }
            return (site, group.url)
        }
    }

    // One subscription may have several plugins pointing at the same index.
    // Keep all claimants even when only one GET is needed for that index.
    func automaticGroups(origin: URL, original: SourceConfiguration? = nil) -> [CatalogIndex] {
        guard origin.host != nil else { return [] }
        var groups: [CatalogIndex] = []
        for site in sites where site.type == 3 && !site.canLoadCatalog && !site.nativePlugin && site.localAction == nil {
            // The directory overlay replaces ext with web homes. An
            // unverified home must not erase the declared index URL.
            let declared = site.publicCSPHome == nil ? nil : original?.sites.first {
                $0.key == site.key && $0.type == site.type && $0.api == site.api
            }
            for url in (declared ?? site).endpointCandidates(baseURL: origin) {
                guard Self.sameServer(url, as: origin), url.fragment == nil,
                      ["json", "xml", "txt"].contains(url.pathExtension.lowercased()) ||
                      url.path.lowercased().split(separator: "/").contains("api") else { continue }
                if let index = groups.firstIndex(where: { $0.url == url }) {
                    groups[index].sites.append(site)
                } else if groups.count < 4 {
                    groups.append(CatalogIndex(url: url, sites: [site]))
                }
            }
        }
        return groups
    }

}

public extension SourceSite {
    var pluginKind: String {
        guard type == 3 else { return "类型 \(type)" }
        if isCatPawModule { return "猫源模块" }
        switch URLComponents(string: api)?.path.lowercased().split(separator: ".").last {
        case "js", "mjs": return "JavaScript 脚本"
        case "py": return "Python 脚本"
        default: return api.lowercased().hasPrefix("csp_") ? "CSP 插件" : "Spider 插件"
        }
    }

    var pluginDiagnostic: String {
        let safe = api.range(of: #"^csp_[a-zA-Z0-9_]{1,50}$"#, options: .regularExpression) != nil
        let identifier = safe ? api : pluginKind
        let structure: String
        switch ext {
        case .object(let fields):
            let known = ["api", "url", "host", "baseUrl", "site", "class", "header"].filter { fields[$0] != nil }
            structure = known.isEmpty ? "对象" : "对象（\(known.joined(separator: "、"))）"
        case .string(let text):
            if let url = URL(string: text), ["http", "https"].contains(url.scheme?.lowercased() ?? "") {
                let suffix = url.pathExtension.lowercased()
                structure = ["js", "py", "json", "jar"].contains(suffix) ? "链接（.\(suffix)）" : "链接"
            } else { structure = "文本" }
        case .array: structure = "数组"
        default: structure = "无"
        }
        return "type=\(type) · \(identifier) · ext=\(structure)"
    }

    func endpointCandidates(baseURL: URL?) -> [URL] {
        guard type == 3 else { return [] }
        var candidates = [api]
        var extra = ext
        if case .string(let value) = extra, let json = try? JSONDecoder().decode(JSONValue.self, from: Data(value.utf8)), case .object = json {
            extra = json
        }
        switch extra {
        case .string(let value): candidates.append(value)
        case .object(let values):
            for key in ["api", "url", "baseUrl", "baseURL", "host"] {
                if let value = values[key]?.text { candidates.append(value) }
            }
        default: break
        }
        var seen = Set<URL>()
        return candidates.compactMap { candidate in
            let value = ConfigurationImport.clean(candidate)
            guard value.hasPrefix("/") || value.hasPrefix("./") || value.hasPrefix("../") || value.lowercased().hasPrefix("https://") || value.lowercased().hasPrefix("http://"),
                  let url = try? ConfigurationImport.address(value, relativeTo: baseURL),
                  url.user == nil, url.password == nil, url != baseURL,
                  !["js", "mjs", "py", "jar", "dex", "so", "apk", "zip"].contains(url.pathExtension.lowercased()),
                  seen.insert(url).inserted else { return nil }
            return url
        }
    }

    static func inferredType(_ url: URL) -> Int? {
        let path = url.path.lowercased()
        let params = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        if path.range(of: #"/at/xml(?:/|$)"#, options: .regularExpression) != nil ||
            params.contains(where: { $0.name.lowercased() == "at" && $0.value?.lowercased() == "xml" }) { return 0 }
        if path.range(of: #"(?:^|/)(?:t4|catvod)(?:\.php)?(?:/|$)"#, options: .regularExpression) != nil { return 4 }
        if path.range(of: #"(?:^|/)(?:api\.php/)?provide/vod(?:/|$)"#, options: .regularExpression) != nil { return 1 }
        return nil
    }

    func directCatalog(baseURL: URL?) -> SourceSite? {
        guard !htmlRuleSource else { return nil }
        // An explicit relative API belongs to this subscription's server. A CSP
        // class name or a protocol-relative link to another host is not an API.
        let directURL: URL? = {
            guard let url = try? ConfigurationImport.address(api, relativeTo: baseURL),
                  url.user == nil, url.password == nil else { return nil }
            if URL(string: api)?.scheme != nil { return url }
            guard let baseURL, SourceConfiguration.sameServer(url, as: baseURL),
                  api.hasPrefix("/") || api.hasPrefix("./") || api.hasPrefix("../") else { return nil }
            return url
        }()
        let key = api.lowercased()
        let known = ["csp_t4", "csp_t4guard", "csp_catvod", "csp_caiji", "csp_diyvod", "csp_diyvodguard"].contains(key)
        var options = ext
        if case .string(let text) = ext, text.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{") {
            options = try? JSONDecoder().decode(JSONValue.self, from: Data(text.utf8))
        }
        for candidate in endpointCandidates(baseURL: baseURL) {
            var raw: String?
            var declared: Int?
            if case .object(let fields) = options {
                raw = fields["api"]?.text ?? (known ? fields["url"]?.text : nil)
                declared = fields["type"]?.text.flatMap(Int.init)
            } else if case .string(let text) = options, known { raw = text }
            let explicit = raw.flatMap { try? ConfigurationImport.address($0, relativeTo: baseURL) } == candidate
            let inferred = Self.inferredType(candidate)
            if CatPawAPI.base(candidate),
               let native = try? CSPRouting.direct(candidate, type: 4, name: name) {
                // Some CSP subscriptions put the complete HTTP module in
                // ext.url/baseUrl or the ext string. Require the same service
                // and a matching module for these otherwise ambiguous fields.
                let matchingModule = supportsEndpointBinding && moduleKey != nil && moduleKey == native.moduleKey
                    && baseURL.map { SourceConfiguration.sameServer(candidate, as: $0) } == true
                guard directURL == candidate || explicit || known || matchingModule else { continue }
                var resolved = native
                resolved.key = self.key
                resolved.searchable = self.searchable
                if directURL == candidate {
                    resolved.header = header
                } else if baseURL.map({ SourceConfiguration.sameServer(candidate, as: $0) }) == true {
                    // A plugin's private fields are not credentials for its HTTP replacement.
                    resolved.header = header?.filter { MediaPolicy.transferable.contains($0.key.lowercased()) }
                }
                return resolved
            }
            let type: Int
            let supportedType = declared.flatMap { [0, 1, 4].contains($0) ? $0 : nil }
            if explicit && (known || supportedType != nil) {
                type = key.hasPrefix("csp_t4") || key == "csp_catvod" ? 4 : (supportedType ?? inferred ?? 1)
            } else if let inferred, inferred != 4 || directURL == candidate {
                type = inferred
            } else {
                continue
            }
            var native = self
            native.type = type
            if directURL != candidate { native.header = nil; native.ext = nil }
            native.api = candidate.absoluteString
            return native
        }
        return nil
    }
}
