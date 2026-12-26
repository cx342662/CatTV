import XCTest
@testable import CatTVCore

final class CatPawStreamTests: XCTestCase {
    private let page = "https://catalog.invalid/vodplay/42-1-2.html"
    private let master = "https://media.invalid/movie/master.m3u8?token=opaque"

    private func prepare(_ rows: [String: String], address: String? = nil, backups: [String] = []) async throws -> (ResolvedPlayback, [URL: Data]) {
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(#"{"sites":[{"key":"test","api":"csp_AiNewPianKuGuard","type":3,"ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#.utf8)).sites.first)
        let episode = Episode(id: 1, name: "第02集", address: page)
        let page = self.page
        let master = address ?? self.master
        let extra = String(decoding: try JSONEncoder().encode(backups), as: UTF8.self)
        let reader = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertFalse(request.httpShouldHandleCookies)
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            if url.absoluteString == page {
                return Data(#"<script>var player_ab={"flag":"play","encrypt":0,"points":0,"trysee":0,"id":42,"sid":1,"nid":2,"url":"\#(master)","backup_url":\#(extra),"url_next":"https://media.invalid/next.mp4"}</script>"#.utf8)
            }
            XCTAssertEqual(request.value(forHTTPHeaderField: "Referer"), page)
            XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"), "CatTV/0.1.0 (iOS)")
            guard let body = rows[url.absoluteString] else { throw SourceError.httpStatus(404) }
            return Data(body.utf8)
        })
        return try await PlaybackResolver(repository: reader).prepare(site: site, episode: episode, line: "线路 1")
    }

    func testManifestFallbackAndLocalDelivery() async throws {
        let child = "https://media.invalid/movie/live/playlist.m3u8"
        let (media, lists) = try await prepare([
            master: "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\nbad.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=1\nlive/playlist.m3u8\n",
            "https://media.invalid/movie/bad.m3u8": "<html>not video</html>",
            child: "#EXTM3U\n#EXT-X-TARGETDURATION:8\n#EXTINF:8,\nhttps://segments.invalid/clip.ts?private=value\n#EXT-X-ENDLIST\n"
        ])
        XCTAssertEqual(lists.count, 2)
        let proxy = MediaHTTPProxy(origin: media.url, headers: media.headers, initialPlaylists: lists)
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        XCTAssertEqual(local.pathExtension, "m3u8")
        XCTAssertNil(local.query)
        let (rootData, _) = try await URLSession.shared.data(from: local)
        let body = String(decoding: rootData, as: UTF8.self)
        XCTAssertFalse(body.contains("bad.m3u8"))
        XCTAssertFalse(body.contains("BANDWIDTH=2"))
        let lines = body.split(separator: "\n").filter { !$0.hasPrefix("#") }
        XCTAssertEqual(lines.count, 1)
        let address = try XCTUnwrap(URL(string: String(try XCTUnwrap(lines.first))))
        XCTAssertEqual(address.host, "127.0.0.1")
        XCTAssertEqual(address.pathExtension, "m3u8")
        let (content, _) = try await URLSession.shared.data(from: address)
        let segments = String(decoding: content, as: UTF8.self)
        XCTAssertTrue(segments.contains(".ts\n"))
        XCTAssertFalse(segments.contains("private"))
        XCTAssertFalse(segments.contains("segments.invalid"))
    }

    func testInvalidManifestCannotStart() async throws {
        for text in ["<html>login</html>", "#EXTM3U\n", "#EXTM3U\n#EXTINF:10,\n",
                     "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\nmissing.m3u8",
                     "#EXTM3U\n#EXTINF:10,\nhttp://127.0.0.1/video.ts",
                     "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\n" + master] {
            do {
                _ = try await prepare([master: text])
                XCTFail("Invalid playlist accepted")
            } catch is SourceError {}
        }
    }

    func testPlaylistSessionRetainsScopedCookiesOnly() async throws {
        let url = try XCTUnwrap(URL(string: "https://media.invalid/movie/index"))
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .name: "session", .value: "current", .domain: "media.invalid", .path: "/movie"
        ]))
        let resource = ResolvedPlayback(url: url, headers: ["Cookie": "session=old"], cookies: [cookie])
        let reader = CatalogRepository(directoryReader: { request in
            if request.url == url {
                XCTAssertEqual(request.value(forHTTPHeaderField: "Cookie"), "session=current")
                return Data("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=120\nhttps://cdn.invalid/video/index".utf8)
            }
            XCTAssertEqual(request.url?.host, "cdn.invalid")
            XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
            return Data("#EXTM3U\n#EXTINF:1,\nseg.ts\n#EXT-X-ENDLIST".utf8)
        })
        let result = try await CatPawStream.load(resource, using: reader, trace: nil)
        XCTAssertEqual(result.cookies.map(\.name), ["session"])
        XCTAssertEqual(result.lists.count, 2)
    }

    func testMediaOnlyPlaylist() async throws {
        let list = "\u{FEFF}#EXTM3U\r\n#EXTINF:4,\r\n../episode/s1.ts\r\n#EXT-X-ENDLIST\r\n"
        let (media, playlists) = try await prepare([master: list])
        XCTAssertEqual(playlists[media.url], Data(list.utf8))
    }

    func testNestedMasterAndOpaquePlaylistRetainSignedAddresses() async throws {
        let root = "https://media.invalid/manifest?sig=A%2FB"
        let mid = "https://media.invalid/edition/index"
        let leaf = "https://media.invalid/edition/hd/playlist?sig=C%2BD"
        let (item, lists) = try await prepare([
            root: "\u{FEFF}#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=120\nedition/index\n",
            mid: "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=120\nhd/playlist?sig=C%2BD\n",
            leaf: "#EXTM3U\n#EXTINF:4,\nchunk.m4s\n#EXT-X-ENDLIST"
        ], address: root)
        XCTAssertEqual(item.url.absoluteString, root)
        let body = String(decoding: try XCTUnwrap(lists[item.url]), as: UTF8.self)
        XCTAssertTrue(body.contains(leaf))
        XCTAssertEqual(lists.count, 2)
    }

    func testRedirectRebasesKeysMapAudioAndSegmentsBeforeProxy() throws {
        let initial = try XCTUnwrap(URL(string: master))
        let final = try XCTUnwrap(URL(string: "https://cdn.invalid/a/b/root?sig=private"))
        let data = Data("""
        #EXTM3U
        #EXT-X-MEDIA:TYPE=AUDIO,URI="audio/list"
        #EXT-X-KEY:METHOD=AES-128,URI="../key"
        #EXT-X-MAP:URI="file.mp4?token=A%2FB"
        #EXTINF:3,
        #EXT-X-BYTERANGE:200@10
        file.mp4?token=A%2FB
        """.utf8)
        let rebased = try CatPawStream.rebased(data, for: initial, final: final)
        let body = String(decoding: rebased, as: UTF8.self)
        for part in ["https://cdn.invalid/a/b/audio/list", "https://cdn.invalid/a/key",
                     "https://cdn.invalid/a/b/file.mp4?token=A%2FB", "#EXT-X-BYTERANGE:200@10"] {
            XCTAssertTrue(body.contains(part))
        }
        XCTAssertFalse(body.contains("private"))
        let local = try XCTUnwrap(URL(string: "http://127.0.0.1/root"))
        XCTAssertThrowsError(try CatPawStream.rebased(data, for: initial, final: local))
    }

    func testBadMainCannotDiscardBackupOrSelectNextEpisode() async throws {
        let backup = "https://media.invalid/vod/episode-2.m3u8"
        let last = "https://media.invalid/vod/episode-2.mp4"
        let (media, lists) = try await prepare([
            master: "<html>error</html>", backup: "#EXTM3U\n#EXTINF:1,\n1.ts\n#EXT-X-ENDLIST"
        ], backups: [master, "http://127.0.0.1/invalid", backup, last])
        XCTAssertEqual(media.url.absoluteString, backup)
        XCTAssertEqual(media.backups.map { $0.url.absoluteString }, [last])
        XCTAssertNotNil(lists[media.url])
    }

    func testOpaqueLoginPageAndCycleDoNotReachPlayer() async throws {
        let root = "https://media.invalid/stream?id=1"
        for value in ["<html>Login</html>", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2\n/other"] {
            do {
                _ = try await prepare([root: value, "https://media.invalid/other":
                    "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n" + root], address: root)
                XCTFail("Accepted a non-media response or cycle")
            } catch is SourceError {}
        }
    }

}
