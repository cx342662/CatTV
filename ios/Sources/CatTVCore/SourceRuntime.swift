import Foundation

public enum SourceOperation: String, Sendable {
    case initialize = "init", homeContent, homeVideoContent, categoryContent, searchContent, detailContent, playerContent, proxyLocal

    init(parameters: [String:String]) {
        if parameters["play"] != nil { self = .playerContent }
        else if parameters["ids"] != nil { self = .detailContent }
        else if parameters["wd"] != nil { self = .searchContent }
        else if parameters["t"] != nil { self = .categoryContent }
        else { self = .homeContent }
    }
}

struct RuntimeReply: Sendable {
    let data: Data
    let responseURL: URL?
    // A validated player result from the local executor, never a network base.
    var localMedia: URL? = nil
}

// A plugin stream is a capability issued by the paired service, never a raw
// proxy:// command. Keep binary/range transport out of the JSON decoder.
enum PluginMediaRuntime {
    static func stream(_ url: URL, trace: PlaybackTrace? = nil) throws -> (URLSession, URLRequest) {
        guard url.scheme == "cattv-media" else { throw SourceError.invalidURL }
        let relay = try CompanionLink.shared.media(url)
        trace?.set("插件代理", "配对服务媒体句柄")
        return relay
    }
}

protocol SourceRuntime: Sendable {
    func response(_ operation: SourceOperation, site: SourceSite, parameters: [String:String], trace: PlaybackTrace?) async throws -> RuntimeReply
    func invoke(_ operation: SourceOperation, site: SourceSite, parameters: [String:String], trace: PlaybackTrace?) async throws -> Data
    func dispose() async
}

extension SourceSite {
    // Only ask the site's own playback endpoint for a share it supplied.
    // Never forward extraction codes, account cookies or links from another site.
    public func canResolveShare(_ share: CloudShare) -> Bool {
        guard type == 4, localPython == nil, drivePanel == nil, !isHuBan, !isDirectoryFeed, !isCatPawDirectory, share.url.query == nil else { return false }
        return isCompanion || (URL(string: api)?.scheme?.lowercased() == "https")
    }

    public var usesPlayerEndpoint: Bool {
        type == 4 && drivePanel == nil && !isDirectoryFeed && !isCatPawDirectory && !isHuBan && !isDouban && !hasBiliPlayer
    }

    public var supportsDriveEpisodes: Bool {
        isCatPawDirectory || (isCatPawServer && drivePanel == nil) || (localPython == nil && isPythonCatalog && usesPlayerEndpoint)
    }

    public var executionMode: String {
        if validLocalPython { return "PY · 本机执行" }
        if isCompanion { return "已配对助手" }
        if drivePanel == .configuration { return "本机网盘授权" }
        if drivePanel == .files { return "本机网盘入口" }
        if hasPythonPlan { return "PY · 原生 HTTP 规则" }
        if isPythonCatalog {
            if isCatPawServer { return "PY · 猫源 HTTP" }
            return type == 4 ? "PY · 扩展 HTTP" : (type == 0 ? "PY · XML 接口" : "PY · JSON 接口")
        }
        if isCatPawServer { return "猫爪 HTTP" }
        if isDirectoryFeed { return "原生目录" }
        if isCatPawDirectory { return "猫源原生适配" }
        if isHuBan { return "原生网盘目录" }
        if htmlRuleSource { return "网页规则" }
        if hasBiliPlayer { return "原生平台" }
        if isDouban { return "豆瓣预告" }
        switch type {
        case 0: return "XML 采集"
        case 1: return "JSON 采集"
        case 4: return "扩展 HTTP"
        case 3: return pluginKind + "（仅识别）"
        default: return "未适配"
        }
    }
}

extension CatalogRepository: SourceRuntime {
    func invoke(_ operation: SourceOperation, site: SourceSite, parameters: [String:String], trace: PlaybackTrace?) async throws -> Data {
        try await response(operation, site: site, parameters: parameters, trace: trace).data
    }

    func response(_ operation: SourceOperation, site: SourceSite, parameters: [String:String], trace: PlaybackTrace?) async throws -> RuntimeReply {
        try Task.checkCancellation()
        if site.localPython != nil && !site.validLocalPython { throw SourceError.invalidURL }
        if operation == .proxyLocal {
            throw SourceError.invalidConfiguration("此站点要求插件的 proxyLocal，通用 HTTP 代理不能代替插件运行时。")
        }
        if operation == .homeVideoContent {
            if site.localPython != nil {
                return try await localPythonReply(operation, site: site, parameters: [:])
            }
            if site.isCatPawServer {
                return try await catPawReply(site: site, parameters: [:], homeVideos: true, trace: trace)
            }
            if site.pythonHomeVideos {
                return try await pythonReply(operation, site: site, parameters: parameters, trace: trace)
            }
            throw SourceError.invalidConfiguration("此接口仅支持首页合并返回，不提供独立的 homeVideoContent。")
        }
        if operation == .initialize {
            guard site.isCatPawServer else { throw SourceError.unsupportedSource(site.type) }
            return RuntimeReply(data: try await initializeCatPaw(site, trace: trace), responseURL: nil)
        }
        guard SourceOperation(parameters: parameters) == operation else { throw SourceError.invalidConfiguration("接口操作与参数不匹配。") }
        if site.type == 3 && !site.isCompanion && !site.isDirectoryFeed {
            throw SourceError.unsupportedSource(site.type)
        }
        let started = trace?.elapsed ?? 0
        trace?.mark(operation.rawValue + " 开始")
        defer {
            if let trace { trace.set(operation.rawValue + " 耗时", "\(trace.elapsed - started) ms") }
        }
        let epoch = trace?.currentAddressID
        do {
            let reply = try await transport(site: site, parameters: parameters, trace: trace)
            try Task.checkCancellation()
            if let trace, epoch == trace.currentAddressID, operation == .playerContent {
                trace.set("playerContent", "收到响应，待解析")
                trace.describeReply(reply.data)
            }
            return reply
        } catch {
            if let trace, epoch == trace.currentAddressID, !Task.isCancelled {
                trace.set(operation.rawValue, "请求失败 · " + PlaybackTrace.failureCode(error))
            }
            throw error
        }
    }
}
