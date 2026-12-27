import Foundation

public enum HLSPlaylistRewriter {
    public static func isPlaylist(_ prefix: Data) -> Bool {
        var bytes = prefix.drop(while: { [9,10,13,32].contains($0) })
        if bytes.starts(with: [239,187,191]) { bytes = bytes.dropFirst(3) }
        bytes = bytes.drop(while: { [9,10,13,32].contains($0) })
        return bytes.starts(with: "#EXTM3U".utf8) && (bytes.count == 7 || [9,10,13,32].contains(bytes[bytes.startIndex + 7]))
    }
    public static func rewrite(_ data: Data, baseURL: URL, map: (URL) throws -> String) throws -> Data {
        try rewriteResources(data, baseURL: baseURL) { url, _ in try map(url) }
    }

    static func rewriteResources(_ data: Data, baseURL: URL, map: (URL, PlaybackTrace.HTTPStage) throws -> String) throws -> Data {
        guard data.count <= 2_000_000, let decoded = String(data: data, encoding: .utf8) else {
            throw SourceError.invalidConfiguration("HLS 播放列表无效或超过 2 MB")
        }
        let text = decoded.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
        guard isPlaylist(data) else {
            throw SourceError.invalidConfiguration("HLS 播放列表无效或超过 2 MB")
        }
        let regex = try NSRegularExpression(pattern: #"(?:^|[:,])\s*URI\s*=\s*"([^"]+)""#)
        var next: PlaybackTrace.HTTPStage = .segment
        let result = try text.components(separatedBy: .newlines).map { raw -> String in
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("#") {
                if line.hasPrefix("#EXT-X-STREAM-INF:") { next = .child }
                let kind: PlaybackTrace.HTTPStage
                switch line.split(separator: ":", maxSplits: 1).first {
                case "#EXT-X-KEY", "#EXT-X-SESSION-KEY": kind = .key
                case "#EXT-X-MAP": kind = .initialization
                case "#EXT-X-PRELOAD-HINT" where line.contains("TYPE=MAP"): kind = .initialization
                case "#EXT-X-SESSION-DATA": kind = .media
                case "#EXT-X-MEDIA", "#EXT-X-I-FRAME-STREAM-INF", "#EXT-X-RENDITION-REPORT": kind = .child
                default: kind = .segment
                }
                var rewritten = line
                let matches = regex.matches(in: line, range: NSRange(line.startIndex..., in: line))
                for match in matches.reversed() {
                    guard let valueRange = Range(match.range(at: 1), in: rewritten), let url = URL(string: String(rewritten[valueRange]), relativeTo: baseURL)?.absoluteURL else { throw SourceError.invalidURL }
                    if url.scheme == "data" || url.scheme == "skd" { continue }
                    rewritten.replaceSubrange(valueRange, with: try map(url, kind))
                }
                return rewritten
            }
            let value = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !value.isEmpty else { return line }
            guard let url = URL(string: value, relativeTo: baseURL)?.absoluteURL else { throw SourceError.invalidURL }
            defer { next = .segment }
            return try map(url, next)
        }.joined(separator: "\n")
        return Data(result.utf8)
    }
}
