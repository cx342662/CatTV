import Foundation

public struct CloudShare: Equatable, Identifiable, Sendable {
    public enum Provider: String, Sendable, CaseIterable {
        case quark = "夸克网盘"
        case drive115 = "115 网盘"
        case ali = "阿里云盘"
        case baidu = "百度网盘"
        case uc = "UC 网盘"
        case pan123 = "123 云盘"
        case tianyi = "天翼云盘"
        case xunlei = "迅雷云盘"
    }
    public let provider: Provider
    public let url: URL
    public var id: URL { url }

    private static func provider(for host: String) -> Provider? {
        switch host.lowercased() {
        case "pan.quark.cn": return .quark
        case "pan.baidu.com": return .baidu
        case "drive.uc.cn": return .uc
        case "cloud.189.cn": return .tianyi
        case "pan.xunlei.com": return .xunlei
        case "123pan.com", "www.123pan.com", "123684.com", "www.123684.com", "123865.com", "www.123865.com",
             "123912.com", "www.123912.com", "123pan.cn", "www.123pan.cn": return .pan123
        case "115.com", "www.115.com", "115cdn.com", "www.115cdn.com": return .drive115
        case "alipan.com", "www.alipan.com", "aliyundrive.com", "www.aliyundrive.com": return .ali
        default: return nil
        }
    }

    public init?(_ raw: String) {
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.utf8.count <= 2048, !value.contains("\\"),
              let link = URLComponents(string: value), let scheme = link.scheme?.lowercased(),
              ["http","https"].contains(scheme), let host = link.host?.lowercased(),
              let provider = Self.provider(for: host), link.user == nil, link.password == nil, link.port == nil else { return nil }
        var path = link.percentEncodedPath
        if provider == .tianyi {
            if path == "/web/share" {
                let codes = (link.queryItems ?? []).filter { $0.name == "code" }
                guard codes.count == 1, let id = codes.first?.value else { return nil }
                path = "/t/" + id
            }
            guard path.range(of: #"\A/t/[A-Za-z0-9_-]{3,160}/?\z"#, options: .regularExpression) != nil else { return nil }
        } else if path.range(of: #"\A/s/[A-Za-z0-9_-]{3,160}(?:/folder/[A-Za-z0-9_-]{1,180})?/?\z"#, options: .regularExpression) == nil { return nil }
        var clean = URLComponents()
        clean.scheme = "https"
        clean.host = host
        clean.percentEncodedPath = path
        let codes = (link.queryItems ?? []).filter { ["pwd", "password"].contains($0.name) }
        if let code = codes.first, let value = code.value,
           value.range(of: #"\A[A-Za-z0-9]{1,16}\z"#, options: .regularExpression) != nil {
            clean.queryItems = [code]
        }
        guard let url = clean.url else { return nil }
        self.provider = provider
        self.url = url
    }

    public func allowsPage(_ target: URL) -> Bool {
        Self.allowsPage(target, provider: provider)
    }

    public static func allowsPage(_ target: URL, provider: Provider) -> Bool {
        guard target.scheme?.lowercased() == "https", let host = target.host?.lowercased(),
              target.user == nil, target.password == nil, target.port == nil else { return false }
        let roots: [String]
        switch provider {
        case .quark: roots = ["quark.cn"]
        case .baidu: roots = ["pan.baidu.com", "passport.baidu.com"]
        case .uc: roots = ["drive.uc.cn", "id.uc.cn"]
        case .tianyi: roots = ["cloud.189.cn", "open.e.189.cn"]
        case .xunlei: return host == "pan.xunlei.com"
        case .pan123: roots = ["123pan.com", "123684.com", "123865.com", "123912.com", "123pan.cn"]
        case .drive115: roots = ["115.com", "115cdn.com"]
        case .ali: roots = ["alipan.com", "aliyundrive.com"]
        }
        return roots.contains { host == $0 || host.hasSuffix("." + $0) }
    }

    static func explicitFields(in object: [String: Any]) -> [Self] {
        var found = [Self]()
        var seen = Set<URL>()
        var budget = 512
        func visit(_ value: Any?, code: String? = nil, depth: Int = 0) {
            guard let value, depth <= 5, found.count < 64, budget > 0 else { return }
            budget -= 1
            if let list = value as? [Any] {
                for entry in list.prefix(128) { visit(entry, code: code, depth: depth + 1) }
            } else if let row = value as? [String: Any] {
                let password = row["pwd"] as? String ?? row["password"] as? String ?? code
                let keys = ["url", "urls", "link", "shareUrl", "panUrl", "share_url", "pan_url", "shareUrls", "panUrls", "quark", "ali", "alipan", "115", "夸克", "阿里", "百度", "uc", "baidu", "xunlei", "迅雷"]
                for key in keys { visit(row[key], code: password, depth: depth + 1) }
            } else if let text = value as? String {
                for share in extract(text) where found.count < 64 {
                    var info = share
                    if let code, share.url.query == nil, code.range(of: #"\A[A-Za-z0-9]{1,16}\z"#, options: .regularExpression) != nil {
                        let key = share.provider == .drive115 ? "password" : "pwd"
                        info = Self(share.url.absoluteString + "?" + key + "=" + code) ?? share
                    }
                    if seen.insert(info.url).inserted { found.append(info) }
                }
            }
        }
        for key in ["panUrls", "pan_urls", "panUrl", "pan_url", "shareUrls", "share_urls", "shareUrl", "share_url"] {
            visit(object[key])
        }
        return found
    }

    // A page may show a bare share in the title and the provider's complete
    // link in a copy button. Keep the complete link, never transfer a query
    // string to a different service, host or folder.
    static func include(_ link: Self, in links: inout [Self]) {
        if let index = links.firstIndex(where: {
            $0.provider == link.provider && $0.url.host == link.url.host && $0.url.path == link.url.path
        }) {
            if links[index].url.query == nil, link.url.query != nil { links[index] = link }
        } else if links.count < 64 { links.append(link) }
    }

    public static func extract(_ text: String) -> [Self] {
        let source = String(text.prefix(160_000)).replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "\\/", with: "/")
        guard let pattern = try? NSRegularExpression(pattern: #"(?i)https?://[^\s<>"'，；、（）【】？！。|$#,\\]+"#) else { return [] }
        var links: [Self] = []
        pattern.enumerateMatches(in: source, range: NSRange(source.startIndex..., in: source)) { match, _, stop in
            guard let match, let range = Range(match.range, in: source) else { return }
            let raw = String(source[range]).trimmingCharacters(in: CharacterSet(charactersIn: ",;.)]}"))
            guard let link = Self(raw) else { return }
            include(link, in: &links)
            if links.count >= 64 { stop.pointee = true }
        }
        return links
    }
}

// A suggestion for an already selected episode, never an instruction to
// click a page, grant permission, save a file, or change the selected share.
public struct CloudEpisodeTarget: Equatable, Sendable {
    public let season: Int?
    public let part: Int

    private static let explicit = try? NSRegularExpression(
        pattern: #"(?i)(?:第\s*([0-9]{1,4})\s*[集话話]|(?:(?<![a-z0-9])s[._ -]*[0-9]{1,3}[._ -]*e|(?<![a-z0-9])(?:episode|ep|e))[._ -]*([0-9]{1,4})(?![0-9]))"#)
    private static let combined = try? NSRegularExpression(
        pattern: #"(?i)(?:[0-9]\s*(?:集|话|話)?\s*(?:[-~～至、+&]|[._ ]*e)\s*(?:第|ep?|s)?\s*[0-9]|[上下]集|合集|合并|合輯)"#)

    private static func episodeNumber(_ raw: String) -> Int? {
        let name = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty, name.utf8.count <= 900, !PlaybackLine.isPreview(name),
              !name.lowercased().contains("sample"), !name.lowercased().contains("extra"),
              let explicit, let combined else { return nil }
        let range = NSRange(name.startIndex..., in: name)
        if name.count <= 3, name.allSatisfy(\.isNumber), let number = Int(name),
           number > 0, ![480, 720].contains(number) { return number }
        let matches = explicit.matches(in: name, range: range)
        guard matches.count == 1, let match = matches.first else { return nil }
        let capture = match.range(at: 1).location == NSNotFound ? 2 : 1
        guard let digits = Range(match.range(at: capture), in: name),
              let number = Int(name[digits]), number > 0 else { return nil }
        // Check from the last digit, so S01E02 and release dates are not
        // mistaken for episode ranges such as E02-03 or E02E03.
        let tail = String(name[name.index(before: digits.upperBound)...])
        guard combined.firstMatch(in: tail, range: NSRange(tail.startIndex..., in: tail)) == nil else { return nil }
        return number
    }

    public init?(episode: String, season: Int?) {
        guard let part = Self.episodeNumber(episode) else { return nil }
        let explicitSeason = MediaSeason.number(episode)
        if let season, let explicitSeason, season != explicitSeason { return nil }
        self.season = explicitSeason ?? season
        self.part = part
    }

    public func uniqueFileIndex(in names: [String]) -> Int? {
        var match: Int?
        for (index, file) in names.enumerated() {
            let name = (file as NSString).deletingPathExtension
            guard Self.episodeNumber(name) == part, MediaSeason.number(name) == season else { continue }
            guard match == nil else { return nil }
            match = index
        }
        return match
    }
}

public extension Video {
    func shareEpisode(_ share: CloudShare) -> (line: PlaybackLine, episode: Episode)? {
        for line in lines {
            if let episode = line.episodes.first(where: { CloudShare($0.address) == share }) {
                return (PlaybackLine(id: line.id, name: line.name, episodes: [episode]), episode)
            }
        }
        return nil
    }

    var cloudShares: [CloudShare] {
        var links: [CloudShare] = []
        for line in lines {
            for episode in line.episodes {
                if let link = CloudShare(episode.address) { CloudShare.include(link, in: &links) }
            }
        }
        return links
    }

    private func uniqueShareEpisode(_ share: CloudShare) -> (line: PlaybackLine, episode: Episode)? {
        var selected: (line: PlaybackLine, episode: Episode)?
        for line in lines {
            for episode in line.episodes where CloudShare(episode.address) == share {
                guard selected == nil, !PlaybackLine.isPreview(line.name),
                      !PlaybackLine.isPreview(episode.name) else { return nil }
                selected = (PlaybackLine(id: line.id, name: line.name, episodes: [episode]), episode)
            }
        }
        return selected
    }

    func target(for share: CloudShare) -> CloudEpisodeTarget? {
        guard let item = uniqueShareEpisode(share) else { return nil }
        return CloudEpisodeTarget(episode: item.episode.name, season: seasonNumber(of: item.episode, in: item.line))
    }

    func resumedSiteShare(for site: SourceSite, address: String) -> (line: PlaybackLine, episode: Episode)? {
        guard let share = CloudShare(address), site.canResolveShare(share),
              cloudShares.contains(share), let match = uniqueShareEpisode(share),
              match.episode.address == address else { return nil }
        return match
    }

    func singleSiteShare(for site: SourceSite) -> (line: PlaybackLine, episode: Episode)? {
        let choices = cloudShares
        guard choices.count == 1, let share = choices.first, site.canResolveShare(share) else { return nil }
        return uniqueShareEpisode(share)
    }
}

public extension PlaybackLine {
    var mediaOnly: PlaybackLine? {
        let items = episodes.filter { CloudShare($0.address) == nil }
        return items.isEmpty ? nil : PlaybackLine(id: id, name: name, episodes: items)
    }
}

public struct SelectedFiles: Sendable {
    public let files: [URL]
    public let line: PlaybackLine

    public init(_ urls: [URL]) throws {
        guard !urls.isEmpty, urls.count <= 500, urls.allSatisfy({ $0.isFileURL && !$0.hasDirectoryPath }) else {
            throw SourceError.invalidConfiguration("请在「文件」中选取 1 到 500 个可访问的媒体文件。")
        }
        var seen = Set<URL>()
        let ordered = urls.filter { seen.insert($0).inserted }.sorted {
            $0.lastPathComponent.localizedStandardCompare($1.lastPathComponent) == .orderedAscending
        }
        files = ordered
        let episodes = ordered.enumerated().map { index, file in
            Episode(id: index, name: file.deletingPathExtension().lastPathComponent, address: "selected-file-\(index)")
        }
        line = PlaybackLine(id: 0, name: "已选文件", episodes: episodes)
    }
}
