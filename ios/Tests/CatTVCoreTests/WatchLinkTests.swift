import XCTest
@testable import CatTVCore

final class WatchLinkTests: XCTestCase {
    func testChartCarriesOnlyCanonicalLinksIntoDetail() throws {
        let data = Data(#"""
        {"id":"71","type":"tv","title":"Series","vendors":[
          {"id":"bilibili","url":"https://m.bilibili.com.invalid/bangumi/play/ep101"},
          {"id":"bilibili","subject_id":"1","url":"https://m.bilibili.com/bangumi/play/ep102"},
          {"id":"bilibili","url":"https://example.invalid@m.bilibili.com/bangumi/play/ep103"},
          {"id":"bilibili","accessible":false,"url":"https://m.bilibili.com/bangumi/play/ep104"},
          {"id":"bilibili","is_ad":true,"url":"https://m.bilibili.com/bangumi/play/ep105"},
          {"id":"bilibili","subject_id":71,"url":"https://m.bilibili.com/bangumi/play/ep106?tracking=value","uri":"bilibili://pgc/season/20?h5awaken=1","is_paid":true},
          {"id":"bilibili","url":"https://m.bilibili.com/bangumi/play/ep107"},
          {"id":"qq","uri":"txvideo://v.qq.com/VideoDetailActivity?cid=abc123&vid=xyz789&from=test"},
          {"id":"iqiyi","url":"http://www.iqiyi.com/v_123.html?fv=test"},
          {"id":"youku","uri":"youku://play?showid=0123456789abcdef0123"},
          {"id":"unknown","url":"https://example.invalid"}]}
        """#.utf8)
        let video = try XCTUnwrap(DoubanCatalog.decode(data, detail: "tv:71").videos.first)
        let merged = try video.withMetadata(from: video)
        XCTAssertEqual(merged.watchLinks.map(\.id), ["bilibili", "qq", "iqiyi", "youku"])
        XCTAssertEqual(merged.watchLinks.first?.episode, "106")
        XCTAssertEqual(merged.watchLinks.first?.season, "20")
        XCTAssertTrue(merged.watchLinks.first?.paid == true)
        XCTAssertEqual(merged.watchLinks.first(where: { $0.id == "qq" })?.url.absoluteString, "https://v.qq.com/x/cover/abc123/xyz789.html")
        XCTAssertTrue(merged.watchLinks.allSatisfy { $0.url.scheme == "https" && $0.url.query == nil })
        XCTAssertNil(merged.firstFeature)
        XCTAssertThrowsError(try DoubanCatalog.decode(data, detail: "tv:72"))
        let restored = try JSONDecoder().decode(Video.self, from: JSONEncoder().encode(video))
        XCTAssertTrue(restored.watchLinks.isEmpty)
    }

    func testSeasonQueryChecksEpisodeAndChoosesPublicFeature() throws {
        let body = Data(#"{"code":0,"result":{"season_id":20,"title":"Series","episodes":[{"id":105,"status":13,"badge":"会员","duration":800000},{"id":106,"pv":1,"status":2,"duration":85000},{"id":107,"status":2,"duration":800000,"badge":"限免"}]}}"#.utf8)
        let query = ["ep_id":"105"]
        let request = try PlatformCatalog.series.request(query)
        XCTAssertEqual(request.url?.query, "ep_id=105")
        let item = try XCTUnwrap(PlatformCatalog.series.decode(body, parameters: query).videos.first)
        XCTAssertEqual(item.id, "20")
        XCTAssertEqual(item.lines.first?.episodes.count, 3)
        XCTAssertEqual(item.firstFeature?.episode.address, "107")
        XCTAssertThrowsError(try PlatformCatalog.series.decode(body, parameters: ["ep_id":"103"]))
        XCTAssertThrowsError(try PlatformCatalog.series.request(["ep_id":"102&admin=1"]))
        let restricted = Data(#"{"code":0,"result":{"season_id":20,"title":"Series","episodes":[{"id":105,"status":13,"badge":"会员","duration":800000}]}}"#.utf8)
        XCTAssertNil(try PlatformCatalog.series.decode(restricted, parameters: query).videos.first?.firstFeature)
    }

    func testOnlyMatchingSeasonAndTrustedBackupMediaAreRetained() throws {
        let rows = [["id":"bilibili","url":"https://m.bilibili.com/bangumi/play/ss20","uri":"bilibili://pgc/season/21"]]
        XCTAssertTrue(OfficialWatchLink.decode(rows, subject: "71").isEmpty)
        let body = Data(#"{"code":0,"result":{"is_preview":0,"is_drm":false,"format":"mp4","timelength":500000,"durl":[{"length":500000,"url":"https://a.bilivideo.com/1","backup_url":["https://a.bilivideo.com/1","https://b.bilivideo.cn/2","https://u@b.bilivideo.cn/2","http://c.hdslb.com/3","https://d.bilivideo.cn.fake/4","https://e.bilivideo.cn:1234/5"]}]}}"#.utf8)
        let results = try BiliPlayback.mediaCandidates(body, series: true, expected: 500000)
        XCTAssertEqual(results.map(\.url.absoluteString), ["https://a.bilivideo.com/1", "https://b.bilivideo.cn/2"])
        XCTAssertEqual(results.last?.headers["Referer"], "https://www.bilibili.com/")
        XCTAssertThrowsError(try BiliPlayback.mediaCandidates(body, series: true, expected: 1900000))
    }
}
