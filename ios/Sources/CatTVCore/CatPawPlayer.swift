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

    // This is a candidate only. Dynamic addresses must pass HLS content
    // validation before they can be used as playback resources.
    static func accepts(_ url: URL) -> Bool {
        guard CatPawDirectory.external(url), CloudShare(url.absoluteString) == nil else { return false }
        let suffix = url.pathExtension.lowercased()
        if ["m3u8","mp4","m4v","mov","mkv"].contains(suffix) { return true }
        return ["", "php", "do", "asp", "aspx", "jsp"].contains(suffix)
            && url.path != "/" && !url.path.isEmpty
    }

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
            // Only addresses of the validated episode. Never follow url_next,
            // parser scripts, metadata URLs or arbitrary nested fields.
            var candidates = [ResolvedPlayback]()
            var shares = [CloudShare]()
            var seen = Set<URL>()
            for key in ["url", "urls", "backup_url", "backupUrl", "backupUrls", "backup_urls"] {
                let values = (fields[key] as? [String]) ?? (fields[key] as? String).map { [$0] } ?? []
                for raw in values.prefix(16) where candidates.count < 8 {
                    var value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
                    if value.lowercased().hasPrefix("https%3a%2f%2f") || value.lowercased().hasPrefix("http%3a%2f%2f") {
                        value = value.removingPercentEncoding ?? ""
                    }
                    guard !value.isEmpty, !value.contains("\\"), !value.contains("|"),
                          let url = URL(string: value, relativeTo: page)?.absoluteURL,
                          CatPawDirectory.external(url), seen.insert(url).inserted else { continue }
                    if let share = CloudShare(url.absoluteString) { shares.append(share); continue }
                    guard accepts(url) else { continue }
                    if url.pathExtension.isEmpty, !value.hasPrefix("/"),
                       !value.lowercased().hasPrefix("https://"), !value.lowercased().hasPrefix("http://") { continue }
                    candidates.append(ResolvedPlayback(url: url, headers: ["Referer":page.absoluteString, "User-Agent":"CatTV/0.1.0 (iOS)"]))
                }
            }
            if var first = candidates.first {
                first.backups = Array(candidates.dropFirst())
                return first
            }
            if let share = shares.first { throw DrivePlaybackRequest(share: share, alternatives: shares) }
            reason = "本集未提供可验证的公开媒体地址"
        }
        throw SourceError.invalidConfiguration("选集解析失败，" + reason + "。请切换线路或站点。")
    }
}
