import XCTest
@testable import CatTVCore

final class HuBanTests: XCTestCase {
    private let home = URL(string: "https://library.invalid/")!
    private let config = Data(#"{"sites":[{"key":"hb","name":"虎斑｜4K","api":"csp_AiNewHuBanGuard","type":3,"searchable":1}]}"#.utf8)

    func testMissingHostStaysUnresolvedAndExplicitBindingIsLocal() throws {
        var document = try ConfigurationDocument(name: "Saved", origin: nil, data: config)
        let original = try XCTUnwrap(document.configuration().sites.first)
        XCTAssertTrue(original.needsPlugin)
        XCTAssertTrue(original.isHuBan)
        XCTAssertFalse(original.canLoadCatalog)
        XCTAssertThrowsError(try document.bindHuBan(home, key: "wrong"))
        try document.bindHuBan(home, key: original.key)
        let restored = try JSONDecoder().decode(ConfigurationDocument.self, from: JSONEncoder().encode(document))
        let bound = try XCTUnwrap(restored.configuration().sites.first)
        XCTAssertTrue(bound.canLoadCatalog)
        XCTAssertEqual(bound.huBanHome, home)
        XCTAssertEqual(restored.data, config)
        XCTAssertEqual(bound.api, original.api)
        try document.bindHuBan(nil, key: original.key)
        XCTAssertEqual(try document.configuration().sites.first, original)
        for invalid in ["https://example.invalid/plugin.js", "https://other@library.invalid/", "https://library.invalid/?token=hidden", "file:///foo"] {
            XCTAssertNil(HuBanCatalog.home(invalid))
        }
    }

    func testExplicitHomepageSearchAndSameOriginDetails() throws {
        let data = Data(#"{"sites":[{"key":"a","type":3,"api":"csp_huban","ext":{"host":"https://library.invalid/"}}]}"#.utf8)
        let source = try XCTUnwrap(SourceConfiguration.decode(data).sites.first)
        XCTAssertEqual(source.huBanHome, home)
        let catalog = HuBanCatalog(home: home)
        let search = try catalog.request(["wd":"Cat + 片","pg":"2"])
        XCTAssertEqual(search.url?.absoluteString, "https://library.invalid/index.php/vod/search/page/2/wd/Cat%20%2B%20%E7%89%87.html")
        XCTAssertEqual(try catalog.request(["t":"3"]).url?.path, "/index.php/vod/show/id/3/page/1.html")
        XCTAssertThrowsError(try catalog.request(["ids":"https://elsewhere.invalid/index.php/vod/detail/id/1.html"]))
        XCTAssertThrowsError(try catalog.request(["ids":"/index.php/login"]))
        XCTAssertThrowsError(try catalog.request(["t":"../admin"]))
        let html = """
        <title>虎斑</title><a href="/index.php/vod/show/id/2.html">剧集</a>
        <div class="module-item"><a class="module-item-pic" href="/index.php/vod/detail/id/52.html">
        <img alt="Sample" src="blank.png" data-src="/poster.jpg"></a><span class="module-item-text">HD</span></div>
        <div class="module-item"><a href="https://elsewhere.invalid/detail/21.html" title="Other"></a></div>
        """
        let result = try catalog.decode(Data(html.utf8), parameters: [:])
        let card = try XCTUnwrap(result.videos.first)
        XCTAssertEqual(result.videos.count, 1)
        XCTAssertEqual(result.categories.first?.id, "2")
        XCTAssertEqual(card.name, "Sample")
        XCTAssertEqual(card.poster, "https://library.invalid/poster.jpg")
        XCTAssertEqual(card.remarks, "HD")
        XCTAssertThrowsError(try catalog.decode(Data(html.replacingOccurrences(of: "虎斑", with: "unrelated").utf8), parameters: [:]))
    }

    func testThreeFoldersDoNotBecomeMovieEpisodes() async throws {
        let catalog = HuBanCatalog(home: home)
        let html = """
        <h1>Sample</h1>
        <div class="module-row-info"><p>https://pan.quark.cn/s/example123</p></div>
        <a href="https://pan.quark.cn/s/example123">夸克</a>
        <span data-clipboard-text="https://115.com/s/example456?password=abcd"></span>
        <a href="https://www.alipan.com/s/example789/folder/ABC">阿里</a>
        <a href="https://pan.quark.cn.invalid/s/test">bad</a>
        """
        let detail = try catalog.decode(Data(html.utf8), parameters: ["ids":"https://library.invalid/detail/52.html"])
        let video = try XCTUnwrap(detail.videos.first)
        XCTAssertEqual(video.lines.map(\.name), ["夸克网盘", "115 网盘", "阿里云盘"])
        XCTAssertEqual(video.cloudShares.map(\.provider), [.quark, .drive115, .ali])
        XCTAssertNil(video.firstFeature)
        let site = try XCTUnwrap(SourceConfiguration.decode(config).sites.first).withHuBanHome(home)
        let episode = try XCTUnwrap(video.lines.first?.episodes.first)
        do {
            _ = try await PlaybackResolver().resolve(site: site, episode: episode, line: "folder")
            XCTFail("Cloud folders must not go to a media decoder")
        } catch SourceError.invalidConfiguration { }
        XCTAssertThrowsError(try catalog.decode(Data("<h1>unavailable</h1>".utf8), parameters: ["ids":"/detail/52.html"]))
    }

    func testMixedMediaAndFileSelection() throws {
        let data = Data(#"{"vod_id":"1","vod_name":"Mixed","vod_play_from":"Share$$$Mixed","vod_play_url":"A$https://pan.quark.cn/s/abc$$$B$https://115.com/s/123#C$https://media.invalid/video.mp4"}"#.utf8)
        let video = try JSONDecoder().decode(Video.self, from: data)
        let lines = video.lines.compactMap(\.mediaOnly)
        XCTAssertEqual(lines.count, 1)
        XCTAssertEqual(lines.first?.id, 1)
        XCTAssertEqual(lines.first?.episodes.map(\.id), [1])
        XCTAssertEqual(video.firstFeature?.episode.name, "C")
        XCTAssertEqual(video.cloudShares.count, 2)
        let second = try XCTUnwrap(video.cloudShares.last)
        let request = try XCTUnwrap(video.shareEpisode(second))
        XCTAssertEqual(request.line.name, "Mixed")
        XCTAssertEqual(request.line.episodes.count, 1)
        XCTAssertEqual(request.episode.address, "https://115.com/s/123")
        XCTAssertNil(video.shareEpisode(try XCTUnwrap(CloudShare("https://115.com/s/other"))))
        let one = URL(fileURLWithPath: "/sample/1#$1.mp4")
        let two = URL(fileURLWithPath: "/sample/2.mkv")
        let batch = try SelectedFiles([two, one, one])
        XCTAssertEqual(batch.files, [one, two])
        XCTAssertEqual(batch.line.episodes.map(\.name), ["1#$1", "2"])
        XCTAssertFalse(batch.line.episodes.contains(where: { $0.address.contains("sample") }))
        XCTAssertThrowsError(try SelectedFiles([]))
        XCTAssertThrowsError(try SelectedFiles([home]))
        XCTAssertThrowsError(try SelectedFiles([one, URL(fileURLWithPath: "/sample", isDirectory: true)]))
    }

    func testShareIsolationAndPaste() throws {
        let links = CloudShare.extract("分享 https://pan.quark.cn/s/abc_DEF?from=feed，分享 https://115.com/s/example?password=A78B&other=1 https://www.aliyundrive.com/s/alias")
        XCTAssertEqual(links.map(\.provider), [.quark, .drive115, .ali])
        XCTAssertNil(links.first?.url.query)
        XCTAssertEqual(links.first(where: { $0.provider == .drive115 })?.url.query, "password=A78B")
        let share = try XCTUnwrap(links.first)
        XCTAssertTrue(share.allowsPage(URL(string: "https://pan.quark.cn/")!))
        XCTAssertFalse(share.allowsPage(URL(string: "https://quark.cn.invalid/")!))
        XCTAssertFalse(share.allowsPage(URL(string: "https://115.com/s/test")!))
        XCTAssertFalse(share.allowsPage(URL(string: "file:///index.html")!))
        for input in ["https://quark.cn.invalid/s/abcdef","https://u@115.com/s/abcdef","https://115.com:443/s/abcdef",
                      "https://pan.quark.cn/s/../account","https://115.com/s/xx%2Faa","https://other.invalid/s/test"] {
            XCTAssertNil(CloudShare(input))
        }
    }
}
