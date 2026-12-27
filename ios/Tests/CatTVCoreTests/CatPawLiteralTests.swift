import XCTest
@testable import CatTVCore

final class CatPawLiteralTests: XCTestCase {
    private let index = #"""
    "/spider/"; "/config";
    var Y5="huajuan",Fme="https://books.invalid",other="https://ignored.invalid";
    function module(cfg){let c={siteUrl:clean(cfg?.[Y5]?.url||Fme),classes:build(items),filters:{},metaRefreshing:!1};return{meta:{key:Y5,name:"花卷|4K",type:3},init(){throw "must not run"}}}
    """#

    func testBoundHomeSupportsSearchAndCloudShareWithoutRunningIndex() async throws {
        let origin = try XCTUnwrap(URL(string: "https://library.invalid/index.js"))
        let directory = try await CatPawDirectory.resolve(origin, input: Data(index.utf8)) { _, _ in
            XCTFail("Literal metadata requires no network access")
            throw SourceError.invalidURL
        }
        XCTAssertEqual(directory.homes["huajuan"]?.compactMap(\.host), ["books.invalid"])
        let json = #"{"sites":[{"key":"one","type":3,"api":"csp_AiNewHuaJuanGuard"}]}"#
        var config = try SourceConfiguration.decode(Data(json.utf8))
        directory.apply(to: &config)
        let site = try XCTUnwrap(config.sites.first)
        XCTAssertTrue(site.isCatPawDirectory)
        let repo = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertEqual(url.host, "books.invalid")
            switch url.path {
            case "/index.php/vod/search.html":
                XCTAssertEqual(url.query, "wd=Series")
                return Data(#"<div class="module-card-item"><a href="/index.php/vod/detail/id/52.html"><img alt="Series"></a></div>"#.utf8)
            case "/index.php/vod/detail/id/52.html":
                return Data(#"<h1>Series</h1><a href="https://pan.quark.cn/s/fixtureX">folder</a>"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let page = try await repo.request(site: site, parameters: ["wd": "Series"])
        let detail = try await repo.detail(XCTUnwrap(page.videos.first), site: site)
        XCTAssertEqual(detail.cloudShares.first?.provider, .quark)
    }

    func testIndirectHomeRequiresUniqueMatchingPublicBindings() {
        for (target, replacement) in [
            ("key:Y5", "key:other"), ("[Y5]", "[other]"), ("||Fme", "||other"),
            ("||Fme", "||lookup(Fme)"), ("type:3", "type:4"),
            ("books.invalid", "127.0.0.1"), ("books.invalid", "books.invalid/account"),
            (#""https://books.invalid""#, #""https://books.invalid"+getPath()"#)
        ] {
            let bad = index.replacingOccurrences(of: target, with: replacement)
            XCTAssertTrue(CatPawDirectory.declaredHomeDefaults(in: bad).isEmpty, target)
        }
        let computed = index.replacingOccurrences(of: #""https://books.invalid""#, with: #""https://books.invalid"+path"#)
        XCTAssertTrue(CatPawDirectory.declaredHomeDefaults(in: computed + #"var Fme="https://second.invalid";"#).isEmpty)
        XCTAssertTrue(CatPawDirectory.declaredHomeDefaults(in: index + index).isEmpty)
        XCTAssertTrue(CatPawDirectory.declaredHomeDefaults(in: index + #"var Fme="https://second.invalid";"#).isEmpty)
    }

    func testPlayerStringLiteralIsDataAndStillRequiresMatchingFreeEpisode() throws {
        let page = try XCTUnwrap(URL(string: "https://catalog.invalid/vodplay/42-1-2.html"))
        let json = #"{"flag":"play","id":42,"sid":1,"nid":2,"points":0,"trysee":0,"encrypt":0,"url":"/current.mp4","url_next":"/other.mp4"}"#
        func decode(_ arg: String) throws -> ResolvedPlayback {
            let html = "<script>var player_aaaa = JSON.parse(\(arg));startPlayer();</script>"
            return try CatPawPlayer.decode(Data(html.utf8), page: page)
        }
        let single = "'" + json + "'"
        let double = String(decoding: try JSONEncoder().encode(json), as: UTF8.self)
        for value in [single, double] {
            let playback = try decode(value)
            XCTAssertEqual(playback.url.absoluteString, "https://catalog.invalid/current.mp4")
            XCTAssertTrue(playback.backups.isEmpty)
        }
        for bad in [single + " + other", single + ", reviver", "getData()", "payload",
                    single.replacingOccurrences(of: #""points":0"#, with: #""points":1"#),
                    single.replacingOccurrences(of: #""nid":2"#, with: #""nid":3"#),
                    single.replacingOccurrences(of: #""encrypt":0"#, with: #""encrypt":1"#),
                    single.replacingOccurrences(of: #""trysee":0"#, with: #""trysee":1"#)] {
            XCTAssertThrowsError(try decode(bad))
        }
    }
}
