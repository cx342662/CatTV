import Foundation

enum CatPawPlayer {
    static func isEpisode(_ url: URL) -> Bool {
        CatPawDirectory.external(url) && url.query == nil &&
        url.path.range(of: #"^/vodplay/[0-9]{1,16}-[0-9]{1,6}-[0-9]{1,6}\.html$"#, options: .regularExpression) != nil
    }

    static func request(_ site: SourceSite, _ address: String) throws -> URLRequest {
        guard site.catPawKind == .pianku, let url = URL(string: address), isEpisode(url),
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
        guard data.count <= 1_500_000, isEpisode(page) else { throw SourceError.invalidURL }
        let text = try LiveCatalog.decodeText(data)
        let pattern = #"\bplayer_[A-Za-z0-9_]{1,40}\s*=\s*(\{[^<>\r\n]*?\})\s*;?\s*</script>"#
        let regex = try NSRegularExpression(pattern: pattern)
        let parts = page.deletingPathExtension().lastPathComponent.split(separator: "-").map(String.init)
        guard let hit = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              let range = Range(hit.range(at: 1), in: text),
              let fields = try? JSONSerialization.jsonObject(with: Data(text[range].utf8)) as? [String: Any],
              fields["flag"] as? String == "play",
              ["encrypt","points","trysee"].allSatisfy({ String(describing: fields[$0] ?? "") == "0" }),
              ["id","sid","nid"].map({ String(describing: fields[$0] ?? "") }) == parts,
              let raw = fields["url"] as? String, let url = URL(string: raw),
              CatPawDirectory.external(url), ["m3u8","mp4","m4v","mov","mkv"].contains(url.pathExtension.lowercased()) else {
            throw SourceError.invalidConfiguration("该线路没有返回本集的公开播放地址，请切换线路或站点。")
        }
        return ResolvedPlayback(url: url, headers: ["Referer":page.absoluteString, "User-Agent":"CatTV/0.1.0 (iOS)"])
    }
}
