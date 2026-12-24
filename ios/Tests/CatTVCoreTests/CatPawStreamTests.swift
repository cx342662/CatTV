import XCTest
@testable import CatTVCore

final class CatPawStreamTests: XCTestCase {
    private let page = "https://catalog.invalid/vodplay/42-1-2.html"
    private let master = "https://media.invalid/movie/master.m3u8?token=opaque"

    private func prepare(_ rows: [String: String]) async throws -> (ResolvedPlayback, [URL: Data]) {
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(#"{"sites":[{"key":"test","api":"csp_AiNewPianKuGuard","type":3,"ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#.utf8)).sites.first)
        let episode = Episode(id: 1, name: "第02集", address: page)
        let page = self.page
        let master = self.master
        let reader = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertFalse(request.httpShouldHandleCookies)
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            if url.absoluteString == page {
                return Data(#"<script>var player_ab={"flag":"play","encrypt":0,"points":0,"trysee":0,"id":42,"sid":1,"nid":2,"url":"\#(master)"}</script>"#.utf8)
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

    func testMediaOnlyPlaylist() async throws {
        let list = "\u{FEFF}#EXTM3U\r\n#EXTINF:4,\r\n../episode/s1.ts\r\n#EXT-X-ENDLIST\r\n"
        let (media, playlists) = try await prepare([master: list])
        XCTAssertEqual(playlists[media.url], Data(list.utf8))
    }
}
