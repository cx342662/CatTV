import Foundation

public struct PlaybackDescriptor: Decodable, Sendable {
    public let url: String
    public let playUrl: String?
    public let parse: JSONValue?
    public let jx: JSONValue?
    public let header: [String: JSONValue]?
    public let headers: [String: JSONValue]?
    public struct Choice: Sendable {
        public let address: String
        public let name: String
        let fields: [String: JSONValue]
    }
    public let choices: [Choice]
    public let shares: [CloudShare]

    private static func options(_ source: JSONValue?, record: [String: JSONValue]) -> ([Choice], [CloudShare]) {
        var choices = [Choice]()
        var shares = [CloudShare]()
        var seen = Set<String>()
        var budget = 256
        func addressLike(_ value: String) -> Bool {
            let lower = value.lowercased()
            return lower.hasPrefix("https://") || lower.hasPrefix("http://") || lower.hasPrefix("/") ||
                lower.hasPrefix("./") || lower.hasPrefix("../") || lower.hasPrefix("cattv-media://")
        }
        func visit(_ value: JSONValue?, label: String = "", fields: [String: JSONValue] = [:], depth: Int = 0) {
            guard let value, budget > 0, depth < 5, choices.count < 16, shares.count < 64 else { return }
            budget -= 1
            switch value {
            case .object(let row):
                let name = row["name"]?.text ?? row["quality"]?.text ?? row["title"]?.text ?? label
                let target = row["url"] ?? row["play_url"] ?? row["videoUrl"] ?? row["shareUrl"]
                if let target {
                    visit(target, label: name, fields: row, depth: depth + 1)
                } else {
                    for key in row.keys.sorted().prefix(32) {
                        if case .string(let raw) = row[key], addressLike(raw) {
                            visit(.string(raw), label: key, depth: depth + 1)
                        }
                    }
                }
            case .array(let list):
                var pending = ""
                for entry in list.prefix(96) {
                    if case .string(let v) = entry, !addressLike(ConfigurationImport.clean(v)) {
                        pending = v.utf8.count < 65 && !v.contains("://") ? v : ""
                    } else {
                        visit(entry, label: pending.isEmpty ? label : pending, fields: fields, depth: depth + 1)
                        pending = ""
                    }
                }
            case .string(let raw):
                let address = ConfigurationImport.clean(raw)
                guard !address.isEmpty, address.utf8.count <= 16_384,
                      !["null", "undefined", "about:blank"].contains(address.lowercased()),
                      addressLike(address) || (depth == 0 && !address.contains("://")) else { return }
                if let share = CloudShare(String(address.prefix { $0 != "|" })) {
                    if !shares.contains(share) { shares.append(share) }
                    return
                }
                guard !PlaybackLine.isPreview(label), seen.insert(address).inserted else { return }
                let title = label.count <= 28 && !label.contains("://") && !label.contains("?") ? label : ""
                choices.append(Choice(address: address, name: title, fields: fields))
            default: return
            }
        }
        visit(source)
        for key in ["backup_url", "backupUrl", "backupUrls", "backup_urls"] {
            if let value = record[key] { visit(value, depth: 1) }
        }
        let keys = ["panUrls","pan_urls","panUrl","pan_url","shareUrls","share_urls","shareUrl","share_url"]
        if keys.contains(where: { record[$0] != nil }),
           let data = try? JSONEncoder().encode(record.filter { keys.contains($0.key) }),
           let fields = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            for share in CloudShare.explicitFields(in: fields) where !shares.contains(share) {
                if shares.count == 64 { break }
                shares.append(share)
            }
        }
        return (choices, shares)
    }
    public init(from decoder: Decoder) throws {
        guard case .object(let root) = try JSONValue(from: decoder) else { throw SourceError.invalidConfiguration("播放接口未返回有效对象。") }
        var record = root
        if case .object(let nested) = root["data"] { record.merge(nested) { _, new in new } }
        if case .object(let nested) = record["url"], nested["url"] != nil { record.merge(nested) { _, new in new } }
        let address = record["url"] ?? record["play_url"] ?? record["videoUrl"]
        let fallback: JSONValue?
        switch record["data"] {
        case .string, .array: fallback = record["data"]
        default: fallback = nil
        }
        let raw = address ?? record["urls"] ?? record["playUrls"] ?? fallback
        let options = Self.options(raw, record: record)
        choices = options.0
        shares = options.1
        guard let first = choices.first?.address ?? shares.first?.url.absoluteString else {
            throw SourceError.invalidConfiguration("播放接口没有返回视频或网盘地址。")
        }
        url = first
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
    public let title: String
    public let backups: [ResolvedPlayback]
    public init(url: URL, headers: [String: String], requiresWebParsing: Bool = false,
                title: String = "", backups: [ResolvedPlayback] = []) {
        self.title = title
        self.backups = backups
        self.url = url; self.headers = headers; self.requiresWebParsing = requiresWebParsing
    }
}
public struct DrivePlaybackRequest: LocalizedError, Sendable {
    public let share: CloudShare
    public let shares: [CloudShare]
    public init(share: CloudShare, alternatives: [CloudShare] = []) {
        self.share = share
        self.shares = [share] + alternatives.filter { $0 != share }
    }
    public var errorDescription: String? { "接口返回了网盘分享，请使用网盘线路。" }
}

public actor PlaybackResolver {
    private let repository: CatalogRepository
    private let parserRepository = ParserRepository()
    public init(repository: CatalogRepository = CatalogRepository()) { self.repository = repository }
    static func direct(_ options: [PlaybackDescriptor.Choice], base: URL?, headers: [String: String],
                       declared: [String: String], web: Bool = false) throws -> ResolvedPlayback {
        var seen = Set<URL>()
        var resources = [ResolvedPlayback]()
        for part in options {
            let pieces = part.address.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
            var address = String(pieces[0])
            if address.hasPrefix("//") && base == nil { address = "https:" + address }
            let relative = address.hasPrefix("/") || address.hasPrefix("./") || address.hasPrefix("../") ||
                ["mp4","m3u8","mkv","mov","flv","m4v","webm","mp3"].contains(URL(string: address)?.pathExtension.lowercased() ?? "")
            guard let url = URL(string: address, relativeTo: relative ? base : nil)?.absoluteURL,
                  ["https","http"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
                  url.user == nil, url.password == nil, !address.contains("\\"),
                  CloudShare(url.absoluteString) == nil, seen.insert(url).inserted else { continue }
            var values = headers
            let privateKeys = ["authorization", "cookie", "x-api-key", "x-emby-token", "proxy-authorization"]
            if let base, !SourceConfiguration.sameServer(url, as: base) {
                values = values.filter { !privateKeys.contains($0.key.lowercased()) }
            }
            func merge(_ name: String, _ value: String, local: Bool) {
                let key = name.lowercased()
                guard !["connection","host","transfer-encoding","content-length"].contains(key),
                      HeaderPolicy.isSendable(name: name, value: value) else { return }
                if !local && privateKeys.contains(key) && resources.first.map({ !SourceConfiguration.sameServer(url, as: $0.url) }) == true { return }
                values = values.filter { $0.key.lowercased() != key }
                values[name] = value
            }
            for (key, value) in declared { merge(key, value, local: false) }
            for header in ["header", "headers"] {
                if case .object(let fields) = part.fields[header] {
                    for (key, value) in fields { if let text = value.text { merge(key, text, local: true) } }
                }
            }
            if pieces.count == 2 {
                for field in pieces[1].split(separator: "&") {
                    let pair = field.split(separator: "=", maxSplits: 1)
                    guard pair.count == 2, ["referer","origin","user-agent","accept"].contains(pair[0].lowercased()),
                          let value = String(pair[1]).removingPercentEncoding else { continue }
                    merge(String(pair[0]), value, local: true)
                }
            }
            let explicitParse = [part.fields["parse"], part.fields["jx"]].contains { ["1","true"].contains($0?.text ?? "") }
            let needsWeb = web || explicitParse || ["html","htm"].contains(url.pathExtension.lowercased())
            resources.append(ResolvedPlayback(url: url, headers: values, requiresWebParsing: needsWeb, title: part.name))
        }
        guard let first = resources.first else { throw SourceError.invalidURL }
        return ResolvedPlayback(url: first.url, headers: first.headers, requiresWebParsing: first.requiresWebParsing,
                                title: first.title, backups: Array(resources.dropFirst()))
    }

    public func resolve(site: SourceSite, episode: Episode, line: String) async throws -> URL {
        try await resolveResource(site: site, episode: episode, line: line).url
    }
    public func prepare(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil) async throws -> (ResolvedPlayback, [URL: Data]) {
        let resource = try await resolveResource(site: site, episode: episode, line: line, parser: parser)
        guard site.catPawHasEpisodes || site.isDirectoryFeed, resource.url.pathExtension.lowercased() == "m3u8" else {
            return (resource, [:])
        }
        let playlists = try await CatPawStream.load(resource, using: repository)
        return (resource, playlists)
    }

    public func resolveResource(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil) async throws -> ResolvedPlayback {
        if site.isDirectoryFeed {
            guard let media = URL(string: episode.address), CatPawDirectory.external(media),
                  ["m3u8","mp4","mov","m4v","mkv"].contains(media.pathExtension.lowercased()) else {
                throw SourceError.invalidConfiguration("本集没有返回直连视频，请更换线路。")
            }
            return ResolvedPlayback(url: media, headers: ["User-Agent": "CatTV/0.1.0 (iOS)"])
        }
        if site.catPawKind == .pianku, site.isCatPawDirectory {
            let request = try CatPawPlayer.request(site, episode.address)
            guard let page = request.url else { throw SourceError.invalidURL }
            let data = try await repository.directoryPage(request)
            try Task.checkCancellation()
            return try CatPawPlayer.decode(data, page: page)
        }
        guard CloudShare(episode.address) == nil, !site.isHuBan else {
            throw SourceError.invalidConfiguration("请在网盘线路里打开对应的分享文件夹。")
        }
        if site.isDouban {
            guard let url = DoubanCatalog.trailer(episode.address) else { throw SourceError.invalidURL }
            return ResolvedPlayback(url: url, headers: [:])
        }
        var options = [PlaybackDescriptor.Choice]()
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
            if descriptor.choices.isEmpty, let share = descriptor.shares.first {
                throw DrivePlaybackRequest(share: share, alternatives: descriptor.shares)
            }
            options = descriptor.choices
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
        if !requiresWeb, parser == nil, !options.isEmpty {
            return try Self.direct(options, base: URL(string: site.api), headers: headers, declared: declared)
        }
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
