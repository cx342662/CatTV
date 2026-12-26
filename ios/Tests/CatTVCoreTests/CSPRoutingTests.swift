import XCTest
@testable import CatTVCore

final class CSPRoutingTests: XCTestCase {
    private func plugin(_ api: String, key: String = "local", name: String = "Local") throws -> SourceSite {
        let row: [String: Any] = ["api":api,"type":3,"key":key,"name":name]
        return try JSONDecoder().decode(SourceSite.self, from: JSONSerialization.data(withJSONObject: row))
    }

    private func target(_ module: String, key: String = "service") throws -> SourceSite {
        let url = try XCTUnwrap(URL(string: "https://library.invalid/spider/" + module + "/3"))
        var entry = try CSPRouting.direct(url, type: 1, name: "Service")
        entry.key = key
        return entry
    }

    func testAppV7ConfigIsolatesModulesEvenWithIdenticalDisplayNames() throws {
        let codes = ["AppV7Dsx","AppV7Fz","AppV7Zjdr","AppV7Xyz","AppV7Mtq","AppV7Xhr"]
        let modules = ["appv7dashixiong","appv7fenzhu","appv7zhuijudaren","appv7xiaoyouzi","appv7mengtaiqi","appv7xiaohuangren"]
        var sources = [SourceSite]()
        var targets = [SourceSite]()
        for (index, code) in codes.enumerated() {
            var source = try plugin("csp_WexAppV7Guard", key: "s\(index)", name: "师兄")
            source.ext = .object(["config":.string(code)])
            XCTAssertTrue(source.needsPlugin)
            XCTAssertEqual(source.moduleKey, modules[index])
            sources.append(source)
            targets.append(try target(code, key: "t\(index)"))
        }
        let matches = CSPRouting.matches(sources: sources, targets: Array(targets.reversed()))
        XCTAssertEqual(matches.map { $0.target.moduleKey ?? "" }, modules)
        var local = try SourceConfiguration.decode(JSONEncoder().encode(["sites":sources]))
        let home = try XCTUnwrap(URL(string: "https://catalog.invalid/"))
        CatPawDirectory(homes: [modules[1]: [home]], hasCharts: false, hasDrives: false).apply(to: &local)
        XCTAssertEqual(local.sites[1].moduleKey, modules[1])
        XCTAssertEqual(local.sites[1].catPawHomes, [home])
        XCTAssertTrue(local.sites[0].needsPlugin)
        var unknown = sources[0]
        unknown.ext = .object(["config":.string("AppV7Unknown")])
        XCTAssertTrue(CSPRouting.matches(sources: [unknown], targets: targets).isEmpty)
        var wrong = targets[1]
        wrong.key = sources[0].key
        wrong.name = sources[0].name
        XCTAssertTrue(CSPRouting.matches(sources: [sources[0]], targets: [wrong]).isEmpty)
    }

    func testSavedRouteMatchesOnlyCorrespondingProviderAndPreservesSubscription() throws {
        let source = try plugin("csp_WexAiGuaZiGuard", key: "gua", name: "瓜子")
        let doc = try ConfigurationDocument(name: "Original", origin: nil, data: JSONEncoder().encode(["sites":[source]]))
        var collection = ConfigurationCollection()
        try collection.upsert(doc)
        XCTAssertTrue(collection.savedEndpoints(for: source).isEmpty)
        let remote = try target("guazi")
        let service = try ConfigurationDocument(name: "Service", origin: nil, data: JSONEncoder().encode(["sites":[remote]]))
        try collection.upsert(service)
        try collection.activate(doc.id)
        let options = collection.savedEndpoints(for: source)
        XCTAssertEqual(options.count, 1)
        let option = try XCTUnwrap(options.first)
        XCTAssertEqual(option.document.id, service.id)
        var updated = doc
        try updated.bindCSP([option.match])
        XCTAssertEqual(try updated.configuration().sites.first?.api, remote.api)
        XCTAssertEqual(updated.data, doc.data)
        XCTAssertEqual(collection.active, doc)
    }

    func testAllClassNamesBindRestoreAndKeepLocalSearchScope() throws {
        var plugins = [SourceSite]()
        var servers = [SourceSite]()
        for i in 0..<98 {
            let key = "site-\(i)"
            var plugin = try self.plugin("csp_Fixture\(i)Guard", key: key, name: key)
            plugin.searchable = .number(i == 0 ? 0 : 1)
            plugins.append(plugin)
            var server = try target("remote\(i)", key: key)
            server.name = key
            servers.append(server)
        }
        let data = try JSONEncoder().encode(["sites":plugins])
        var document = try ConfigurationDocument(name:"Local", origin:nil, data:data)
        let matches = CSPRouting.matches(sources: try document.originalCSP(), targets: Array(servers.reversed()))
        XCTAssertEqual(matches.count, 98)
        try document.bindCSP(matches)
        var stored = try JSONDecoder().decode(ConfigurationDocument.self, from: JSONEncoder().encode(document))
        let routed = try stored.configuration().sites
        XCTAssertEqual(routed.map(\.key), plugins.map(\.key))
        XCTAssertEqual(routed.map(\.api), servers.map(\.api))
        XCTAssertTrue(routed.allSatisfy(\.isCatPawServer))
        XCTAssertFalse(routed[0].permitsSearch)
        XCTAssertTrue(routed[1].permitsSearch)
        XCTAssertEqual(stored.data, data)
        try stored.bindCSP(plugins[0], to: nil)
        XCTAssertTrue(try stored.configuration().sites[0].needsPlugin)
        XCTAssertNotNil(stored.boundEndpoint(for: plugins[1]))
        stored.resetCSP()
        XCTAssertEqual(try stored.configuration().sites.filter(\.needsPlugin).count, 98)
    }

    func testAliasesMustBeUniqueAndCannotReuseStaleSelection() throws {
        let local = try plugin("csp_AiNewHuBanGuard")
        let service = try target("huban")
        let second = try target("huban", key:"second")
        let another = try plugin("csp_HuBan", key:"other")
        XCTAssertTrue(CSPRouting.matches(sources:[local], targets:[service,second]).isEmpty)
        XCTAssertTrue(CSPRouting.matches(sources:[local,another], targets:[service]).isEmpty)
        XCTAssertTrue(CSPRouting.matches(sources:[local], targets:[try target("huban-2")]).isEmpty)
        XCTAssertEqual(CSPRouting.matches(sources:[local], targets:[service]).count, 1)
        let app = try plugin("csp_WexAppV7Guard", name:"师兄｜秒播")
        XCTAssertEqual(CSPRouting.matches(sources:[app], targets:[try target("appv7dashixiong")]).count, 1)
        let data = try JSONEncoder().encode(["sites":[local]])
        var original = try ConfigurationDocument(name:"Local", origin:nil, data:data)
        try original.bindCSP(local, to:service)
        let data2 = try JSONEncoder().encode(["sites":[try plugin("csp_ChangedGuard")]])
        var changed = try ConfigurationDocument(id:original.id, name:"Renamed", origin:nil, data:data2)
        try changed.retainHomeBindings(from: original)
        XCTAssertTrue(try changed.configuration().sites[0].needsPlugin)
        XCTAssertThrowsError(try changed.bindCSP(local, to:service))
        XCTAssertThrowsError(try changed.bindCSP(another, to:local))
    }

    func testDeclaredEndpointIsUsableButPreservesOriginalClass() throws {
        let bytes = Data(#"{"sites":[{"key":"a","name":"A","type":3,"api":"csp_Example","ext":{"api":"/spider/films/3"},"header":{"X-Private":"private"}}]}"#.utf8)
        let doc = try ConfigurationDocument(name:"Local", origin:URL(string:"https://feed.invalid/config"), data:bytes)
        let site = try XCTUnwrap(doc.configuration().sites.first)
        XCTAssertTrue(site.isCatPawServer)
        XCTAssertEqual(site.api, "https://feed.invalid/spider/films/3")
        XCTAssertTrue(site.headers.isEmpty)
        XCTAssertEqual(try doc.originalCSP().first?.api, "csp_Example")
        for raw in ["file:///tmp/example","https://user@example.invalid/api","https://site.invalid/run.jar","https://site.invalid/entry.js.md5"] {
            XCTAssertThrowsError(try CSPRouting.direct(XCTUnwrap(URL(string:raw)), type:1, name:"Example"))
        }
    }

    func testForumCatalogLimitsDetailToFirstPostAndSameOrigin() throws {
        let home = try XCTUnwrap(URL(string:"https://example.invalid/"))
        let forum = HuBanCatalog(home:home, kind:.pan123ziyuan)
        let search = try forum.request(["wd":"Series"])
        XCTAssertEqual(search.url?.query, "search-Series-1.htm")
        let cards = Data(#"<a href="?thread-1.htm"><span>Series</span>（2026）+24集</a><a href="https://other.invalid/?thread-8.htm">Wrong</a>"#.utf8)
        let result = try forum.decode(cards, parameters:["wd":"Series"])
        XCTAssertEqual(result.videos.count, 1)
        let id = try XCTUnwrap(result.videos.first?.id)
        XCTAssertEqual(try forum.request(["ids":id]).url?.query,"thread-1.htm")
        XCTAssertThrowsError(try forum.request(["ids":id + "&other=true"]))
        let html = Data(#"<h1>Series</h1><div class="message" isfirst="1"><a href="https://www.123684.com/s/AAA-1">Open</a></div><div class="message"><a href="https://pan.quark.cn/s/ignored">Comment</a></div>"#.utf8)
        let page = try forum.decode(html,parameters:["ids":id])
        XCTAssertEqual(page.videos.first?.cloudShares.map(\.provider),[.pan123])
        let other = HuBanCatalog(home:home,kind:.leijing)
        let post = Data(#"<h1>Test</h1><div class="topicContent">https://cloud.189.cn/web/share?code=ABC123</div>"#.utf8)
        let details = try other.decode(post,parameters:["ids":"thread?topicId=15"])
        XCTAssertEqual(details.videos.first?.cloudShares.first?.url.path,"/t/ABC123")
        XCTAssertNil(CloudShare("https://cloud.189.cn/web/share?code=ABC&code=DEF"))
        XCTAssertNil(CloudShare("https://www.123684.com.other.invalid/s/AAA-1"))
        XCTAssertNil(CloudShare("https://pan.quark.cn/t/AAA"))
    }

    func testWebEntryIsNotCountedAsPlayable() throws {
        let url = try XCTUnwrap(URL(string:"https://example.invalid/"))
        let directory = CatPawDirectory(homes:["guanying":[url],"pan123ziyuan":[url]], hasCharts:false, hasDrives:false)
        var config = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"a","type":3,"api":"csp_AiNewGuanYingGuard"},{"key":"b","type":3,"api":"csp_AiPan1MeGuard"}]}"#.utf8))
        directory.apply(to:&config)
        XCTAssertEqual(config.sites.first?.publicCSPHome, url)
        XCTAssertTrue(config.sites[0].needsPlugin)
        XCTAssertFalse(config.sites[0].canLoadCatalog)
        XCTAssertTrue(config.sites[1].canLoadCatalog)
    }

    func testSameSubscriptionQiWeiUsesOnlyUniqueDeclaredModule() throws {
        let origin = try XCTUnwrap(URL(string: "https://catalog.invalid/config"))
        func resolved(_ endpoints: [String]) throws -> SourceSite {
            let rows = endpoints.enumerated().map { index, url in
                ["key": "endpoint-\(index)", "type": "4", "api": url]
            }
            let plugin = ["key":"q","name":"七味","type":"3","api":"csp_AiNewQiWeiGuard"]
            let bytes = try JSONSerialization.data(withJSONObject: ["sites": [plugin] + rows])
            let document = try ConfigurationDocument(name: "CSP", origin: origin, data: bytes)
            let result = try XCTUnwrap(document.configuration().sites.first)
            XCTAssertEqual(document.data, bytes)
            XCTAssertEqual(result.key, "q")
            return result
        }
        let module = try resolved(["/spider/qwmkv/3"])
        XCTAssertTrue(module.isCatPawServer)
        XCTAssertEqual(try CatPawAPI.request(site: module, parameters: ["play":"e1"]).url?.path, "/spider/qwmkv/3/play")
        XCTAssertTrue(try resolved(["/spider/qwmkv/3", "/other/spider/qiwei/3"]).needsPlugin)
        XCTAssertTrue(try resolved(["https://elsewhere.invalid/spider/qwmkv/3"]).needsPlugin)
        XCTAssertTrue(try resolved(["/spider/other/3"]).needsPlugin)
        XCTAssertTrue(try resolved([]).needsPlugin)
    }

    func testCSPStringExtensionMustMatchClassAndOrigin() throws {
        let raw = #"{"sites":[{"key":"a","type":3,"api":"csp_AiNewQiWeiGuard","ext":"/spider/qwmkv/3"},{"key":"b","type":3,"api":"csp_AiNewQiWeiGuard","ext":"/spider/huban/3"},{"key":"c","type":3,"api":"csp_AiNewQiWeiGuard","ext":"https://foreign.invalid/spider/qwmkv/3"},{"key":"d","type":3,"api":"csp_AiQwMkvGuard","ext":{"baseURL":"/spider/qiwei/3"}}]}"#
        let sites = try SourceConfiguration.decode(Data(raw.utf8), baseURL: URL(string:"https://catalog.invalid/config")).sites
        XCTAssertEqual(sites.map(\.isCatPawServer), [true, false, false, true])
    }

    func testUserSelectedPublicClipStaysOnProviderAndDropsPageQuery() throws {
        let home = try XCTUnwrap(URL(string: "https://films.invalid/"))
        let page = try XCTUnwrap(URL(string: "https://films.invalid/play?id=private"))
        let clip = try XCTUnwrap(URL(string: "https://films.invalid/movie.m3u8?sig=a%2Fb"))
        let resource = try XCTUnwrap(StaticMedia.publicLink(clip, page: page, home: home))
        XCTAssertEqual(resource.url.absoluteString, clip.absoluteString)
        XCTAssertEqual(resource.referer, "https://films.invalid/play")
        XCTAssertNil(resource.cookie)
        for raw in ["https://films.invalid/watch.html", "https://other.invalid/movie.mp4",
                    "http://127.0.0.1/movie.mp4", "https://name@films.invalid/film.mp4"] {
            XCTAssertNil(StaticMedia.publicLink(try XCTUnwrap(URL(string: raw)), page: page, home: home))
        }
    }
}
