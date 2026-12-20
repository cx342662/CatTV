import XCTest
@testable import CatTVCore

final class LibraryAndWidgetTests: XCTestCase {
    func testEmbyLoginUsesHTTPSAndKeepsSecretsOutOfURLs() throws {
        let server = try EmbyServer(address: "https://example.invalid:8920")
        let login = try server.login(user: "client", password: "fake")
        XCTAssertEqual(login.url?.absoluteString, "https://example.invalid:8920/emby/Users/AuthenticateByName")
        XCTAssertEqual(login.httpMethod, "POST")
        XCTAssertNil(login.value(forHTTPHeaderField: "X-Emby-Token"))
        let body = try JSONDecoder().decode([String: String].self, from: XCTUnwrap(login.httpBody))
        XCTAssertEqual(body["Pw"], "fake")
        XCTAssertThrowsError(try EmbyServer(address: "http://example.invalid"))
        XCTAssertThrowsError(try EmbyServer(address: "https://user@example.invalid"))
        XCTAssertThrowsError(try server.login(user: " ", password: "test"))
        XCTAssertThrowsError(try server.authenticated(Data(#"{"User":{"Id":"../"},"AccessToken":"test"}"#.utf8)))
        XCTAssertThrowsError(try server.authenticated(Data(#"{"User":{"Id":"a"},"AccessToken":"x\r\ny"}"#.utf8)))
        let config = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"a","type":3,"api":"csp_EmbyGuard"},{"key":"b","type":3,"api":"csp_EmbyDiyGuard","ext":{"embynumber":"1"}}]}"#.utf8))
        XCTAssertEqual(config.sites.compactMap(\.localAction), [.emby, .emby])
        XCTAssertNil(config.sites.last?.libraryAddress)
    }

    func testEmbyListingPagingLogoutAndStaticStream() async throws {
        let server = try EmbyServer(address: "https://example.invalid/media/emby/")
        let account = try server.authenticated(Data(#"{"User":{"Id":"abc-321"},"AccessToken":"fixture"}"#.utf8))
        let library = FileLibrary(account: account)
        let home = try library.request("/")
        XCTAssertEqual(home.url?.path, "/media/emby/Users/abc-321/Views")
        XCTAssertEqual(home.value(forHTTPHeaderField: "X-Emby-Token"), "fixture")
        let query = try XCTUnwrap(library.request("/009", page: 2).url)
        XCTAssertTrue(query.absoluteString.contains("StartIndex=100"))
        XCTAssertTrue(query.absoluteString.contains("ParentId=009"))
        XCTAssertThrowsError(try library.request("/.."))
        let data = Data(#"{"TotalRecordCount":110,"Items":[{"Id":"1","Name":"S","Type":"Season"},{"Id":"q","Name":"Episode","Type":"Episode","IndexNumber":2},{"Id":"q","Name":"dup","Type":"Video"},{"Id":"../bad","Name":"X","IsFolder":true},{"Id":"picture","Type":"Photo","Name":"photo"}]}"#.utf8)
        let page = try library.parse(data, path: "/009", page: 1)
        XCTAssertEqual(page.files.map(\.name), ["S","第2集 · Episode"])
        XCTAssertTrue(page.more)
        let episode = try XCTUnwrap(page.files.last)
        let media = try await library.play(episode)
        XCTAssertEqual(media.url.absoluteString, "https://example.invalid/media/emby/Videos/q/stream?static=true")
        XCTAssertEqual(media.headers, ["X-Emby-Token": "fixture"])
        let logout = try account.logout()
        XCTAssertEqual(logout.httpMethod, "POST")
        XCTAssertEqual(logout.url?.path, "/media/emby/Sessions/Logout")
        XCTAssertEqual(logout.value(forHTTPHeaderField: "X-Emby-Token"), "fixture")
    }

    func testWidgetImportAndMetadataAreSeparateFromPlayback() throws {
        let feed = Data(#"{"data":{"items":[{"doubanId":1,"mediaType":"movie","title":"A","posterUrl":"./cover","rating":8.2,"url":"https://example.invalid/info","customHeaders":{"Authorization":"private"}},{"id":2,"title":"B","mediaType":"tv","releaseDate":"2025","videoUrl":"./v.mp4?x=1&y=2"},{"id":2,"mediaType":"tv","title":"dup"}]}}"#.utf8)
        let base = try XCTUnwrap(URL(string: "https://example.invalid/list/a"))
        let config = try ConfigurationImport.prepare(feed, origin: base)
        let site = try XCTUnwrap(SourceConfiguration.decode(config.data).sites.first)
        XCTAssertTrue(site.isWidgetFeed)
        XCTAssertTrue(site.headers.isEmpty)
        let page = try WidgetFeed.decode(feed, base: base, parameters: [:])
        XCTAssertEqual(page.videos.map(\.name), ["A","B"])
        let first = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(first.poster, "https://example.invalid/list/cover")
        XCTAssertEqual(first.remarks, "评分 8.2")
        XCTAssertTrue(first.lines.isEmpty)
        let last = try XCTUnwrap(page.videos.last)
        XCTAssertEqual(last.lines.first?.episodes.first?.address, "https://example.invalid/list/v.mp4?x=1&y=2")
        let detail = try WidgetFeed.decode(feed, base: base, parameters: ["ids": last.id])
        XCTAssertEqual(detail.videos, [last])
        XCTAssertEqual(try WidgetFeed.decode(feed, base: base, parameters: ["wd":"b"]).videos, [last])
    }

    func testWidgetArrayPaginationAndUntrustedLinks() throws {
        let rows: [[String: Any]] = (1...53).map { ["id":$0, "mediaType":"movie", "title":"test", "videoUrl":"file:///x", "posterUrl":"data:x"] }
        let feed = try JSONSerialization.data(withJSONObject: rows)
        let url = try XCTUnwrap(URL(string: "https://example.invalid/list"))
        let config = try ConfigurationImport.prepare(feed, origin: url)
        XCTAssertEqual(try SourceConfiguration.decode(config.data).sites.first?.isWidgetFeed, true)
        let page = try WidgetFeed.decode(feed, base: url, parameters: ["pg":"2"])
        XCTAssertEqual(page.pageCount, 2)
        XCTAssertEqual(page.videos.count, 5)
        XCTAssertTrue(page.videos.allSatisfy { $0.lines.isEmpty && $0.poster.isEmpty })
        XCTAssertFalse(WidgetFeed.recognizes([["id":"a","title":"b"]]))
        XCTAssertThrowsError(try WidgetFeed.decode(Data(#"{"items":[{"title":"no identifier"}]}"#.utf8), base: url, parameters: [:]))
    }

    func testNumericScoresHaveAtMostTwoDecimalPlaces() throws {
        let rows: [[String: Any]] = ["7.99999", "8.2551", "9.0", "暂无评分"].map {
            ["id": $0, "title": "Title", "rating": $0, "mediaType": "tv"]
        }
        let data = try JSONSerialization.data(withJSONObject: rows)
        let url = try XCTUnwrap(URL(string: "https://example.invalid/"))
        let page = try WidgetFeed.decode(data, base: url, parameters: [:])
        XCTAssertEqual(page.videos.map(\.remarks), ["评分 8", "评分 8.26", "评分 9", "暂无评分"])
    }
}
