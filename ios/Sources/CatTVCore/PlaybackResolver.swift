import Foundation

public struct PlaybackDescriptor: Decodable, Sendable {
    public let url: String
    public let playUrl: String?
    public let parse: JSONValue?
    public let jx: JSONValue?
    public let header: [String: JSONValue]?
    public let headers: [String: JSONValue]?
    public init(from decoder: Decoder) throws {
        guard case .object(let root) = try JSONValue(from: decoder) else { throw SourceError.invalidConfiguration("播放接口未返回有效对象。") }
        var record = root
        if case .object(let nested) = root["data"] { record.merge(nested) { _, new in new } }
        if case .object(let nested) = record["url"] { record.merge(nested) { _, new in new } }
        let raw = record["url"] ?? record["play_url"] ?? record["videoUrl"] ?? record["data"]
        let value: String?
        if case .array(let list) = raw {
            value = list.lazy.compactMap { entry -> String? in
                if case .object(let item) = entry { return item["url"]?.text }
                guard case .string(let text) = entry,
                      text.hasPrefix("/") || text.lowercased().hasPrefix("https://") || text.lowercased().hasPrefix("http://")
                else { return nil }
                return text
            }.first
        } else { value = raw?.text }
        guard let value, !ConfigurationImport.clean(value).isEmpty else { throw SourceError.invalidConfiguration("播放接口没有返回视频地址。") }
        url = ConfigurationImport.clean(value)
        playUrl = record["playUrl"]?.text
        parse = record["parse"]
        jx = record["jx"]
        func fields(_ candidate: JSONValue?) -> [String: JSONValue]? {
            if case .object(let values) = candidate { return values }
            if case .string(let text) = candidate {
                return try? JSONDecoder().decode([String: JSONValue].self, from: Data(text.utf8))
            }
            return nil
        }
        header = fields(record["header"])
        var extra = fields(record["headers"]) ?? [:]
        for key in ["User-Agent", "user-agent", "Referer", "referer"] where record[key] != nil { extra[key] = record[key] }
        headers = extra
    }
    public var requiresParser: Bool {
        [parse, jx].contains { value in
            guard let text = value?.text else { return false }
            return text == "1" || text == "true"
        }
    }
}
public struct ResolvedPlayback: Sendable {
    public let url: URL
    public let headers: [String: String]
    public let requiresWebParsing: Bool
    public init(url: URL, headers: [String: String], requiresWebParsing: Bool = false) {
        self.url = url; self.headers = headers; self.requiresWebParsing = requiresWebParsing
    }
}
public struct DrivePlaybackRequest: LocalizedError, Sendable {
    public let share: CloudShare
    public init(share: CloudShare) { self.share = share }
    public var errorDescription: String? { "接口返回了网盘分享，请使用网盘线路。" }
}

public actor PlaybackResolver {
    private let repository: CatalogRepository
    private let parserRepository = ParserRepository()
    public init(repository: CatalogRepository = CatalogRepository()) { self.repository = repository }
    public func resolve(site: SourceSite, episode: Episode, line: String) async throws -> URL {
        try await resolveResource(site: site, episode: episode, line: line).url
    }
    public func resolveResource(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil) async throws -> ResolvedPlayback {
        guard CloudShare(episode.address) == nil, !site.isHuBan else {
            throw SourceError.invalidConfiguration("请在网盘线路里打开对应的分享文件夹。")
        }
        if site.isDouban {
            guard let url = DoubanCatalog.trailer(episode.address) else { throw SourceError.invalidURL }
            return ResolvedPlayback(url: url, headers: [:])
        }
        var requiresWeb = false
        var headers = site.headers
        var address = ConfigurationImport.clean(episode.address)
        var prefix = site.playUrl
        var declared = [String: String]()
        if site.type == 4 {
            let data = try await repository.requestData(site: site, parameters: ["play": address, "flag": line])
            let descriptor = try JSONDecoder().decode(PlaybackDescriptor.self, from: data)
            if site.isCompanion, let url = URL(string: descriptor.url), url.scheme == "cattv-media",
               url.host == site.companionProfile {
                _ = try CompanionLink.shared.media(url)
                return ResolvedPlayback(url: url, headers: [:])
            }
            requiresWeb = descriptor.requiresParser
            let extraHeaders = (descriptor.header ?? [:]).merging(descriptor.headers ?? [:]) { _, new in new }
            for (key, value) in extraHeaders {
                if let text = value.text, HeaderPolicy.isSendable(name: key, value: text) { declared[key] = text }
            }
            address = descriptor.url
            if let custom = descriptor.playUrl, !custom.isEmpty { prefix = custom }
        } else if site.htmlRuleSource, let url = URL(string: address), HTMLRuleCatalog.valid(url) {
            headers = [:]
            requiresWeb = !["mp4","mov","m3u8","m4v","mp3","m4a","aac"].contains(url.pathExtension.lowercased())
        } else if [0, 1].contains(site.type) {
            requiresWeb = prefix?.isEmpty == false
        } else { throw SourceError.unsupportedSource(site.type) }
        if let share = CloudShare(String(address.prefix { $0 != "|" })) { throw DrivePlaybackRequest(share: share) }
        if let divider = address.firstIndex(of: "|") {
            let options = String(address[address.index(after: divider)...])
            if options.contains("=") {
                address = String(address[..<divider])
                for field in options.split(separator: "&") {
                    let pair = field.split(separator: "=", maxSplits: 1)
                    guard pair.count == 2, let value = String(pair[1]).removingPercentEncoding else { continue }
                    let name = String(pair[0])
                    if ["referer", "user-agent", "origin", "accept"].contains(name.lowercased()),
                       HeaderPolicy.isSendable(name: name, value: value) { declared[name] = value }
                }
            }
        }
        if requiresWeb, parser == nil, let prefix, !prefix.isEmpty { address = prefix + address }
        if let base = URL(string: site.api), let dest = URL(string: address, relativeTo: base)?.absoluteURL {
            if !SourceConfiguration.sameServer(dest, as: base) {
                headers = headers.filter { !["authorization", "cookie", "x-emby-token", "x-api-key"].contains($0.key.lowercased()) }
            }
            if address.hasPrefix("/") || address.hasPrefix("./") || address.hasPrefix("../") ||
                (!requiresWeb && parser == nil && dest.scheme != nil && ["mp4","mov","m3u8","m4v","mp3","m4a"].contains(dest.pathExtension.lowercased())) {
                address = dest.absoluteString
            }
        }
        for (key, value) in declared where !["host","connection","content-length","transfer-encoding"].contains(key.lowercased()) {
            headers = headers.filter { $0.key.lowercased() != key.lowercased() }
            headers[key] = value
        }
        if let parser { return try await parserRepository.resolve(endpoint: parser, input: address, headers: headers) }
        if requiresWeb, !site.htmlRuleSource, prefix?.isEmpty != false, let parsers = site.parsers, !parsers.isEmpty {
            return try await parserRepository.resolve(endpoints: parsers, input: address, headers: headers)
        }
        guard let url = URL(string: address), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil, url.user == nil, url.password == nil else { throw SourceError.invalidURL }
        return ResolvedPlayback(url: url, headers: headers, requiresWebParsing: requiresWeb || ["html", "htm"].contains(url.pathExtension.lowercased()))
    }
}
