import Foundation
import SwiftSoup

enum CatPawPlayer {
    private static let patterns = [
        #"^/(?:index\.php/)?(?:vodplay|play|py)/([0-9]{1,16})-([0-9]{1,6})-([0-9]{1,6})\.html$"#,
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

    private static func media(_ raw: String, page: URL, referer: URL? = nil) -> ResolvedPlayback? {
        guard let parsed = try? MediaAddress.marked(raw) else { return nil }
        let parts = parsed.address.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
        guard let address = parts.first, !address.isEmpty, address.utf8.count <= 2048, !address.contains("\\"),
              let url = URL(string: String(address), relativeTo: page)?.absoluteURL, accepts(url),
              !PlaybackLine.isPreview(url.lastPathComponent) else { return nil }
        if url.pathExtension.isEmpty, !address.hasPrefix("/"),
           !address.lowercased().hasPrefix("https://"), !address.lowercased().hasPrefix("http://") { return nil }
        var headers = ["Referer": (referer ?? page).absoluteString, "User-Agent": "CatTV/0.1.0 (iOS)"]
        // A public page cannot provide credentials or change its own origin.
        func include(_ name: String, _ value: String) {
            let key = name.lowercased()
            if key == "user-agent" {
                MediaPolicy.put("User-Agent", value, into: &headers)
            } else if ["referer", "origin"].contains(key), let ref = URL(string: value),
                      SourceConfiguration.sameServer(ref, as: page), ref.query == nil, ref.fragment == nil {
                MediaPolicy.put(key == "referer" ? "Referer" : "Origin", value, into: &headers)
            }
        }
        for (name, value) in parsed.fields { include(name, value) }
        if parts.count == 2 {
            for item in parts[1].split(separator: "&").prefix(12) {
                let pair = item.split(separator: "=", maxSplits: 1)
                guard pair.count == 2, let value = String(pair[1]).removingPercentEncoding else { continue }
                include(String(pair[0]), value)
            }
        }
        return ResolvedPlayback(url: url, headers: headers)
    }

    // Read only explicit negative flags. Missing, null and malformed values
    // are not evidence of access, even if the page includes an apparent URL.
    private static func isOff(_ value: Any?) -> Bool {
        guard let value else { return false }
        return ["0", "false"].contains(String(describing: value)
            .trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
    }

    private static func allowsDirect(_ row: [String: Any]) -> Bool {
        if let code = Int(String(describing: row["code"] ?? row["status"] ?? "")),
           code < 0 || (400...599).contains(code) { return false }
        if ["0","false"].contains(String(describing: row["success"] ?? "").lowercased()) { return false }
        for key in ["encrypt","points","trysee","parse","jx","vip","paid","trial","preview",
                    "needLogin","need_login","needPay","needVip","drm","encrypted"] {
            guard let value = row[key] else { continue }
            guard isOff(value) else { return false }
        }
        for key in ["playable", "canPlay", "can_play"] {
            guard let value = row[key] else { continue }
            if !["true", "1"].contains(String(describing: value).lowercased()) { return false }
        }
        let labels = ["name", "title", "quality"].compactMap { row[$0] as? String }
        return !labels.contains(where: PlaybackLine.isPreview)
    }

    private static func values(_ input: Any?, identity: [Int], depth: Int = 0) -> [String] {
        guard depth < 5 else { return [] }
        if let items = input as? [Any] {
            var result = [String]()
            var skipNext = false
            for entry in items.prefix(32) {
                if let name = entry as? String, name.utf8.count <= 64, !name.contains("/"),
                   !name.contains("."), !name.contains("%"), !name.contains("{"), !name.contains("["),
                   PlaybackLine.isPreview(name) || PlaybackDescriptor.qualityLabel(name) {
                    skipNext = PlaybackLine.isPreview(name)
                    continue
                }
                if !skipNext { result += values(entry, identity: identity, depth: depth + 1) }
                skipNext = false
                if result.count >= 16 { break }
            }
            return Array(result.prefix(16))
        }
        if let row = input as? [String: Any] {
            for (index, key) in ["id", "sid", "nid"].enumerated() {
                if let value = row[key], Int(String(describing: value)) != identity[index] { return [] }
            }
            guard allowsDirect(row), row["flag"] == nil || row["flag"] as? String == "play" else { return [] }
            if let target = row["url"] ?? row["play_url"] ?? row["videoUrl"] {
                return values(target, identity: identity, depth: depth + 1)
            }
            guard row.count <= 32 else { return [] }
            return row.keys.sorted().filter(PlaybackDescriptor.qualityLabel).prefix(8).flatMap {
                values(row[$0], identity: identity, depth: depth + 1)
            }
        }
        guard let raw = input as? String, raw.utf8.count <= 65536 else { return [] }
        let value = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if value.hasPrefix("[") || value.hasPrefix("{") {
            return values(try? JSONSerialization.jsonObject(with: Data(value.utf8)), identity: identity, depth: depth + 1)
        }
        if value.lowercased().hasPrefix("https%3a%2f%2f") || value.lowercased().hasPrefix("http%3a%2f%2f") {
            return [value.removingPercentEncoding ?? ""]
        }
        return [value]
    }

    // Only a single, explicit HTML5 player on an identified episode page.
    // A restricted, malformed or mismatched script must never fall through here.
    private static func htmlVideo(_ text: String, page: URL) throws -> ResolvedPlayback? {
        guard text.range(of: "<video", options: .caseInsensitive) != nil,
              text.range(of: #"\bplayer_[a-z0-9_]+\s*=|试看|试看结束|付费|会员专享|预告片|广告播放|trailer|preview|paywall|data-(?:vip|trial|ad)\b"#,
                         options: [.regularExpression, .caseInsensitive]) == nil else { return nil }
        let document = try SwiftSoup.parse(text)
        let videos = try document.select("video").array()
        guard videos.count == 1, let video = try document.select("video[controls]").first(),
              try document.select("template video, [hidden] video, .ad video, .advert video, video.ad, video[hidden], video[loop]").array().isEmpty else { return nil }
        var choices = [ResolvedPlayback]()
        let nodes = [video] + Array(try video.select("source[src]").array().prefix(8))
        for node in nodes {
            let value = try node.attr("src").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !value.contains("|"), let item = media(value, page: page),
                  ["mp4", "m4v", "mov", "m3u8", "mkv"].contains(item.format),
                  !choices.contains(where: { $0.url == item.url }) else { continue }
            choices.append(item)
        }
        guard var first = choices.first else { return nil }
        first.backups = Array(choices.dropFirst())
        return first
    }

    // Native data decoder only. The optional JSON.parse wrapper must contain
    // one quoted literal. Decode that string, then require strict JSON inside.
    // Never evaluate the expression, load a script, or call a page function.
    private static func playerFields(_ literal: Substring) -> [String: Any]? {
        let data: Data
        if literal.first == "{" {
            data = Data(literal.utf8)
        } else {
            guard literal.utf8.count <= 262_144 else { return nil }
            let decoder = JSONDecoder()
            decoder.allowsJSON5 = true // outer JS string may use single quotes
            guard let values = try? decoder.decode([String].self, from: Data("[\(literal)]".utf8)),
                  values.count == 1 else { return nil }
            data = Data(values[0].utf8)
        }
        return try? JSONSerialization.jsonObject(with: data) as? [String: Any]
    }

    // Some 片库 pages keep the requested link in player_data while the
    // *selected* source is an explicit backup. Never infer that from SID
    // alone. Both episode controls, the selected tab and the original link
    // must independently agree. Do not follow a link or read another block.
    private static func matchesSelectedBackup(_ text: String, page: URL, link: String?,
                                              requested: [Int], actual: [Int]) throws -> Bool {
        guard actual.count == 3, requested.count == 3,
              actual[0] == requested[0], actual[2] == requested[2], actual[1] != requested[1],
              actual[0] > 0, actual[2] > 0, (1...999999).contains(actual[1]), requested[1] > 0,
              link == page.path, page.path.hasPrefix("/vodplay/"), text.contains("备用线路") else { return false }

        let doc = try SwiftSoup.parse(text)
        let selected = "playlist-\(actual[1])"
        let tabs = try doc.select(".source-tab-item.active").array()
        let panes = try doc.select(".source-pane.active").array()
        guard tabs.count == 1, panes.count == 1, try tabs[0].text() == "备用线路",
              try tabs[0].attr("data-target") == selected, try panes[0].attr("id") == selected,
              try doc.select("a.play-btn-item.active").array().count == 1 else { return false }

        func labelsMatch(_ anchor: Element) throws -> Bool {
            let label = try anchor.text()
            guard label.range(of: #"^第[0-9]{1,6}集$"#, options: .regularExpression) != nil,
                  Int(label.dropFirst().dropLast()) == requested[2] else { return false }
            let title = try anchor.attr("title")
            return title.isEmpty || label == title
        }
        let activePath = "/vodplay/\(actual[0])-\(actual[1])-\(actual[2]).html"
        guard let active = try panes[0].select("a.play-btn-item.active[href]").first(),
              try active.attr("href") == activePath, try labelsMatch(active) else { return false }
        let original = try doc.select(".source-pane#playlist-\(requested[1]) a.play-btn-item[href]").array()
            .filter { try $0.attr("href") == page.path }
        guard original.count == 1 else { return false }
        return try labelsMatch(original[0])
    }

    static func decode(_ data: Data, page: URL, kind: CatPawSite? = nil, trace: PlaybackTrace? = nil) throws -> ResolvedPlayback {
        guard data.count <= 1_500_000, let parts = identity(page) else { throw SourceError.invalidURL }
        let text = try LiveCatalog.decodeText(data)
        // Accept formatted JSON and multiple player blocks, never execute page scripts.
        // A page can append initialization after the assignment. A quoted
        // string (including escaped quotes) cannot terminate the JSON block.
        let pattern = #"(?i)\bplayer_[a-z0-9_]{1,40}\s*=\s*(\{(?:[^"<>}]++|"(?:[^"\\]++|\\.)*"|\}(?!\s*(?:;|</script\s*>)))*\})(?=\s*(?:;|</script\s*>))"#
        let regex = try NSRegularExpression(pattern: pattern)
        let wrapped = try NSRegularExpression(pattern: #"\bplayer_[a-zA-Z0-9_]{1,40}\s*=\s*JSON\.parse\s*\(\s*("(?:[^"\\\r\n]++|\\.)*"|'(?:[^'\\\r\n]++|\\.)*')\s*\)(?=\s*(?:;|</script\s*>))"#)
        let scripts = try NSRegularExpression(pattern: #"(?is)<script\b[^>]*>(.*?)</script\s*>"#)
        var reason = "页面缺少可识别的播放数据"
        let hasWrappedData = text.contains("JSON.parse")
        var blocks = [NSTextCheckingResult]()
        for script in scripts.matches(in: text, range: NSRange(text.startIndex..., in: text)) {
            var found = regex.matches(in: text, range: script.range)
            if hasWrappedData {
                found += wrapped.matches(in: text, range: script.range)
                found.sort { $0.range.location < $1.range.location }
            }
            blocks.append(contentsOf: found.prefix(32 - blocks.count))
            if blocks.count == 32 { break }
        }
        trace?.set("选集解析", "匹配到 \(blocks.count) 个播放数据块")
        for hit in blocks {
            guard let range = Range(hit.range(at: 1), in: text),
                  let fields = playerFields(text[range]),
                  fields["flag"] as? String == "play" else { continue }
            let actual = ["id","sid","nid"].compactMap { Int(String(describing: fields[$0] ?? "")) }
            if actual != parts {
                guard blocks.count == 1,
                      (try? matchesSelectedBackup(text, page: page, link: fields["link"] as? String,
                                                  requested: parts, actual: actual)) == true else {
                    reason = "返回的影片、线路或集数不匹配"
                    continue
                }
            }
            let required = ["encrypt", "points", "trysee"]
            if let key = required.first(where: { !isOff(fields[$0]) }) {
                // The name comes from our fixed allowlist. Never log remote values.
                let missing = fields[key] == nil || fields[key] is NSNull
                trace?.mark("分集页 " + key + (missing ? " 缺失" : " 未明确关闭"))
                let reason = missing ? "页面缺少公开播放标记" : "页面未确认可直接播放完整视频"
                throw SourceError.invalidConfiguration(reason + "（\(key)）。")
            }
            guard allowsDirect(fields) else {
                let parser = ["parse", "jx"].contains { fields[$0] != nil && !isOff(fields[$0]) }
                trace?.mark(parser ? "分集页要求额外解析" : "分集页未通过访问或内容校验")
                throw SourceError.invalidConfiguration(parser ? "该线路需要站点解析服务，未返回可直接播放的媒体。" : "该页未提供可访问的完整视频。")
            }
            // 枫叶 uses the catalogue root as the media Referer. Change only
            // that header after validating the episode. Relative media URLs
            // still resolve against the actual player page.
            var referer: URL?
            if kind == .wexfengye4k, page.path.hasPrefix("/play/"), actual == parts,
               let assignment = Range(hit.range, in: text),
               text[assignment].prefix(while: { $0 != "=" }).trimmingCharacters(in: .whitespacesAndNewlines) == "player_aaaa" {
                referer = URL(string: "/", relativeTo: page)?.absoluteURL
            }
            // Only addresses of the validated episode. Never follow url_next,
            // parser scripts, metadata URLs or arbitrary nested fields.
            var candidates = [ResolvedPlayback]()
            var shares = [CloudShare]()
            var seen = Set<URL>()
            for key in ["url", "urls", "play_url", "videoUrl", "backup_url", "backupUrl", "backupUrls", "backup_urls"] {
                for value in values(fields[key], identity: actual).prefix(16) where candidates.count < 8 {
                    if let share = CloudShare(value) {
                        CloudShare.include(share, in: &shares)
                        continue
                    }
                    guard let item = media(value, page: page, referer: referer),
                          seen.insert(item.url).inserted else { continue }
                    candidates.append(item)
                }
            }
            if var first = candidates.first {
                first.backups = Array(candidates.dropFirst())
                if actual != parts { trace?.mark("页面已选备用线路，原集链接与选集标记一致") }
                return first
            }
            if let share = shares.first { throw DrivePlaybackRequest(share: share, alternatives: shares) }
            reason = "本集未提供可验证的公开媒体地址"
        }
        if blocks.isEmpty, let video = try htmlVideo(text, page: page) { return video }
        trace?.mark("选集解析失败，" + reason)
        throw SourceError.invalidConfiguration("选集解析失败，" + reason + "。请切换线路或站点。")
    }
}
