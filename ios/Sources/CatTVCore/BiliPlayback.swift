import Foundation

public extension SourceSite {
    var hasBiliPlayer: Bool { platform == .series || biliCategories != nil }
}

public enum BiliPlayback {
    private typealias Row = [String: Any]
    private static let client = "CatTV/0.1.0 (iOS)"
    private static let referer = "https://www.bilibili.com/"
    private static let officialOnly = SourceError.invalidConfiguration("该视频需在平台播放器中观看。")

    private static func numeric(_ value: String) -> Bool {
        (1...19).contains(value.utf8.count) && value.first != "0" && value.utf8.allSatisfy { (48...57).contains($0) }
    }

    private static func request(_ path: String) throws -> URLRequest {
        guard let url = URL(string: "https://api.bilibili.com/" + path) else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpShouldHandleCookies = false
        request.setValue(client, forHTTPHeaderField: "User-Agent")
        request.setValue(referer, forHTTPHeaderField: "Referer")
        return request
    }

    static func detailRequest(id: String) throws -> URLRequest {
        guard BiliCatalog.player(id) != nil else { throw SourceError.invalidURL }
        return try request("x/web-interface/view?bvid=" + id)
    }

    static func detail(_ data: Data, id: String) throws -> CatalogResponse {
        guard data.count <= 8_000_000, BiliCatalog.player(id) != nil,
              let root = try JSONSerialization.jsonObject(with: data) as? Row, root["code"] as? Int == 0,
              let video = root["data"] as? Row, video["bvid"] as? String == id,
              let title = video["title"] as? String, let pages = video["pages"] as? [Row] else { throw officialOnly }
        let rights = video["rights"] as? Row
        let allowed = !restricted(video["is_upower_exclusive"]) && !restricted(rights?["pay"]) &&
            !restricted(rights?["is_cooperation_pay"]) && !restricted(rights?["is_stein_gate"])
        var durations: [String: Int] = [:]
        var seen = Set<String>()
        let parts: [String] = pages.compactMap { page in
            let cid = (page["cid"] as? NSNumber)?.stringValue ?? page["cid"] as? String ?? ""
            guard numeric(cid), seen.insert(cid).inserted else { return nil }
            if allowed, let duration = page["duration"] as? Int, (1...604800).contains(duration) {
                durations[cid] = duration * 1000
            }
            let name = (page["part"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let label = name.isEmpty ? "第\(seen.count)部分" : name
            return label.replacingOccurrences(of: "#", with: "＃").replacingOccurrences(of: "$", with: "＄") + "$" + cid
        }
        guard !parts.isEmpty else { throw officialOnly }
        let image = video["pic"] as? String ?? ""
        let row: Row = ["vod_id": id, "vod_name": title, "vod_pic": image.hasPrefix("//") ? "https:" + image : image,
                        "vod_content": video["desc"] as? String ?? "", "vod_remarks": (video["owner"] as? Row)?["name"] as? String ?? "",
                        "vod_play_from": "哔哩哔哩", "vod_play_url": parts.joined(separator: "#"),
                        "cattv_public_durations": durations]
        return try JSONDecoder().decode(CatalogResponse.self, from: JSONSerialization.data(withJSONObject: ["list": [row]]))
    }

    public static func embedded(videoID: String, episode: String, series: Bool) -> URL? {
        guard numeric(episode) else { return nil }
        let query: String
        if series {
            guard numeric(videoID) else { return nil }
            query = "seasonId=\(videoID)&episodeId=\(episode)"
        } else {
            guard BiliCatalog.player(videoID) != nil else { return nil }
            query = "bvid=\(videoID)&cid=\(episode)"
        }
        return URL(string: "https://player.bilibili.com/player.html?" + query + "&autoplay=1&muted=0")
    }

    public static func watch(videoID: String, episode: String, series: Bool, part: Int) -> URL? {
        guard numeric(episode) else { return nil }
        if series { return PlatformCatalog.series.watch(videoID, episode: episode) }
        guard BiliCatalog.player(videoID) != nil, (1...10000).contains(part) else { return nil }
        return URL(string: "https://www.bilibili.com/video/\(videoID)/?p=\(part)")
    }

    static func streamRequest(videoID: String, episode: String, series: Bool) throws -> URLRequest {
        guard embedded(videoID: videoID, episode: episode, series: series) != nil else { throw SourceError.invalidURL }
        let endpoint = series ? "pgc/player/web/playurl?ep_id=\(episode)" : "x/player/playurl?bvid=\(videoID)&cid=\(episode)"
        return try request(endpoint + "&qn=32&fnval=1&fnver=0&fourk=0")
    }

    private static func restricted(_ value: Any?) -> Bool {
        guard let value else { return false }
        if let number = value as? NSNumber { return number.boolValue }
        if let string = value as? String { return !["0","false"].contains(string.lowercased()) }
        return true
    }

    static func media(_ data: Data, series: Bool, expected: Int) throws -> ResolvedPlayback {
        guard let first = try mediaCandidates(data, series: series, expected: expected).first else { throw officialOnly }
        return first
    }

    static func mediaCandidates(_ data: Data, series: Bool, expected: Int) throws -> [ResolvedPlayback] {
        guard (1...604_800_000).contains(expected), data.count <= 2_000_000,
              let root = try JSONSerialization.jsonObject(with: data) as? Row, root["code"] as? Int == 0,
              let stream = root[series ? "result" : "data"] as? Row,
              (!series || stream["is_preview"] != nil),
              !restricted(stream["is_preview"]), !restricted(stream["isPreview"]), !restricted(stream["is_drm"]),
              !restricted(stream["error_code"]), stream["format"] as? String == "mp4",
              let duration = stream["timelength"] as? Int, (1...604_800_000).contains(duration),
              abs(duration - expected) <= max(2_000, expected / 100),
              let parts = stream["durl"] as? [Row], parts.count == 1, let part = parts.first,
              let length = part["length"] as? Int, length == duration,
              let primary = part["url"] as? String else { throw officialOnly }
        var seen = Set<URL>()
        let backups = part["backup_url"] as? [String] ?? []
        let candidates = ([primary] + backups.prefix(4)).compactMap { raw -> ResolvedPlayback? in
            guard let url = URL(string: raw), url.scheme == "https", let host = url.host?.lowercased(),
                  url.port == nil, url.user == nil, url.password == nil, url.fragment == nil,
                  [".bilivideo.com", ".bilivideo.cn", ".hdslb.com"].contains(where: { host.hasSuffix($0) }),
                  seen.insert(url).inserted else { return nil }
            return ResolvedPlayback(url: url, headers: ["Referer": referer, "User-Agent": client])
        }
        guard !candidates.isEmpty else { throw officialOnly }
        return candidates
    }

    static func validFirstBytes(_ data: Data, response: URLResponse) -> Bool {
        guard let http = response as? HTTPURLResponse, http.statusCode == 206,
              http.value(forHTTPHeaderField: "Content-Range")?.lowercased().hasPrefix("bytes 0-") == true,
              data.count >= 12 else { return false }
        return data.dropFirst(4).prefix(4).elementsEqual("ftyp".utf8)
    }

    public static func resolve(video: Video, episode: Episode, series: Bool) async throws -> ResolvedPlayback {
        guard let length = video.publicDurations?[episode.address], length > 0 else { throw officialOnly }
        let request = try streamRequest(videoID: video.id, episode: episode.address, series: series)
        let session = FileLibrary.session()
        defer { session.invalidateAndCancel() }
        let (data, response) = try await session.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw officialOnly }
        let candidates = try mediaCandidates(data, series: series, expected: length)
        for item in candidates.prefix(3) {
            try Task.checkCancellation()
            var probe = URLRequest(url: item.url, timeoutInterval: 5)
            probe.httpShouldHandleCookies = false
            probe.allHTTPHeaderFields = item.headers
            probe.setValue("bytes=0-63", forHTTPHeaderField: "Range")
            do {
                let (bytes, reply) = try await session.bytes(for: probe)
                defer { bytes.task.cancel() }
                guard (reply as? HTTPURLResponse)?.statusCode == 206 else { continue }
                var header = Data()
                for try await byte in bytes.prefix(12) { header.append(byte) }
                try Task.checkCancellation()
                if validFirstBytes(header, response: reply) { return item }
            } catch { try Task.checkCancellation() }
        }
        throw officialOnly
    }
}
