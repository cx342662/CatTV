import Foundation

public struct CloudShare: Equatable, Identifiable, Sendable {
    public enum Provider: String, Sendable {
        case quark = "夸克网盘"
        case drive115 = "115 网盘"
        case ali = "阿里云盘"
    }
    public let provider: Provider
    public let url: URL
    public var id: URL { url }

    private static func provider(for host: String) -> Provider? {
        switch host.lowercased() {
        case "pan.quark.cn": return .quark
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
              let provider = Self.provider(for: host), link.user == nil, link.password == nil, link.port == nil,
              link.percentEncodedPath.range(of: #"\A/s/[A-Za-z0-9_-]{3,160}(?:/folder/[A-Za-z0-9_-]{1,180})?/?\z"#, options: .regularExpression) != nil else { return nil }
        var clean = URLComponents()
        clean.scheme = "https"
        clean.host = host
        clean.percentEncodedPath = link.percentEncodedPath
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
        guard target.scheme?.lowercased() == "https", let host = target.host?.lowercased(),
              target.user == nil, target.password == nil, target.port == nil else { return false }
        let roots: [String]
        switch provider {
        case .quark: roots = ["quark.cn"]
        case .drive115: roots = ["115.com", "115cdn.com"]
        case .ali: roots = ["alipan.com", "aliyundrive.com"]
        }
        return roots.contains { host == $0 || host.hasSuffix("." + $0) }
    }

    public static func extract(_ text: String) -> [Self] {
        let source = String(text.prefix(160_000)).replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "\\/", with: "/")
        guard let pattern = try? NSRegularExpression(pattern: #"(?i)https?://[^\s<>"'，；、（）【】？！。|$\\]+"#) else { return [] }
        var links: [Self] = []
        var seen = Set<String>()
        pattern.enumerateMatches(in: source, range: NSRange(source.startIndex..., in: source)) { match, _, stop in
            guard let match, let range = Range(match.range, in: source) else { return }
            let raw = String(source[range]).trimmingCharacters(in: CharacterSet(charactersIn: ",;.)]}"))
            guard let link = Self(raw) else { return }
            let key = link.provider.rawValue + link.url.path
            if seen.insert(key).inserted { links.append(link) }
            if links.count >= 64 { stop.pointee = true }
        }
        return links
    }
}

public extension Video {
    var cloudShares: [CloudShare] {
        var seen = Set<URL>()
        return lines.flatMap(\.episodes).compactMap { episode in
            guard let link = CloudShare(episode.address), seen.insert(link.url).inserted else { return nil }
            return link
        }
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
