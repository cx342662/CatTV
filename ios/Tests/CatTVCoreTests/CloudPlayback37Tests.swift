import Foundation
import XCTest
@testable import CatTVCore

final class CloudPlayback37Tests: XCTestCase {
    private let first = "https://pan.quark.cn/s/first"
    private let second = "https://115.com/s/second"

    private func video(_ episodes: String, line: String = "4K") throws -> Video {
        let row = ["vod_id": "id", "vod_name": "Series", "vod_play_url": episodes, "vod_play_from": line]
        return try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: row))
    }

    func testXunleiShareStaysInItsOwnSessionAndKeepsProtectedLink() throws {
        let raw = "https://pan.xunlei.com/s/example_01"
        let shares = CloudShare.extract(raw + " " + raw + "?pwd=ABC2&from=copy")
        XCTAssertEqual(shares.count, 1)
        let share = try XCTUnwrap(shares.first)
        XCTAssertEqual(share.provider, .xunlei)
        XCTAssertEqual(share.url.query, "pwd=ABC2")
        XCTAssertTrue(share.allowsPage(try XCTUnwrap(URL(string:raw))))
        XCTAssertFalse(share.allowsPage(try XCTUnwrap(URL(string:"https://pan.quark.cn/s/example_01"))))
        XCTAssertNil(CloudShare("https://pan.xunlei.com.example.invalid/s/example_01"))
        XCTAssertNil(CloudShare("https://example.invalid@pan.xunlei.com/s/example_01"))
        let site = try CSPRouting.direct(XCTUnwrap(URL(string:"https://api.invalid/t4")), type:4, name:"Test")
        XCTAssertFalse(site.canResolveShare(share))
    }

    func testShareResumeRequiresAnExactUniqueEntryOnTheCurrentSite() throws {
        let endpoint = try XCTUnwrap(URL(string: "https://library.invalid/spider/series/3"))
        let site = try CSPRouting.direct(endpoint, type: 4, name: "Series")
        let item = try video("01$" + first + "#02$" + second)
        XCTAssertNil(item.singleSiteShare(for: site))
        let previous = try XCTUnwrap(item.resumedSiteShare(for: site, address: second))
        XCTAssertEqual(previous.line.name, "4K")
        XCTAssertEqual(previous.episode.name, "02")
        XCTAssertEqual(previous.episode.address, second)
        XCTAssertEqual(previous.line.episodes.count, 1)
        XCTAssertNil(item.resumedSiteShare(for: site, address: first + "?from=new"))
        XCTAssertNil(try video("01$" + first + "#02$" + first).singleSiteShare(for: site))
        XCTAssertNil(try video("01$" + first + "#02$" + first).resumedSiteShare(for: site, address: first))
        XCTAssertNil(try video("预告$" + first).resumedSiteShare(for: site, address: first))
        XCTAssertNil(try video("正片$" + first, line: "预告").resumedSiteShare(for: site, address: first))
        let withCode = try video("01$" + first + "#01$" + first + "?pwd=ABCD")
        XCTAssertNil(withCode.resumedSiteShare(for: site, address: first))
        XCTAssertNil(withCode.resumedSiteShare(for: site, address: first + "?pwd=ABCD"))
        var unsupported = site
        unsupported.type = 3
        XCTAssertNil(item.resumedSiteShare(for: unsupported, address: second))
    }

    func testSelectedSeasonAndEpisodeRequireOneVisibleFilename() throws {
        let item = try video("第01集$" + first + "#第02集$" + second, line: "第四季")
        let target = try XCTUnwrap(item.target(for: XCTUnwrap(CloudShare(second))))
        XCTAssertEqual(target.season, 4)
        XCTAssertEqual(target.part, 2)
        let files = ["Series.S04E01.mkv", "Series.S03E02.mp4", "Series.S04E02.2160p.mkv", "Series.S04E02.trailer.mov"]
        XCTAssertEqual(target.uniqueFileIndex(in: files), 2)
        XCTAssertNil(target.uniqueFileIndex(in: files + ["第4季 第2集.mp4"]))
        XCTAssertNil(target.uniqueFileIndex(in: ["02.mkv", "Series.S03E02.mkv", "Series.S04E02-03.mp4"]))
        XCTAssertNil(CloudEpisodeTarget(episode: "S02E01", season: 1))
    }

    func testUnknownSeasonsAndAmbiguousFilenamesStayManual() throws {
        let target = try XCTUnwrap(CloudEpisodeTarget(episode: "01", season: nil))
        XCTAssertEqual(target.uniqueFileIndex(in: ["01.mkv", "02.mp4"]), 0)
        XCTAssertNil(target.uniqueFileIndex(in: ["Series.S01E01.mp4", "Series.S02E01.mp4"]))
        XCTAssertNil(target.uniqueFileIndex(in: ["EP01.mp4", "第一季.第01集.mkv", "第1集.ts"]))
        XCTAssertNil(target.uniqueFileIndex(in: ["EP01-02.mp4", "第01集 花絮.mkv", "Sample.EP01.mkv"]))
        for label in ["分享 1", "预告", "正片", "4K", "1080p", "E01E02", "S01E01-E02", "第1集至第2集"] {
            XCTAssertNil(CloudEpisodeTarget(episode: label, season: nil))
        }
    }
}
