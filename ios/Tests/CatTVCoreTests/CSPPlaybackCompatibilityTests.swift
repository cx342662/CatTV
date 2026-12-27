import XCTest
@testable import CatTVCore

final class CSPPlaybackCompatibilityTests: XCTestCase {
    private let origin = URL(string: "https://library.invalid/config")!

    func testEntryProbeStraddlingBlockBoundariesKeepsAllPlaylistBytes() throws {
        var bytes = Data()
        let playlist = Data(("\u{feff}\n#EXTM3U\n#EXTINF:6,\nclip.ts\n" + String(repeating:" ",count:1200)).utf8)
        for block in [Data(playlist.prefix(2)),Data(playlist.dropFirst(2).prefix(11)),Data(playlist.dropFirst(13))] {
            XCTAssertFalse(try CatPawStream.consume(block, in:&bytes, length:-1, allowMP4:true))
        }
        XCTAssertEqual(bytes,playlist)
        bytes = Data([0,0,0,24,102])
        let video = Data("typisom0000".utf8) + Data(repeating:0,count:32_768)
        XCTAssertTrue(try CatPawStream.consume(video, in:&bytes, length:30_000_000, allowMP4:true))
        XCTAssertEqual(bytes.count,5)
        bytes = Data()
        XCTAssertThrowsError(try CatPawStream.consume(video, in:&bytes, length:-1, allowMP4:false))
    }

    func testSignedAPIQuerySurvivesReplacingOnlyPlayAndFlag() throws {
        let base = "https://library.invalid/t4?sig=a%2Fb%3D+c&pl%61y=old&flag=old&bare"
        let site = try CSPRouting.direct(XCTUnwrap(URL(string:base)), type:4, name:"Source")
        let request = try CatalogRepository.makeRequest(site:site, address:base, parameters:["play":"a+b", "flag":"B"])
        XCTAssertEqual(request.url?.absoluteString,"https://library.invalid/t4?sig=a%2Fb%3D+c&bare&flag=B&play=a%2Bb")
    }

    func testAndroidMarkedURLAndFeedHeaderBoundaries() async throws {
        let card = #"{"sites":[{"key":"f","type":1,"api":"https://library.invalid/api","headers":{"User-Agent":"old","X-Source":"one"},"header":"{\"user-agent\":\"new\",\"Host\":\"ignored.invalid\"}"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(card.utf8)).sites.first)
        XCTAssertEqual(site.headers, ["user-agent":"new","X-Source":"one"])
        let raw = "https://media.invalid/a.mp4?sig=a%2Bb+c@Headers=%7B%22User-Agent%22%3A%22Mobile+TV%22%2C%22Host%22%3A%22invalid%22%2C%22Cookie%22%3A%22fixture%3Donly%22%7D@&i=4"
        let item = Episode(id:0, name:"01", address:raw)
        let result = try await PlaybackResolver().resolveResource(site:site, episode:item, line:"HD")
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/a.mp4?sig=a%2Bb+c&i=4")
        XCTAssertEqual(result.userAgent, "Mobile TV")
        XCTAssertEqual(result.headers["Cookie"], "fixture=only")
        XCTAssertNil(result.headers["X-Source"])
        XCTAssertNil(result.headers["Host"])
        let feed = try XCTUnwrap(MediaAddress.feed(raw, base:origin))
        XCTAssertEqual(feed.userAgent, "Mobile TV")
        XCTAssertNil(feed.headers["Cookie"])
        XCTAssertThrowsError(try MediaAddress.marked("https://media.invalid/a.mp4@Headers=not-json@"))
    }

    func testFeedParsesRelativeLinksWithInlineHeaders() async throws {
        let base = "https://library.invalid/api.php/provide/vod/"
        let links = try await CatPawDirectory.discoverFeeds([base]) { _, _ in
            Data(#"{"list":[{"vod_id":"1","vod_name":"Series","vod_play_url":"01$/vod/test.mp4|User-Agent=Cat%20TV"}]}"#.utf8)
        }
        XCTAssertEqual(links.map(\.absoluteString), [base])
        let resource = try XCTUnwrap(MediaAddress.feed("/vod/test.mp4|User-Agent=Cat%20TV&Cookie=ignored&Referer=https%3A%2F%2Flibrary.invalid%2Fplay", base:origin))
        XCTAssertEqual(resource.url.absoluteString, "https://library.invalid/vod/test.mp4")
        XCTAssertEqual(resource.userAgent, "Cat TV")
        XCTAssertEqual(resource.referer, "https://library.invalid/play")
        XCTAssertNil(resource.headers["Cookie"])
        XCTAssertNil(MediaAddress.feed("http://127.0.0.1/local.mp4", base:origin))
    }

    func testPlayerDenialAndLocalProxyAreNotDirectMedia() throws {
        for body in [
            #"{"code":403,"url":"https://media.invalid/movie.mp4"}"#,
            #"{"success":false,"data":{"url":"http://media.invalid/movie.mp4"}}"#,
            #"{"data":{"status":401,"urls":["/movie.mp4"]}}"#,
            #"{"url":"proxy://local/file"}"#
        ] {
            XCTAssertThrowsError(try JSONDecoder().decode(PlaybackDescriptor.self, from:Data(body.utf8)))
        }
        let wrapper = #"{"url":"video://https://library.invalid/watch/42"}"#
        let video = try JSONDecoder().decode(PlaybackDescriptor.self, from:Data(wrapper.utf8))
        XCTAssertEqual(video.url, "https://library.invalid/watch/42")
        XCTAssertTrue(video.requiresParser)
    }

    func testRelativeRenditionsAndAndroidVideoArray() throws {
        let raw = #"{"url":["HD","media/a.m3u8?x=1","SD","video://https://media.invalid/second.mp4"],"backupUrls":{"4K":"third.mp4"}}"#
        let descriptor = try JSONDecoder().decode(PlaybackDescriptor.self, from:Data(raw.utf8))
        XCTAssertFalse(descriptor.requiresParser)
        let playback = try PlaybackResolver.direct(descriptor.choices, base:origin, headers:[:], declared:[:])
        XCTAssertEqual(playback.url.absoluteString,"https://library.invalid/media/a.m3u8?x=1")
        XCTAssertEqual(playback.backups.map(\.url.absoluteString),["https://media.invalid/second.mp4","https://library.invalid/third.mp4"])
    }

    func testLineFlagsRemainAlignedEvenWhenAnEmptyGroupIsDropped() throws {
        let raw = #"{"list":[{"vodId":"1","vodName":"Show","vodPlayFrom":["one","empty","three"],"vodPlayList":[{"urls":["01$a"]},{"urls":[]},{"urls":["01$b"]}]},{"vodId":"2","vodName":"Film","vodPlayFrom":"line","vodPlayUrl":{"url":"opaque","name":"01"}}]}"#
        let page = try JSONDecoder().decode(CatalogResponse.self, from:VODResponse.normalize(Data(raw.utf8)))
        XCTAssertEqual(page.videos.first?.lines.map(\.name), ["one","three"])
        XCTAssertEqual(page.videos.last?.lines.first?.name,"line")
        XCTAssertEqual(page.videos.last?.lines.first?.episodes.first?.address,"opaque")
    }

    func testExplicitVideoFieldStillRequiresMatchingEpisode() throws {
        let html = #"<script>player_data={"flag":"play","id":8,"sid":1,"nid":2,"encrypt":0,"points":0,"trysee":0,"videoUrl":"/right.mp4","url_next":"/next.mp4"}</script>"#
        let page = try XCTUnwrap(URL(string: "https://movies.invalid/play/8-1-2.html"))
        let wrong = try XCTUnwrap(URL(string: "https://movies.invalid/play/8-1-3.html"))
        XCTAssertEqual(try CatPawPlayer.decode(Data(html.utf8),page:page).url.path,"/right.mp4")
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(html.utf8),page:wrong))
        let marked = html.replacingOccurrences(of: "/right.mp4", with: "/right.mp4@Headers=%7B%22User-Agent%22%3A%22TV%22%2C%22Cookie%22%3A%22blocked%22%7D@")
        let media = try CatPawPlayer.decode(Data(marked.utf8),page:page)
        XCTAssertEqual(media.userAgent,"TV")
        XCTAssertNil(media.cookie)
        XCTAssertEqual(media.url.path,"/right.mp4")
    }

    func testEncodedCatalogKeepsParallelFlagsAndEpisodeTokens() throws {
        let entry = #"{"vodId":42,"vodName":"剧集","vodPlayFrom":["A","B"],"vodPlayUrl":["01$id1#02$id2","01$id3#02$id4"]}"#
        let text = #"{"data":{"vodList":[\#(entry)]}}"#
        let encoded = try JSONSerialization.data(withJSONObject: ["pagecount":3,"data":text] as [String: Any])
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(encoded))
        let video = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(page.pageCount, 3)
        XCTAssertEqual(video.lines.map(\.name), ["A","B"])
        XCTAssertEqual(video.lines.map { $0.episodes.map(\.address) }, [["id1","id2"],["id3","id4"]])
        let refused = try JSONSerialization.data(withJSONObject: ["code":403,"data":text] as [String: Any])
        XCTAssertThrowsError(try VODResponse.normalize(refused))
    }

    func testEncodedLineMapYieldsMediaInsteadOfJSONAsAnEpisode() throws {
        let field = #"{"原画":{"urlList":[{"name":"第01集","playUrl":"opaque=one+two"},{"name":"第02集","videoUrl":"opaque2"}]}}"#
        let row = ["vod_id":"entry", "vod_name":"剧集", "vod_play_url":field]
        let data = try JSONSerialization.data(withJSONObject: ["list":[row]])
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data))
        let video = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(video.lines.map(\.name), ["原画"])
        XCTAssertEqual(video.lines.first?.episodes.map(\.address), ["opaque=one+two","opaque2"])
        XCTAssertEqual(video.firstFeature?.episode.name, "第01集")
    }

    func testDeclaredRouteOrderAndOpaqueJSONPlayerID() throws {
        let token = #"{"id":"e$01","path":"a+b=="}"#
        let lines = #"{"A":[{"url":"id-a"}],"B":"[{\"url\":\"id-b\"}]"}"#
        let rows = [
            ["vod_id":"1","vod_name":"A","vod_play_from":"B$$$A","vod_play_list":lines],
            ["vod_id":"2","vod_name":"B","vod_play_from":"B","vod_play_url":token]
        ]
        let input = try JSONSerialization.data(withJSONObject: ["list":rows])
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(input))
        XCTAssertEqual(page.videos.first?.lines.map(\.name), ["B","A"])
        XCTAssertEqual(page.videos.first?.lines.compactMap { $0.episodes.first?.address }, ["id-b","id-a"])
        XCTAssertEqual(page.videos.last?.lines.first?.episodes.first?.address, token)
    }

    func testRepeatedBufferingRequiresSeparateStallsAndResetsAfterSeek() {
        var window = RebufferWindow()
        func stall() -> Bool {
            var result = false
            for _ in 0..<4 { result = window.observe(interval: 1, buffering: true) }
            return result
        }
        func progress() { XCTAssertFalse(window.observe(interval: 1, buffering: false)) }
        XCTAssertFalse(stall()); progress()
        XCTAssertFalse(stall()); progress()
        XCTAssertTrue(stall())
        XCTAssertFalse(stall()); progress()
        XCTAssertFalse(stall()); progress()
        XCTAssertFalse(window.observe(interval: 1, buffering: true, reset: true))
        XCTAssertFalse(stall()); progress()
        XCTAssertFalse(stall()); progress()
        for _ in 0..<50 { progress() }
        XCTAssertFalse(stall())
        for _ in 0..<24 { XCTAssertFalse(window.observe(interval: 1, buffering: true)) }
    }

    func testOnlyBoundPublicRootsAndVerifiedCatalogsAreImported() async throws {
        let script = #"""
        "/spider/";"/config";
        const root="https://movies.invalid/", other="https://other.invalid";
        var amb="https://first.invalid";var amb="https://second.invalid";
        var priv="http://127.0.0.1";var ad="https://ignored.invalid" + "/dynamic";
        {siteUrl:clean(cfg?.qwmkv?.url||cfg?.qiwei?.url||root),filters:null};return{meta:{key:"qwmkv",name:"A",type:3}}
        {siteUrl:clean(cfg?.wogg?.url||other)};return{meta:{key:"pianku",name:"B",type:3}}
        {siteUrl:clean(amb)};return{meta:{key:"jutou",name:"C",type:3}}
        {siteUrl:priv};return{meta:{key:"wexfengye4k",name:"D",type:3}}
        {siteUrl:ad};return{meta:{key:"guanying",name:"E",type:3}}
        {siteUrl:other};return{meta:{key:"libvio",name:"F",type:3}}
        """#
        let directory = try await CatPawDirectory.resolve(origin, input: Data(script.utf8)) { url, _ in
            if url.host == "movies.invalid" {
                return Data(#"<a href="/mv/12.html" title="Series"></a>"#.utf8)
            }
            XCTAssertEqual(url.host, "other.invalid")
            return Data("<title>Log in</title>".utf8)
        }
        XCTAssertEqual(Set(directory.homes.keys), ["qwmkv","libvio"])
        let copy = try JSONDecoder().decode(CatPawDirectory.self, from: JSONEncoder().encode(directory))
        let config = try SourceConfiguration.decode(copy.configurationData())
        let qiwei = try XCTUnwrap(config.sites.first { $0.catPawKind == .qwmkv })
        XCTAssertTrue(qiwei.catPawHasEpisodes)
        XCTAssertTrue(qiwei.permitsSearch)
        let lib = try XCTUnwrap(config.sites.first { $0.catPawKind == .libvio })
        XCTAssertNotNil(lib.publicCSPHome)
        XCTAssertFalse(lib.isCatPawDirectory)
        XCTAssertFalse(lib.permitsSearch)
    }

    func testQiWeiThroughSearchDetailSameEpisodeAndHLS() async throws {
        let raw = #"{"sites":[{"key":"qw","type":3,"api":"csp_AiQwMkvGuard"}]}"#
        var doc = try ConfigurationDocument(name: "Test", origin: origin, data: Data(raw.utf8))
        doc.catPawDirectory = CatPawDirectory(homes: ["qwmkv":[origin.deletingLastPathComponent()]],
                                               hasCharts: false, hasDrives: false, verifiedCatalogs: ["qwmkv"])
        let site = try XCTUnwrap(doc.configuration().sites.first)
        XCTAssertTrue(site.catPawHasEpisodes)
        let repo = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            switch url.path {
            case "/index.php/ajax/suggest":
                XCTAssertEqual(url.query, "mid=1&limit=20&wd=Series")
                return Data(#"{"list":[{"id":42,"name":"Series"},{"id":"../ad","name":"Other"}]}"#.utf8)
            case "/mv/42.html":
                return Data(#"""
                <h1>Series<span>2020</span></h1>
                <a href="/py/42-2-2.html">02</a><a href="/py/42-2-1.html">01</a>
                <a href="/py/43-2-1.html">unrelated</a><a href="//outside.invalid/py/42-2-3.html">foreign</a>
                <a href="/py/42-1-1.html">01</a><a href="https://pan.quark.cn/s/demo123">share</a>
                """#.utf8)
            case "/py/42-2-1.html":
                return Data(#"<script>player_data={"flag":"play","id":42,"sid":2,"nid":1,"encrypt":0,"points":0,"trysee":0,"url":[{"name":"预告","url":"/trailer.mp4"},{"nid":2,"url":"/wrong.mp4"},{"points":1,"url":"/paid.mp4"},{"name":"高清","url":"/watch|User-Agent=Test&Cookie=bad"}],"url_next":"/other.mp4","backupUrls":["/backup.mp4"]}</script>"#.utf8)
            case "/watch":
                XCTAssertEqual(request.value(forHTTPHeaderField:"User-Agent"), "Test")
                XCTAssertNil(request.value(forHTTPHeaderField:"Cookie"))
                XCTAssertEqual(request.value(forHTTPHeaderField:"Referer"), "https://library.invalid/py/42-2-1.html")
                return Data("#EXTM3U\n#EXTINF:3,\nclip.ts\n#EXT-X-ENDLIST\n".utf8)
            default: throw SourceError.invalidURL
            }
        })
        let results = try await repo.request(site: site, parameters: ["wd":"Series"])
        XCTAssertEqual(results.videos.count, 1)
        let detail = try await repo.detail(XCTUnwrap(results.videos.first), site: site)
        XCTAssertEqual(detail.lines.map { $0.episodes.count }, [2,1,1])
        XCTAssertEqual(detail.cloudShares.first?.provider, .quark)
        let pick = try XCTUnwrap(detail.firstFeature)
        let (item, lists) = try await PlaybackResolver(repository: repo).prepare(site: site, episode: pick.episode, line: pick.line.name)
        XCTAssertEqual(item.url.path, "/watch")
        XCTAssertEqual(item.backups.first?.url.path, "/backup.mp4")
        XCTAssertNotNil(lists[item.url])
    }

    func testDirectorySessionTiedToOriginAndSubscription() async throws {
        let raw = #"{"sites":[{"key":"p","type":3,"api":"csp_AiNewPianKuGuard"}]}"#
        var doc = try ConfigurationDocument(name: "A", origin: origin, data: Data(raw.utf8))
        let mirror = try XCTUnwrap(URL(string: "https://mirror.invalid/"))
        doc.catPawDirectory = CatPawDirectory(homes:["pianku":[origin.deletingLastPathComponent(), mirror]], hasCharts:false, hasDrives:false)
        var other = try ConfigurationDocument(name:"B", origin: origin, data: Data(raw.utf8))
        other.catPawDirectory = doc.catPawDirectory
        let site = try XCTUnwrap(doc.configuration().sites.first)
        let different = try XCTUnwrap(other.configuration().sites.first)
        typealias Key = CatalogRepository.ModuleKey
        let primary = try XCTUnwrap(Key(directory: site, url: origin))
        XCTAssertNotNil(site.catPawScope)
        XCTAssertEqual(primary, try XCTUnwrap(Key(directory: site, url: origin.appendingPathComponent("media.mp4"))))
        XCTAssertNotEqual(primary, try XCTUnwrap(Key(directory: different, url: origin)))
        XCTAssertNotEqual(primary, try XCTUnwrap(Key(directory: site, url: mirror)))
        let foreign = try XCTUnwrap(URL(string: "https://cdn.library.invalid/media.mp4"))
        XCTAssertNil(Key(directory: site, url: foreign))
        let repo = CatalogRepository(directoryReader: { _ in XCTFail("unexpected request"); return Data() })
        do {
            _ = try await repo.directoryPage(URLRequest(url: foreign), site: site)
            XCTFail("unexpected cross-origin request")
        } catch SourceError.invalidURL {}
    }

    func testNestedServiceDenialDoesNotYieldPlaybackOrDetail() throws {
        let player = Data(#"{"data":"{\"code\":403,\"url\":\"https://media.invalid/movie.mp4\"}"}"#.utf8)
        XCTAssertThrowsError(try CatPawAPI.checkStatus(player))
        let detail = Data(#"{"data":{"success":false,"vod_name":"Unavailable"}}"#.utf8)
        XCTAssertThrowsError(try CatPawAPI.response(detail, parameters:["ids":"42"]))
    }

    func testPreferExplicitHTTPModuleOverDirectoryAndIsolateSubscriptions() throws {
        let raw = #"{"sites":[{"key":"site","type":3,"api":"csp_AiNewPianKuGuard"},{"key":"api","type":4,"api":"/spider/pianku/3","ext":{},"header":{"User-Agent":"Test","Host":"foreign.invalid"}}]}"#
        var document = try ConfigurationDocument(name: "A", origin: origin, data: Data(raw.utf8))
        let other = try ConfigurationDocument(name: "B", origin: origin, data: Data(raw.utf8))
        document.catPawDirectory = CatPawDirectory(homes:["pianku":[origin.deletingLastPathComponent()]], hasCharts:false, hasDrives:false)
        let resolved = try XCTUnwrap(document.configuration().sites.first)
        XCTAssertTrue(resolved.isCatPawServer)
        XCTAssertNotEqual(resolved.catPawScope, try other.configuration().sites.first?.catPawScope)
        for parameters: [String:String]? in [nil, ["wd":"Example"], ["ids":"10"], ["play":"key"]] {
            let request = try CatPawAPI.request(site: resolved, parameters: parameters)
            XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"), "Test")
            XCTAssertNil(request.value(forHTTPHeaderField: "Host"))
        }
    }

    func testQualityMapDoesNotHandMetadataOrNextEpisodeToPlayer() throws {
        let data = Data(#"{"url":{"cover":"https://cdn.invalid/image","HD":"https://cdn.invalid/current.m3u8","url_next":"https://cdn.invalid/next.mp4","art":"https://cdn.invalid/pic.jpg"}}"#.utf8)
        let result = try JSONDecoder().decode(PlaybackDescriptor.self, from: data)
        XCTAssertEqual(result.choices.map(\.address), ["https://cdn.invalid/current.m3u8"])
    }

    func testEmptyCollectionWrappersRetainOnlyNamedRenditionsAndLocalHeaders() throws {
        for empty in ["[]", "{}"] {
            let raw = #"{"url":\#(empty),"data":{"url":{"1080P":{"url":"/first.m3u8","headers":{"User-Agent":"First"}},"720P":{"url":"https://other.invalid/second.mp4","header":{"User-Agent":"Second"}},"urlNext":"https://other.invalid/wrong.mp4","promo":{"url":"https://other.invalid/teaser.mp4"}}}}"#
            let descriptor = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(raw.utf8))
            let media = try PlaybackResolver.direct(descriptor.choices, base: origin, headers: [:], declared: [:])
            XCTAssertEqual(media.url.path, "/first.m3u8")
            XCTAssertEqual(media.title, "1080P")
            XCTAssertEqual(media.userAgent, "First")
            XCTAssertEqual(media.backups.map(\.url.path), ["/second.mp4"])
            XCTAssertEqual(media.backups.first?.userAgent, "Second")
        }
    }

    func testEpisodeQualityGroupsCannotReturnPreviewOrOtherEpisode() throws {
        let page = try XCTUnwrap(URL(string: "https://movies.invalid/play/8-1-2.html"))
        let body = #"<script>player_data={"flag":"play","id":8,"sid":1,"nid":2,"encrypt":0,"points":0,"trysee":0,"url":{"1080P":{"url":"/correct.mp4"},"HD":{"nid":3,"url":"/wrong.mp4"},"4K":{"vip":1,"url":"/restricted.mp4"},"url_next":"/next.mp4"},"backupUrls":["预告","/promo.mp4","高清","/mirror.mp4"]}</script>"#
        let item = try CatPawPlayer.decode(Data(body.utf8), page: page)
        XCTAssertEqual(item.url.path, "/correct.mp4")
        XCTAssertEqual(item.backups.map(\.url.path), ["/mirror.mp4"])
        let restricted = body.replacingOccurrences(of: #""points":0"#, with: #""points":0,"vip":1"#)
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(restricted.utf8), page: page))
    }

    func testDetailAcceptsEncodedSingleAndRejectsAmbiguousID() async throws {
        let repo = CatalogRepository()
        let raw = #"{"data":"{\"vodName\":\"Series\",\"vodPlayFrom\":\"HD\",\"vodPlayUrl\":\"01$ep1\"}"}"#
        let bytes = try CatPawAPI.response(Data(raw.utf8), parameters: ["ids":"42"])
        let result = try await repo.decode(bytes, type: 4)
        XCTAssertEqual(result.videos.first?.id, "42")
        XCTAssertEqual(result.videos.first?.firstFeature?.episode.address, "ep1")
        let ambiguous = Data(#"{"list":[{"vod_name":"a"},{"vod_name":"b"}]}"#.utf8)
        XCTAssertEqual(try CatPawAPI.response(ambiguous, parameters:["ids":"42"]), ambiguous)
    }

    func testOnlySuccessfulEmptyPlayerCanUseEpisodeURL() async throws {
        let site = try CSPRouting.direct(origin.appendingPathComponent("spider/films/3"), type: 4, name: "Movies")
        let repo = CatalogRepository(directoryReader: { request in
            if request.url?.lastPathComponent == "init" { return Data("{}".utf8) }
            return Data(#"{"code":200,"parse":0,"url":"","data":null}"#.utf8)
        })
        let episode = Episode(id:0, name:"01", address:"https://cdn.invalid/media.mp4|User-Agent=Media")
        let item = try await PlaybackResolver(repository: repo).resolveResource(site:site, episode:episode, line:"HD")
        XCTAssertEqual(item.url.path, "/media.mp4")
        XCTAssertEqual(item.userAgent, "Media")
        for raw in [#"{"parse":1}"#, #"{"code":403}"#, #"{"success":false}"#, #"{"data":{"msg":"login"}}"#, #"{"vip":true}"#, #"<html>denied</html>"#] {
            XCTAssertFalse(PlaybackResolver.emptyPlayerResult(Data(raw.utf8)))
        }
        XCTAssertThrowsError(try CatPawAPI.checkStatus(Data(#"{"code":403}"#.utf8)))
    }

    func testHTMLPlayerMustBeUniqueAndCannotOverrideRestrictions() throws {
        let page = try XCTUnwrap(URL(string:"https://movies.invalid/py/42-1-1.html"))
        let element = #"<video controls><source src="/clip.mp4"><source src="/other.m3u8"></video>"#
        let item = try CatPawPlayer.decode(Data(element.utf8), page:page)
        XCTAssertEqual(item.url.path, "/clip.mp4")
        XCTAssertEqual(item.backups.first?.url.path, "/other.m3u8")
        for prefix in [element, "付费", "<script>player_data=invalid;</script>", #"<script>player_x={"flag":"play","id":42,"sid":1,"nid":2}</script>"#] {
            XCTAssertThrowsError(try CatPawPlayer.decode(Data((prefix + element).utf8), page:page))
        }
    }

    func testOpaqueMP4DoesNotBecomeAPlaylistOrChangeSignedURL() async throws {
        let url = try XCTUnwrap(URL(string: "https://media.invalid/stream?sign=a%2Fb"))
        var prefix = Data([0,0,0,24])
        prefix.append(Data("ftypisom".utf8))
        prefix.append(Data([0,0,0,1]))
        XCTAssertTrue(CatPawStream.isMP4Prefix(prefix))
        XCTAssertFalse(CatPawStream.isMP4Prefix(Data("textftypisomabcd".utf8)))
        XCTAssertFalse(CatPawStream.isMP4Prefix(Data(prefix.prefix(15))))
        let payload = prefix
        let reader = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url, url)
            return payload
        })
        let raw = #"{"sites":[{"key":"a","type":3,"api":"csp_AiNewPianKuGuard","ext":{"catpawHomes":["https://movies.invalid/"]}}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let (resolved, lists) = try await PlaybackResolver(repository: reader).prepareChoice(
            ResolvedPlayback(url: url, headers: [:]), site: site, line:"HD")
        XCTAssertTrue(lists.isEmpty)
        XCTAssertEqual(resolved.url, url)
        XCTAssertEqual(resolved.format, "mp4")
        XCTAssertTrue(resolved.needsProxy)
        let proxy = MediaHTTPProxy(origin:url, headers:[:], externalOnly:true, detectedMP4:resolved.detectedMP4)
        let local = try await proxy.start()
        await proxy.stop()
        XCTAssertEqual(local.pathExtension, "mp4")
        XCTAssertNil(local.query)
    }

    func testLargeFileRangeProbeWithoutArbitraryForwardScanning() {
        let length = 8_000_000_000
        XCTAssertEqual(MediaHTTPProxy.boundedSlice("bytes=0-1", length:length), 0..<2)
        XCTAssertEqual(MediaHTTPProxy.boundedSlice("bytes=4096-", length:length), 4096..<length)
        XCTAssertNil(MediaHTTPProxy.boundedSlice("bytes=-1024", length:length))
        XCTAssertEqual(MediaHTTPProxy.boundedSlice("bytes=8000000000-", length:length), length..<length)
        XCTAssertNil(MediaHTTPProxy.boundedSlice("bytes=0-1,4-5", length:length))
    }

    func testAlternateCategoryPathsAndSameOriginGuard() throws {
        let root = origin.deletingLastPathComponent()
        for (kind, suffix) in [(CatPawSite.qwmkv,"/vt/1-2.html"),(.woniu4k,"/vodtype/1-2/"),(.wexfengye4k,"/type/1/page/2.html")] {
            let catalog = HuBanCatalog(home: root, kind: kind)
            let url = try XCTUnwrap(catalog.request(["t":"1","pg":"2"]).url)
            XCTAssertTrue(url.absoluteString.hasSuffix(suffix))
            XCTAssertThrowsError(try catalog.request(["ids":"https://elsewhere.invalid/mv/42.html"]))
        }
    }

    func testQuickPlayOnlyOffersSingleUnprotectedShareToOwnResolver() throws {
        let site = try CSPRouting.direct(origin.appendingPathComponent("spider/films/3"), type: 4, name: "Movies")
        func video(_ urls: String) throws -> Video {
            let info = ["vod_id":"id","vod_name":"Series","vod_play_url":urls]
            return try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: info))
        }
        let url = "https://pan.quark.cn/s/example"
        XCTAssertNotNil(try video("01$" + url).singleSiteShare(for: site))
        XCTAssertNil(try video("预告$" + url).singleSiteShare(for: site))
        XCTAssertNil(try video("01$" + url + "#02$" + url + "2").singleSiteShare(for: site))
        let linked = try video("01$" + url + "#01$" + url + "?pwd=test")
        XCTAssertEqual(linked.cloudShares.count, 1)
        XCTAssertNil(linked.singleSiteShare(for: site))
        let text = "\(url) \(url)?pwd=test https://115.com/s/example"
        let links = CloudShare.extract(text)
        XCTAssertEqual(links.first?.url.query, "pwd=test")
        XCTAssertNil(links.last?.url.query)
    }
}
