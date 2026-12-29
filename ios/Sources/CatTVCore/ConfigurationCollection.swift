import Foundation

public struct ConfigurationDocument: Codable, Identifiable, Equatable, Sendable {
    public let id: UUID
    public var name: String
    public var origin: URL?
    public var data: Data
    private var huBanHomes: [String: URL]?
    public var catPawDirectory: CatPawDirectory?
    var cspRoutes: [String: CSPRoute]?
    var pythonBindings: [String: PythonBinding]?
    public internal(set) var localPython: LocalPythonReference?
    public init(id: UUID = UUID(), name: String, origin: URL?, data: Data) throws {
        _ = try SourceConfiguration.decode(data, baseURL: origin)
        self.id = id; self.name = name; self.origin = origin; self.data = data
    }
    public func configuration() throws -> SourceConfiguration {
        var config = try SourceConfiguration.decode(data, baseURL: origin)
        if let reference = localPython {
            guard origin == nil, reference.id == id, config.sites.count == 1,
                  data == (try Self.localPythonData(name: name, reference: reference)) else {
                throw SourceError.invalidConfiguration("本地 PY 引用与所选配置不一致。")
            }
            config.sites[0].localPython = reference
            config.sites[0].catPawScope = id
            return config
        }
        if let huBanHomes {
            for i in config.sites.indices where config.sites[i].isHuBan {
                if let home = huBanHomes[config.sites[i].key] {
                    config.sites[i] = try config.sites[i].withHuBanHome(home)
                }
            }
        }
        let declared = config.sites.filter(\.isCatPawServer)
        if let routes = cspRoutes {
            for i in config.sites.indices {
                let site = config.sites[i]
                if let resolved = routes[site.key]?.resolved(site) { config.sites[i] = resolved }
            }
        }
        // Only use an explicitly listed, unique HTTP module in this same
        // subscription. Never guess an endpoint or pair unrelated saved accounts.
        if !declared.isEmpty, let origin, let host = origin.host, !host.isEmpty {
            let targets = declared.filter {
                guard let endpoint = URL(string: $0.api) else { return false }
                return SourceConfiguration.sameServer(endpoint, as: origin)
            }
            let pending = config.sites.filter(\.needsPlugin)
            for match in CSPRouting.matches(sources: pending, targets: targets) {
                guard let module = match.source.moduleKey, module == match.target.moduleKey,
                      let index = config.sites.firstIndex(where: { $0.key == match.source.key }),
                      let route = try? CSPRoute(source: match.source, target: match.target),
                      let resolved = route.resolved(match.source) else { continue }
                config.sites[index] = resolved
            }
        }
        // A declared module can supply /play and its own session. Only use a
        // public HTML directory for entries still unresolved after routing.
        catPawDirectory?.apply(to: &config)
        // A CatPaw /config (or an older saved index) can declare only MyPan.
        // Restore the local action without rewriting the subscription or its IDs.
        if let i = config.sites.firstIndex(where: { $0.drivePanel == .files }),
           config.sites.contains(where: { $0.isCatPawCatalog || $0.publicCSPHome != nil }),
           !config.sites.contains(where: { $0.drivePanel == .configuration || $0.key == "catpaw.panconfig" }) {
            let action = try JSONSerialization.data(withJSONObject: CatPawDirectory.driveSettings)
            config.sites.insert(try JSONDecoder().decode(SourceSite.self, from: action), at: i)
        }
        for index in config.sites.indices {
            let original = config.sites[index]
            if let bound = pythonBindings?[original.key]?.resolve(original, origin: origin) {
                config.sites[index] = bound
            }
            config.sites[index].catPawScope = id
        }
        return config
    }

    public mutating func retainHomeBindings(from previous: ConfigurationDocument) throws {
        guard previous.id == id, previous.origin == origin else { return }
        if let bindings = previous.pythonBindings {
            let fresh = try SourceConfiguration.decode(data, baseURL: origin)
            let kept = bindings.filter { key, binding in
                guard let site = fresh.sites.first(where: { $0.key == key }) else { return false }
                return binding.resolve(site, origin: origin) != nil
            }
            pythonBindings = kept.isEmpty ? nil : kept
        }
        if let routes = previous.cspRoutes {
            let oldSites = try previous.originalCSP()
            let fresh = try originalCSP()
            let keep = routes.filter { key, route in
                guard let current = fresh.first(where: { $0.key == key }),
                      oldSites.contains(where: { $0.key == key && $0.api == current.api && $0.ext == current.ext })
                else { return false }
                return route.resolved(current) != nil
            }
            cspRoutes = keep.isEmpty ? nil : keep
        }
        if let directory = previous.catPawDirectory, let origin,
           CatPawDirectory.sibling(for: try SourceConfiguration.decode(data, baseURL: origin), origin: origin) != nil {
            catPawDirectory = directory
        }
        guard let homes = previous.huBanHomes else { return }
        let old = try SourceConfiguration.decode(previous.data, baseURL: origin)
        let fresh = try SourceConfiguration.decode(data, baseURL: origin)
        var valid: [String: URL] = [:]
        for site in fresh.sites where site.isHuBan {
            if let home = homes[site.key], old.sites.contains(where: {
                $0.key == site.key && $0.isHuBan && $0.api == site.api && $0.huBanHome == site.huBanHome
            }) {
                valid[site.key] = home
            }
        }
        huBanHomes = valid.isEmpty ? nil : valid
    }

    public mutating func bindHuBan(_ home: URL?, key: String) throws {
        let config = try SourceConfiguration.decode(data, baseURL: origin)
        guard let site = config.sites.first(where: { $0.key == key }), site.isHuBan else {
            throw SourceError.invalidConfiguration("请先选择对应的虎斑站点。")
        }
        var bindings = huBanHomes ?? [:]
        if let home { bindings[key] = try site.withHuBanHome(home).huBanHome }
        else { bindings.removeValue(forKey: key) }
        huBanHomes = bindings.isEmpty ? nil : bindings
    }
}
public struct ConfigurationCollection: Codable, Equatable, Sendable {
    public private(set) var documents: [ConfigurationDocument] = []
    public private(set) var activeID: UUID?
    public private(set) var sourceKeys: [String: String] = [:]
    public init() {}
    public var active: ConfigurationDocument? { documents.first { $0.id == activeID } }
    public mutating func upsert(_ document: ConfigurationDocument) throws {
        _ = try document.configuration()
        if let index = documents.firstIndex(where: { $0.id == document.id }) { documents[index] = document }
        else { documents.append(document) }
        activeID = document.id
    }
    public mutating func activate(_ id: UUID) throws {
        guard let document = documents.first(where: { $0.id == id }) else { throw SourceError.invalidConfiguration("配置不存在") }
        _ = try document.configuration()
        activeID = id
    }
    public mutating func remove(_ id: UUID) {
        documents.removeAll { $0.id == id }
        sourceKeys.removeValue(forKey: id.uuidString)
        if activeID == id { activeID = documents.first?.id }
    }
    public mutating func selectSource(_ key: String) throws {
        guard let active, try active.configuration().sites.contains(where: { $0.key == key }) else { throw SourceError.invalidConfiguration("影视源不存在") }
        sourceKeys[active.id.uuidString] = key
    }
}
