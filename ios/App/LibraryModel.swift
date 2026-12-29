import SwiftUI
import CatTVCore

@MainActor
final class LibraryModel: ObservableObject {
    @Published private(set) var configuration: SourceConfiguration?
    @Published private(set) var site: SourceSite?
    @Published private(set) var videos: [Video] = []
    @Published private(set) var categories: [VideoCategory] = []
    @Published private(set) var categoryPosters: [String: [String]] = [:]
    @Published private(set) var filters: [String: [CatalogFilter]] = [:]
    @Published private(set) var showingHome = true
    @Published private(set) var query = CatalogQuery()
    @Published private(set) var canLoadMore = false
    @Published private(set) var busy = false
    @Published private(set) var importing = false
    @Published private(set) var collection = ConfigurationCollection() {
        didSet {
            if oldValue.active != collection.active {
                catalogGeneration = UUID()
                if let ref = oldValue.active?.localPython, ref != collection.active?.localPython {
                    LocalPythonRuntime.shared.discard(ref)
                }
            }
        }
    }
    private(set) var catalogGeneration = UUID()
    private var browsingRevision = UUID()
    @Published var error: String?
    @Published var configurationURL = ""
    @Published private(set) var companionProfile: String?
    @Published private(set) var updatingCatPaw = false
    @Published private(set) var catPawStatus: String?
    @Published private(set) var catPawRefreshFailed = false
    private let readDirectory: @Sendable (URL) async throws -> CatPawDirectory
    private var catPawDocument: ConfigurationDocument?
    private var catPawTask: Task<Void, Never>?
    // Verified subscription endpoints are transient. Never write credentials,
    // derived sites or an automatically selected endpoint to a saved document.
    private var indexDocument: ConfigurationDocument?
    // Live playlists from a verified nested index belong to that document only.
    // Their relative URLs must be based on the index, not the top-level JSON.
    private var indexedLive: (definitions: [JSONValue], origin: URL)?
    var liveIndexOrigin: URL? { indexedLive?.origin }
    private var indexTask: Task<Void, Never>?
    private var verifiedSites: [String: (source: SourceSite, target: SourceSite)] = [:]
    private var paired: PairedCatalog? {
        didSet { catalogGeneration = UUID() }
    }
    private var activeIsPaired: Bool {
        guard let paired else { return false }
        return paired.document == collection.active
    }
    @Published private(set) var catPawSettings: CatPawSettingsAvailability = .unavailable
    var stationSettingsURL: URL? {
        if case let .web(url) = catPawSettings { return url }
        return nil
    }
    var showsCatPawSettings: Bool { !activeIsPaired && catPawSettings != .unavailable }
    var pairedCount: Int {
        guard let paired, paired.document == collection.active else { return 0 }
        return paired.linkedKeys.count
    }
    private func activeSources(_ document: ConfigurationDocument?) throws -> SourceConfiguration? {
        if let paired, document == paired.document { return paired.configuration }
        return try document?.configuration()
    }
    @Published private(set) var subscriptionChoices: [SubscriptionChoice] = []
    @Published private(set) var importMessage: String?
    @Published var pythonReview: PythonReview?
    @Published private var pythonClient: PythonClientRequired?
    var pythonAlternative: SourceSite? {
        guard !activeIsPaired, let pythonClient else { return nil }
        return pythonClient.alternative(in: configuration?.sites ?? [])
    }
    @Published private(set) var catalogFailure: String?
    @Published var pluginToInspect: SourceSite?
    private let configurations = ConfigurationRepository.subscriptions()
    private let catalog: CatalogRepository

    // Use the same active site keys and session for home, global search,
    // details and /play. Other saved subscriptions stay on disk.
    var usesCatPaw: Bool {
        !activeIsPaired && (updatingCatPaw || configuration?.sites.contains {
            $0.isCatPawDeclared || $0.isCatPawCatalog || $0.publicCSPHome != nil
        } == true)
    }

    var usesPython: Bool {
        !activeIsPaired && configuration?.sites.contains(where: \.isPythonSource) == true
    }

    var focusedSources: Bool {
        if usesCatPaw { return true }
        guard usesPython, let sites = configuration?.sites else { return false }
        return sites.contains(where: \.isPythonCatalog) || !sites.contains(where: \.canLoadCatalog)
    }

    var focusName: String {
        if usesCatPaw { return usesPython ? "猫源和 PY" : "猫源" }
        return "PY"
    }

    private var focusedSearchSites: [SourceSite] {
        (configuration?.sites ?? []).filter {
            ($0.isCatPawDeclared || $0.isCatPawCatalog || $0.isPythonCatalog) && $0.canFindEpisodes
        }
    }

    func featureSources() -> [SourceSite] {
        if focusedSources { return focusedSearchSites }
        var result: [SourceSite] = []
        var seen = Set<String>()
        for document in collection.documents {
            guard let config = document.id == collection.activeID ? configuration : (try? document.configuration()) else { continue }
            for var site in config.sites where (site.canLoadCatalog && !site.isWidgetFeed) || site.platform == .series {
                if site.platform == .series { site.searchable = .number(1) }
                guard site.permitsSearch, !site.isIndexSource,
                      seen.insert(site.api + "\n" + site.key).inserted else { continue }
                site.key = document.id.uuidString + "/" + site.key
                site.name = document.name + " · " + site.name
                result.append(site)
            }
        }
        return result
    }
    var automaticFeatureSources: [SourceSite] {
        let candidates = focusedSources ? focusedSearchSites : (configuration?.sites ?? []).filter(\.canFindEpisodes)
        return SearchScope.filtered(candidates).sorted { first, second in
            let rank: (SourceSite) -> Int = { site in
                if site.isCatPawServer { return -3 }
                if site.isDirectoryFeed { return -2 }
                if site.catPawHasEpisodes { return -1 }
                if site.isCompanion { return 2 }
                if site.isCatPawDirectory || site.isHuBan { return 3 }
                return site.platform == .series ? 1 : 0
            }
            return rank(first) < rank(second)
        }
    }
    func matchTargets(episodesOnly: Bool, excluding key: String? = nil) -> [SourceSite] {
        automaticFeatureSources.filter { site in
            // Directory pages can carry both SID/NID episodes and drive links.
            site.key != key && (!episodesOnly || site.isCatPawDirectory || !site.isHuBan)
        }
    }
    func sameSubscription(as document: ConfigurationDocument?, companion: String?) -> Bool {
        let current = collection.active
        guard companion == companionProfile, current?.id == document?.id,
              current?.origin == document?.origin else { return false }
        // A standalone CatPaw refresh rewrites the cached manifest itself.
        if current?.data == document?.data { return true }
        guard let origin = current?.origin else { return false }
        return CatPawDirectory.recognizes(origin)
    }

    func makeSearch() -> CatalogSearch { CatalogSearch(repository: catalog) }

    func matchingSources(_ video: Video, episodesOnly: Bool = false, excluding key: String? = nil,
                         onResult: (@MainActor @Sendable (SearchSourceResult) -> Void)? = nil) async throws -> [SearchSourceResult] {
        let generation = catalogGeneration
        let pending = indexTask
        let sources = matchTargets(episodesOnly: episodesOnly, excluding: key)
        let search = makeSearch()
        let publish: @MainActor @Sendable (SearchSourceResult) -> Void = { [weak self] result in
            guard self?.catalogGeneration == generation, !Task.isCancelled else { return }
            onResult?(result)
        }
        var results = try await search.search(sites: sources, keyword: video.name,
            concurrency: 5, verifying: video, onResult: publish)
        if let pending {
            // Stream existing results first, then include endpoints verified
            // during this search without sending the original query twice.
            await pending.value
            try Task.checkCancellation()
            guard catalogGeneration == generation else { throw CancellationError() }
            let queried = Set(sources.map(\.key))
            let added = matchTargets(episodesOnly: episodesOnly, excluding: key).filter {
                verifiedSites[$0.key]?.target == $0 && !queried.contains($0.key)
            }
            if !added.isEmpty {
                let more = try await search.search(sites: added, keyword: video.name,
                    concurrency: 5, verifying: video, onResult: publish)
                results.append(contentsOf: more)
            }
        }
        guard catalogGeneration == generation else { throw CancellationError() }
        return results.filter { !$0.videos.isEmpty }
    }
    var searchSites: [SourceSite] {
        if focusedSources { return focusedSearchSites }
        var result = configuration?.sites.filter(\.canLoadCatalog) ?? []
        if var series = configuration?.sites.first(where: { $0.platform == .series }) {
            series.searchable = .number(1)
            result.append(series)
        }
        if let bili = configuration?.sites.first(where: { $0.biliCategories != nil && $0.permitsSearch }) { result.append(bili) }
        if var chart = configuration?.sites.first(where: \.isDouban) {
            chart.searchable = .number(1)
            chart.name = "豆瓣榜单（匹配播放站点）"
            result.append(chart)
        }
        return result
    }
    private var requestTask: Task<Void, Never>?
    private var requestID = UUID()
    private let storage: URL
    init(storage: URL = URL.applicationSupportDirectory.appendingPathComponent("CatTV/configurations.json"), catalog: CatalogRepository = CatalogRepository(),
         readDirectory: @escaping @Sendable (URL) async throws -> CatPawDirectory = { try await CatPawDirectory.load($0) }) {
        self.readDirectory = readDirectory
        self.catalog = catalog
        self.storage = storage
        do {
            if FileManager.default.fileExists(atPath: storage.path) {
                collection = try JSONDecoder().decode(ConfigurationCollection.self, from: Data(contentsOf: storage))
                try restoreActive()
            } else {
                let legacy = storage.deletingLastPathComponent().appendingPathComponent("configuration.json")
                if FileManager.default.fileExists(atPath: legacy.path) {
                    let document = try ConfigurationDocument(name: "已有配置", origin: nil, data: Data(contentsOf: legacy))
                    var migrated = collection
                    try migrated.upsert(document)
                    try persist(migrated)
                }
            }
        } catch { self.error = "本地配置读取失败：\(error.localizedDescription)" }
    }
    func importConfiguration(reviewLocal: Bool = false) async {
        guard !importing else { return }
        pythonClient = nil
        let field = configurationURL
        let input = ConfigurationImport.clean(field)
        subscriptionChoices = []
        importMessage = nil
        importing = true
        defer { importing = false }
        do {
            if input.hasPrefix("cattv-pair://") {
                configurationURL = ""
                let original = collection.active
                let offer = try await CompanionLink.shared.prepare(input)
                try Task.checkCancellation()
                guard original == collection.active else { throw SourceError.invalidConfiguration("配置已切换，请重新扫码。") }
                try installCompanion(offer)
            } else {
                try await accept(inputField: field, reviewLocal: reviewLocal) {
                    if input.hasPrefix("{") || input.hasPrefix("[") || ConfigurationImport.recognizesPythonText(input) {
                        return ("粘贴的配置", nil, Data(field.utf8))
                    }
                    let url = try ConfigurationImport.address(input)
                    return (url.host ?? "配置", url, nil)
                }
            }
        } catch let review as PythonReview {
            pythonReview = review
        } catch is CancellationError {} catch { reportImportFailure(error) }
    }
    var cspSources: [SourceSite] {
        guard let document = collection.active else { return [] }
        return (try? document.originalCSP()) ?? []
    }

    func cspMatches(targets: [SourceSite], includeNative: Bool) -> [CSPMatch] {
        let needed = Set((configuration?.sites ?? []).filter(\.needsPlugin).map(\.key))
        return CSPRouting.matches(sources: cspSources, targets: targets)
            .filter { includeNative || needed.contains($0.id) }
    }

    func loadCSPList(_ input: String) async throws -> [SourceSite] {
        let url = try ConfigurationImport.address(input)
        guard url.user == nil, url.password == nil, url.fragment == nil,
              !CatPawDirectory.recognizes(url) else {
            throw SourceError.invalidConfiguration("请填写点播配置地址或猫爪服务的 /config 地址。")
        }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpShouldHandleCookies = false
        let bytes = try await FileLibrary.fetch(request)
        let list = try ConfigurationImport.prepare(bytes, origin: url)
        let sites = try SourceConfiguration.decode(list.data, baseURL: url).sites.filter(\.isCSPEndpoint)
        guard !sites.isEmpty else { throw SourceError.invalidConfiguration("未找到兼容的点播接口。") }
        return sites
    }

    func changeCSP(_ edit: (inout ConfigurationDocument) throws -> Void) throws {
        guard var document = collection.active, pairedCount == 0, !updatingCatPaw, !importing else {
            throw SourceError.invalidConfiguration("请等待配置更新完成，并在断开助手后修改接口。")
        }
        try edit(&document)
        let previous = site
        var next = collection
        try next.upsert(document)
        try persist(next)
        if site != previous || site == nil { resetAndLoad() }
    }

    func pairCurrentSubscription(code: String, requiring key: String? = nil, all: Bool = false) async throws {
        guard !importing, let document = collection.active, ConfigurationImport.clean(code).hasPrefix("cattv-pair://") else {
            throw SourceError.invalidConfiguration("请扫描 CatTV 连接助手显示的配对码。")
        }
        importing = true
        defer { importing = false }
        let offer = try await CompanionLink.shared.prepare(ConfigurationImport.clean(code))
        try Task.checkCancellation()
        let directory = try SourceConfiguration.decode(offer.configuration)
        guard document == collection.active,
              let routes = try PairedCatalog(document: document, directory: directory, profile: offer.profile,
                                             scope: all ? .all : .missing),
              key.map({ routes.linkedKeys.contains($0) }) ?? true else {
            throw SourceError.invalidConfiguration("没有匹配到所需站点。请核对两端的订阅，当前配置已保留。")
        }
        paired = routes
        CompanionLink.shared.install(offer)
        companionProfile = offer.profile
        configuration = routes.configuration
        let previous = site
        restoreSource()
        if previous != site || previous == nil { resetAndLoad() }
        importMessage = "已为当前配置连接 \(pairedCount) 个插件站点。"
    }
    func installCompanion(_ offer: CompanionLink.Offer) throws {
        let directory = try SourceConfiguration.decode(offer.configuration)
        if let document = collection.active,
           let routes = try PairedCatalog(document: document, directory: directory, profile: offer.profile, scope: .missing) {
            paired = routes
            CompanionLink.shared.install(offer)
            companionProfile = offer.profile
            configuration = routes.configuration
            restoreSource()
            resetAndLoad()
            importMessage = "已匹配原配置 · \(pairedCount) 个站点通过助手连接，其他入口和直播保持不变。可在影视源列表检查返回内容。"
            return
        }
        let existing = collection.documents.first { document in
            (try? document.configuration().sites.first?.companionProfile) == offer.profile
        }
        let document = try ConfigurationDocument(id: existing?.id ?? UUID(), name: existing?.name ?? "安卓插件助手", origin: nil, data: offer.configuration)
        var next = collection
        try next.upsert(document)
        if next.sourceKeys[document.id.uuidString] == nil,
           let site = try document.configuration().sites.first(where: { $0.searchable?.text != "0" }) {
            try next.selectSource(site.key)
        }
        try persist(next)
        paired = nil
        CompanionLink.shared.install(offer)
        companionProfile = offer.profile
        restoreSource()
        resetAndLoad()
        importMessage = "已连接 · 助手列出 \(offer.count) 个站点。实际内容取决于插件和登录状态，退出应用后需重新扫码。"
    }
    func disconnectCompanion() {
        let affected = pairedCount > 0 || configuration?.sites.first?.isCompanion == true
        CompanionLink.shared.install(nil)
        companionProfile = nil
        paired = nil
        if affected {
            do {
                try restoreActive()
                resetAndLoad()
            } catch { self.error = error.localizedDescription }
        }
        importMessage = "助手已断开，重新扫码可恢复连接。"
    }
    private func reportImportFailure(_ error: Error) {
        let message = "导入失败：\(ConfigurationImport.errorMessage(error))"
        importMessage = message
        if let requirement = error as? PythonClientRequired {
            pythonClient = requirement
            if pythonAlternative == nil {
                importMessage = message + "\n当前订阅没有唯一且支持选集的对应猫源。"
                self.error = message
            }
            return
        }
        self.error = message
    }

    // A dynamic PY file cannot authorize requests. Only on explicit
    // selection, load the already configured site's ordinary home session.
    // Do not send the script, persist an alias, or overwrite the subscription.
    func openPythonAlternative(_ candidate: SourceSite) async throws {
        guard !importing, !updatingCatPaw, candidate == pythonAlternative else {
            throw SourceError.invalidConfiguration("当前站源已变化，请重新选择。")
        }
        let snapshot = collection
        let generation = catalogGeneration
        let revision = browsingRevision
        guard let original = snapshot.active,
              try original.configuration().sites.contains(candidate) else {
            throw SourceError.invalidConfiguration("原订阅没有此猫源，未改变当前选择。")
        }
        try Task.checkCancellation()
        importing = true
        defer { importing = false }
        let home = try await catalog.request(site: candidate, query: CatalogQuery())
        try Task.checkCancellation()
        guard snapshot == collection, generation == catalogGeneration, revision == browsingRevision,
              !updatingCatPaw, candidate == pythonAlternative else {
            throw SourceError.invalidConfiguration("站点已切换，未改变当前选择。")
        }
        guard !home.videos.isEmpty || home.categories.contains(where: { !$0.id.isEmpty }) else {
            throw SourceError.invalidConfiguration("猫源未返回影片或分类，原配置已保留。")
        }
        var next = snapshot
        try next.selectSource(candidate.key)
        try persist(next)
        browsingRevision = UUID()
        showingHome = true
        categories = []
        filters = [:]
        query = CatalogQuery()
        fetch(append: false, validatedHome: home)
        importMessage = "已打开原订阅中的「\(candidate.name)」。本次未导入或运行 PY。"
    }
    func saveEditor(id: UUID?, name: String, origin: String, text: String, reviewLocal: Bool = false) async throws {
        guard !importing else { throw SourceError.invalidConfiguration("正在导入其他配置，请稍后再保存。") }
        importing = true
        defer { importing = false }
        try await accept(editing: id, manual: true, reviewLocal: reviewLocal && id == nil) {
            try ConfigurationImport.editorInput(name: name, origin: origin, text: text)
        }
    }

    // Reading a file, inspecting a large paste and compiling a static PY
    // plan can be expensive. Keep all three off the UI actor. Only commit
    // the result if it still belongs to the same selection and editor.
    private func accept(editing: UUID? = nil, manual: Bool = false, inputField: String? = nil, reviewLocal: Bool = false,
                        read: @escaping @Sendable () throws -> (name: String, url: URL?, inline: Data?)) async throws {
        pythonClient = nil
        let snapshot = collection
        let generation = catalogGeneration
        @MainActor func validate() throws {
            try Task.checkCancellation()
            if let inputField, inputField != configurationURL { throw CancellationError() }
            guard generation == catalogGeneration, snapshot == collection else {
                throw SourceError.invalidConfiguration("配置已切换，本次导入未保存。")
            }
        }
        let origin: URL?
        let name: String
        let result: (data: Data, choices: [SubscriptionChoice])
        do {
            try validate()
            let input = try await Task.detached(priority: .userInitiated) { try read() }.value
            try validate()
            let data: Data
            if let inline = input.inline { data = inline }
            else if let url = input.url { data = try await configurations.loadSubscription(from: url) }
            else { throw SourceError.invalidURL }
            try validate()
            origin = input.url
            name = input.name
            result = try await Task.detached(priority: .userInitiated) {
                do { return try ConfigurationImport.prepare(data, origin: origin) }
                catch {
                    // Never turn a downloaded subscription or JSON into executable code.
                    guard reviewLocal, origin == nil, input.inline != nil,
                          let source = try? ConfigurationImport.pythonText(data) else { throw error }
                    throw PythonReview(name: name, source: source, generation: generation)
                }
            }.value
        } catch {
            // Treat cancellation or a changed address as stale even when a
            // background file read or conversion happens to fail afterwards.
            try validate()
            throw error
        }
        try validate()
        subscriptionChoices = result.choices
        if !result.choices.isEmpty {
            importMessage = "识别到 \(result.choices.count) 个子配置，请选择要导入的线路"
            return
        }
        let existing = origin.flatMap { url in collection.documents.first { $0.origin == url } }
        var document = try ConfigurationDocument(id: editing ?? existing?.id ?? UUID(), name: manual ? name : (existing?.name ?? name), origin: origin, data: result.data)
        if let previous = collection.documents.first(where: { $0.id == document.id }) {
            if !manual, let origin, previous.origin == origin, CatPawDirectory.recognizes(origin) {
                try Self.checkRegistration(previous.configuration().sites, replacingWith: document.configuration().sites)
            }
            try document.retainHomeBindings(from: previous)
        }
        try save(document)
        let total = configuration?.sites.count ?? 0
        let usable = configuration?.sites.filter(\.canLoadCatalog).count ?? 0
        let live = configuration?.lives?.count ?? 0
        if focusedSources {
            importMessage = updatingCatPaw ? "已保存，正在读取猫源目录" : "已保存 · \(sourceCounts) · 直播 \(live) 个"
        } else if site?.isWidgetFeed == true && total == 1 {
            importMessage = "已保存模块片单。只有明确提供视频直链的条目可直接播放。"
        } else if usable == 0 && site?.nativePlugin == true {
            let charts = configuration?.sites.filter(\.isDouban).count ?? 0
            let bili = configuration?.sites.filter { $0.biliCategories != nil }.count ?? 0
            let platforms = configuration?.sites.filter { $0.platform != nil }.count ?? 0
            let actions = configuration?.sites.filter { $0.localAction != nil }.count ?? 0
            importMessage = "已保存 · 站点 \(total) 个 · 直播源 \(live) 个\n平台目录 \(platforms) 个 · 豆瓣榜单 \(charts) 个 · 哔哩分类 \(bili) 个\n个人媒体入口 \(actions) 个 · 仍依赖其他插件 \(total - charts - bili - platforms - actions) 个"
        } else if usable > 0 || !busy {
            importMessage = "已保存 · 点播 \(total) 个，支持 \(usable) 个 · 直播 \(live) 个" + (total > usable ? "\n部分站点依赖插件或缺少可用的 HTTP 接口，已保留配置。" : "")
        }
    }
    func importFile(_ url: URL, reviewLocal: Bool = false) async {
        guard !importing else { return }
        subscriptionChoices = []
        importMessage = nil
        importing = true
        defer { importing = false }
        do {
            let local = reviewLocal && url.pathExtension.lowercased() == "py"
            try await accept(reviewLocal: local) {
                let data: Data
                if local { data = Data(try ConfigurationFileReader.pythonText(at: url).utf8) }
                else { data = try ConfigurationFileReader.data(at: url) }
                return (url.deletingPathExtension().lastPathComponent, nil, data)
            }
        } catch let review as PythonReview {
            pythonReview = review
        } catch is CancellationError {} catch { reportImportFailure(error) }
    }

    func installLocalPython(_ review: PythonReview, domains: Set<String>) async throws {
        guard !importing, review.generation == catalogGeneration else { throw CancellationError() }
        let snapshot = collection
        importing = true
        defer { importing = false }
        let reference = try await Task.detached {
            try LocalPythonStorage.store(review, approved: domains)
        }.value
        do {
            try Task.checkCancellation()
            guard snapshot == collection, review.generation == catalogGeneration else { throw CancellationError() }
            let doc = try ConfigurationDocument.localPythonDocument(name: review.title, reference: reference)
            // Syntax errors and missing dependencies must not replace a working subscription.
            _ = try await LocalPythonRuntime.shared.invoke(reference, method: "load", parameters: [:])
            try Task.checkCancellation()
            guard snapshot == collection, review.generation == catalogGeneration else { throw CancellationError() }
            try save(doc)
            importMessage = "已载入本地 PY · " + doc.name
        } catch {
            LocalPythonRuntime.shared.discard(reference)
            LocalPythonStorage.remove(reference)
            throw error
        }
    }
    func save(_ document: ConfigurationDocument) throws {
        var next = collection
        try next.upsert(document)
        try persist(next)
        resetAndLoad()
    }
    func activate(_ id: UUID) {
        do { var next = collection; try next.activate(id); try persist(next); resetAndLoad() }
        catch { self.error = error.localizedDescription }
    }
    func removeConfiguration(_ id: UUID) {
        do {
            let removed = collection.documents.first { $0.id == id }
            let profile = try? removed?.configuration().sites.first?.companionProfile
            var next = collection
            next.remove(id)
            try persist(next)
            if let profile, profile == companionProfile { disconnectCompanion() }
            resetAndLoad()
        }
        catch { self.error = error.localizedDescription }
    }
    private func persist(_ next: ConfigurationCollection) throws {
        let parsed = try activeSources(next.active)
        let data = try JSONEncoder().encode(next)
        try FileManager.default.createDirectory(at: storage.deletingLastPathComponent(), withIntermediateDirectories: true)
        try data.write(to: storage, options: .atomic)
        if let paired, !next.documents.contains(paired.document) {
            self.paired = nil
            CompanionLink.shared.install(nil)
            companionProfile = nil
        }
        let retained = Set(next.documents.compactMap(\.localPython))
        for ref in collection.documents.compactMap(\.localPython) where !retained.contains(ref) {
            LocalPythonRuntime.shared.discard(ref)
            LocalPythonStorage.remove(ref)
        }
        collection = next
        pythonClient = nil
        importMessage = nil
        subscriptionChoices = []
        configuration = parsed
        restoreSource()
    }
    private func restoreActive() throws {
        configuration = try activeSources(collection.active)
        restoreSource()
    }
    var catPawURL: URL? {
        guard !activeIsPaired, let document = collection.active, let origin = document.origin else { return nil }
        // A previous index may contain only browser entries (e.g. QiWei).
        // It still needs to refresh before a verified catalog can be attached.
        if CatPawDirectory.recognizes(origin), configuration?.sites.contains(where: {
            $0.isCatPawDeclared || $0.isCatPawDirectory || $0.isDirectoryFeed || ($0.api.hasPrefix("catpaw:") && $0.cspBrowseHome != nil)
        }) == true {
            return origin
        }
        guard let raw = try? SourceConfiguration.decode(document.data, baseURL: origin) else { return nil }
        return CatPawDirectory.sibling(for: raw, origin: origin)
    }

    private func prepareCatPaw() {
        guard let document = collection.active, let origin = document.origin, catPawURL != nil else {
            catPawTask?.cancel()
            catPawTask = nil
            catPawDocument = nil
            updatingCatPaw = false
            catPawStatus = nil
            catPawRefreshFailed = false
            return
        }
        guard catPawDocument != document else { return }
        catPawTask?.cancel()
        catPawTask = nil
        updatingCatPaw = false
        catPawDocument = document
        let standalone = CatPawDirectory.recognizes(origin)
        let standaloneVersion: Int
        if standalone, let object = try? JSONSerialization.jsonObject(with: document.data) as? [String: Any] {
            standaloneVersion = object["catpawSchema"] as? Int ?? 0
        } else { standaloneVersion = 0 }
        // Schema 9 retries only a standalone v8 fallback that cached native
        // homes without the registry. Complete and sibling v8 indexes can
        // reopen offline. A successful native-only read also gets stamped v9.
        let current = CatPawDirectory.currentSchema
        let needsRegistry = standalone && configuration?.sites.contains(where: \.isCatPawDeclared) != true
        let minimum = current == 9 && !needsRegistry ? 8 : current
        let oldIndex = standalone && standaloneVersion < minimum
        let stale = document.catPawDirectory.map { ($0.schema ?? 0) < minimum } ?? false
        if oldIndex || (!standalone && (document.catPawDirectory == nil || stale)) {
            refreshCatPaw(preserveSelection: oldIndex || stale)
        } else {
            showCatPawCount()
        }
    }

    private var sourceCounts: String {
        let sites = configuration?.sites ?? []
        let sections = CatPawHomeIndex.split(sites)
        let selected = collection.active.flatMap { collection.sourceKeys[$0.id.uuidString] }
        func visible(_ item: SourceSite) -> Bool { !item.isHidden || item.key == selected }
        let homes = sections.homes.filter(visible).count
        let modules = sections.modules.filter(visible).count
        let searchable = focusedSearchSites.filter(visible).count
        guard usesCatPaw else { return "站点 \(homes + modules) 个 · 可搜片 \(searchable) 个" }
        let extra = modules > 0 ? " · 模块首页 \(modules) 个" : ""
        let pending = sections.homes.filter {
            visible($0) && $0.isCatPawModule && !$0.canLoadCatalog && $0.publicCSPHome == nil
        }.count
        return "猫源首页 \(homes) 个\(extra) · 可搜片 \(searchable) 个 · 需接口 \(pending) 个"
    }

    private func showCatPawCount() {
        catPawRefreshFailed = false
        catPawStatus = sourceCounts
    }

    private static func checkRegistration(_ previous: [SourceSite], replacingWith next: [SourceSite]) throws {
        // A smaller registry can be valid. A native-only fallback must not
        // silently replace all previously registered homes and actions.
        if previous.contains(where: \.isCatPawDeclared), !next.contains(where: \.isCatPawDeclared) {
            throw SourceError.invalidConfiguration("未读到猫源注册列表，已保留上次的目录。")
        }
    }

    // Older indexes stored the chosen direct collector outside the registry.
    // If its probe times out during migration, keep that choice as a supplemental
    // module. Never give its address to a newly declared entry or copy secrets.
    private static func retainingLegacyFeed(_ feed: SourceSite, in data: Data) throws -> Data {
        guard feed.isDirectoryFeed, !feed.isCatPawDeclared,
              let host = URL(string: feed.api)?.host?.lowercased(), feed.key == "catpaw.feed." + host,
              var root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              var rows = root["sites"] as? [[String: Any]],
              rows.contains(where: { $0["catpawDeclared"] as? Bool == true }),
              !rows.contains(where: { $0["key"] as? String == feed.key || $0["api"] as? String == feed.api })
        else { return data }
        var row: [String: Any] = ["key": feed.key, "type": 1, "name": "猫源直连 · " + host,
                                  "api": feed.api, "timeout": 10, "searchable": feed.permitsSearch ? 1 : 0]
        if feed.isIndexSource { row["indexs"] = 1 }
        if feed.isHidden { row["hide"] = 1 }
        rows.append(row)
        root["sites"] = rows
        return try JSONSerialization.data(withJSONObject: root, options: [.sortedKeys, .withoutEscapingSlashes])
    }

    func refreshCatPaw() { refreshCatPaw(preserveSelection: false) }

    private func refreshCatPaw(preserveSelection: Bool) {
        guard !updatingCatPaw, let document = collection.active, let url = catPawURL else { return }
        catPawDocument = document
        updatingCatPaw = true
        catPawRefreshFailed = false
        catPawStatus = nil
        let read = readDirectory
        catPawTask = Task { [weak self] in
            do {
                var directory = try await read(url)
                try Task.checkCancellation()
                // A successfully refreshed, unversioned index must reopen offline.
                // Never stamp the previous cached copy on a failed refresh.
                if directory.schema == nil { directory.schema = CatPawDirectory.currentSchema }
                guard let self, self.collection.active == document, !self.activeIsPaired else { return }
                var updated = document
                let previous = self.site
                if document.origin == url {
                    updated.data = try directory.configurationData()
                    if preserveSelection, let previous,
                       previous.key == self.collection.sourceKeys[document.id.uuidString] {
                        updated.data = try Self.retainingLegacyFeed(previous, in: updated.data)
                    }
                } else {
                    updated.catPawDirectory = directory
                }
                // A partial download may still have module names but no
                // executable routes. Do not replace working offline routes.
                let nextSites = try updated.configuration().sites
                if document.origin == url {
                    try Self.checkRegistration(self.configuration?.sites ?? [], replacingWith: nextSites)
                }
                if self.configuration?.sites.contains(where: { $0.isCatPawCatalog && $0.canLoadCatalog }) == true,
                   !nextSites.contains(where: { $0.isCatPawCatalog && $0.canLoadCatalog }) {
                    throw SourceError.invalidConfiguration("新目录未返回原有的可用接口。")
                }
                if preserveSelection, let selected = self.collection.sourceKeys[document.id.uuidString],
                   previous?.key == selected, previous?.isCatPawCatalog == true,
                   !nextSites.contains(where: { $0.key == selected && $0.canLoadCatalog }) {
                    throw SourceError.invalidConfiguration("新目录缺少当前使用的站点，已保留上次可用的目录。")
                }
                var next = self.collection
                try next.upsert(updated)
                self.catPawDocument = updated
                try self.persist(next)
                if previous != self.site || previous == nil {
                    self.resetAndLoad()
                } else {
                    // Persisting fresh directory metadata also invalidates old
                    // index work, even if the selected chart did not change.
                    self.checkCatalogIndexes()
                }
                self.showCatPawCount()
                self.updatingCatPaw = false
            } catch {
                guard !Task.isCancelled, let self, self.collection.active == document else { return }
                self.catPawStatus = "猫源目录更新失败，原配置已保留。" + ConfigurationImport.errorMessage(error)
                self.catPawRefreshFailed = true
                self.updatingCatPaw = false
            }
        }
    }

    var discoveringSources: Bool { updatingCatPaw || indexTask != nil }

    func waitForCatPaw() async {
        if updatingCatPaw { await catPawTask?.value }
        if automaticFeatureSources.isEmpty { await indexTask?.value }
    }

    func waitForCatalogIndexes() async {
        await indexTask?.value
    }

    private func restoreSource() {
        pluginToInspect = nil
        catPawSettings = activeIsPaired ? .unavailable : (collection.active?.catPawSettingsAvailability ?? .unavailable)
        if indexDocument != collection.active || activeIsPaired {
            indexTask?.cancel()
            indexTask = nil
            indexDocument = nil
            indexedLive = nil
            verifiedSites.removeAll()
        } else if !verifiedSites.isEmpty, var current = configuration {
            if current.lives?.isEmpty != false, let indexedLive { current.lives = indexedLive.definitions }
            for i in current.sites.indices {
                let source = current.sites[i]
                if let verified = verifiedSites[source.key], verified.source == source {
                    current.sites[i] = verified.target
                }
            }
            configuration = current
        }
        let key = collection.active.flatMap { collection.sourceKeys[$0.id.uuidString] }?.trimmingCharacters(in: .whitespacesAndNewlines)
        let available = configuration?.sites.filter { $0.drivePanel == nil } ?? []
        prepareCatPaw()
        let visible = available.filter { !$0.isHidden }
        let preferred = focusedSources ? Self.catPawHome(in: visible) : nil
        site = available.first { $0.key == key && ($0.canLoadCatalog || $0.nativePlugin) }
            ?? preferred
            ?? visible.first { $0.canLoadCatalog && (!$0.isCompanion || $0.permitsSearch) }
            ?? available.first(where: \.canLoadCatalog)
    }

    static func catPawHome(in sites: [SourceSite]) -> SourceSite? {
        let sites = sites.filter { $0.drivePanel == nil }
        let catalogs = sites.filter { ($0.isCatPawCatalog || $0.isCatPawDeclared) && $0.canLoadCatalog }
        if let server = catalogs.first(where: \.isCatPawServer) { return server }
        if let feed = catalogs.first(where: \.isDirectoryFeed) { return feed }
        if let episodes = catalogs.first(where: \.catPawHasEpisodes) { return episodes }
        if let python = sites.first(where: \.isPythonCatalog) { return python }
        return catalogs.first ?? sites.first(where: \.isDouban) ?? sites.first { $0.isCatPawDeclared && $0.nativePlugin }
    }
    private func resetAndLoad() { categories = []; filters = [:]; query = CatalogQuery(); load() }
    func setHuBanHome(_ raw: String?, for site: SourceSite) async throws {
        guard var document = collection.active, site.isHuBan, !importing, !activeIsPaired,
              configuration?.sites.contains(site) == true else {
            throw SourceError.invalidConfiguration("请先切回当前订阅的未配对站点。")
        }
        let snapshot = document
        let url = try raw.map { try ConfigurationImport.address($0) }
        try document.bindHuBan(url, key: site.key)
        if let url {
            let candidate = try site.withHuBanHome(url)
            let result = try await catalog.request(site: candidate, parameters: [:])
            guard !result.videos.isEmpty else {
                throw SourceError.invalidConfiguration("虎斑首页没有返回影片，请核对站点地址。")
            }
        }
        try Task.checkCancellation()
        guard collection.active == snapshot, !importing, !activeIsPaired else {
            throw SourceError.invalidConfiguration("订阅已切换，未修改站点。")
        }
        var next = collection
        try next.upsert(document)
        try next.selectSource(site.key)
        try persist(next)
        resetAndLoad()
    }

    func openPython(_ source: SourceSite) async throws {
        let snapshot = collection
        guard var document = snapshot.active, !importing, !updatingCatPaw, !activeIsPaired,
              configuration?.sites.contains(source) == true,
              let url = source.pythonScriptURL(origin: document.origin) else {
            throw SourceError.invalidConfiguration("当前站点不能直接读取 PY 规则。")
        }
        let data = try await configurations.loadSubscription(from: url)
        try Task.checkCancellation()
        try document.bindPython(source, configuration: data)
        guard let target = try document.configuration().sites.first(where: { $0.key == source.key && $0.isPythonCatalog }) else {
            throw SourceError.invalidConfiguration("未找到可用的 PY 接口。")
        }
        let home = try await catalog.request(site: target)
        try Task.checkCancellation()
        guard !home.videos.isEmpty || !home.categories.isEmpty else {
            throw SourceError.invalidConfiguration("PY 接口没有返回影片或分类，原配置已保留。")
        }
        guard collection == snapshot, configuration?.sites.contains(source) == true,
              !importing, !updatingCatPaw, !activeIsPaired else {
            throw SourceError.invalidConfiguration("配置已变化，请重新选择。")
        }
        var next = snapshot
        try next.upsert(document)
        try next.selectSource(source.key)
        try persist(next)
        resetAndLoad()
    }

    func openSavedEndpoint(for source: SourceSite, documentID: UUID) async throws {
        let snapshot = collection
        guard !importing, !updatingCatPaw, !activeIsPaired, var document = snapshot.active,
              configuration?.sites.contains(source) == true,
              let option = snapshot.savedEndpoints(for: source).first(where: { $0.document.id == documentID }) else {
            throw SourceError.invalidConfiguration("配置已变化，请重新选择站点。")
        }
        try document.bindCSP([option.match])
        guard let candidate = try document.configuration().sites.first(where: { $0.key == source.key && $0.isCSPEndpoint })
        else { throw SourceError.invalidConfiguration("未能绑定对应站点。") }
        let page = try await catalog.request(site: candidate, parameters: [:])
        guard !page.videos.isEmpty || !page.categories.isEmpty else {
            throw SourceError.invalidConfiguration("接口未返回影片或分类，已保留原配置。")
        }
        try Task.checkCancellation()
        guard collection == snapshot, !importing, !updatingCatPaw, !activeIsPaired else {
            throw SourceError.invalidConfiguration("配置已切换，未修改站点。")
        }
        var next = snapshot
        try next.upsert(document)
        try next.selectSource(source.key)
        try persist(next)
        resetAndLoad()
    }

    func select(_ selected: SourceSite?) {
        guard let selected else { return }
        // A PanConfig or MyPan entry is an action, not a new VOD home.
        if selected.drivePanel != nil {
            pluginToInspect = selected
            return
        }
        browsingRevision = UUID()
        if !selected.canLoadCatalog, selected.type == 3, indexDocument == collection.active,
           let verified = verifiedSites[selected.key], verified.source == selected, verified.target.canLoadCatalog {
            select(verified.target)
            return
        }
        if selected.isCatPawCandidate,
           let fresh = configuration?.sites.first(where: { $0.key == selected.key && $0.api == selected.api && $0.canLoadCatalog }) {
            select(fresh)
            return
        }
        if selected.isCompanion && !selected.canLoadCatalog {
            error = "请在配置中心重新扫描该连接助手的二维码。"
            return
        }
        if selected.key == site?.key, selected.canLoadCatalog {
            resetAndLoad()
            return
        }
        if selected.type == 3 && !selected.nativePlugin && !selected.canLoadCatalog {
            pluginToInspect = selected
            return
        }
        guard selected.canLoadCatalog || selected.nativePlugin else {
            error = "该站点类型为 \(selected.type)，当前 iOS 版无法直接加载。请改选 XML、JSON 或兼容的扩展接口。"
            return
        }
        do {
            var next = collection
            try next.selectSource(selected.key)
            try persist(next)
            resetAndLoad()
        } catch { self.error = error.localizedDescription }
    }
    func load(category: String? = nil, search: String? = nil) {
        showingHome = category == nil && search == nil
        if !showingHome { browsingRevision = UUID() }
        query = CatalogQuery(category: category, search: search)
        fetch(append: false)
    }
    func selectFilter(key: String, value: String) {
        showingHome = false
        browsingRevision = UUID()
        query.filters[key] = value
        query.page = 1
        fetch(append: false)
    }
    func prefetchIfNeeded(visibleID: String) {
        guard videos.suffix(4).contains(where: { $0.id == visibleID }) else { return }
        loadMore()
    }
    func loadMore() {
        guard canLoadMore, !busy else { return }
        browsingRevision = UUID()
        query.page += 1
        fetch(append: true)
    }
    private func showChartIfAvailable() {
        let sites = configuration?.sites ?? []
        guard let chart = sites.first(where: { $0.platform == .series }) ?? sites.first(where: \.isDouban) ?? sites.first(where: \.nativePlugin) else { return }
        site = chart
        importMessage = chart.platform.map { "已启用" + $0.rawValue + "，播放由平台提供。" } ?? (chart.isDouban ? "已启用豆瓣榜单，打开影片可查找播放站点。" : "已启用哔哩哔哩分类。")
        load()
    }
    private func checkCatalogIndexes() {
        guard !activeIsPaired, indexTask == nil, let document = collection.active,
              let origin = document.origin, let config = configuration else { return }
        let original = document.catPawDirectory == nil ? nil : (try? SourceConfiguration.decode(document.data, baseURL: origin))
        let groups = config.automaticGroups(origin: origin, original: original)
        guard !groups.isEmpty else { return }
        indexDocument = document
        let initialRevision = browsingRevision
        let preferred = collection.sourceKeys[document.id.uuidString]
        indexTask = Task { [weak self] in
            let deadline = ContinuousClock.now + .seconds(15)
            var found = Set<String>()
            for group in groups {
                guard !Task.isCancelled, ContinuousClock.now < deadline else { break }
                let matches: [CatalogIndex.Match]
                do { matches = try await group.verified(excluding: found, deadline: deadline) }
                catch {
                    if Task.isCancelled { return }
                    continue
                }
                guard let self, !Task.isCancelled, self.collection.active == document,
                      !self.activeIsPaired, var current = self.configuration else { return }
                var first: CatalogIndex.Match?
                var restored: SourceSite?
                for match in matches {
                    guard let i = current.sites.firstIndex(of: match.source) else { continue }
                    current.sites[i] = match.target
                    self.verifiedSites[match.source.key] = (match.source, match.target)
                    found.insert(match.source.key)
                    if first == nil { first = match }
                    if match.source.key == preferred,
                       self.browsingRevision == initialRevision, self.showingHome,
                       self.collection.sourceKeys[document.id.uuidString] == preferred {
                        restored = match.target
                    }
                }
                guard let first else { continue }
                if current.lives?.isEmpty != false, let definitions = first.index.lives,
                   !LiveCatalog.sources(definitions, baseURL: group.url).isEmpty {
                    self.indexedLive = (definitions, group.url)
                    current.lives = definitions
                }
                if self.site == nil {
                    current.parses = current.parses ?? first.index.parses
                }
                self.configuration = current
                // Restore the saved selection only if the user has not
                // navigated away from the initial home in the meantime.
                if self.site == nil || restored != nil {
                    let selected = restored ?? first.target
                    self.site = selected
                    self.importMessage = "已自动连接「\(selected.name)」，原配置已保留。"
                    // Start the normal catalog session so that /detail and /play
                    // have the cookies established by /init or the homepage.
                    self.resetAndLoad()
                }
            }
            guard let self, !Task.isCancelled, self.collection.active == document, !self.activeIsPaired else { return }
            self.indexTask = nil
            if self.site == nil {
                self.busy = false
                self.importMessage = "已保存，自动检测未找到可用接口。可在首页查看站点依赖。"
                self.showChartIfAvailable()
            }
        }
    }
    private func fetch(append: Bool, validatedHome: CatalogResponse? = nil) {
        catalogFailure = nil
        requestTask?.cancel()
        let token = UUID()
        requestID = token
        if !append { videos = []; categoryPosters = [:]; canLoadMore = false }
        if indexDocument == nil || site == nil { checkCatalogIndexes() }
        guard let site else {
            busy = indexTask != nil
            if busy { importMessage = "配置已保存，正在自动检测同源接口…" }
            else { showChartIfAvailable() }
            return
        }
        let requested = query
        busy = true
        requestTask = Task {
            do {
                var response: CatalogResponse
                if let validatedHome { response = validatedHome }
                else { response = try await catalog.request(site: site, query: requested) }
                guard !Task.isCancelled, requestID == token else { return }
                if !append && requested.category == nil && requested.search == nil {
                    categoryPosters = response.categoryPosters
                    categories = response.categories
                    filters = response.filters
                    if site.canLoadCatalog, response.videos.isEmpty, let first = categories.first(where: { !$0.id.isEmpty }) {
                        query = CatalogQuery(category: first.id)
                        response = try await catalog.request(site: site, query: query)
                        guard !Task.isCancelled, requestID == token else { return }
                    }
                }
                var seen = Set(append ? videos.map(\.id) : [])
                let unique = response.videos.filter { seen.insert($0.id).inserted }
                if append { videos += unique } else { videos = unique }
                canLoadMore = response.pageCount.map { requested.page < $0 } ?? (!unique.isEmpty && query.category != nil)
            } catch is CancellationError {} catch {
                if !Task.isCancelled && requestID == token {
                    let reason = error is DecodingError ? "接口返回格式不匹配" : error.localizedDescription
                    let message = "配置已保存，站点「\(site.name)」加载失败：\(reason)"
                    self.catalogFailure = message
                    if site.biliCategories == nil { self.error = message }
                    if append { query.page = max(1, requested.page - 1) }
                }
            }
            if requestID == token { busy = false }
        }
    }
    func detail(_ video: Video, source: SourceSite?) async throws -> Video {
        guard let site = source ?? site else { throw SourceError.invalidConfiguration("请先选择影视源") }
        return try await catalog.detail(video, site: site)
    }
}
