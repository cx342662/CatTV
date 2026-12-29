import XCTest
@testable import CatTVCore

final class CatPawFengYePlayerTests: XCTestCase {
    private let script = #"<script>var player_aaaa = {"flag":"play","id":42,"sid":2,"nid":3,"encrypt":0,"points":0,"trysee":0,"url":"film.m3u8?av=1","url_next":"https://cdn.invalid/other.mp4","backup_url":"https://cdn.invalid/film.mp4"};</script>"#

    func testPlayerRefererUsesSiteRootWithoutChangingRelativeURLResolution() throws {
        let page = try XCTUnwrap(URL(string: "https://catalog.invalid:8443/play/42-2-3.html"))
        let data = Data(script.utf8)
        let resource = try CatPawPlayer.decode(data, page: page, kind: .wexfengye4k)
        XCTAssertEqual(resource.url.absoluteString, "https://catalog.invalid:8443/play/film.m3u8?av=1")
        XCTAssertEqual(resource.referer, "https://catalog.invalid:8443/")
        XCTAssertEqual(resource.backups.map(\.url.lastPathComponent), ["film.mp4"])
        XCTAssertEqual(resource.backups.first?.referer, resource.referer)
        XCTAssertEqual(try CatPawPlayer.decode(data, page: page, kind: .pianku).referer, page.absoluteString)
        let other = script.replacingOccurrences(of: "player_aaaa", with: "player_aaaab")
        XCTAssertEqual(try CatPawPlayer.decode(Data(other.utf8), page: page, kind: .wexfengye4k).referer, page.absoluteString)
    }

    func testOnlyTheConfirmedFreeEpisodeMaySupplyMedia() throws {
        let page = try XCTUnwrap(URL(string: "https://catalog.invalid/play/42-2-3.html"))
        for (before, after) in [
            (#""id":42"#, #""id":41"#), (#""sid":2"#, #""sid":1"#), (#""nid":3"#, #""nid":4"#),
            (#""nid":3,"#, ""), (#""flag":"play","#, ""), (#""trysee":0,"#, ""),
            (#""points":0"#, #""points":1"#), (#""encrypt":0"#, #""encrypt":1"#),
            (#""trysee":0"#, #""trysee":0,"parse":1"#)
        ] {
            let changed = script.replacingOccurrences(of: before, with: after)
            XCTAssertNotEqual(changed, script)
            XCTAssertThrowsError(try CatPawPlayer.decode(Data(changed.utf8), page: page, kind: .wexfengye4k))
        }
    }
}
