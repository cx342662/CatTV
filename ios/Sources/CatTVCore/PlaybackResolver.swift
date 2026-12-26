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

    fileprivate static func unpack(_ input: JSONValue) -> JSONValue {
        var result = input
        for _ in 0..<4 {
            guard case .string(let raw) = result, raw.utf8.count <= 2_000_000 else { break }
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.lowercased().hasPrefix("https%3a%2f%2f") || trimmed.lowercased().hasPrefix("http%3a%2f%2f") {
                if let decoded = trimmed.removingPercentEncoding { result = .string(decoded) }
                break
            }
            guard let first = trimmed.first, ["{","[","\""].contains(first),
                  let value = try? JSONDecoder().decode(JSONValue.self, from: Data(trimmed.utf8)) else { break }
            result = value
        }
        return result
    }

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
            switch unpack(value) {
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
                    if case .string(let v) = unpack(entry), !addressLike(ConfigurationImport.clean(v)) {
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
        // Some endpoints return the original folder in url and playable
        // renditions in a separate field. Keep the folder out of the decoder.
        if choices.isEmpty {
            for key in ["play_url", "videoUrl", "urls", "playUrls"] {
                if let candidate = record[key], candidate != source {
                    visit(candidate, depth: 1)
                }
            }
        }
        for key in ["backup_url", "backupUrl", "backupUrls", "backup_urls", "backups", "backup"] {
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
        var node = Self.unpack(try JSONValue(from: decoder))
        var record = [String:JSONValue]()
        var combined = [String:JSONValue]()
        var folders = [CloudShare]()
        for _ in 0..<6 {
            guard case .object(let row) = node else {
                record["url"] = node
                break
            }
            record.merge(row) { _, new in new }
            func put(_ name: String, _ value: JSONValue) {
                combined = combined.filter { $0.key.lowercased() != name.lowercased() }
                combined[name] = value
            }
            for key in ["header", "headers"] {
                if let field = row[key], case .object(let values) = Self.unpack(field) {
                    for (name, value) in values { put(name, value) }
                }
            }
            for (name, value) in row {
                switch name.lowercased() {
                case "user-agent": put("User-Agent", value)
                case "referer": put("Referer", value)
                case "origin": put("Origin", value)
                case "cookie": put("Cookie", value)
                default: break
                }
            }
            if let raw = row["url"] {
                let url = Self.unpack(raw)
                if case .object(let child) = url, child["url"] != nil { node = url; continue }
                // A drive "url" may identify the original folder while the
                // site's actual /play response is nested in data. Never use
                // arbitrary metadata URLs or forward folder credentials.
                if case .string(let text) = url,
                   let folder = CloudShare(ConfigurationImport.clean(text)),
                   let nested = row["data"], case .object(let child) = Self.unpack(nested),
                   ["url","urls","playUrls","play_url","videoUrl"].contains(where: { child[$0] != nil }),
                   !["parse", "jx"].contains(where: { ["1","true"].contains(row[$0]?.text ?? "") }) {
                    if !folders.contains(folder) { folders.append(folder) }
                    record.removeValue(forKey: "url")
                    record.removeValue(forKey: "header")
                    record.removeValue(forKey: "headers")
                    combined.removeAll()
                    node = .object(child)
                    continue
                }
                if case .string(let text) = url, ConfigurationImport.clean(text).isEmpty {
                    record.removeValue(forKey: "url")
                } else if case .null = url {
                    record.removeValue(forKey: "url")
                } else {
                    record["url"] = url
                    break
                }
            }
            if let nested = row["data"] {
                node = Self.unpack(nested)
                if case .object = node { continue }
                record["data"] = node
            }
            break
        }
        let address = record["url"] ?? record["play_url"] ?? record["videoUrl"]
        let fallback: JSONValue?
        switch record["data"] {
        case .string, .array: fallback = record["data"]
        default: fallback = nil
        }
        let raw = address ?? record["urls"] ?? record["playUrls"] ?? fallback
        let options = Self.options(raw, record: record)
        choices = options.0
        shares = options.1 + folders.filter { !options.1.contains($0) }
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
        if let rawFolder = address?.text,
           let folder = CloudShare(ConfigurationImport.clean(rawFolder)), !choices.isEmpty {
            // A sibling rendition may use another host. Only that rendition's
            // own explicit headers can supply its credentials.
            let destination = URL(string: String(first.prefix { $0 != "|" }))
            let flat = combined.compactMapValues(\.text)
            let allowed = destination.map { MediaPolicy.fields(flat, from: folder.url, to: $0) } ?? [:]
            header = nil
            headers = allowed.mapValues(JSONValue.string)
        } else {
            header = fields(record["header"])
            headers = combined
        }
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
    public internal(set) var backups: [ResolvedPlayback]
    public var cookies: [HTTPCookie]
    public var line = ""
    public var start = 0.0
    public var live = false
    public var audio: [String] = []
    public var subtitles: [String] = []
    public func headerValue(_ name: String) -> String? { headers.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value }
    public var userAgent: String? { headerValue("User-Agent") }
    public var referer: String? { headerValue("Referer") }
    public var origin: String? { headerValue("Origin") }
    public var cookie: String? { MediaPolicy.cookieHeader(headerValue("Cookie"), updates: cookies.filter { MediaPolicy.matches($0, url: url) }) }
    public var contentType: String? { headerValue("Content-Type") }
    public var format: String { url.pathExtension.lowercased() }
    public var needsProxy: Bool {
        guard !url.isFileURL else { return false }
        return !headers.isEmpty || !cookies.isEmpty || url.scheme == "cattv-media" ||
            (["", "php", "asp", "aspx", "do", "jsp"].contains(format) && !requiresWebParsing)
    }
    public init(url: URL, headers: [String: String], requiresWebParsing: Bool = false,
                title: String = "", backups: [ResolvedPlayback] = [], cookies: [HTTPCookie] = []) {
        self.cookies = cookies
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
    private static func allowedInline(_ name: String, _ value: String) -> Bool {
        MediaPolicy.transferable.contains(name.lowercased()) || (name.lowercased() == "cookie" && value.contains("="))
    }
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
            var values = MediaPolicy.fields(headers, from: base ?? url, to: url)
            func merge(_ name: String, _ value: String, local: Bool) {
                MediaPolicy.put(name, value, into: &values)
            }
            for (key, value) in MediaPolicy.fields(declared, from: resources.first?.url ?? url, to: url) {
                merge(key, value, local: false)
            }
            for header in ["header", "headers"] {
                if let raw = part.fields[header], case .object(let fields) = PlaybackDescriptor.unpack(raw) {
                    for (key, value) in fields { if let text = value.text { merge(key, text, local: true) } }
                }
            }
            if pieces.count == 2 {
                for field in pieces[1].split(separator: "&") {
                    let pair = field.split(separator: "=", maxSplits: 1)
                    guard pair.count == 2, let value = String(pair[1]).removingPercentEncoding,
                          Self.allowedInline(String(pair[0]), value) else { continue }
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
    public func prepare(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil, trace: PlaybackTrace? = nil, allowBackup: Bool = true) async throws -> (ResolvedPlayback, [URL: Data]) {
        let resource = try await candidates(site: site, episode: episode, line: line, parser: parser, trace: trace)
        let options = [resource] + resource.backups
        var lastError: Error = SourceError.invalidURL
        let limit = allowBackup ? min(options.count, 4) : 1
        for (index, choice) in options.prefix(limit).enumerated() {
            try Task.checkCancellation()
            do {
                let (prepared, lists) = try await prepareChoice(choice, site: site, line: line, trace: trace)
                var resolved = prepared
                resolved.backups = Array(options.dropFirst(index + 1))
                return (resolved, lists)
            } catch {
                try Task.checkCancellation()
                if error is CancellationError { throw error }
                lastError = error
                if index + 1 < limit { trace?.mark("播放列表预检失败，尝试本集备用地址") }
            }
        }
        throw lastError
    }

    public func prepareChoice(_ choice: ResolvedPlayback, site: SourceSite, line: String, trace: PlaybackTrace? = nil) async throws -> (ResolvedPlayback, [URL: Data]) {
        var resource = choice
        resource.line = line
        let updates = await repository.mediaCookies(site: site, url: resource.url)
        if !updates.isEmpty {
            resource.cookies.removeAll { existing in
                updates.contains { $0.name == existing.name && $0.path == existing.path && $0.domain == existing.domain }
            }
            resource.cookies += updates
        }
        try Task.checkCancellation()
        guard site.isCatPawDirectory || site.isDirectoryFeed,
              !["mp4", "mov", "m4v", "mkv"].contains(resource.format) else { return (resource, [:]) }
        let result = try await CatPawStream.load(resource, using: repository, trace: trace)
        resource.cookies = result.cookies
        return (resource, result.lists)
    }

    public func resolveResource(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil, trace: PlaybackTrace? = nil) async throws -> ResolvedPlayback {
        let resource = try await candidates(site: site, episode: episode, line: line, parser: parser, trace: trace)
        if (site.isCatPawDirectory || site.isDirectoryFeed) && !["m3u8","mp4","mov","m4v","mkv"].contains(resource.format) {
            return try await prepareChoice(resource, site: site, line: line, trace: trace).0
        }
        return resource
    }

    private func candidates(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint?, trace: PlaybackTrace?) async throws -> ResolvedPlayback {
        if site.isDirectoryFeed {
            guard let media = URL(string: episode.address), CatPawPlayer.accepts(media) else {
                throw SourceError.invalidConfiguration("本集没有返回直连视频，请更换线路。")
            }
            return ResolvedPlayback(url: media, headers: ["User-Agent": "CatTV/0.1.0 (iOS)"])
        }
        if site.isCatPawDirectory {
            if let share = CloudShare(episode.address) { throw DrivePlaybackRequest(share: share) }
            let request = try CatPawPlayer.request(site, episode.address)
            guard let page = request.url else { throw SourceError.invalidURL }
            let data = try await repository.directoryPage(request)
            try Task.checkCancellation()
            do {
                let result = try CatPawPlayer.decode(data, page: page)
                trace?.mark("网页匹配本集公开直链")
                return result
            } catch let request as DrivePlaybackRequest {
                trace?.mark("本集返回网盘分享")
                throw request
            } catch {
                trace?.mark("播放页面未通过本集地址校验")
                throw error
            }
        }
        let inputShare = CloudShare(episode.address)
        guard !site.isHuBan, inputShare.map({ site.canResolveShare($0) }) ?? true else {
            throw SourceError.invalidConfiguration("请在网盘线路里打开对应的分享文件夹。")
        }
        if site.isDouban {
            guard let url = DoubanCatalog.trailer(episode.address) else { throw SourceError.invalidURL }
            return ResolvedPlayback(url: url, headers: [:])
        }
        var options = [PlaybackDescriptor.Choice]()
        var requiresWeb = false
        var headers = site.headers
        var address = inputShare?.url.absoluteString ?? ConfigurationImport.clean(episode.address)
        var prefix = site.playUrl
        var declared = [String: String]()
        if site.type == 4 {
            let data = try await repository.invoke(.playerContent, site: site, parameters: ["play": address, "flag": line], trace: trace)
            let descriptor = try JSONDecoder().decode(PlaybackDescriptor.self, from: data)
            if site.isCompanion, let url = URL(string: descriptor.url), url.scheme == "cattv-media",
               url.host == site.companionProfile {
                _ = try CompanionLink.shared.media(url)
                return ResolvedPlayback(url: url, headers: [:])
            }
            if descriptor.choices.isEmpty, let share = descriptor.shares.first {
                throw DrivePlaybackRequest(share: share, alternatives: descriptor.shares)
            }
            if let inputShare, descriptor.requiresParser {
                // Never pass a drive link to a third-party web parser.
                throw DrivePlaybackRequest(share: inputShare)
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
        } else if site.type == 3, let candidate = URL(string: String(address.prefix { $0 != "|" })),
                  ["http","https"].contains(candidate.scheme?.lowercased() ?? ""), candidate.host != nil,
                  ["m3u8","mp4","mov","m4v","mkv","webm","m4a","mp3","flac","ts"].contains(candidate.pathExtension.lowercased()) {
            headers = MediaPolicy.fields(headers, from: URL(string: site.api), to: candidate)
            prefix = nil
        } else { throw SourceError.unsupportedSource(site.type) }
        if !requiresWeb, (parser == nil || inputShare != nil), !options.isEmpty {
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
                    if Self.allowedInline(name, value),
                       HeaderPolicy.isSendable(name: name, value: value) { declared[name] = value }
                }
            }
        }
        if requiresWeb, parser == nil, let prefix, !prefix.isEmpty { address = prefix + address }
        if let base = URL(string: site.api), let dest = URL(string: address, relativeTo: base)?.absoluteURL {
            if !SourceConfiguration.sameServer(dest, as: base) {
                headers = MediaPolicy.fields(headers, from: base, to: dest)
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
