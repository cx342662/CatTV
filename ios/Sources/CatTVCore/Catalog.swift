import Foundation

public struct Video: Codable, Identifiable, Equatable, Sendable {
    public let id: String
    public let name: String
    public let poster: String
    public let remarks: String
    public let content: String
    public let playFrom: String
    public let playURL: String
    public let tmdbID: Int?
    public let mediaKind: String?
    public let seasonHint: Int?
    public let year: String
    public let area: String
    public let language: String
    public let genre: String
    public let actors: String
    public let director: String
    public internal(set) var watchLinks: [OfficialWatchLink] = []
    public let publicDurations: [String: Int]?
    enum CodingKeys: String, CodingKey {
        case tmdbID = "tmdb_id", mediaKind = "media_type", seasonHint = "season_number"
        case publicDurations = "cattv_public_durations"
        case id = "vod_id", name = "vod_name", poster = "vod_pic", remarks = "vod_remarks"
        case content = "vod_content", playFrom = "vod_play_from", playURL = "vod_play_url"
        case year = "vod_year", area = "vod_area", language = "vod_lang", genre = "type_name", actors = "vod_actor", director = "vod_director"
    }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let text = try? c.decode(String.self, forKey: .id) { id = text }
        else { id = String(try c.decode(Int.self, forKey: .id)) }
        name = try c.decode(String.self, forKey: .name)
        publicDurations = try? c.decode([String: Int].self, forKey: .publicDurations)
        poster = try c.decodeIfPresent(String.self, forKey: .poster) ?? ""
        remarks = try c.decodeIfPresent(String.self, forKey: .remarks) ?? ""
        content = try c.decodeIfPresent(String.self, forKey: .content) ?? ""
        playFrom = try c.decodeIfPresent(String.self, forKey: .playFrom) ?? ""
        playURL = try c.decodeIfPresent(String.self, forKey: .playURL) ?? ""
        func scalar(_ key: CodingKeys) -> String { (try? c.decode(JSONValue.self, forKey: key))?.text ?? "" }
        tmdbID = Int(scalar(.tmdbID)).flatMap { $0 > 0 ? $0 : nil }
        mediaKind = try? c.decode(String.self, forKey: .mediaKind)
        seasonHint = Int(scalar(.seasonHint)).flatMap { (0...999).contains($0) ? $0 : nil }
        year = scalar(.year); area = scalar(.area); language = scalar(.language)
        genre = scalar(.genre); actors = scalar(.actors); director = scalar(.director)
    }
    public var lines: [PlaybackLine] {
        let names = playFrom.components(separatedBy: "$$$")
        return playURL.components(separatedBy: "$$$").enumerated().compactMap { index, group in
            guard !group.isEmpty else { return nil }
            let episodes = group.components(separatedBy: "#").enumerated().compactMap { offset, value -> Episode? in
                guard !value.isEmpty else { return nil }
                let parts = value.split(separator: "$", maxSplits: 1, omittingEmptySubsequences: false)
                return Episode(id: offset, name: parts.count == 2 ? String(parts[0]) : "第\(offset + 1)集", address: String(parts.last ?? ""))
            }
            return PlaybackLine(id: index, name: index < names.count ? names[index] : "线路\(index + 1)", episodes: episodes)
        }
    }
    // Separators and labelled nulls do not make a usable playlist. Keep
    // previews, drive shares and opaque IDs for the site's player endpoint.
    public var hasDirectoryOptions: Bool {
        lines.contains { line in
            line.episodes.contains { episode in
                let value = episode.address.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
                return !["", "null", "undefined", "about:blank"].contains(value)
            }
        }
    }
    public func withMetadata(from summary: Video) throws -> Video {
        guard id == summary.id else { return self }
        let encoder = JSONEncoder()
        let decoder = JSONDecoder()
        let original = try decoder.decode([String: JSONValue].self, from: encoder.encode(summary))
        var fields = try decoder.decode([String: JSONValue].self, from: encoder.encode(self))
        for key in ["tmdb_id", "media_type", "season_number", "vod_name", "vod_pic", "vod_year", "vod_remarks", "vod_content", "vod_actor", "vod_director", "type_name", "vod_area"] {
            if fields[key]?.text?.isEmpty != false { fields[key] = original[key] }
        }
        var merged = try decoder.decode(Video.self, from: encoder.encode(fields))
        merged.watchLinks = watchLinks
        return merged
    }
}
public struct PlaybackLine: Identifiable, Sendable {
    public let id: Int
    public let name: String
    public let episodes: [Episode]
}
public struct Episode: Identifiable, Sendable {
    public let id: Int
    public let name: String
    public let address: String
}
public struct VideoCategory: Decodable, Identifiable, Sendable {
    public let id: String
    public let name: String
    enum CodingKeys: String, CodingKey { case id = "type_id", name = "type_name" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let text = try? c.decode(String.self, forKey: .id) { id = text }
        else { id = String(try c.decode(Int.self, forKey: .id)) }
        name = try c.decode(String.self, forKey: .name)
    }
}
public struct CatalogResponse: Decodable, Sendable {
    public internal(set) var videos: [Video]
    public let categories: [VideoCategory]
    public internal(set) var categoryPosters: [String: [String]] = [:]
    public let filters: [String: [CatalogFilter]]
    public let page: Int
    public let pageCount: Int?
    init(videos: [Video], categories: [VideoCategory], page: Int, pageCount: Int) {
        self.videos = videos
        self.categories = categories
        self.filters = [:]
        self.page = page
        self.pageCount = pageCount
    }
    enum CodingKeys: String, CodingKey { case videos = "list", categories = "class", filters, page, pageCount = "pagecount" }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        videos = try c.decodeIfPresent([Video].self, forKey: .videos) ?? []
        categories = try c.decodeIfPresent([VideoCategory].self, forKey: .categories) ?? []
        if let values = try? c.decode([String: JSONValue].self, forKey: .filters) {
            filters = try values.mapValues { value in
                let data = try JSONEncoder().encode(value)
                if case .array = value { return try JSONDecoder().decode([CatalogFilter].self, from: data) }
                return [try JSONDecoder().decode(CatalogFilter.self, from: data)]
            }
        } else { filters = [:] }
        func number(_ key: CodingKeys) -> Int? {
            if let n = try? c.decode(Int.self, forKey: key) { return n }
            if let s = try? c.decode(String.self, forKey: key) { return Int(s) }
            return nil
        }
        page = number(.page) ?? 1
        pageCount = number(.pageCount)
    }
}
public actor CatalogRepository {
    private let session: URLSession
    private let localPython: (any LocalPythonExecuting)?
    private let useIsolatedSessions: Bool
    private var extensionCache: [String: String] = [:]
    private var ruleCache: [URL: HTMLRuleCatalog] = [:]
    private var chartLimits: [String: Int] = [:]

    public func detail(_ video: Video, site: SourceSite) async throws -> Video {
        let started = ProcessInfo.processInfo.systemUptime
        var outcome = "使用已有详情"
        defer { CatalogTimings.shared.record(site, videoID: video.id, since: started, result: outcome) }
        if site.isWidgetFeed || site.platform == .douyu || site.platform == .huya { return video }
        func hasOptions(_ item: Video) -> Bool {
            site.isCatPawCatalog ? item.hasDirectoryOptions : !item.lines.isEmpty
        }
        do {
            let response = try await request(site: site, query: CatalogQuery(ids: video.id))
            let match = response.videos.first(where: { $0.id == video.id })
                ?? (response.videos.count == 1 ? response.videos.first(where: { $0.name == video.name }) : nil)
            guard let match else { throw SourceError.invalidConfiguration("接口没有返回所选影片的详情。") }
            if !site.isDouban && site.canLoadCatalog && !hasOptions(match) && hasOptions(video) { return video }
            let detailed = try match.withMetadata(from: video)
            outcome = "成功，线路 " + String(detailed.lines.count)
            return detailed
        } catch {
            outcome = "详情失败 · " + PlaybackTrace.failureCode(error)
            try Task.checkCancellation()
            // A failed executor or invalidated local document cannot
            // authorize reuse of an episode from a previous session.
            if site.localPython != nil { throw error }
            if site.canLoadCatalog && hasOptions(video) { outcome += "，沿用已有选集"; return video }
            throw error
        }
    }

    func linkedSeries(_ link: OfficialWatchLink) async throws -> Video {
        guard link.id == "bilibili" else { throw SourceError.invalidURL }
        let query: [String: String]
        if let episode = link.episode { query = ["ep_id": episode] }
        else if let season = link.season { query = ["ids": season] }
        else { throw SourceError.invalidURL }
        var request = try PlatformCatalog.series.request(query)
        request.timeoutInterval = 8
        let data = try await transfer(request)
        try Task.checkCancellation()
        let response = try PlatformCatalog.series.decode(data, parameters: query)
        guard let item = response.videos.first, link.season == nil || link.season == item.id else {
            throw SourceError.invalidConfiguration("平台返回的剧集与所选条目不一致。")
        }
        return item
    }

    private func doubanHome(page: Int) async throws -> CatalogResponse {
        if page == 1 { chartLimits.removeAll() }
        let keys = DoubanCatalog.charts.prefix(4).map { $0.0 }.filter { page <= (chartLimits[$0] ?? Int.max) }
        var results: [String: CatalogResponse] = [:]
        await withTaskGroup(of: (String, CatalogResponse?).self) { group in
            for key in keys {
                group.addTask {
                    do {
                        let request = try DoubanCatalog.request(["t": key, "pg": String(page)])
                        let data = try await self.transfer(request)
                        return (key, try DoubanCatalog.decode(data, detail: nil))
                    } catch { return (key, nil) }
                }
            }
            for await (key, response) in group { results[key] = response }
        }
        try Task.checkCancellation()
        for (key, result) in results { chartLimits[key] = result.pageCount }
        var merged = try DoubanCatalog.merge(keys.compactMap { results[$0] }, page: page)
        if page == 1 {
            merged.categoryPosters = results.mapValues { Array($0.videos.lazy.map(\.poster).filter { !$0.isEmpty }.prefix(3)) }
        }
        return merged
    }
    struct ModuleKey: Hashable {
        let document: UUID?
        let key: String
        let endpoint: String
        let headers: [String: String]
        let initialization: String

        init(_ site: SourceSite) {
            document = site.catPawScope
            key = site.key
            endpoint = site.api
            headers = site.headers
            initialization = CatPawAPI.initializationExtension(site)
        }

        // Only a configured directory origin may share its session with a
        // playback page. A mirror, CDN or another subscription gets no access.
        init?(directory site: SourceSite, url: URL) {
            guard site.isCatPawDirectory, CatPawDirectory.external(url),
                  let home = site.catPawHomes.first(where: { SourceConfiguration.sameServer(url, as: $0) }) else { return nil }
            document = site.catPawScope
            key = site.key
            endpoint = home.absoluteString
            headers = [:]
            initialization = ""
        }
    }
    private var initializedCatPaw = Set<ModuleKey>()
    private var startingCatPaw = [ModuleKey: Task<Data?, Error>]()
    private var moduleSessions = [ModuleKey: URLSession]()
    private var generation = UUID()

    deinit {
        for session in moduleSessions.values { session.invalidateAndCancel() }
    }

    // Use separate ephemeral jars for each declared module and directory
    // origin. Generic feed requests still use the cookie-free reader.
    private func moduleSession(for key: ModuleKey) -> URLSession {
        if moduleSessions.count >= 128, moduleSessions[key] == nil,
           let unused = moduleSessions.first(where: { startingCatPaw[$0.key] == nil })?.key {
            moduleSessions.removeValue(forKey: unused)?.finishTasksAndInvalidate()
            initializedCatPaw.remove(unused)
        }
        let session = moduleSessions[key] ?? FileLibrary.scopedSession(cookies: true)
        moduleSessions[key] = session
        return session
    }

    private func moduleReader(for key: ModuleKey, trace: PlaybackTrace? = nil) -> @Sendable (URLRequest) async throws -> Data {
        if let reader = playlistReader { return reader }
        let session = moduleSession(for: key)
        return { request in
            var scoped = request
            scoped.httpShouldHandleCookies = true
            return try await FileLibrary.catalogReply(scoped, limit: 4_000_000, session: session, trace: trace).data
        }
    }

    func initializeCatPaw(_ site: SourceSite, trace: PlaybackTrace? = nil) async throws -> Data {
        let key = ModuleKey(site)
        let expected = generation
        if let task = startingCatPaw[key] {
            let value = try await task.value
            guard generation == expected else { throw CancellationError() }
            return value ?? Data()
        }
        let started = ProcessInfo.processInfo.systemUptime
        let reader = moduleReader(for: key, trace: trace)
        let task = Task {
            try await CatPawAPI.initialize(site, read: reader)
        }
        startingCatPaw[key] = task
        var outcome = "已取消"
        defer {
            if generation == expected { startingCatPaw[key] = nil }
            CatalogTimings.shared.record(site, since: started, result: outcome)
        }
        let data: Data?
        do { data = try await task.value }
        catch { outcome = PlaybackTrace.failureCode(error); throw error }
        guard expected == generation else { throw CancellationError() }
        outcome = data == nil ? "未提供可选 /init（HTTP 404）" : "成功"
        if data == nil { trace?.mark(outcome) }
        initializedCatPaw.insert(key)
        return data ?? Data()
    }

    public func dispose() async {
        generation = UUID()
        for task in startingCatPaw.values { task.cancel() }
        startingCatPaw.removeAll()
        initializedCatPaw.removeAll()
        for session in moduleSessions.values { session.invalidateAndCancel() }
        moduleSessions.removeAll()
        preferredHomes.removeAll()
        ruleCache.removeAll()
        extensionCache.removeAll()
        await localPython?.dispose()
    }

    func mediaCookies(site: SourceSite, url: URL) -> [HTTPCookie] {
        if site.isCatPawDirectory {
            guard let key = ModuleKey(directory: site, url: url) else { return [] }
            let jar = moduleSessions[key]?.configuration.httpCookieStorage
            return (jar?.cookies(for: url) ?? []).filter { MediaPolicy.matches($0, url: url) }
        }
        guard let base = URL(string: site.api), SourceConfiguration.sameServer(url, as: base),
              !site.isCompanion, !site.isDirectoryFeed, [0,1,4].contains(site.type) else { return [] }
        let storage = (site.isCatPawServer || site.isPythonCatalog || useIsolatedSessions) ? moduleSessions[ModuleKey(site)]?.configuration.httpCookieStorage : session.configuration.httpCookieStorage
        return (storage?.cookies(for: url) ?? []).filter { MediaPolicy.matches($0, url: url) }
    }
    private var preferredHomes = [String: URL]()
    // A custom directory transport must also handle media validation. Never
    // fall through to the public network for an injected/offline catalog.
    nonisolated let playlistReader: (@Sendable (URLRequest) async throws -> Data)?
    private let directoryReader: @Sendable (URLRequest) async throws -> Data

    public init(session: URLSession = .shared, localPython: (any LocalPythonExecuting)? = nil,
                directoryReader: (@Sendable (URLRequest) async throws -> Data)? = nil) {
        self.session = session
        self.localPython = localPython
        self.useIsolatedSessions = session === URLSession.shared
        self.playlistReader = directoryReader
        self.directoryReader = directoryReader ?? { try await FileLibrary.fetch($0, limit: 4_000_000) }
    }

    func directoryPage(_ request: URLRequest, site: SourceSite? = nil, trace: PlaybackTrace? = nil) async throws -> Data {
        try Task.checkCancellation()
        guard let site else { return try await directoryReader(request) }
        guard let url = request.url, let key = ModuleKey(directory: site, url: url) else { throw SourceError.invalidURL }
        let expected = generation
        let reader = moduleReader(for: key, trace: trace)
        let data = try await reader(request)
        try Task.checkCancellation()
        guard generation == expected else { throw CancellationError() }
        return data
    }

    private func directoryCatalog(_ site: SourceSite, kind: CatPawSite,
                                  parameters: [String: String]) async throws -> CatalogResponse {
        var homes = site.catPawHomes
        let key = kind.rawValue + ":" + (homes.first?.absoluteString ?? "")
        if let id = parameters["ids"] {
            guard let detail = URL(string: id) else { throw SourceError.invalidURL }
            homes = homes.filter { SourceConfiguration.sameServer(detail, as: $0) }
        } else if let recent = preferredHomes[key], let index = homes.firstIndex(of: recent) {
            homes.insert(homes.remove(at: index), at: 0)
        }
        var failure: Error = SourceError.invalidURL
        var empty: CatalogResponse?
        for home in homes {
            try Task.checkCancellation()
            do {
                var catalog = HuBanCatalog(home: home, kind: kind)
                if kind == .wexduboku, case .object(let fields) = site.ext {
                    catalog.moduleRoutes = fields["catpawCatalog"] == .bool(true)
                }
                let data = try await directoryPage(catalog.request(parameters), site: site)
                try Task.checkCancellation()
                let response = try catalog.decode(data, parameters: parameters)
                if parameters["wd"] != nil, response.videos.isEmpty {
                    empty = response
                    continue
                }
                if preferredHomes.count > 100 { preferredHomes.removeAll() }
                if !response.videos.isEmpty { preferredHomes[key] = home }
                return response
            } catch {
                try Task.checkCancellation()
                failure = error
            }
        }
        if let empty { return empty }
        throw failure
    }
    public func request(site: SourceSite, parameters: [String: String] = [:]) async throws -> CatalogResponse {
        if site.localPython != nil && !site.validLocalPython { throw SourceError.invalidURL }
        if let kind = site.catPawKind, site.isCatPawDirectory {
            return try await directoryCatalog(site, kind: kind, parameters: parameters)
        }
        if let home = site.huBanHome {
            let catalog = HuBanCatalog(home: home)
            let request = try catalog.request(parameters)
            let data = try await FileLibrary.fetch(request)
            try Task.checkCancellation()
            return try catalog.decode(data, parameters: parameters)
        }
        if site.htmlRuleSource {
            let rules: HTMLRuleCatalog
            if let inline = site.inlineHTMLRules { rules = inline }
            else if let url = site.htmlRuleURL {
                if let cached = ruleCache[url] { rules = cached }
                else {
                    let bytes = try await FileLibrary.fetch(URLRequest(url: url, timeoutInterval: 12))
                    rules = try HTMLRuleCatalog(data: bytes)
                    if ruleCache.count >= 24 { ruleCache.removeAll() }
                    ruleCache[url] = rules
                }
            } else { throw SourceError.invalidConfiguration("无法读取网页规则。") }
            let request = try rules.request(parameters)
            guard let page = request.url else { throw SourceError.invalidURL }
            let bytes = try await FileLibrary.fetch(request)
            try Task.checkCancellation()
            return try rules.decode(bytes, page: page, parameters: parameters)
        }
        if site.isWidgetFeed, let url = URL(string: site.api) {
            let data = try await requestData(site: site, parameters: [:])
            return try WidgetFeed.decode(data, base: url, parameters: parameters)
        }
        if let platform = site.platform {
            let request = try platform.request(parameters)
            let data = try await transfer(request)
            return try platform.decode(data, parameters: parameters)
        }
        if let url = site.biliCategories {
            if let id = parameters["ids"] {
                let request = try BiliPlayback.detailRequest(id: id)
                return try BiliPlayback.detail(await transfer(request), id: id)
            }
            var classes: [[String: String]] = []
            if parameters["wd"] == nil && parameters["t"] == nil {
                let data = try await transfer(URLRequest(url: url, timeoutInterval: 12))
                classes = try BiliCatalog.categories(data)
            }
            guard let word = parameters["wd"] ?? parameters["t"] ?? classes.first?["type_id"],
                  let address = BiliCatalog.search(word, page: Int(parameters["pg"] ?? "") ?? 1)
            else { throw SourceError.invalidConfiguration("哔哩哔哩分类为空") }
            var request = URLRequest(url: address, timeoutInterval: 12)
            request.setValue("https://search.bilibili.com/", forHTTPHeaderField: "Referer")
            do {
                return try BiliCatalog.decode(await transfer(request), categories: classes)
            } catch {
                guard !classes.isEmpty, !Task.isCancelled else { throw error }
                return try BiliCatalog.decode(nil, categories: classes)
            }
        }
        if site.isDouban {
            if parameters["t"] == nil && parameters["wd"] == nil && parameters["ids"] == nil {
                return try await doubanHome(page: max(1, Int(parameters["pg"] ?? "") ?? 1))
            }
            let data = try await transfer(DoubanCatalog.request(parameters))
            return try DoubanCatalog.decode(data, detail: parameters["ids"])
        }
        let data = try await requestData(site: site, parameters: parameters)
        var page = try decode(data, type: site.type)
        if page.videos.isEmpty, site.isCatPawServer, site.isCatPawDeclared,
           SourceOperation(parameters: parameters) == .homeContent {
            let expected = generation
            do {
                let extra = try await invoke(.homeVideoContent, site: site, parameters: [:], trace: nil)
                page.videos = try decode(extra, type: site.type).videos
            } catch {
                try Task.checkCancellation()
                guard expected == generation else { throw CancellationError() }
                // The first real category is a usable home even when the
                // optional recommendations endpoint is missing or offline.
                guard page.categories.contains(where: { !$0.id.isEmpty }) else {
                    guard case CatPawFailure.noHomeVideos = error else { throw error }
                    throw SourceError.invalidConfiguration("猫源没有返回首页影片或分类，且未提供首页推荐接口。")
                }
                guard Self.canKeepCategories(after: error) else { throw error }
            }
        } else if page.videos.isEmpty, site.pythonHomeVideos,
           SourceOperation(parameters: parameters) == .homeContent {
            let expected = generation
            do {
                let extra = try await invoke(.homeVideoContent, site: site, parameters: [:], trace: nil)
                page.videos = try decode(extra, type: site.type).videos
            } catch {
                try Task.checkCancellation()
                guard expected == generation else { throw CancellationError() }
                guard site.localPython != nil, page.categories.contains(where: { !$0.id.isEmpty }),
                      Self.canKeepCategories(after: error) else { throw error }
            }
        }
        return page
    }
    public func request(site: SourceSite, query: CatalogQuery) async throws -> CatalogResponse {
        try await request(site: site, parameters: query.parameters(type: site.type))
    }
    public func decode(_ data: Data, type: Int) throws -> CatalogResponse {
        if type == 0 { return try XMLCatalogDecoder.decode(data) }
        return try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data))
    }
    public func requestData(site: SourceSite, parameters: [String: String]) async throws -> Data {
        try await invoke(SourceOperation(parameters: parameters), site: site, parameters: parameters, trace: nil)
    }

    func localPythonReply(_ operation: SourceOperation, site: SourceSite, parameters: [String: String]) async throws -> RuntimeReply {
        try Task.checkCancellation()
        guard site.validLocalPython, let reference = site.localPython, let localPython else {
            throw SourceError.invalidConfiguration("本地 PY 未绑定到可用的执行环境。")
        }
        let epoch = generation
        let arguments = try operation.localParameters(parameters)
        let data: Data
        do {
            data = try await localPython.invoke(reference, method: operation.rawValue, parameters: arguments)
        } catch {
            try Task.checkCancellation()
            guard epoch == generation else { throw CancellationError() }
            throw error
        }
        try Task.checkCancellation()
        guard epoch == generation else { throw CancellationError() }
        guard data.count <= 4_000_000 else { throw SourceError.invalidConfiguration("本地 PY 响应过大。") }
        try CatPawAPI.checkStatus(data)
        if operation == .playerContent {
            let url = try PlaybackDescriptor.localPythonMedia(data)
            let direct = try JSONSerialization.data(withJSONObject: ["url": url.absoluteString, "parse": 0] as [String: Any])
            return RuntimeReply(data: direct, responseURL: nil, localMedia: url)
        }
        return RuntimeReply(data: try CatPawAPI.response(data, parameters: arguments), responseURL: nil)
    }

    func pythonReply(_ operation: SourceOperation, site: SourceSite, parameters: [String:String],
                     trace: PlaybackTrace?) async throws -> RuntimeReply {
        let plan = try PythonSpiderPlan(site: site)
        let epoch = generation
        switch try plan.action(operation, parameters: parameters) {
        case .direct(let url):
            let data = try JSONSerialization.data(withJSONObject: ["url":url.absoluteString, "parse":0] as [String:Any])
            return RuntimeReply(data: data, responseURL: nil)
        case .fetch(let request):
            let data: Data
            if let reader = playlistReader { data = try await reader(request) }
            else {
                let isolated = moduleSession(for: ModuleKey(site))
                data = try await FileLibrary.fetch(request, limit: 4_000_000, session: isolated, trace: trace)
            }
            try Task.checkCancellation()
            guard generation == epoch else { throw CancellationError() }
            guard data.count <= 4_000_000 else { throw SourceError.invalidConfiguration("PY 接口响应过大。") }
            try CatPawAPI.checkStatus(data)
            trace?.mark("PY HTTP 规则已收到响应")
            return RuntimeReply(data: data, responseURL: request.url)
        }
    }

    private enum CatPawFailure: Error { case noHomeVideos }

    // Keep denials, cancellation and configuration errors visible. In
    // particular a service-level failure must not trigger a second request.
    private static func canKeepCategories(after error: Error) -> Bool {
        switch error {
        case CatPawFailure.noHomeVideos, is DecodingError: return true
        case let failure as CocoaError: return failure.code == .propertyListReadCorrupt
        case let failure as URLError:
            return [.timedOut, .networkConnectionLost, .cannotParseResponse, .cannotDecodeContentData,
                    .cannotDecodeRawData, .badServerResponse].contains(failure.code)
        case SourceError.httpStatus(let code): return [408, 500, 502, 503, 504].contains(code)
        default: return false
        }
    }

    func catPawReply(site: SourceSite, parameters: [String: String], homeVideos: Bool = false,
                     trace: PlaybackTrace?) async throws -> RuntimeReply {
        let key = ModuleKey(site)
        let expected = generation
        if !initializedCatPaw.contains(key) {
            _ = try await invoke(.initialize, site: site, parameters: [:], trace: trace)
        }
        func fetch(_ variant: CatPawAPI.Variant) async throws -> RuntimeReply {
            try Task.checkCancellation()
            guard expected == generation else { throw CancellationError() }
            var request = try CatPawAPI.request(site: site, parameters: parameters, variant: variant)
            if let reader = playlistReader {
                return RuntimeReply(data: try await reader(request), responseURL: request.url)
            }
            request.httpShouldHandleCookies = true
            return try await FileLibrary.catalogReply(request, limit: 4_000_000,
                session: moduleSession(for: key), trace: trace)
        }
        let reply: RuntimeReply
        do {
            reply = try await fetch(homeVideos ? .homeVod : .standard)
        } catch SourceError.httpStatus(let status) where homeVideos && [404, 405].contains(status) {
            do { reply = try await fetch(.homeVideo) }
            catch SourceError.httpStatus(let other) where [404, 405].contains(other) {
                throw CatPawFailure.noHomeVideos
            }
        } catch SourceError.httpStatus(let status) where parameters["ids"] != nil && [400,422].contains(status) {
            // A schema rejection on /detail is the only reason to try the
            // other ID shape. Never replay /play or a denied request.
            trace?.mark("详情参数格式不匹配，切换 ID 格式")
            reply = try await fetch(.alternateDetail)
        }
        try Task.checkCancellation()
        guard expected == generation else { throw CancellationError() }
        try CatPawAPI.checkStatus(reply.data)
        return RuntimeReply(data: try CatPawAPI.response(reply.data, parameters: parameters), responseURL: reply.responseURL)
    }

    func transport(site: SourceSite, parameters: [String: String], trace: PlaybackTrace?) async throws -> RuntimeReply {
        if site.localPython != nil {
            return try await localPythonReply(SourceOperation(parameters: parameters), site: site, parameters: parameters)
        }
        guard !site.api.hasPrefix("cattv-local-python:") else { throw SourceError.invalidURL }
        if site.hasPythonPlan {
            return try await pythonReply(SourceOperation(parameters: parameters), site: site, parameters: parameters, trace: trace)
        }
        if site.isDirectoryFeed {
            var publicFeed = site
            publicFeed.header = nil
            var request = try Self.makeRequest(site: publicFeed, address: site.api, parameters: parameters)
            request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
            request.httpShouldHandleCookies = false
            return RuntimeReply(data: try await directoryPage(request), responseURL: request.url)
        }
        if site.isCatPawServer {
            return try await catPawReply(site: site, parameters: parameters, trace: trace)
        }
        if site.isCompanion { return RuntimeReply(data: try await CompanionLink.shared.query(site, parameters: parameters), responseURL: nil) }
        guard [0, 1, 4].contains(site.type) else { throw SourceError.unsupportedSource(site.type) }
        var parameters = parameters
        if site.type == 4, let ext = site.ext {
            var text = ext.serialized
            if let url = URL(string: text), ["http", "https"].contains(url.scheme?.lowercased() ?? "") {
                if let cached = extensionCache[text] { text = cached }
                else {
                    var extensionSite = site
                    extensionSite.header = nil
                    let fetched = try await transfer(Self.makeRequest(site: extensionSite, address: url.absoluteString, parameters: [:]))
                    guard let value = String(data: fetched, encoding: .utf8) else { throw SourceError.invalidConfiguration("扩展配置不是 UTF-8") }
                    if value.count <= 2500 {
                        if let json = try? JSONSerialization.jsonObject(with: fetched), JSONSerialization.isValidJSONObject(json) {
                            text = String(decoding: try JSONSerialization.data(withJSONObject: json, options: [.sortedKeys]), as: UTF8.self)
                        } else { text = value }
                    }
                    extensionCache[ext.serialized] = text
                }
            }
            if !text.isEmpty { parameters["extend"] = text }
        }
        let request = try Self.makeRequest(site: site, address: site.api, parameters: parameters)
        let scoped = (useIsolatedSessions || site.isPythonCatalog) ? moduleSession(for: ModuleKey(site)) : session
        let epoch = generation
        let reply = try await transferResponse(request, session: scoped, trace: trace)
        guard epoch == generation else { throw CancellationError() }
        return reply
    }
    public static func makeRequest(site: SourceSite, address: String, parameters: [String: String]) throws -> URLRequest {
        guard var components = URLComponents(string: address), ["https", "http"].contains(components.scheme?.lowercased() ?? ""), components.host != nil else { throw SourceError.invalidURL }
        let usePost = site.type == 4 && (parameters["extend"]?.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed)?.count ?? 0) >= 1000
        let parameters = parameters.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
        if !usePost {
            // Re-encoding the entire query changes existing signed values such
            // as %2F, %3D and literal '+'. Replace only the supplied fields.
            if !parameters.isEmpty {
                let names = Set(parameters.map(\.name))
                let existing = components.percentEncodedQuery ?? ""
                let kept = existing.split(separator: "&", omittingEmptySubsequences: false).filter { pair in
                    let key = String(pair.prefix { $0 != "=" })
                    return !names.contains(key.removingPercentEncoding ?? key)
                }.joined(separator: "&")
                var generated = URLComponents()
                generated.queryItems = parameters
                let added = (generated.percentEncodedQuery ?? "").replacingOccurrences(of: "+", with: "%2B")
                components.percentEncodedQuery = kept.isEmpty ? added : kept + "&" + added
            }
        }
        guard let url = components.url else { throw SourceError.invalidURL }
        var request = URLRequest(url: url)
        request.timeoutInterval = TimeInterval(max(5, min(site.timeout ?? 30, 180)))
        for (name, value) in site.headers { request.setValue(value, forHTTPHeaderField: name) }
        if usePost {
            request.httpMethod = "POST"
            var body = URLComponents()
            body.queryItems = parameters
            request.httpBody = body.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B").data(using: .utf8)
            request.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }
        return request
    }
    private func transfer(_ request: URLRequest, trace: PlaybackTrace? = nil) async throws -> Data {
        try await transferResponse(request, session: session, trace: trace).data
    }
    private func transferResponse(_ request: URLRequest, session: URLSession, trace: PlaybackTrace?) async throws -> RuntimeReply {
        let (data, response) = try await session.data(for: request, delegate: MediaRedirectPolicy(trace: trace))
        try Task.checkCancellation()
        guard let http = response as? HTTPURLResponse else { throw SourceError.invalidURL }
        trace?.http(.parser, code: http.statusCode, type: http.mimeType)
        guard (200..<300).contains(http.statusCode) else { throw SourceError.httpStatus(http.statusCode) }
        return RuntimeReply(data: data, responseURL: http.url ?? request.url)
    }
}
