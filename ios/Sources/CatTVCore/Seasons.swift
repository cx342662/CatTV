import Foundation

public enum MediaSeason {
    private static let season = try? NSRegularExpression(pattern: #"(?:第\s*([零〇一二两三四五六七八九十0-9]{1,3})\s*季|(?:season[\s._-]*|(?<![a-z])s[\s._-]*)([0-9]{1,3})(?![0-9a-df-z]))"#, options: .caseInsensitive)
    private static let numberedEpisode = try? NSRegularExpression(pattern: #"(?<![a-z])s[\s._-]*[0-9]{1,3}[\s._-]*e[\s._-]*([0-9]{1,4})(?![0-9])"#, options: .caseInsensitive)
    private static let episode = try? NSRegularExpression(pattern: #"(?:第\s*([0-9]{1,4})\s*[集话話期]|(?:episode|ep|e)[\s._-]*([0-9]{1,4})(?![0-9])|(?:^|·\s*)([0-9]{1,4})$)"#, options: .caseInsensitive)

    private static func value(_ text: String, using regex: NSRegularExpression?) -> Int? {
        guard let match = regex?.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) else { return nil }
        for i in 1..<match.numberOfRanges {
            guard let range = Range(match.range(at: i), in: text) else { continue }
            let part = String(text[range])
            if let number = Int(part) { return number }
            let digits: [Character: Int] = ["零":0,"〇":0,"一":1,"二":2,"两":2,"三":3,"四":4,"五":5,"六":6,"七":7,"八":8,"九":9]
            if part.count == 1, let digit = part.first.flatMap({ digits[$0] }) { return digit }
            let pieces = part.components(separatedBy: "十")
            if pieces.count == 2, pieces.allSatisfy({ $0.count <= 1 }) {
                return (pieces[0].first.flatMap { digits[$0] } ?? 1) * 10 + (pieces[1].first.flatMap { digits[$0] } ?? 0)
            }
        }
        return nil
    }

    public static func number(_ text: String) -> Int? {
        if text.contains("特别篇") || text.contains("特別篇") { return 0 }
        return value(text, using: season)
    }

    public static func part(_ text: String) -> Int? {
        value(text, using: numberedEpisode) ?? value(text, using: episode)
    }

    static func fileSeason(_ address: String) -> Int? {
        guard address.range(of: "s", options: .caseInsensitive) != nil || address.contains("季") || address.contains("%") else { return nil }
        guard let url = URLComponents(string: address), ["https","http"].contains(url.scheme?.lowercased() ?? "") else { return nil }
        let last = String(url.path.split(separator: "/").last ?? "")
        guard last.range(of: #"\.(mp4|mkv|mov|m4v|ts|m3u8|webm|avi|flv|wmv|m2ts)$"#, options: [.caseInsensitive, .regularExpression]) != nil else { return nil }
        return number(last)
    }

    public static func title(_ text: String) -> String {
        let plain = HTMLSummary.plainText(text).folding(options: .widthInsensitive, locale: Locale(identifier: "zh_CN"))
        let clean = season?.stringByReplacingMatches(in: plain, range: NSRange(plain.startIndex..., in: plain), withTemplate: " ") ?? plain
        return clean.replacingOccurrences(of: #"(?i)(?:[\s._-]*(?:[(【\[]\s*)?(?:分季版|分季版本|分季更新|臻彩|高清|原画|4K|HDR|2160p|1080p|UHD|蓝光|杜比视界|E[0-9]{1,4}|第[0-9]+集)(?:\s*[)】\]])?)+\s*$"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: ".·_-/()（）【】")))
    }

    public static func caption(_ number: Int) -> String { number == 0 ? "特别篇" : "第\(number)季" }
}

public extension Video {
    func seasonNumber(of episode: Episode, in line: PlaybackLine) -> Int? {
        MediaSeason.number(episode.name) ?? MediaSeason.fileSeason(episode.address)
            ?? MediaSeason.number(line.name) ?? seasonHint ?? MediaSeason.number(name)
    }

    func equivalentEpisode(to episode: Episode, season: Int?, on target: PlaybackLine) -> Episode? {
        guard let item = target.equivalent(to: episode),
              seasonNumber(of: item, in: target) == season else { return nil }
        return item
    }

    var availableSeasons: [Int] {
        var found = Set<Int>()
        for line in lines {
            let fallback = MediaSeason.number(line.name) ?? seasonHint ?? MediaSeason.number(name)
            for item in line.episodes {
                if let season = MediaSeason.number(item.name) ?? MediaSeason.fileSeason(item.address) ?? fallback { found.insert(season) }
            }
        }
        if found.isEmpty, let number = seasonHint ?? MediaSeason.number(name) { found.insert(number) }
        return found.sorted()
    }

    func preferredSeason(available: [Int], recent: String?) -> Int? {
        if let recent {
            for line in lines {
                if let episode = line.episodes.first(where: { $0.address == recent }),
                   let number = seasonNumber(of: episode, in: line), available.contains(number) { return number }
            }
        }
        if available.count == 1 { return available.first }
        if let hint = seasonHint ?? MediaSeason.number(name), available.contains(hint) { return hint }
        return nil
    }

    func playbackLines(season: Int?) -> [PlaybackLine] {
        guard let season else { return lines }
        return lines.compactMap { line in
            let fallback = MediaSeason.number(line.name) ?? seasonHint ?? MediaSeason.number(name)
            let entries = line.episodes.filter { (MediaSeason.number($0.name) ?? MediaSeason.fileSeason($0.address) ?? fallback) == season }
            return entries.isEmpty ? nil : PlaybackLine(id: line.id, name: line.name, episodes: entries)
        }
    }
}
