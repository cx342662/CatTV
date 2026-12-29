import Foundation

// Android's push format embeds a form-encoded header dictionary between
// @Headers= and @. Decode only the dictionary; signed URL bytes are opaque.
enum MediaAddress {
    static let extensions: Set<String> = ["mp4","m3u8","mkv","mov","flv","m4v","webm","mp3","m4a","aac","ts","flac"]

    static func relativeMedia(_ value: String, playerOption: Bool = false) -> Bool {
        // A callback in the query or a |Referer=https://... option does not
        // make a relative path absolute. Never decode the signed query here.
        let raw = value.prefix { $0 != "|" }
        let address = raw.range(of: "@Headers=").map { raw[..<$0.lowerBound] } ?? raw
        guard !address.contains("\\"), let url = URL(string: String(address)),
              url.scheme == nil, !url.path.isEmpty else { return false }
        if extensions.contains(url.pathExtension.lowercased()) { return true }
        // Only an explicit player result may supply a bare dynamic route.
        // A label, a simple opaque ID and an episode's input are not routes.
        return playerOption && url.pathExtension.isEmpty && url.path.contains("/") &&
            !url.path.hasSuffix("/") && url.query?.isEmpty == false
    }

    static func marked(_ input: String) throws -> (address: String, fields: [String: String]) {
        guard let start = input.range(of: "@Headers=") else { return (input, [:]) }
        guard let end = input[start.upperBound...].firstIndex(of: "@"),
              input[start.upperBound..<end].utf8.count <= 16_384,
              let json = input[start.upperBound..<end].replacingOccurrences(of: "+", with: " ").removingPercentEncoding,
              let row = try? JSONSerialization.jsonObject(with: Data(json.utf8)) as? [String: Any],
              row.count <= 48 else { throw SourceError.invalidConfiguration("本集附带的请求头格式无效。") }
        let address = String(input[..<start.lowerBound]) + String(input[input.index(after: end)...])
        guard !address.isEmpty, !address.contains("@Headers=") else { throw SourceError.invalidURL }
        var fields = [String: String]()
        for key in row.keys.sorted() {
            guard let value = row[key] as? String, !value.isEmpty else { continue }
            MediaPolicy.put(key, value, into: &fields)
        }
        return (address, fields)
    }

    // Only explicit links are eligible. Never pass headers embedded in a
    // marked address to the site's resolver or to an unrelated destination.
    static func original(_ address: String, relativeTo base: URL?) -> URL? {
        let path = String(address.prefix { $0 != "|" })
        guard !path.contains("\\"), let url = URL(string: path, relativeTo: base)?.absoluteURL,
              ["https", "http"].contains(url.scheme?.lowercased() ?? ""),
              url.user == nil, url.password == nil, url.host != nil else { return nil }
        return url
    }

    static func feed(_ address: String, base: URL) -> ResolvedPlayback? {
        guard let parsed = try? marked(address) else { return nil }
        let parts = parsed.address.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
        guard let text = parts.first, !text.isEmpty, !text.contains("\\"),
              text.hasPrefix("/") || text.hasPrefix("./") || text.hasPrefix("../") ||
                text.lowercased().hasPrefix("https://") || text.lowercased().hasPrefix("http://") || relativeMedia(String(text)),
              let url = URL(string: String(text), relativeTo: base)?.absoluteURL,
              CatPawPlayer.accepts(url), !PlaybackLine.isPreview(url.lastPathComponent) else { return nil }
        var headers = ["User-Agent": "CatTV/0.1.0 (iOS)"]
        func include(_ key: String, _ value: String) {
            // An auto-discovered public feed cannot provide credentials.
            guard MediaPolicy.transferable.contains(key.lowercased()) else { return }
            if ["referer","origin"].contains(key.lowercased()) {
                guard let ref = URL(string: value), ref.query == nil, ref.fragment == nil,
                      SourceConfiguration.sameServer(ref, as: base) || SourceConfiguration.sameServer(ref, as: url) else { return }
            }
            MediaPolicy.put(key, value, into: &headers)
        }
        for (key, value) in parsed.fields { include(key, value) }
        if parts.count == 2 {
            for pair in parts[1].split(separator: "&").prefix(24) {
                let terms = pair.split(separator: "=", maxSplits: 1)
                if terms.count == 2, let value = String(terms[1]).removingPercentEncoding {
                    include(String(terms[0]), value)
                }
            }
        }
        return ResolvedPlayback(url: url, headers: headers)
    }
}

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
        var fields: [String: JSONValue]
        // Index of the first option covered by each enclosing header block.
        // A quality group may have a different origin from the previous one.
        var groups: [HeaderGroup] = []
    }
    struct HeaderGroup: Sendable {
        let first: Int
        let headers: [String: String]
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

    static func affirmative(_ value: JSONValue?) -> Bool {
        guard let text = value?.text?.trimmingCharacters(in: .whitespacesAndNewlines) else { return false }
        return ["1","true"].contains(text.lowercased())
    }

    // MIME and format are hints. They never authorize a plugin / DRM URL.
    static func hint(_ row: [String:JSONValue]) -> String? {
        for key in ["contentType", "content_type", "mimeType", "format", "type"] {
            guard let raw = row[key]?.text else { continue }
            let mime = raw.lowercased().split(separator: ";").first?.trimmingCharacters(in: .whitespaces) ?? ""
            switch mime {
            case "application/x-mpegurl","application/vnd.apple.mpegurl","audio/mpegurl","hls","m3u8": return "m3u8"
            case "video/mp4","mp4","m4v": return "mp4"
            case "video/webm","webm": return "webm"
            case "video/x-matroska","mkv": return "mkv"
            case "audio/mpeg","mp3": return "mp3"
            case "audio/aac","aac": return "aac"
            case "text/html","html": return "html"
            default: continue
            }
        }
        return nil
    }

    static func scalarHeaders(_ row: [String:JSONValue]) -> [String:JSONValue] {
        var result = [String:JSONValue]()
        for key in row.keys.sorted() {
            let name: String
            switch key.lowercased() {
            case "useragent", "user_agent", "user-agent": name = "User-Agent"
            case "referer","referrer": name = "Referer"
            case "origin": name = "Origin"
            case "cookie": name = "Cookie"
            default: continue
            }
            if let text = row[key]?.text, HeaderPolicy.isSendable(name: name, value: text) { result[name] = .string(text) }
        }
        return result
    }

    static func playerHeaders(_ row: [String: JSONValue]) -> [String: String] {
        var result = [String: String]()
        for key in ["header", "headers"] {
            guard let raw = row[key], case .object(let fields) = unpack(raw) else { continue }
            for (name, value) in fields {
                if let text = value.text { MediaPolicy.put(name, text, into: &result) }
            }
        }
        for (name, value) in scalarHeaders(row) {
            if let text = value.text { MediaPolicy.put(name, text, into: &result) }
        }
        return result
    }

    // Recurse into named renditions only, never sibling ads, recommendations
    // or unrelated metadata objects that happen to contain another "url".
    static func qualityLabel(_ key: String) -> Bool {
        guard key.utf8.count <= 48 else { return false }
        let value = key.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        return ["sd","hd","fhd","uhd","auto","original","source","2k","4k","8k",
                "流畅","标清","高清","超清","蓝光","原画","原画质","自动","默认"].contains(value)
            || value.range(of: #"^(?:240|360|480|540|720|1080|1440|2160|4320)p?(?:[ _-]?(?:hdr|sdr|hevc|h26[45]))?$"#,
                           options: .regularExpression) != nil
    }

    private static func hasExtractionCode(_ values: [String:JSONValue]) -> Bool {
        values.contains { key, value in
            ["password","pwd","passcode","extractioncode"].contains(key.lowercased())
                && value != .null && value.text != ""
        }
    }

    private static let fileFields = ["files", "fileList", "file_list"]

    // Do not let an inner response reset a restriction on its outer envelope.
    private static func allowsCatPawContent(_ row: [String: JSONValue], fileList: Bool = true) -> Bool {
        guard !hasExtractionCode(row) else { return false }
        for (key, flag) in row {
            let name = key.lowercased().replacingOccurrences(of: "_", with: "")
            // Ordinary options support explicit web parsing and already
            // validate the service status. File lists are direct-only.
            if !fileList && ["parse", "jx", "code", "status"].contains(name) { continue }
            switch name {
            case "trial", "istrial", "trysee", "preview", "ispreview", "sample", "isdir", "isfolder", "folder",
                 "vip", "isvip", "needvip", "pay", "paid", "ispaid", "needpay", "points", "needlogin", "drm",
                 "encrypt", "encrypted", "parse", "jx", "locked", "restricted", "islocked":
                guard ["false", "0"].contains(flag.text?.lowercased() ?? "") else { return false }
            case "playable", "canplay", "success":
                guard affirmative(flag) else { return false }
            case "code", "status":
                guard ["0", "1", "200"].contains(flag.text ?? "") else { return false }
            default: break
            }
        }
        return true
    }

    // Local code cannot request a parser, attach credentials, hand off to
    // WebKit or expose a proxy. Require one explicit media URL.
    static func localPythonMedia(_ data: Data) throws -> URL {
        guard data.count <= 64 * 1024,
              let row = try? JSONDecoder().decode([String: JSONValue].self, from: data),
              allowsCatPawContent(row), hint(row) != "html", scalarHeaders(row).isEmpty,
              ["header", "headers", "playUrl", "play_url"].allSatisfy({ key in
                  guard let value = row[key] else { return true }
                  return value == .null || value == .string("") || unpack(value) == .object([:])
              }),
              row["proxy"].map({ ["0", "false"].contains($0.text?.lowercased() ?? "") }) ?? true,
              case .string(let address)? = row["url"], !address.contains("|"), !address.contains("\\"),
              !address.lowercased().contains("@headers="), address.rangeOfCharacter(from: .whitespacesAndNewlines) == nil,
              let url = URL(string: address), url.scheme?.lowercased() == "https", CatPawDirectory.external(url),
              MediaAddress.extensions.contains(url.pathExtension.lowercased()),
              !PlaybackLine.isPreview(url.lastPathComponent),
              !CloudShare.Provider.allCases.contains(where: { CloudShare.allowsPage(url, provider: $0) }) else {
            throw SourceError.invalidConfiguration("本地 PY 未返回可直接播放的 HTTPS 媒体地址。")
        }
        return url
    }

    private static func matchesEpisodeFields(_ file: [String: JSONValue], target: CloudEpisodeTarget) -> Bool {
        for key in ["episode", "episodeNumber", "episode_number"] where file[key] != nil {
            guard Int(file[key]?.text ?? "") == target.part else { return false }
        }
        for key in ["season", "seasonNumber", "season_number"] where file[key] != nil {
            guard let n = Int(file[key]?.text ?? ""), n == target.season else { return false }
        }
        return true
    }

    // A supported HTTP player response may identify an episode inside an explicit file
    // list. Match by labels, never by array order or the numeric CDN asset ID.
    private static func catPawFile(_ record: [String: JSONValue], episode: String, line: String) -> JSONValue? {
        let keys = fileFields.filter { record[$0] != nil }
        guard keys.count == 1, let key = keys.first, let raw = record[key],
              case .array(let files) = unpack(raw), (1...512).contains(files.count) else { return nil }
        let lineSeason = MediaSeason.number(line)
        if let lineSeason, let partSeason = MediaSeason.number(episode), lineSeason != partSeason { return nil }
        let target = CloudEpisodeTarget(episode: episode, season: lineSeason)
        if files.count == 1 {
            guard case .object(let file) = unpack(files[0]), allowsCatPawContent(file),
                  !["html", "aac", "mp3"].contains(hint(file) ?? "") else { return nil }
            if let target, !matchesEpisodeFields(file, target: target) { return nil }
            return singleFile(record, episode: episode, line: line)
        }
        guard let target else { return nil }
        var selected: JSONValue?
        for value in files {
            guard case .object(let file) = unpack(value) else { return nil }
            let labels = ["fileName", "file_name", "name", "title"].compactMap { file[$0]?.text }
            let matches = labels.contains { label in
                let text = MediaSeason.part(label) == nil ? (label as NSString).deletingPathExtension : label
                return CloudEpisodeTarget(episode: text, season: nil) == target
            }
            guard matches else { continue }
            guard selected == nil, allowsCatPawContent(file),
                  !["html", "aac", "mp3"].contains(hint(file) ?? "") else { return nil }
            guard matchesEpisodeFields(file, target: target) else { return nil }
            selected = .object(file)
        }
        guard let selected else { return nil }
        // Reuse single-file checks (including conflicting URL/label identities).
        // Do not inherit credentials or format hints from the containing folder.
        return singleFile([key: .array([selected])], episode: episode, line: line)
    }

    // Some authorized /play endpoints return a single file alongside the
    // original folder. A directory listing is not a list of fallback qualities.
    // Require one explicit video, with neither an access gate nor a web parser.
    private static func singleFile(_ record: [String:JSONValue], episode: String?, line: String?) -> JSONValue? {
        let arrays = fileFields.compactMap { record[$0] }
        guard arrays.count == 1, case .array(let files) = unpack(arrays[0]), files.count == 1,
              case .object(var file) = unpack(files[0]) else { return nil }
        for entry in [record, file] {
            for key in ["trial","preview","is_dir","isDir","isFolder","folder","vip","needVip","need_vip",
                        "pay","paid","needPay","needLogin","need_login","drm","encrypted","parse","jx"] {
                if let value = entry[key], !["false","0",""].contains(value.text?.lowercased() ?? "-") { return nil }
            }
            if hasExtractionCode(entry) { return nil }
            for key in ["playable","canPlay","can_play"] where entry[key] != nil && !affirmative(entry[key]) { return nil }
        }
        let media = ["url","play_url","videoUrl","playUrl"].compactMap { file[$0]?.text }
            .map { ConfigurationImport.clean($0) }.filter { !$0.isEmpty }
        guard let raw = media.first, Set(media).count == 1,
              let url = URL(string: String(raw.prefix { $0 != "|" })),
              url.user == nil, url.password == nil, CloudShare(raw) == nil,
              url.scheme.map({ ["https","http"].contains($0.lowercased()) }) ?? true,
              !PlaybackLine.isPreview(url.lastPathComponent),
              ["name","title","file_name","fileName"].allSatisfy({ !PlaybackLine.isPreview(file[$0]?.text ?? "") })
        else { return nil }
        let formats = ["mp4","mov","m4v","mkv","m3u8","webm","ts","flv"]
        guard formats.contains(url.pathExtension.lowercased()) ||
                (url.pathExtension.isEmpty && formats.contains(hint(file) ?? "")) else { return nil }
        if let episode {
            guard !PlaybackLine.isPreview(episode), !PlaybackLine.isPreview(line ?? "") else { return nil }
            let season = MediaSeason.number(episode) ?? MediaSeason.number(line ?? "")
            let target = CloudEpisodeTarget(episode: episode, season: season)
            var labels = ["name","title","file_name","fileName"].compactMap { file[$0]?.text }
            // A numeric CDN path can be an asset id. Only use an explicit
            // episode marker in the path, or a numbered user-facing label.
            let stem = url.deletingPathExtension().lastPathComponent
            if !stem.allSatisfy({ $0.isNumber }) { labels.append(stem) }
            var matched = false
            for label in labels {
                let name = (label as NSString).deletingPathExtension
                let text = MediaSeason.part(label) == nil ? name : label
                if let season, let other = MediaSeason.number(label), season != other { return nil }
                if let target, MediaSeason.part(text) != nil {
                    guard let other = CloudEpisodeTarget(episode: text, season: season),
                          other.part == target.part else { return nil }
                    matched = true
                }
            }
            if target != nil && !matched { return nil }
        }
        file["url"] = .string(raw)
        return .object(file)
    }

    private static func options(_ source: JSONValue?, record: [String: JSONValue],
                                episode: String?, line: String?, catPawHTTP: Bool = false) -> ([Choice], [CloudShare]) {
        var choices = [Choice]()
        var shares = [CloudShare]()
        var folderReferences = 0
        var seen = Set<String>()
        var budget = 256
        func addressLike(_ value: String) -> Bool {
            let lower = value.lowercased()
            if lower.hasPrefix("video://https://") || lower.hasPrefix("video://http://") ||
                MediaAddress.relativeMedia(value, playerOption: true) { return true }
            return lower.hasPrefix("https://") || lower.hasPrefix("http://") || lower.hasPrefix("/") ||
                lower.hasPrefix("./") || lower.hasPrefix("../") || lower.hasPrefix("cattv-media://")
        }
        func visit(_ value: JSONValue?, label: String = "", fields: [String: JSONValue] = [:], depth: Int = 0) {
            guard let value, budget > 0, depth < 5, choices.count < 16, shares.count < 64 else { return }
            budget -= 1
            switch unpack(value) {
            case .object(let row):
                if let code = Int((row["code"] ?? row["status"])?.text ?? ""), code < 0 || (400...599).contains(code) { return }
                if ["0","false"].contains(row["success"]?.text?.lowercased() ?? "") { return }
                if ["preview","trial"].contains(where: { ["1","true"].contains(row[$0]?.text?.lowercased() ?? "") }) { return }
                let name = row["name"]?.text ?? row["quality"]?.text ?? row["title"]?.text ?? label
                guard !PlaybackLine.isPreview(label), !PlaybackLine.isPreview(name),
                      !catPawHTTP || allowsCatPawContent(row, fileList: false) else { return }
                let start = choices.count
                let sharesBefore = folderReferences
                let keys = ["url", "play_url", "videoUrl", "urls", "playUrls", "shareUrl"]
                if keys.contains(where: { row[$0] != nil }) {
                    // An empty url may accompany urls in the same option.
                    // Never reinterpret a sibling label or parser as media.
                    for key in keys {
                        guard let target = row[key] else { continue }
                        if case .string = unpack(target) {
                            visit(target, label: name, fields: folderReferences == sharesBefore ? row : [:], depth: depth + 1)
                            if choices.count > start { return }
                        } else {
                            visit(target, label: name, depth: depth + 1)
                            if choices.count > start { break }
                        }
                    }
                } else {
                    let metadata = Set(["pic", "poster", "thumb", "cover", "image", "vod_pic", "detail", "subtitle", "subtitles",
                                        "logo", "icon", "referer", "referrer", "origin", "link", "url_next", "next", "trailer", "preview", "ad",
                                        "playurl", "header", "headers", "name", "title", "cookie", "useragent", "user-agent"])
                    for key in row.keys.sorted().prefix(32) where !metadata.contains(key.lowercased()) {
                        guard let entry = row[key] else { continue }
                        if Self.qualityLabel(key) {
                            visit(entry, label: key, depth: depth + 1)
                        } else if case .string(let raw) = entry, addressLike(raw) {
                            let field = key.lowercased().filter { $0.isLetter }
                            guard !["nexturl","urlnext","nextepisode","posterurl","coverurl","imageurl","adurl"].contains(field) else { continue }
                            visit(.string(raw), label: key, depth: depth + 1)
                        }
                    }
                }
                guard choices.count > start else { return }
                // A folder's credentials are never group defaults for media.
                let common = folderReferences == sharesBefore ? Self.playerHeaders(row) : [:]
                let hints = row.filter { ["contentType","content_type","mimeType","format","type","proxy","parse","jx"].contains($0.key) }
                for index in start..<choices.count {
                    choices[index].fields.merge(hints) { local, _ in local }
                    if !common.isEmpty {
                        choices[index].groups.insert(HeaderGroup(first: start, headers: common), at: 0)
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
                var address = ConfigurationImport.clean(raw)
                if address.lowercased().hasPrefix("video://") {
                    address = String(address.dropFirst(8))
                    guard address.lowercased().hasPrefix("http://") || address.lowercased().hasPrefix("https://") else { return }
                }
                guard !address.isEmpty, address.utf8.count <= 16_384,
                      !["null", "undefined", "about:blank"].contains(address.lowercased()),
                      addressLike(address) || (depth == 0 && !address.contains("://")) else { return }
                if let see = URL(string: String(address.prefix { $0 != "|" })),
                   ["png", "webp", "jpeg", "jpg", "gif", "svg", "vtt", "srt", "ass"].contains(see.pathExtension.lowercased()) { return }
                if let share = CloudShare(String(address.prefix { $0 != "|" })) {
                    folderReferences += 1
                    let protected = hasExtractionCode(record) || hasExtractionCode(fields)
                    CloudShare.include(protected ? share.withExtractionCode("") : share, in: &shares)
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
        if catPawHTTP, choices.count == 1, let only = choices.first, !addressLike(only.address),
           !affirmative(record["parse"]), !affirmative(record["jx"]),
           ["play_url", "videoUrl", "urls", "playUrls"].contains(where: { record[$0] != nil && record[$0] != source }) {
            // Some /play services echo the opaque input ID in url and put
            // their actual renditions in urls. Do not consume a parser ID.
            choices.removeAll()
        }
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
                CloudShare.include(hasExtractionCode(record) ? share.withExtractionCode("") : share, in: &shares)
            }
        }
        if !catPawHTTP, choices.isEmpty, shares.allSatisfy({ $0.url.query == nil }),
           let file = singleFile(record, episode: episode, line: line) {
            visit(file, depth: 1)
        }
        return (choices, shares)
    }
    public init(from decoder: Decoder) throws {
        try self.init(payload: JSONValue(from: decoder), episode: nil, line: nil)
    }

    init(playerData: Data, episode: String, line: String, catPawHTTP: Bool = false) throws {
        try self.init(payload: JSONDecoder().decode(JSONValue.self, from: playerData), episode: episode, line: line, catPawHTTP: catPawHTTP)
    }

    private init(payload: JSONValue, episode: String?, line: String?, catPawHTTP: Bool = false) throws {
        var allowList = catPawHTTP
        var allowMedia = true
        var node = Self.unpack(payload)
        var record = [String:JSONValue]()
        var combined = [String:String]()
        var folders = [CloudShare]()
        var wrappedVideo = false
        for _ in 0..<6 {
            guard case .object(let row) = node else {
                record["url"] = node
                break
            }
            if let status = Int((row["code"] ?? row["status"])?.text ?? "") {
                if (400...599).contains(status) { throw SourceError.httpStatus(status) }
                if status < 0 { throw SourceError.invalidConfiguration("播放接口返回了失败状态。") }
            }
            if ["0", "false"].contains(row["success"]?.text?.lowercased() ?? "") {
                throw SourceError.invalidConfiguration("播放接口拒绝了此次请求，请核对站点和授权。")
            }
            allowList = allowList && Self.allowsCatPawContent(row)
            if catPawHTTP && !Self.allowsCatPawContent(row, fileList: false) { allowMedia = false }
            record.merge(row) { _, new in new }
            for (name, value) in Self.playerHeaders(row) { MediaPolicy.put(name, value, into: &combined) }
            if ["preview", "trial"].contains(where: { Self.affirmative(row[$0]) }) {
                throw SourceError.invalidConfiguration("接口仅返回试看内容。")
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
                   ["url","urls","playUrls","play_url","videoUrl","files","fileList","file_list"].contains(where: { child[$0] != nil }),
                   folder.url.query == nil, !Self.hasExtractionCode(record),
                   !["parse", "jx"].contains(where: { ["1","true"].contains(row[$0]?.text ?? "") }) {
                    if !folders.contains(folder) { folders.append(folder) }
                    record.removeValue(forKey: "url")
                    record.removeValue(forKey: "header")
                    record.removeValue(forKey: "headers")
                    combined.removeAll()
                    node = .object(child)
                    continue
                }
                // Several modules keep a placeholder collection outside data.
                // Continue through that wrapper only when it really is empty.
                let placeholder: Bool
                switch url {
                case .null: placeholder = true
                case .string(let text): placeholder = ConfigurationImport.clean(text).isEmpty
                case .array(let items): placeholder = items.isEmpty
                case .object(let fields): placeholder = fields.isEmpty
                default: placeholder = false
                }
                if placeholder {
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
        if let raw, case .string(let value) = Self.unpack(raw) {
            let lower = ConfigurationImport.clean(value).lowercased()
            if lower.hasPrefix("proxy://") {
                throw SourceError.invalidConfiguration("本集需要原站点的 proxyLocal 服务。请使用已配对助手或提供媒体地址的线路。")
            }
            wrappedVideo = lower.hasPrefix("video://")
        }
        var options = Self.options(raw, record: record, episode: episode, line: line, catPawHTTP: catPawHTTP)
        if !allowMedia { options.0.removeAll() }
        if allowList, options.0.isEmpty, let episode, let line,
           options.1.allSatisfy({ $0.url.query == nil }),
           let file = Self.catPawFile(record, episode: episode, line: line) {
            let matched = Self.options(file, record: [:], episode: episode, line: line)
            if matched.0.count == 1 && matched.1.isEmpty {
                options.0 = matched.0
                combined.removeAll()
                record.removeAll()
            }
        }
        let hints = record.filter { ["contentType","content_type","mimeType","format","type","proxy"].contains($0.key) }
        for index in options.0.indices { options.0[index].fields.merge(hints) { local, _ in local } }
        choices = options.0
        shares = options.1 + folders.filter { !options.1.contains($0) }
        guard let first = choices.first?.address ?? shares.first?.url.absoluteString else {
            throw SourceError.invalidConfiguration("播放接口没有返回视频或网盘地址。")
        }
        url = first
        playUrl = record["playUrl"]?.text
        parse = wrappedVideo ? .number(1) : record["parse"]
        jx = record["jx"]
        func fields(_ candidate: JSONValue?) -> [String: JSONValue]? {
            if case .object(let values) = candidate { return values }
            if case .string(let text) = candidate {
                return try? JSONDecoder().decode([String: JSONValue].self, from: Data(text.utf8))
            }
            return nil
        }
        let folder = address?.text.flatMap { CloudShare(ConfigurationImport.clean($0)) }
            ?? (address?.text == nil ? shares.first : nil)
        if let folder, !choices.isEmpty {
            // A sibling rendition may use another host. Only that rendition's
            // own explicit headers can supply its credentials.
            let destination = URL(string: String(first.prefix { $0 != "|" }))
            let allowed = destination.map { MediaPolicy.fields(combined, from: folder.url, to: $0) } ?? [:]
            header = nil
            headers = allowed.mapValues(JSONValue.string)
        } else {
            header = fields(record["header"])
            headers = combined.mapValues(JSONValue.string)
        }
    }
    public var requiresParser: Bool {
        Self.affirmative(parse) || Self.affirmative(jx)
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
    public internal(set) var detectedMP4 = false
    public internal(set) var formatHint: String?
    public internal(set) var proxyRequested = false
    public var format: String { detectedMP4 ? "mp4" : (formatHint ?? url.pathExtension.lowercased()) }
    public var diagnosticFormat: String {
        MediaAddress.extensions.contains(format) || format == "html" ? format : "未知或无后缀"
    }
    public var needsProxy: Bool {
        guard !url.isFileURL else { return false }
        return detectedMP4 || proxyRequested || !headers.isEmpty || !cookies.isEmpty || url.scheme == "cattv-media" ||
            (["", "php", "asp", "aspx", "do", "jsp"].contains(url.pathExtension.lowercased()) && !requiresWebParsing)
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
    // The episode endpoint can return just one of the detail page's drives.
    // Keep its exact selection and expose the others only as manual choices.
    public func choices(in video: Video) -> [CloudShare] {
        var seen = Set<URL>()
        // Numbering in the sheet must agree with the detail page even if
        // the selected episode happens to resolve to the second share.
        return (video.cloudShares + shares).filter { seen.insert($0.url).inserted }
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
                       declared: [String: String], web: Bool = false, headerOrigin: URL? = nil,
                       inputHeaders: [String: String] = [:], inputOrigin: URL? = nil) throws -> ResolvedPlayback {
        var seen = Set<URL>()
        var resources = [ResolvedPlayback]()
        var origins = [Int: URL]()
        for (index, part) in options.enumerated() {
            guard let marked = try? MediaAddress.marked(part.address) else { continue }
            let pieces = marked.address.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
            guard let first = pieces.first, !first.isEmpty else { continue }
            var address = String(first)
            if address.hasPrefix("//") && base == nil { address = "https:" + address }
            let relative = address.hasPrefix("/") || address.hasPrefix("./") || address.hasPrefix("../") ||
                MediaAddress.relativeMedia(address, playerOption: true)
            guard let url = URL(string: address, relativeTo: relative ? base : nil)?.absoluteURL,
                  ["https","http"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
                  url.user == nil, url.password == nil, !address.contains("\\"),
                  CloudShare(url.absoluteString) == nil, seen.insert(url).inserted else { continue }
            var values = MediaPolicy.fields(headers, from: headerOrigin ?? base ?? url, to: url)
            origins[index] = url
            func merge(_ fields: [String: String]) {
                for (name, value) in fields { MediaPolicy.put(name, value, into: &values) }
            }
            merge(MediaPolicy.fields(declared, from: origins[0], to: url))
            merge(MediaPolicy.fields(inputHeaders, from: inputOrigin, to: url))
            for group in part.groups {
                merge(MediaPolicy.fields(group.headers, from: origins[group.first], to: url))
            }
            merge(PlaybackDescriptor.playerHeaders(part.fields))
            merge(marked.fields)
            if pieces.count == 2 {
                for field in pieces[1].split(separator: "&") {
                    let pair = field.split(separator: "=", maxSplits: 1)
                    guard pair.count == 2, let value = String(pair[1]).removingPercentEncoding,
                          Self.allowedInline(String(pair[0]), value) else { continue }
                    MediaPolicy.put(String(pair[0]), value, into: &values)
                }
            }
            let explicitParse = PlaybackDescriptor.affirmative(part.fields["parse"]) || PlaybackDescriptor.affirmative(part.fields["jx"])
            let hint = PlaybackDescriptor.hint(part.fields)
            let needsWeb = web || explicitParse || hint == "html" || ["html","htm"].contains(url.pathExtension.lowercased())
            var resource = ResolvedPlayback(url: url, headers: values, requiresWebParsing: needsWeb, title: part.name)
            resource.formatHint = hint
            resource.proxyRequested = PlaybackDescriptor.affirmative(part.fields["proxy"])
            resources.append(resource)
        }
        guard var first = resources.first else { throw SourceError.invalidURL }
        first.backups = Array(resources.dropFirst())
        return first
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

    private func withSessionCookies(_ choice: ResolvedPlayback, site: SourceSite, line: String) async throws -> ResolvedPlayback {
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
        return resource
    }

    public func prepareChoice(_ choice: ResolvedPlayback, site: SourceSite, line: String, trace: PlaybackTrace? = nil) async throws -> (ResolvedPlayback, [URL: Data]) {
        var resource = try await withSessionCookies(choice, site: site, line: line)
        guard site.isCatPawDirectory || site.isDirectoryFeed,
              !["mp4", "mov", "m4v", "mkv"].contains(resource.format) else { return (resource, [:]) }
        let result = try await CatPawStream.load(resource, using: repository, trace: trace)
        resource.cookies = result.cookies
        resource.detectedMP4 = result.isMP4
        return (resource, result.lists)
    }

    public func resolveResource(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint? = nil, trace: PlaybackTrace? = nil) async throws -> ResolvedPlayback {
        let resource = try await candidates(site: site, episode: episode, line: line, parser: parser, trace: trace)
        if (site.isCatPawDirectory || site.isDirectoryFeed) && !["m3u8","mp4","mov","m4v","mkv"].contains(resource.format) {
            return try await prepareChoice(resource, site: site, line: line, trace: trace).0
        }
        return try await withSessionCookies(resource, site: site, line: line)
    }

    // Mirror Android's direct-media fallback only for a successful, empty
    // player result. An API error, paywall, parser instruction or opaque ID
    // is not a licence to treat the input as a video.
    static func emptyPlayerResult(_ data: Data) -> Bool {
        guard data.count <= 8192, let root = try? JSONDecoder().decode(JSONValue.self, from: data) else { return false }
        func empty(_ value: JSONValue, depth: Int) -> Bool {
            guard depth < 5 else { return false }
            switch value {
            case .null: return true
            case .string(let text): return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            case .array(let entries): return entries.isEmpty
            case .object(let row):
                for (key, child) in row {
                    switch key {
                    case "data", "url", "urls", "playUrl", "play_url", "msg", "message":
                        guard empty(child, depth: depth + 1) else { return false }
                    case "parse", "jx":
                        guard ["0", "false"].contains(child.text ?? "") else { return false }
                    case "code": guard ["0", "200"].contains(child.text ?? "") else { return false }
                    case "success": guard child == .bool(true) else { return false }
                    default: return false
                    }
                }
                return true
            default: return false
            }
        }
        return empty(root, depth: 0)
    }

    private func candidates(site: SourceSite, episode: Episode, line: String, parser: ParserEndpoint?, trace: PlaybackTrace?) async throws -> ResolvedPlayback {
        trace?.set("playerContent", "不需要独立请求")
        if site.localPython != nil {
            guard site.validLocalPython, parser == nil else { throw SourceError.invalidURL }
            let reply = try await repository.response(.playerContent, site: site,
                parameters: ["play": episode.address, "flag": line], trace: trace)
            guard let url = reply.localMedia else { throw SourceError.invalidURL }
            return ResolvedPlayback(url: url, headers: [:])
        }
        if site.isDirectoryFeed {
            guard let base = URL(string: site.api), let media = MediaAddress.feed(episode.address, base: base) else {
                throw SourceError.invalidConfiguration("本集没有返回直连视频，请更换线路。")
            }
            return media
        }
        if site.isCatPawDirectory {
            if let share = CloudShare(episode.address) { throw DrivePlaybackRequest(share: share) }
            let request = try CatPawPlayer.request(site, episode.address)
            guard let page = request.url else { throw SourceError.invalidURL }
            let started = trace?.elapsed ?? 0
            trace?.set("playerContent", "原生分集页请求")
            defer { if let trace { trace.set("playerContent 耗时", "\(trace.elapsed - started) ms") } }
            let data = try await repository.directoryPage(request, site: site, trace: trace)
            trace?.set("返回结构", "网页 " + String(data.count) + " B")
            try Task.checkCancellation()
            do {
                let result = try CatPawPlayer.decode(data, page: page, kind: site.catPawKind, trace: trace)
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
        let input = try MediaAddress.marked(ConfigurationImport.clean(episode.address))
        let inputShare = CloudShare(input.address)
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
        var address = inputShare?.url.absoluteString ?? input.address
        var prefix = site.playUrl
        var declared = [String: String]()
        let initialURL = MediaAddress.original(address, relativeTo: URL(string: site.api))
        let api = URL(string: site.api)
        var replyBase = api
        if site.usesPlayerEndpoint {
            trace?.set("playerContent", "请求中")
            let reply = try await repository.response(.playerContent, site: site, parameters: ["play": address, "flag": line], trace: trace)
            try Task.checkCancellation()
            replyBase = reply.responseURL ?? api
            let data = reply.data
            if !site.isCompanion, parser == nil, (prefix ?? "").isEmpty, Self.emptyPlayerResult(data) {
                if let inputShare {
                    trace?.mark("站点未返回直链，保留原网盘分享")
                    throw DrivePlaybackRequest(share: inputShare)
                }
                let rawMedia = String(address.prefix { $0 != "|" })
                if let url = URL(string: rawMedia), CatPawDirectory.external(url),
                   ["mp4","m4v","mov","mkv","m3u8","webm","ts"].contains(url.pathExtension.lowercased()),
                   !PlaybackLine.isPreview(line), !PlaybackLine.isPreview(episode.name),
                   !PlaybackLine.isPreview(url.lastPathComponent) {
                    let option = PlaybackDescriptor.Choice(address: address, name: "", fields: [:])
                    trace?.mark("播放接口返回空结果，采用详情中本集的媒体直链")
                    return try Self.direct([option], base: URL(string: site.api), headers: headers, declared: input.fields)
                }
            }
            let descriptor = try PlaybackDescriptor(playerData: data, episode: episode.name, line: line,
                                                    catPawHTTP: site.supportsDriveEpisodes)
            trace?.set("playerContent", "地址候选 \(descriptor.choices.count)，网盘分享 \(descriptor.shares.count)")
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
            let extraHeaders = descriptor.headers ?? [:]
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
            return try Self.direct(options, base: replyBase, headers: headers, declared: declared, headerOrigin: api,
                                   inputHeaders: inputShare == nil ? input.fields : [:], inputOrigin: initialURL)
        }
        if let share = CloudShare(String(address.prefix { $0 != "|" })) { throw DrivePlaybackRequest(share: share) }
        let marked = try MediaAddress.marked(address)
        address = marked.address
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
        if requiresWeb, parser == nil, let prefix, !prefix.isEmpty {
            let original = MediaAddress.original(address, relativeTo: replyBase)
            address = try ParserRepository.appending(input: address, to: prefix)
            if let dest = URL(string: address) { declared = MediaPolicy.fields(declared, from: original, to: dest) }
        } else if address.hasPrefix("/") || address.hasPrefix("./") || address.hasPrefix("../") ||
                    MediaAddress.relativeMedia(address, playerOption: site.usesPlayerEndpoint),
                  let url = MediaAddress.original(address, relativeTo: replyBase) {
            address = url.absoluteString
        }
        if let base = URL(string: site.api), let dest = URL(string: address, relativeTo: base)?.absoluteURL {
            if !SourceConfiguration.sameServer(dest, as: base) {
                headers = MediaPolicy.fields(headers, from: base, to: dest)
            }
            if address.hasPrefix("/") || address.hasPrefix("./") || address.hasPrefix("../") ||
                (!requiresWeb && parser == nil && dest.scheme != nil && ["mp4","mov","m3u8","m4v","mp3","m4a"].contains(dest.pathExtension.lowercased())) {
                address = dest.absoluteString
            }
        }
        if let dest = MediaAddress.original(address, relativeTo: URL(string: site.api)), inputShare == nil {
            for (key, value) in MediaPolicy.fields(input.fields, from: initialURL, to: dest) {
                MediaPolicy.put(key, value, into: &declared)
            }
            let source = MediaAddress.original(marked.address, relativeTo: URL(string: site.api))
            for (key, value) in MediaPolicy.fields(marked.fields, from: source, to: dest) {
                MediaPolicy.put(key, value, into: &declared)
            }
        }
        for (key, value) in declared where !["host","connection","content-length","transfer-encoding"].contains(key.lowercased()) {
            headers = headers.filter { $0.key.lowercased() != key.lowercased() }
            headers[key] = value
        }
        if let parser { return try await parserRepository.resolve(endpoint: parser, input: address, headers: headers, trace: trace) }
        if requiresWeb, !site.htmlRuleSource, prefix?.isEmpty != false, let parsers = site.parsers, !parsers.isEmpty {
            return try await parserRepository.resolve(endpoints: parsers, input: address, headers: headers, trace: trace)
        }
        guard let url = URL(string: address), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil, url.user == nil, url.password == nil else { throw SourceError.invalidURL }
        return ResolvedPlayback(url: url, headers: headers, requiresWebParsing: requiresWeb || ["html", "htm"].contains(url.pathExtension.lowercased()))
    }
}
