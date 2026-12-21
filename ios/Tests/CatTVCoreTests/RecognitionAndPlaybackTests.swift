import XCTest
@testable import CatTVCore

final class RecognitionAndPlaybackTests: XCTestCase {
    private let base = URL(string: "https://example.invalid/cfg/list.json")!

    func testDirectAPIArraysAndExplicitExtensionSelection() throws {
        let data = Data(#"""
        [
          {"name":"CMS","api":"../provide/vod"},
          {"name":"T4","api":"csp_T4","ext":"../t4/vod"},
          {"name":"XML","api":"csp_Caiji","ext":"{\"url\":\"../provider?at=xml\"}"},
          {"name":"explicit","api":"csp_Other","ext":{"type":4,"api":"../feed","password":"private"}},
          {"name":"opaque","api":"csp_Other","ext":{"config":"secret"}},
          {"name":"JS","api":"./vod.js"}
        ]
        """#.utf8)
        let prepared = try ConfigurationImport.prepare(data, origin: base)
        let sites = try SourceConfiguration.decode(prepared.data, baseURL: base).sites
        XCTAssertEqual(sites.map(\.type), [1,4,0,4,3,3])
        XCTAssertEqual(sites.map(\.canLoadCatalog), [true,true,true,true,false,false])
        XCTAssertEqual(sites.first?.api, "https://example.invalid/provide/vod")
        XCTAssertTrue(sites.filter(\.canLoadCatalog).allSatisfy { $0.ext == nil })
    }

    func testMultipleRoutesAndRelativeURLs() async throws {
        let data = Data(#"""
        [{"vod_id":123,"vod_name":"Test","vod_play_list":{"Main":[{"title":"Part A","url":"../a.mp4|Referer=https%3A%2F%2Fexample.invalid%2F&User-Agent=Test%20Client&Cookie=bad"}],"Other":[{"title":"Part B","play_url":"//media.invalid/b.m3u8"}]}}]
        """#.utf8)
        let imported = try ConfigurationImport.prepare(data, origin: base)
        var site = try XCTUnwrap(SourceConfiguration.decode(imported.data).sites.first)
        site.header = ["Authorization": .string("private")]
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data))
        let video = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(video.lines.map(\.name), ["Main", "Other"])
        let first = try XCTUnwrap(video.lines.first?.episodes.first)
        let last = try XCTUnwrap(video.lines.last?.episodes.first)
        let resolver = PlaybackResolver()
        let a = try await resolver.resolveResource(site: site, episode: first, line: "Main")
        let b = try await resolver.resolveResource(site: site, episode: last, line: "Other")
        XCTAssertEqual(a.url.absoluteString, "https://example.invalid/a.mp4")
        XCTAssertEqual(a.headers["User-Agent"], "Test Client")
        XCTAssertEqual(a.headers["Referer"], "https://example.invalid/")
        XCTAssertNil(a.headers["Cookie"])
        XCTAssertEqual(b.url.absoluteString, "https://media.invalid/b.m3u8")
        XCTAssertNil(b.headers["Authorization"])
    }

    func testNestedTypeFourDescriptorKeepsParserAndReadsStringHeaders() throws {
        let body = Data(#"{"parse":1,"data":{"url":["HD","https://media.invalid/a.mp4"],"header":"{\"Referer\":\"https://example.invalid/\"}","headers":{"User-Agent":"sample"}}}"#.utf8)
        let info = try JSONDecoder().decode(PlaybackDescriptor.self, from: body)
        XCTAssertTrue(info.requiresParser)
        XCTAssertEqual(info.url, "https://media.invalid/a.mp4")
        XCTAssertEqual(info.header?["Referer"]?.text, "https://example.invalid/")
        XCTAssertEqual(info.headers?["User-Agent"]?.text, "sample")
        XCTAssertThrowsError(try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(#"{"data":{"error":403}}"#.utf8)))
    }

    func testHTMLRulesReadMultipleLinesWithoutRunningScripts() async throws {
        let source = Data(#"""
        {"sites":[{"key":"a","type":3,"api":"csp_XBPQ","ext":{
          "主页url":"https://example.invalid/","数组":"<film>&&</film>","标题":"title='&&'","链接":"href='&&'","图片":"src='&&'",
          "分类":"电影$1#剧集$2","分类url":"/shows/{cateId}/{catePg}","搜索url":"/find;post;q={wd}",
          "播放数组":"<group>&&</group>","播放列表":"<a&&</a>","播放标题":">&&<","播放链接":"href='&&'"
        }},{"key":"b","type":3,"api":"csp_XBPQ","ext":"./rules.json"}]}
        """#.utf8)
        let sites = try SourceConfiguration.decode(source, baseURL: base).sites
        XCTAssertTrue(sites.allSatisfy(\.canLoadCatalog))
        XCTAssertEqual(sites.last?.htmlRuleURL?.absoluteString, "https://example.invalid/cfg/rules.json")
        let site = try XCTUnwrap(sites.first)
        let rule = try XCTUnwrap(site.inlineHTMLRules)
        let category = try rule.request(["t":"2","pg":"3"])
        XCTAssertEqual(category.url?.path, "/shows/2/3")
        let search = try rule.request(["wd":"a &b"])
        XCTAssertEqual(search.httpMethod, "POST")
        XCTAssertEqual(String(decoding: try XCTUnwrap(search.httpBody), as: UTF8.self), "q=a%20%26b")
        let home = Data("<film><a href='/detail/7' title='Test'><img src='/a.jpg'></a></film><film><a href='https://other.invalid/7' title='Cross'></a></film>".utf8)
        let page = try rule.decode(home, page: rule.home, parameters: [:])
        XCTAssertEqual(page.categories.count, 2)
        XCTAssertEqual(page.videos.count, 1)
        let summary = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(summary.poster, "https://example.invalid/a.jpg")
        let args = ["ids": summary.id]
        XCTAssertThrowsError(try rule.request(["ids":"https://other.invalid/"]))
        let target = try XCTUnwrap(rule.request(args).url)
        let html = "<group><a href='/media/7.mp4'>A</a><a href='javascript:play()'>X</a></group><group><a href='/watch/7'>B</a></group>"
        let detail = try rule.decode(Data(html.utf8), page: target, parameters: args)
        let video = try XCTUnwrap(detail.videos.first).withMetadata(from: summary)
        XCTAssertEqual(video.name, "Test")
        XCTAssertEqual(video.lines.flatMap(\.episodes).map(\.name), ["A","B"])
        let raw = try XCTUnwrap(video.lines.first?.episodes.first)
        let resource = try await PlaybackResolver().resolveResource(site: site, episode: raw, line: "")
        XCTAssertEqual(resource.url.absoluteString, "https://example.invalid/media/7.mp4")
        XCTAssertFalse(resource.requiresWebParsing)
        let web = try XCTUnwrap(video.lines.last?.episodes.first)
        let webMedia = try await PlaybackResolver().resolveResource(site: site, episode: web, line: "")
        XCTAssertTrue(webMedia.requiresWebParsing)
    }

    func testOfficialPagePreservesPartAndSelectedEpisode() {
        XCTAssertEqual(BiliPlayback.watch(videoID: "2", episode: "42", series: true, part: 3)?.path, "/bangumi/play/ep42")
        XCTAssertEqual(BiliPlayback.watch(videoID: "BV1234567890", episode: "87", series: false, part: 3)?.query, "p=3")
        XCTAssertNil(BiliPlayback.watch(videoID: "bad", episode: "87", series: false, part: 3))
        XCTAssertNil(BiliPlayback.watch(videoID: "2", episode: "42&ep=1", series: true, part: 3))
    }

    func testPublicEpisodesAndRestrictedContentUseDifferentPlayers() throws {
        let bytes = Data(#"{"code":0,"result":{"season_id":1,"title":"Film","episodes":[{"id":21,"status":2,"duration":120000,"title":"1"},{"id":22,"status":2,"duration":120000,"pv":1},{"id":23,"status":13,"duration":120000,"badge":"会员"}]}}"#.utf8)
        let page = try PlatformCatalog.series.decode(bytes, parameters: ["ids":"1"])
        let video = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(video.lines.first?.episodes.count, 3)
        XCTAssertEqual(video.publicDurations, ["21":120000])
        let url = try XCTUnwrap(BiliPlayback.embedded(videoID: "1", episode: "23", series: true))
        XCTAssertTrue(url.absoluteString.contains("episodeId=23"))
        XCTAssertEqual(url.host, "player.bilibili.com")
        XCTAssertNil(BiliPlayback.embedded(videoID: "1", episode: "2&x=3", series: true))
        XCTAssertThrowsError(try BiliPlayback.detailRequest(id: "1&cid=9"))
        let body = Data(#"{"code":0,"data":{"bvid":"BV1234567890","title":"Title","pages":[{"cid":54,"part":"P1","duration":20},{"cid":"55","part":"P2","duration":40}]}}"#.utf8)
        let parts = try BiliPlayback.detail(body, id: "BV1234567890")
        XCTAssertEqual(parts.videos.first?.publicDurations, ["54":20000, "55":40000])
        XCTAssertEqual(parts.videos.first?.lines.first?.episodes.count, 2)
        XCTAssertThrowsError(try BiliPlayback.detail(body, id: "BV9876543210"))
    }

    func testPlayerRejectsPreviewsDRMTruncatedAndNonMediaResponses() throws {
        func response(_ preview: Int = 0, drm: Bool = false, host: String = "cdn.bilivideo.com") throws -> Data {
            let stream: [String: Any] = ["is_preview":preview, "is_drm":drm, "format":"mp4", "timelength":120000, "durl":[["length":120000, "url":"https://" + host + "/sample.mp4"]]]
            return try JSONSerialization.data(withJSONObject: ["code":0, "result":stream])
        }
        XCTAssertNoThrow(try BiliPlayback.media(response(), series: true, expected: 120300))
        XCTAssertThrowsError(try BiliPlayback.media(response(1), series: true, expected: 120000))
        XCTAssertThrowsError(try BiliPlayback.media(response(drm: true), series: true, expected: 120000))
        XCTAssertThrowsError(try BiliPlayback.media(response(host: "bilivideo.com.invalid"), series: true, expected: 120000))
        XCTAssertThrowsError(try BiliPlayback.media(response(), series: true, expected: 3600000))
        let bytes = Data([0,0,0,24]) + Data("ftypisom".utf8)
        let ok = try XCTUnwrap(HTTPURLResponse(url: base, statusCode: 206, httpVersion: "HTTP/1.1", headerFields: ["Content-Range":"bytes 0-63/600"]))
        let denied = try XCTUnwrap(HTTPURLResponse(url: base, statusCode: 403, httpVersion: "HTTP/1.1", headerFields: [:]))
        XCTAssertTrue(BiliPlayback.validFirstBytes(bytes, response: ok))
        XCTAssertFalse(BiliPlayback.validFirstBytes(bytes, response: denied))
        XCTAssertFalse(BiliPlayback.validFirstBytes(Data("<html>denied</html>".utf8), response: ok))
    }

    func testMatchRejectsClipsAndDifferentYears() throws {
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(#"{"sites":[{"key":"a","type":1,"api":"https://example.invalid/vod"}]}"#.utf8)).sites.first)
        let data = Data(#"{"list":[{"vod_id":1,"vod_name":"ABC","vod_year":2021},{"vod_id":2,"vod_name":"ABC","vod_year":2020},{"vod_id":3,"vod_name":"ABC","vod_year":2021,"vod_play_url":"预告$sample"},{"vod_id":4,"vod_name":"ABC2"},{"vod_id":5,"vod_name":"ＡＢＣ","vod_year":2021}]}"#.utf8)
        let items = try JSONDecoder().decode(CatalogResponse.self, from: data).videos
        let item = try XCTUnwrap(items.first)
        let matches = SearchSourceResult(site: site, videos: Array(items.dropFirst()), failure: nil)
        XCTAssertEqual(matches.featureMatch(for: item)?.id, "5")
        XCTAssertNil(SearchSourceResult(site: site, videos: Array(items.dropFirst().dropLast()), failure: nil).featureMatch(for: item))
    }
}
