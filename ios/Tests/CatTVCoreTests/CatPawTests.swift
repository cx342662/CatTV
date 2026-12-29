import XCTest
@testable import CatTVCore

final class CatPawTests: XCTestCase {
    private let entry = URL(string: "https://feed.invalid/cat/index.js.md5")!
    private let json = Data(#"{"sites":[{"key":"one","type":3,"api":"csp_AiNewHuaJuanGuard"},{"key":"two","type":3,"api":"csp_AiNewHuBanGuard"},{"key":"three","type":3,"api":"csp_AiNewPianKuGuard"},{"key":"other","type":3,"api":"csp_NotSupported"}],"lives":[{"name":"Saved"}]}"#.utf8)

    func testQiWeiHomeDoesNotEnableEpisodeResolution() throws {
        let input = #"{"sites":[{"key":"q","type":3,"api":"csp_AiNewQiWeiGuard"},{"key":"web","type":3,"api":"csp_AiNewQiWeiGuard","ext":{"catpawHomes":["https://film.invalid/"]}}]}"#
        let sites = try SourceConfiguration.decode(Data(input.utf8)).sites
        XCTAssertNil(try XCTUnwrap(sites.first).publicCSPHome)
        XCTAssertEqual(try XCTUnwrap(sites.last).publicCSPHome?.host, "film.invalid")
        for site in sites {
            XCTAssertFalse(site.isCatPawDirectory)
            XCTAssertFalse(site.catPawHasEpisodes)
        }
    }

    func testStandaloneDriveActionsRecognizeQuotedAndSpacedKeys() async throws {
        let script = #"""
        ["/spider/", "/config", { "key" : "mypan" }, { key : 'douban' },
          { key: 'huban', name: 'Catalog', defaultSite: 'https://catalog.invalid/' }]
        """#
        let url = entry.deletingPathExtension()
        let directory = try await CatPawDirectory.resolve(url, input: Data(script.utf8)) { _,_ in
            throw SourceError.invalidURL
        }
        let data = try directory.configurationData()
        let sites = try SourceConfiguration.decode(data).sites
        XCTAssertTrue(sites.contains(where: \.isDouban))
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(sites.filter(\.isCatPawCatalog).map(\.key), ["catpaw.huban"])
    }

    func testOfflineIndexAddsLocalSettingsOnceWithoutRewritingSubscription() throws {
        let raw = #"{"catpawSchema":6,"sites":[{"key":"catpaw.pianku","type":3,"api":"catpaw:pianku","ext":{"catpawHomes":["https://catalog.invalid/"]}},{"key":"catpaw.mypan","type":3,"api":"csp_MyPanGuard","searchable":0}]}"#
        let saved = try ConfigurationDocument(name: "cached", origin: entry, data: Data(raw.utf8))
        for _ in 0..<2 {
            let config = try saved.configuration()
            XCTAssertEqual(config.sites.compactMap(\.drivePanel), [.configuration, .files])
            XCTAssertEqual(config.sites.last?.key, "catpaw.mypan")
            XCTAssertFalse(config.sites[1].permitsSearch)
        }
        XCTAssertEqual(saved.data, Data(raw.utf8))
    }

    func testWrappedServiceKeepsOnlySameOriginActionsAndPlayableSites() throws {
        let origin = try XCTUnwrap(URL(string: "https://host.invalid/config"))
        let raw = #"""
        {"code":200,"data":{"video":{"sites":[
          {"key":"drive","api":"/spider/mypan/3","indexs":1},
          {"key":"config","api":"/spider/panconfig/3","indexs":true},
          {"key":"other","api":"https://foreign.invalid/spider/test/3"},
          {"key":"movie","api":"/spider/huban/3"}
        ]}}}
        """#
        let prepared = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let sites = try SourceConfiguration.decode(prepared.data, baseURL: origin).sites
        XCTAssertEqual(sites.map(\.key), ["drive", "config", "movie"])
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.files, .configuration])
        XCTAssertEqual(sites.filter(\.isCatPawCatalog).map(\.key), ["movie"])
        let denied = raw.replacingOccurrences(of: "200", with: "403")
        XCTAssertThrowsError(try ConfigurationImport.prepare(Data(denied.utf8), origin: origin))
        let innerDenied = raw.replacingOccurrences(of: #""video":{"sites""#, with: #""video":{"success":false,"sites""#)
        XCTAssertThrowsError(try ConfigurationImport.prepare(Data(innerDenied.utf8), origin: origin))
    }

    func testFlatServerMyPanOpensLocalActionsAndDoesNotInheritModuleCredentials() throws {
        let origin = try XCTUnwrap(URL(string: "https://host.invalid/config"))
        let raw = #"""
        {"sites":[
          {"key":"files","api":"/spider/mypan/3","indexs":"1","headers":{"Cookie":"test=fixture"}},
          {"key":"movie","api":"/spider/films/3","type":4}
        ]}
        """#
        let prepared = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let doc = try ConfigurationDocument(name: "server", origin: origin, data: prepared.data)
        let sites = try doc.configuration().sites
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(sites.filter(\.isCatPawCatalog).map(\.key), ["movie"])
        XCTAssertTrue(sites.filter { $0.drivePanel != nil }.allSatisfy { $0.headers.isEmpty && $0.ext == nil })
        XCTAssertNil(CatPawAPI.localAction(["key":"files","api":"https://foreign.invalid/spider/mypan/3","indexs":1], origin: origin))
    }

    private func loader() -> [String: Data] {
        let code = Data("const CONFIG_URL = 'https://feed.invalid/settings'; module.exports = catpaw".utf8)
        let bundle = Data(#"["/spider/","/config","https://info.invalid/ioswex.txt",{key:"douban"},{key:"mypan"}]"#.utf8)
        return [
            "/cat/index.js.md5": Data((CatPawDirectory.digest(code) + "\n").utf8),
            "/cat/index.js":code,
            "/settings":Data(#"{"catpaw":{"url":"https://cdn.invalid/entry","md5":"\#(CatPawDirectory.digest(bundle))"}}"#.utf8),
            "/entry":bundle,
            "/ioswex.txt":Data(#"{"siteurl":"https://info.invalid/hosts","token":"sensitive-fixture"}"#.utf8),
            "/hosts":Data(#"{"unknown":["https://a.invalid"],"huajuan":["https://bad.invalid","https://books.invalid"],"huban":["http://127.0.0.1:1111","https://a.invalid/"],"panku":["https://film.invalid"]}"#.utf8)
        ]
    }

    private func directory() async throws -> CatPawDirectory {
        let files = loader()
        return try await CatPawDirectory.resolve(entry) { url, _ in
            guard let bytes = files[url.path] else { throw SourceError.invalidURL }
            return bytes
        }
    }

    func testFormattedCurrentEpisodeAfterUnrelatedPlayer() throws {
        let page = try XCTUnwrap(URL(string: "https://catalog.invalid/vodplay/42-1-1.html"))
        let html = """
        <script>player_x={"flag":"play","id":9,"sid":1,"nid":1}</script>
        <script>var player_aaaa = {
          "flag":"play", "encrypt":0, "trysee":"0", "points":0,
          "id":"42", "sid":1, "nid":"01", "url":" /media/a.m3u8?episode=1 ",
          "url_next":"https://media.invalid/next.mp4"
        }; </script>
        """
        let result = try CatPawPlayer.decode(Data(html.utf8), page: page)
        XCTAssertEqual(result.url.absoluteString, "https://catalog.invalid/media/a.m3u8?episode=1")
        let missing = html.replacingOccurrences(of: "\"points\":0", with: "\"unknown\":0")
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(missing.utf8), page: page))
    }

    func testSubscriptionAndAutomaticCSPAssociation() async throws {
        let directory = try await directory()
        let data = try directory.configurationData()
        let raw = String(decoding: data, as: UTF8.self)
        XCTAssertFalse(raw.contains("sensitive-fixture"))
        XCTAssertFalse(raw.contains("127.0.0.1"))
        XCTAssertFalse(raw.contains("module.exports"))
        let config = try SourceConfiguration.decode(ConfigurationImport.prepare(data, origin: entry).data, baseURL: entry)
        XCTAssertEqual(config.sites.count, 6)
        XCTAssertTrue(config.sites[0].isDouban)
        XCTAssertEqual(config.sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(config.sites.filter { $0.drivePanel != nil }.map(\.key), ["catpaw.panconfig","catpaw.mypan"])
        XCTAssertEqual(config.sites.filter(\.canLoadCatalog).count, 3)
        XCTAssertTrue(config.sites.contains(where: \.catPawHasEpisodes))
        let origin = URL(string: "https://feed.invalid/films.json")!
        var saved = try ConfigurationDocument(name: "fixture", origin: origin, data: json)
        let original = try saved.configuration()
        XCTAssertEqual(CatPawDirectory.sibling(for: original, origin: origin), entry)
        XCTAssertNil(CatPawDirectory.sibling(for: original, origin: URL(string:"https://feed.invalid/films.json?secret=1")!))
        saved.catPawDirectory = directory
        let restored = try JSONDecoder().decode(ConfigurationDocument.self, from: JSONEncoder().encode(saved))
        XCTAssertEqual(restored.data, json)
        let attached = try restored.configuration()
        XCTAssertEqual(attached.lives, original.lives)
        XCTAssertEqual(attached.sites.map(\.key), original.sites.map(\.key))
        XCTAssertEqual(attached.sites.map(\.canLoadCatalog), [true,true,true,false])
        var edited = try ConfigurationDocument(id: saved.id, name: "renamed", origin: origin, data: json)
        try edited.retainHomeBindings(from: restored)
        XCTAssertEqual(try edited.configuration(), attached)
        try edited.bindHuBan(URL(string: "https://custom.invalid"), key: "two")
        XCTAssertEqual(try edited.configuration().sites[1].huBanHome?.host, "custom.invalid")
    }

    func testQualifiedCSPDirectoryUsesOnlyDeclaredPublicHosts() async throws {
        let files = loader()
        let hosts = #"""
        {"csp_WexAiGuaZiGuard":{"home":"https://film.invalid/","login":"https://ignored.invalid"},
         "csp_AiQwMkvGuard":["https://web.invalid",null],
         "csp_AiNewHuBanGuard":{"baseUrl":"http://127.0.0.1/"},
         "csp_WexAppV7Guard":"https://ambiguous.invalid",
         "AppV7Dsx":{"defaultSite":"https://dsx.invalid/"},
         "csp_WexAiDuBoKuGuard":{"api":"https://not-home.invalid/"}}
        """#
        let directory = try await CatPawDirectory.resolve(entry) { url, _ in
            if url.path == "/hosts" { return Data(hosts.utf8) }
            return files[url.path] ?? Data()
        }
        XCTAssertEqual(Set(directory.homes.keys), ["guazi","qwmkv","appv7dashixiong"])
        let data = try directory.configurationData()
        let config = try SourceConfiguration.decode(data)
        XCTAssertEqual(config.sites.first { $0.catPawKind == .qwmkv }?.publicCSPHome?.host, "web.invalid")
        XCTAssertFalse(String(decoding: data, as: UTF8.self).contains("ignored.invalid"))
        let source = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"g","type":3,"api":"csp_WexAiGuaZiGuard"}]}"#.utf8))
        let endpoint = try CSPRouting.direct(XCTUnwrap(URL(string:"https://cat.invalid/spider/csp_WexAiGuaZiGuard/3")), type:4, name:"Site")
        XCTAssertEqual(CSPRouting.matches(sources: source.sites, targets: [endpoint]).count, 1)
    }

    func testBothChecksumsAndInvalidHosts() async throws {
        let files = loader()
        for broken in ["/cat/index.js","/entry"] {
            do {
                _ = try await CatPawDirectory.resolve(entry) { url, _ in
                    if url.path == broken { return Data("different".utf8) }
                    return files[url.path] ?? Data()
                }
                XCTFail("Accepted altered script")
            } catch { XCTAssertTrue(error.localizedDescription.contains("校验")) }
        }
        for address in ["http://10.0.0.5", "http://[::1]", "http://127.1", "http://localhost", "file:///tmp/x", "https://name:pass@test.invalid/"] {
            XCTAssertFalse(CatPawDirectory.external(try XCTUnwrap(URL(string: address))))
        }
    }

    func testSearchVerifiesCloudFoldersAndTwoEpisodeLines() async throws {
        let directory = try await directory()
        var config = try SourceConfiguration.decode(json)
        directory.apply(to: &config)
        let item = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"chart","vod_name":"Series"}"#.utf8))
        let repository = CatalogRepository(directoryReader: { request in
            guard let url = request.url else { throw SourceError.invalidURL }
            XCTAssertFalse(request.httpShouldHandleCookies)
            switch (url.host, url.path) {
            case ("bad.invalid", _): throw SourceError.httpStatus(403)
            case ("books.invalid","/index.php/vod/search.html"):
                XCTAssertEqual(url.query, "wd=Series")
                return Data(#"<div class="module-card-item"><a href="/index.php/vod/detail/id/52.html"><img alt="Series"></a></div>"#.utf8)
            case ("books.invalid","/index.php/vod/detail/id/52.html"):
                return Data(#"<h1>Series</h1><a href="https://pan.quark.cn/s/fixtureX">folder</a>"#.utf8)
            case ("film.invalid","/vodsearch/-------------.html"):
                XCTAssertEqual(url.query, "wd=Series")
                return Data(#"<div class="vod-item"><a href="/voddetail/42.html" title="Series"></a></div>"#.utf8)
            case ("film.invalid","/voddetail/42.html"):
                return Data("""
                    <h1>Series<span>更新第2集</span></h1>
                    <div class="source-pane"><a href="/vodplay/42-2-1.html">第01集</a>
                    <a href="/vodplay/42-2-2.html">第02集</a><a href="/vodplay/7-1-3.html">Other</a></div>
                    <div class="source-pane"><a href="https://other.invalid/vodplay/42-1-1.html">Foreign</a>
                    <a href="/vodplay/42-1-1.html">第01集</a></div>
                    """.utf8)
            case ("film.invalid","/vodplay/42-2-2.html"):
                return Data(#"<script>var player_aaaa={"flag":"play","encrypt":0,"trysee":0,"points":0,"id":"42","sid":2,"nid":2,"url":"https://media.invalid/current.m3u8","url_next":"https://media.invalid/next.m3u8"}</script>"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let results = try await CatalogSearch(repository: repository).search(sites: [config.sites[0],config.sites[2]], keyword: item.name, verifying: item)
        XCTAssertEqual(results.compactMap(\.failure), [])
        let folder = try XCTUnwrap(results.first { $0.site.key == "one" }?.videos.first)
        XCTAssertEqual(folder.cloudShares.first?.provider, .quark)
        XCTAssertNil(folder.firstFeature)
        let film = try XCTUnwrap(results.first { $0.site.key == "three" }?.videos.first)
        XCTAssertEqual(film.lines.map { $0.episodes.count }, [2,1])
        let second = try XCTUnwrap(film.lines.first?.episodes.last)
        let resource = try await PlaybackResolver(repository:repository).resolveResource(site: config.sites[2], episode: second, line: "线路 1")
        XCTAssertEqual(resource.url.absoluteString, "https://media.invalid/current.m3u8")
        XCTAssertFalse(resource.requiresWebParsing)
    }

    func testPathStyleEpisodeIdentity() throws {
        let page = try XCTUnwrap(URL(string: "https://film.invalid/index.php/vod/play/id/42/sid/2/nid/01.html"))
        XCTAssertEqual(CatPawPlayer.identity(page), [42,2,1])
        XCTAssertNil(CatPawPlayer.identity(try XCTUnwrap(URL(string: page.absoluteString + "?nid=3"))))
    }

    func testWexRequiresDeclaredHomeAndResolvesOnlyCurrentEpisode() async throws {
        let json = #"{"sites":[{"key":"a","name":"瓜子","type":3,"api":"csp_WexAiGuaZiGuard"},{"key":"b","name":"独播","type":3,"api":"csp_WexAiDuBoKuGuard","ext":{"home":"https://films.invalid/"}},{"key":"c","name":"师兄","type":3,"api":"csp_WexAppV7Guard","ext":{"config":"AppOnly"}}]}"#
        var config = try SourceConfiguration.decode(Data(json.utf8))
        XCTAssertTrue(config.sites[0].needsPlugin)
        XCTAssertTrue(config.sites[1].catPawHasEpisodes)
        XCTAssertTrue(config.sites[2].needsPlugin)
        let home = try XCTUnwrap(URL(string: "https://films.invalid/"))
        let directory = CatPawDirectory(homes: ["guazi":[home]], hasCharts: false, hasDrives: false)
        directory.apply(to: &config)
        let site = config.sites[0]
        XCTAssertTrue(site.catPawHasEpisodes)
        XCTAssertThrowsError(try CatPawPlayer.request(site, "https://unrelated.invalid/vodplay/42-1-1.html"))
        let repo = CatalogRepository(directoryReader: { req in
            guard let url = req.url, url.host == "films.invalid" else { throw SourceError.invalidURL }
            switch url.path {
            case "/vodsearch/-------------.html":
                return Data(#"<div class="stui-vodlist__box"><a href="/voddetail/42.html" title="Series"></a></div>"#.utf8)
            case "/voddetail/42.html":
                return Data(#"<h1>Series</h1><ul class="stui-content__playlist"><li><a href="/vodplay/42-1-1.html">第01集</a></li></ul>"#.utf8)
            case "/vodplay/42-1-1.html":
                return Data(#"<script>player_data={"flag":"play","id":42,"sid":1,"nid":1,"points":0,"trysee":0,"encrypt":0,"url":"/video/1.mp4"}</script>"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let page = try await repo.request(site: site, parameters: ["wd":"Series"])
        let detail = try await repo.detail(XCTUnwrap(page.videos.first), site: site)
        let first = try XCTUnwrap(detail.firstFeature)
        let playback = try await PlaybackResolver(repository: repo).resolveResource(site: site, episode: first.episode, line: first.line.name)
        XCTAssertEqual(playback.url.absoluteString, "https://films.invalid/video/1.mp4")
        XCTAssertFalse(playback.requiresWebParsing)
    }

    func testInlinePlayerInitializationAndQuotedDelimiters() throws {
        let page = try XCTUnwrap(URL(string: "https://catalog.invalid/vodplay/42-1-1.html"))
        let html = #"""
        <script>var player_meta={"flag":"preview"};
        var player_aaaa={"flag":"play","encrypt":0,"trysee":0,"points":0,"id":42,"sid":1,"nid":"01","meta":{"title":"a }; \"b\""},"url":"/media/current.m3u8"};
        startPlayer(player_aaaa);</script>
        """#
        let resolved = try CatPawPlayer.decode(Data(html.utf8), page: page)
        XCTAssertEqual(resolved.url.absoluteString, "https://catalog.invalid/media/current.m3u8")
        let plain = html.replacingOccurrences(of: "<script>", with: "<p>")
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(plain.utf8), page: page))
        let computed = html.replacingOccurrences(of: "};\nstartPlayer", with: "} + other;\nstartPlayer")
        XCTAssertThrowsError(try CatPawPlayer.decode(Data(computed.utf8), page: page))
    }

    func testRejectsPreviewPaidEncryptedAndWrongEpisode() throws {
        let url = URL(string:"https://catalog.invalid/vodplay/42-1-1.html")!
        for fields in ["1,0,0,1","0,1,0,1","0,0,1,1","0,0,0,2"] {
            let a = fields.split(separator: ",")
            let raw = #"<script>var player_aaaa={"flag":"play","encrypt":\#(a[0]),"trysee":\#(a[1]),"points":\#(a[2]),"id":42,"sid":1,"nid":\#(a[3]),"url":"https://media.invalid/test.mp4"}</script>"#
            XCTAssertThrowsError(try CatPawPlayer.decode(Data(raw.utf8), page: url))
        }
    }

    func testSearchMarkupVariants() throws {
        let home = URL(string:"https://catalog.invalid/")!
        for (kind, path) in [(CatPawSite.wogg,"/vodsearch/Series----------1---.html"),(.duoduo,"/index.php/vod/search/page/1/wd/Series.html"),(.jutou,"/search/")] {
            let catalog = HuBanCatalog(home: home, kind: kind)
            let p = ["wd":"Series"]
            let target = try XCTUnwrap(catalog.request(p).url)
            XCTAssertEqual(URLComponents(url: target, resolvingAgainstBaseURL: true)?.percentEncodedPath, path)
            let html = kind == .jutou
                ? #"<a href="/ju/9.html">【国剧】Series.全集</a>"#
                : #"<div class="module-search-item"><div class="video-info-header"><a title="Series" href="/voddetail/9.html">HD</a></div></div>"#
            XCTAssertEqual(try catalog.decode(Data(html.utf8), parameters: p).videos.first?.name, "Series")
        }
    }

    func testRelativeSpiderFromFlatSitesRunsThroughPlay() async throws {
        let origin = try XCTUnwrap(URL(string: "https://library.invalid/config"))
        let raw = #"{"sites":[{"key":"films","type":3,"api":"/spider/films/3"},{"key":"other","api":"./spider/shows/3"},{"key":"foreign","type":3,"api":"//elsewhere.invalid/spider/films/3"},{"key":"jar","type":3,"api":"csp_OnlyJar"},{"key":"t4","type":3,"api":"/t4"}]}"#
        let prepared = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let sites = try SourceConfiguration.decode(prepared.data, baseURL: origin).sites
        XCTAssertEqual(sites.map(\.isCatPawServer), [true, true, false, false, false])
        XCTAssertFalse(sites[2].canLoadCatalog)
        XCTAssertTrue(sites[3].needsPlugin)
        XCTAssertEqual(sites[4].type, 4)
        let repo = CatalogRepository(directoryReader: { req in
            XCTAssertEqual(req.url?.host, "library.invalid")
            XCTAssertEqual(req.httpMethod, "POST")
            XCTAssertFalse(req.httpShouldHandleCookies)
            switch req.url?.path {
            case "/spider/films/3/init": return Data("{}".utf8)
            case "/spider/films/3/search":
                return Data(#"{"list":[{"vod_id":"42","vod_name":"Series"}]}"#.utf8)
            case "/spider/films/3/detail":
                return Data(#"{"data":{"list":[{"vod_name":"Series","vod_play_from":"HD","vod_play_url":"01$ep1"}]}}"#.utf8)
            case "/spider/films/3/play":
                let body = try JSONDecoder().decode([String:JSONValue].self, from: XCTUnwrap(req.httpBody))
                XCTAssertEqual(body, ["id":.string("ep1"), "flag":.string("HD"), "vipFlags":.array([])])
                return Data(#"{"parse":0,"url":"","data":{"url":"https://media.invalid/current.m3u8"}}"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let results = try await repo.request(site: sites[0], parameters: ["wd":"Series"])
        let detail = try await repo.detail(XCTUnwrap(results.videos.first), site: sites[0])
        let choice = try XCTUnwrap(detail.firstFeature)
        let media = try await PlaybackResolver(repository: repo).resolveResource(site: sites[0], episode: choice.episode, line: choice.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://media.invalid/current.m3u8")
        let conflicting = Data(#"{"data":{"list":[{"vodId":77,"vod_name":"Series"}]}}"#.utf8)
        XCTAssertEqual(try CatPawAPI.response(conflicting, parameters: ["ids":"42"]), conflicting)
    }

    func testDriveCatalogKeepsMixedEpisodeLinesAndShares() async throws {
        let raw = #"{"sites":[{"key":"drive","type":3,"api":"csp_AiNewHuBanGuard","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let repo = CatalogRepository(directoryReader: { req in
            switch req.url?.path {
            case "/voddetail/42.html":
                return Data("""
                <h1>Movie</h1><div>
                <a href="/play/42-2-2.html">02</a><a href="/vodplay/42-1-1.html">01</a>
                <a href="/play/42-2-1.html">01</a><a href="/vodplay/42-2-2.html">duplicate</a>
                <a href="/play/41-2-1.html">wrong</a><a href="https://elsewhere.invalid/play/42-2-3.html">foreign</a>
                <a href="https://pan.quark.cn/s/demo123">drive</a></div>
                """.utf8)
            case "/play/42-2-1.html":
                return Data(#"<script>player_info={"flag":"play","id":42,"sid":2,"nid":1,"points":0,"trysee":0,"encrypt":0,"url":"https%3A%2F%2Fmedia.invalid%2Fmovie.mp4%3Fx%3Da%252Fb"}</script>"#.utf8)
            case "/vodplay/42-1-1.html":
                return Data(#"<script>player_info={"flag":"play","id":42,"sid":1,"nid":1,"points":0,"trysee":0,"encrypt":0,"url":"https://115.com/s/demo456"}</script>"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let result = try await repo.request(site: site, parameters: ["ids":"https://catalog.invalid/voddetail/42.html"])
        let item = try XCTUnwrap(result.videos.first)
        XCTAssertEqual(item.lines.map { $0.episodes.count }, [2,1,1])
        XCTAssertEqual(item.cloudShares.map(\.provider), [.quark])
        let first = try XCTUnwrap(item.firstFeature)
        let resolver = PlaybackResolver(repository: repo)
        let media = try await resolver.resolveResource(site: site, episode: first.episode, line: first.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://media.invalid/movie.mp4?x=a%2Fb")
        let second = try XCTUnwrap(item.lines.dropFirst().first)
        do {
            _ = try await resolver.resolveResource(site: site, episode: XCTUnwrap(second.episodes.first), line: second.name)
            XCTFail("Drive folder sent to player")
        } catch let request as DrivePlaybackRequest {
            XCTAssertEqual(request.share.provider, .drive115)
        }
    }

    func testCatPawServerSameOriginAndFilterBody() throws {
        let origin = URL(string:"https://library.invalid/config")!
        let input = Data(#"{"video":{"sites":[{"key":"nodejs_test","type":3,"name":"CatTV","api":"/spider/test/3"},{"key":"bad","type":3,"api":"https://elsewhere.invalid/spider/else/3"}]}}"#.utf8)
        let config = try SourceConfiguration.decode(ConfigurationImport.prepare(input, origin: origin).data, baseURL: origin)
        XCTAssertEqual(config.sites.map(\.key), ["nodejs_test"])
        let site = try XCTUnwrap(config.sites.first)
        XCTAssertTrue(site.isCatPawServer)
        let query = CatalogQuery(category: "tv", page: 2, filters: ["year":"2026"])
        let request = try CatPawAPI.request(site: site, parameters: query.parameters(type:site.type))
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/spider/test/3/category")
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(request.httpBody)) as? [String: Any])
        XCTAssertEqual(body["page"] as? Int, 2)
        XCTAssertEqual((body["filters"] as? [String: String])?["year"], "2026")
        let play = try CatPawAPI.request(site: site, parameters: ["play":"episode&1","flag":"line"])
        XCTAssertEqual(play.url?.path, "/spider/test/3/play")
        let playBody = try JSONDecoder().decode([String: JSONValue].self, from: XCTUnwrap(play.httpBody))
        XCTAssertEqual(playBody, ["flag":.string("line"), "id":.string("episode&1"), "vipFlags":.array([])])
    }
}
