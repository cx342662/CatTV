import XCTest
@testable import CatTVCore

final class EditionTests: XCTestCase {
    private func page(_ input: String) throws -> [Video] {
        try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(Data(input.utf8))).videos
    }

    func testTwoEditionsButNoWrongYearTrailerOrSequel() throws {
        let config = #"{"sites":[{"key":"a","name":"Test","type":1,"api":"https://example.invalid/api"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let list = try page(#"""
        {"vodList":[{"vodId":"1","vodName":"片名","vodYear":2026},
        {"vodId":"2","vodName":"片名（臻彩）","vodYear":2026},
        {"vodId":"2","vodName":"片名（臻彩）","vodYear":2026},
        {"vodId":"3","vodName":"片名（4K HDR）","vodYear":1990},
        {"vodId":"4","vodName":"片名","vodPlayFrom":"预告","vodPlayUrl":"预告$bad"},
        {"vodId":"5","vodName":"片名（第二季）"}]}
        """#)
        let result = SearchSourceResult(site: site, videos: list, failure: nil)
        XCTAssertEqual(result.editions(for: try XCTUnwrap(list.first)).map(\.id), ["1", "2"])
    }

    func testSameSiteRecoverySkipsOnlyAttemptedEdition() throws {
        let config = #"{"sites":[{"key":"a","name":"片库 4K","type":1,"api":"https://example.invalid/api"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let list = try page(#"""
        {"vodList":[{"vodId":"1","vodName":"雪中悍刀行","vodYear":2021,"vodPlayFrom":"线路1","vodPlayUrl":"第1集$first"},
        {"vodId":"2","vodName":"雪中悍刀行","vodYear":2021,"vodPlayFrom":"线路1","vodPlayUrl":"第01集$second#第02集$next"},
        {"vodId":"3","vodName":"雪中悍刀行","vodYear":1990,"vodPlayFrom":"线路1","vodPlayUrl":"第1集$wrong"}]}
        """#)
        let result = SearchSourceResult(site: site, videos: list, failure: nil)
        let original = try XCTUnwrap(list.first)
        let episode = try XCTUnwrap(original.firstFeature?.episode)
        XCTAssertNil(result.recoveryEdition(for: original, excluding: []))
        var tried: Set<String> = [LibraryIdentity.video(source: site, videoID: original.id)]
        let other = try XCTUnwrap(result.recoveryEdition(for: original, excluding: tried))
        let line = try XCTUnwrap(other.firstFeature?.line)
        XCTAssertEqual(other.equivalentEpisode(to: episode, season: nil, on: line)?.address, "second")
        tried.insert(LibraryIdentity.video(source: site, videoID: other.id))
        XCTAssertNil(result.recoveryEdition(for: original, excluding: tried))
    }

    func testFileGroupsSharesAndSeasonBoundaries() throws {
        let list = try page(#"""
        {"data":{"vodId":"42","vodName":"测试","vodPlayList":[
          {"name":"原画","episodes":[{"fileName":"[5.81G] S01E01.2160p.H.265.SDR.mkv","playUrl":"a"}]},
          {"name":"流畅","episodes":[{"fileName":"[320M] S01E01.720p.mp4","url":"b"},{"fileName":"S02E01.720p.mp4","url":"c"}]},
          {"name":"另一季","episodes":[{"fileName":"S02E01.1080p.mkv","url":"d"}]}],
          "panUrls":[{"url":"https://pan.baidu.com/s/1Demo","pwd":"A123"},"https://drive.uc.cn/s/abc","https://drive.uc.cn/s/abc"]}}
        """#)
        let video = try XCTUnwrap(list.first)
        let episode = try XCTUnwrap(video.firstFeature?.episode)
        let second = try XCTUnwrap(video.lines.first { $0.name == "流畅" })
        XCTAssertEqual(second.featureEpisodes.count, 2)
        XCTAssertEqual(second.equivalent(to: episode)?.address, "b")
        XCTAssertNil(try XCTUnwrap(video.lines.first { $0.name == "另一季" }).equivalent(to: episode))
        XCTAssertEqual(video.cloudShares.map(\.provider), [.baidu, .uc])
        XCTAssertEqual(video.cloudShares.first?.url.query, "pwd=A123")
        XCTAssertNil(CloudShare("https://pan.baidu.com.invalid/s/1Demo"))
        XCTAssertFalse(try XCTUnwrap(video.cloudShares.first).allowsPage(XCTUnwrap(URL(string: "https://drive.uc.cn/s/abc"))))
    }

    func testQualityMirrorsAndHeaderIsolation() throws {
        let body = #"{"data":{"url":["原画","https://one.invalid/video.mkv","预告","https://one.invalid/trailer",{"quality":"流畅","url":"https://two.invalid/video.mp4"}],"backup_url":["https://two.invalid/video.mp4","https://one.invalid/backup.mp4"]}}"#
        let parsed = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(body.utf8))
        let media = try PlaybackResolver.direct(parsed.choices, base: URL(string: "https://one.invalid/api"),
                                                headers: ["Cookie":"sample"], declared: ["Authorization":"sample"])
        XCTAssertEqual(media.title, "原画")
        XCTAssertEqual(media.headers["Cookie"], "sample")
        XCTAssertEqual(media.backups.count, 2)
        XCTAssertEqual(media.backups.first?.title, "流畅")
        XCTAssertNil(media.backups.first?.headers["Authorization"])
        XCTAssertNil(media.backups.first?.headers["Cookie"])
        XCTAssertEqual(media.backups.last?.url.lastPathComponent, "backup.mp4")
    }

    func testPlainMediaMustBeUnambiguousAndSameOrigin() throws {
        let page = try XCTUnwrap(URL(string: "https://example.invalid/page"))
        let media = #"<video muted autoplay playsinline src="/film.mp4"></video>"#
        XCTAssertEqual(StaticMedia.plainSource(in: media, page: page)?.absoluteString, "https://example.invalid/film.mp4")
        for html in [media + media, "<script></script>" + media, "<!--" + media + "-->",
                     #"<video src="https://other.invalid/test.mp4"></video>"#] {
            XCTAssertNil(StaticMedia.plainSource(in: html, page: page))
        }
    }

    func testDriveFolderDoesNotHidePlayableAlternatives() throws {
        let body = #"{"url":"https://pan.quark.cn/s/sample","playUrls":[{"name":"原画","url":"https://cdn.invalid/v.m3u8"},{"name":"预告片","url":"https://cdn.invalid/trailer.mp4"}]}"#
        let result = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(body.utf8))
        XCTAssertEqual(result.shares.map(\.provider), [.quark])
        XCTAssertEqual(result.choices.map(\.address), ["https://cdn.invalid/v.m3u8"])
        XCTAssertEqual(result.url, "https://cdn.invalid/v.m3u8")
        for empty in ["null", "\"\""] {
            let nested = #"{"url":\#(empty),"data":{"url":"https://cdn.invalid/v.mp4","parse":0}}"#
            let media = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(nested.utf8))
            XCTAssertEqual(media.url, "https://cdn.invalid/v.mp4")
        }
    }

    func testDrivesAreNeverDecoderChoices() throws {
        let body = #"{"shareUrls":["https://pan.quark.cn/s/example","https://www.alipan.com/s/test","https://115.com/s/abc"]}"#
        let result = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(body.utf8))
        XCTAssertTrue(result.choices.isEmpty)
        XCTAssertEqual(result.shares.map(\.provider), [.quark, .ali, .drive115])
        XCTAssertThrowsError(try PlaybackResolver.direct(result.choices, base: nil, headers: [:], declared: [:]))
    }
}
