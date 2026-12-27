import XCTest
@testable import CatTVCore

final class CatPawSelectedLineTests: XCTestCase {
    // A detail page's play shortcut and its episode list refer to the same URL.
    private let detail = #"""
    <h1>Series</h1>
    <a class="btn-play" href="/vodplay/42-1-1.html">播放</a>
    <div class="source-pane"><a href="/vodplay/42-2-1.html">第01集</a><a href="/vodplay/42-2-2.html">第02集</a></div>
    <div class="source-pane"><a href="/vodplay/42-1-1.html">第1集</a><a href="/vodplay/42-1-2.html">第2集</a></div>
    """#

    // The server selects a backup within the original page itself.
    private let player = #"""
    <script>var player_aaaa={"flag":"play","id":42,"sid":2,"nid":1,"encrypt":0,"trysee":0,"points":0,"link":"\/vodplay\/42-1-1.html","url":"https://cdn.invalid/one.m3u8","url_next":"https://cdn.invalid/two.m3u8"};</script>
    <span class="source-tab-item active" data-target="playlist-2">备用线路</span>
    <span class="source-tab-item" data-target="playlist-1">原线路</span>
    <div class="source-pane active" id="playlist-2">
        <a class="play-btn-item active" href="/vodplay/42-2-1.html" title="第01集">第01集</a>
        <a class="play-btn-item" href="/vodplay/42-2-2.html">第02集</a>
    </div>
    <div class="source-pane" id="playlist-1">
        <a class="play-btn-item" href="/vodplay/42-1-1.html" title="第1集">第1集</a>
    </div>
    """#

    private func video(_ body: String) throws -> Video {
        let home = try XCTUnwrap(URL(string: "https://library.invalid/"))
        let catalog = HuBanCatalog(home: home, kind: .pianku)
        let result = try catalog.decode(Data(body.utf8), parameters: ["ids": "https://library.invalid/voddetail/42.html"])
        return try XCTUnwrap(result.videos.first)
    }

    func testPlayShortcutUsesRealLabelAndPreservesSourceOrdering() throws {
        let lines = try video(detail).lines
        XCTAssertEqual(lines.map(\.name), ["线路 1", "线路 2"])
        XCTAssertEqual(lines.map { $0.episodes.map(\.name) }, [["第1集", "第2集"], ["第01集", "第02集"]])
        let first = try XCTUnwrap(lines.first?.episodes.first)
        XCTAssertEqual(first.address, "https://library.invalid/vodplay/42-1-1.html")
        XCTAssertEqual(lines.last?.equivalent(to: first)?.address, "https://library.invalid/vodplay/42-2-1.html")
    }

    func testRealTitleIsNotOverwrittenByAnotherShortcutOrConflictingPage() throws {
        let body = #"""
        <h1>Movie</h1><a href="/vodplay/42-1-1.html">正片</a>
        <a href="/vodplay/42-1-1.html">立即播放</a><a href="/vodplay/42-1-1.html">第1集</a>
        <a href="/vodplay/42-2-1.html">播放</a><a href="/play/42-2-1.html">第1集</a>
        """#
        let lines = try video(body).lines
        XCTAssertEqual(lines.map { $0.episodes.map(\.name) }, [["正片"], ["播放"]])
    }

    func testConfirmedSameEpisodeBackupThroughDirectoryResolver() async throws {
        let origin = try XCTUnwrap(URL(string: "https://library.invalid/"))
        let raw = #"{"sites":[{"key":"p","type":3,"api":"csp_AiNewPianKuGuard"}]}"#
        var config = try SourceConfiguration.decode(Data(raw.utf8))
        CatPawDirectory(homes: ["pianku": [origin]], hasCharts: false, hasDrives: false).apply(to: &config)
        let site = try XCTUnwrap(config.sites.first)
        let first = try XCTUnwrap(video(detail).firstFeature)
        let response = Data(player.utf8)
        let repository = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.path, "/vodplay/42-1-1.html")
            return response
        })
        let trace = PlaybackTrace()
        let result = try await PlaybackResolver(repository: repository).resolveResource(
            site: site, episode: first.episode, line: first.line.name, trace: trace)
        XCTAssertTrue(trace.report.contains("页面已选备用线路"))
        XCTAssertFalse(trace.report.contains("library.invalid"))
        XCTAssertFalse(trace.report.contains("cdn.invalid"))
        XCTAssertEqual(result.url.absoluteString, "https://cdn.invalid/one.m3u8")
        XCTAssertTrue(result.backups.isEmpty)
        XCTAssertEqual(result.headers["Referer"], first.episode.address)
    }

    func testMismatchedEpisodeReportsStageWithoutExposingServerData() throws {
        let trace = PlaybackTrace()
        let page = try XCTUnwrap(URL(string:"https://library.invalid/vodplay/42-1-1.html"))
        let body = player.replacingOccurrences(of: #""nid":1"#, with: #""nid":2"#)
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(body.utf8), page: page, trace: trace))
        XCTAssertTrue(trace.report.contains("集数不匹配"))
        XCTAssertFalse(trace.report.contains("cdn.invalid"))
        XCTAssertFalse(trace.report.contains("/vodplay/"))
    }

    func testRejectsUnverifiedWrongOrRestrictedBackup() throws {
        let page = try XCTUnwrap(URL(string: "https://library.invalid/vodplay/42-1-1.html"))
        for (original, replacement) in [
            (#""id":42"#, #""id":43"#), (#""nid":1"#, #""nid":2"#),
            (#""sid":2"#, #""sid":3"#), (#"\/42-1-1.html"#, #"\/42-3-1.html"#),
            ("备用线路", "预告"), ("playlist-2", "playlist-3"),
            ("source-pane active", "source-pane"), ("play-btn-item active", "play-btn-item"),
            (#"href="/vodplay/42-2-1.html""#, #"href="/vodplay/42-2-2.html""#),
            (#"href="/vodplay/42-1-1.html""#, #"href="https://foreign.invalid/vodplay/42-1-1.html""#),
            ("第01集", "第02集"), ("第1集", "第2集"),
            (#""points":0"#, #""points":1"#), (#""trysee":0"#, #""trysee":1"#),
            (#""encrypt":0"#, #""encrypt":1"#), (#""points":0"#, #""points":0,"vip":1"#),
            (#""points":0"#, #""points":0,"needLogin":true"#), (#""points":0"#, #""points":0,"playable":false"#),
            (#""points":0"#, #""points":0,"drm":true"#)
        ] {
            let body = player.replacingOccurrences(of: original, with: replacement)
            XCTAssertNotEqual(body, player, original)
            XCTAssertThrowsError(try CatPawPlayer.decode(Data(body.utf8), page: page), original)
        }
        XCTAssertThrowsError(try CatPawPlayer.decode(Data((player + player).utf8), page: page))
    }
}
