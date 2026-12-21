import Foundation

public extension PlaybackLine {
    func equivalent(to episode: Episode) -> Episode? {
        guard !Self.isPreview(name), !Self.isPreview(episode.name) else { return nil }
        let key = Self.identifier(episode.name)
        guard !key.isEmpty else { return nil }
        let candidates = episodes.filter { item in
            let url = item.address.trimmingCharacters(in: .whitespacesAndNewlines)
            return !Self.isPreview(item.name) && !["", "null", "undefined", "about:blank"].contains(url.lowercased())
                && CloudShare(url) == nil && Self.identifier(item.name) == key
        }
        return candidates.count == 1 ? candidates[0] : nil
    }

    static func isPreview(_ name: String) -> Bool {
        let value = name.lowercased()
        return ["预告", "預告", "先导片", "花絮", "片花", "试看", "试映", "片段", "trailer", "teaser", "preview"].contains { value.contains($0) }
    }

    private static func identifier(_ name: String) -> String {
        let text = name.folding(options: [.caseInsensitive, .widthInsensitive], locale: Locale(identifier: "zh_CN"))
            .filter { !$0.isWhitespace }
        if ["正片", "电影正片", "完整版", "hd", "hd中字", "hd国语", "高清", "超清", "蓝光", "1080p", "720p", "4k"].contains(text) {
            return "film:main"
        }
        let pattern = #"^(?:第|ep?|episode)?([0-9]{1,4})(集|话|話|期)?$"#
        if let match = text.range(of: pattern, options: .regularExpression), let n = Int(text[match].filter(\.isNumber)) {
            return (text.hasSuffix("期") ? "show:" : "episode:") + String(n)
        }
        return text.isEmpty ? "" : "name:" + text
    }

    func displayedEpisodes(descending: Bool) -> [Episode] {
        descending ? Array(episodes.reversed()) : episodes
    }
}
