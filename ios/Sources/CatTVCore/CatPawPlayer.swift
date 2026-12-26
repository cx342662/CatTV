import Foundation

enum CatPawPlayer {
    private static let patterns = [
        #"^/(?:index\.php/)?(?:vodplay|play)/([0-9]{1,16})-([0-9]{1,6})-([0-9]{1,6})\.html$"#,
        #"^/(?:index\.php/)?vod/play/id/([0-9]{1,16})/sid/([0-9]{1,6})/nid/([0-9]{1,6})\.html$"#
    ].compactMap { try? NSRegularExpression(pattern: $0) }

    static func identity(_ url: URL) -> [Int]? {
        guard CatPawDirectory.external(url), url.query == nil else { return nil }
        let path = url.path
        for pattern in patterns {
            guard let match = pattern.firstMatch(in: path, range: NSRange(path.startIndex..., in: path)) else { continue }
            let values = (1...3).compactMap { i in Range(match.range(at: i), in: path).flatMap { Int(path[$0]) } }
            if values.count == 3 { return values }
        }
        return nil
    }

    static func isEpisode(_ url: URL) -> Bool { identity(url) != nil }

    static func request(_ site: SourceSite, _ address: String) throws -> URLRequest {
        guard site.isCatPawDirectory, let url = URL(string: address), isEpisode(url),
              let base = site.catPawHomes.first(where: { SourceConfiguration.sameServer(url, as: $0) }) else {
            throw SourceError.invalidURL
        }
        var request = URLRequest(url: url, timeoutInterval: 12)
        request.httpShouldHandleCookies = false
        request.setValue("CatTV/0.1.0 (iOS)", forHTTPHeaderField: "User-Agent")
        request.setValue(base.absoluteString, forHTTPHeaderField: "Referer")
        return request
    }

    static func decode(_ data: Data, page: URL) throws -> ResolvedPlayback {
        guard data.count <= 1_500_000, let parts = identity(page) else { throw SourceError.invalidURL }
        let text = try LiveCatalog.decodeText(data)
        // Accept formatted JSON and multiple player blocks, never execute page scripts.
        // A page can append initialization after the assignment. A quoted
        // string (including escaped quotes) cannot terminate the JSON block.
        let pattern = #"(?i)\bplayer_[a-z0-9_]{1,40}\s*=\s*(\{(?:[^"<>}]++|"(?:[^"\\]++|\\.)*"|\}(?!\s*(?:;|</script\s*>)))*\})(?=\s*(?:;|</script\s*>))"#
        let regex = try NSRegularExpression(pattern: pattern)
        let scripts = try NSRegularExpression(pattern: #"(?is)<script\b[^>]*>(.*?)</script\s*>"#)
        var reason = "页面缺少可识别的播放数据"
        var blocks = [NSTextCheckingResult]()
        for script in scripts.matches(in: text, range: NSRange(text.startIndex..., in: text)) {
            blocks.append(contentsOf: regex.matches(in: text, range: script.range).prefix(32 - blocks.count))
            if blocks.count == 32 { break }
        }
        for hit in blocks {
            guard let range = Range(hit.range(at: 1), in: text),
                  let fields = try? JSONSerialization.jsonObject(with: Data(text[range].utf8)) as? [String: Any],
                  fields["flag"] as? String == "play" else { continue }
            guard ["id","sid","nid"].compactMap({ Int(String(describing: fields[$0] ?? "")) }) == parts else {
                reason = "返回的影片、线路或集数不匹配"
                continue
            }
            guard ["encrypt","points","trysee"].allSatisfy({ String(describing: fields[$0] ?? "") == "0" }) else {
                throw SourceError.invalidConfiguration("该集未明确提供免费、非试看且未加密的播放地址，请换线或使用官方服务。")
            }
            guard let raw = fields["url"] as? String else { reason = "本集地址为空"; continue }
            var value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            // Decode only an encoded outer URL. Signed query bytes in a normal URL are opaque.
            if value.lowercased().hasPrefix("https%3a%2f%2f") || value.lowercased().hasPrefix("http%3a%2f%2f") {
                value = value.removingPercentEncoding ?? ""
            }
            if let share = CloudShare(value) { throw DrivePlaybackRequest(share: share) }
            guard !value.isEmpty, !value.contains("\\"),
                  let url = URL(string: value, relativeTo: page)?.absoluteURL,
                  CatPawDirectory.external(url), CloudShare(url.absoluteString) == nil,
                  ["m3u8","mp4","m4v","mov","mkv"].contains(url.pathExtension.lowercased()) else {
                reason = "本集地址不是受支持的公开媒体直链"
                continue
            }
            return ResolvedPlayback(url: url, headers: ["Referer":page.absoluteString, "User-Agent":"CatTV/0.1.0 (iOS)"])
        }
        throw SourceError.invalidConfiguration("选集解析失败，" + reason + "。请切换线路或站点。")
    }
}
