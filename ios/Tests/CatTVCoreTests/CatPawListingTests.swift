import XCTest
@testable import CatTVCore

final class CatPawListingTests: XCTestCase {
    func testSeparateDeclaredKeysSharingAnAdapterKeepTheirOwnVisibility() throws {
        let home = try XCTUnwrap(URL(string: "https://catalog.invalid/"))
        var directory = CatPawDirectory(homes: ["pianku":[home]], hasCharts: false, hasDrives: false)
        directory.manifest = [
            .init(key: "pianku", name: "Hidden", isHidden: true),
            .init(key: "panku", name: "Visible"),
            .init(key: "baseset", name: "Settings"),
            .init(key: "panconfig", name: "Same settings")
        ]
        let sites = try SourceConfiguration.decode(directory.configurationData()).sites
        XCTAssertEqual(sites.map(\.key), ["catpaw.pianku", "catpaw.module.panku", "catpaw.panconfig"])
        XCTAssertEqual(sites.filter { !$0.isHidden }.map(\.name), ["Visible", "Settings"])
        XCTAssertEqual(sites[1].catPawHomes, [home])
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.configuration])
    }

    func testScriptChecksumToSavedConfigDoesNotTruncateAtNativeModules() async throws {
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/index.js.md5"))
        let functions = (0..<103).map { i in
            "function f\(i)(){return {meta:{key:'row\(i)',name:'Site \(i)',type:3}}}"
        }.joined(separator: "\n")
        let calls = (0..<103).reversed().map { "f\($0)()" }.joined(separator: ",")
        let bytes = Data(("'/config'; '/spider/'; " + functions + "\nfunction sites(){return [" + calls + "]}").utf8)
        let directory = try await CatPawDirectory.resolve(origin, input: Data(CatPawDirectory.digest(bytes).utf8)) { url, _ in
            XCTAssertEqual(url.path, "/index.js")
            return bytes
        }
        let config = try ConfigurationDocument(name: "Saved", origin: origin, data: directory.configurationData())
        let restored = try JSONDecoder().decode(ConfigurationDocument.self, from: JSONEncoder().encode(config))
        let sites = try restored.configuration().sites
        XCTAssertEqual(sites.map(\.key), (0..<103).reversed().map { "catpaw.row\($0)" })
        XCTAssertTrue(sites.allSatisfy(\.isFocusedSource))
        XCTAssertFalse(sites.contains(where: \.canLoadCatalog))
        XCTAssertFalse(sites.contains(where: \.canFindEpisodes))
    }

    func testRegistrationOrderNativeActionsAndStableKeys() throws {
        let home = try XCTUnwrap(URL(string: "https://catalog.invalid/"))
        var directory = CatPawDirectory(homes: ["guazi": [home]], hasCharts: true, hasDrives: true)
        directory.manifest = [
            .init(key: "push", name: "投送", type: 4),
            .init(key: "douban", name: "榜单", isIndexSource: true),
            .init(key: "baseset", name: "配置中心"),
            .init(key: "GuaZi", name: "影片", searchable: false),
            .init(key: "missing", name: "独立模块", isHidden: true),
            .init(key: "mypan", name: "个人文件"),
            .init(key: "huya", name: "直播"),
            .init(key: "biliys", name: "番剧")
        ]
        let restored = try JSONDecoder().decode(CatPawDirectory.self, from: JSONEncoder().encode(directory))
        let data = try restored.configurationData()
        let sites = try SourceConfiguration.decode(data).sites
        XCTAssertEqual(sites.map(\.key), ["catpaw.push", "catpaw.douban", "catpaw.panconfig", "catpaw.guazi",
                                         "catpaw.missing", "catpaw.mypan", "catpaw.huya", "catpaw.biliys"])
        XCTAssertTrue(sites.allSatisfy(\.isFocusedSource))
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(sites.first?.localAction, .personal)
        let movie = try XCTUnwrap(sites.first { $0.name == "影片" })
        XCTAssertEqual(movie.catPawHomes, [home])
        XCTAssertTrue(movie.canLoadCatalog)
        XCTAssertFalse(movie.canFindEpisodes)
        let unavailable = try XCTUnwrap(sites.first { $0.isHidden })
        XCTAssertTrue(unavailable.needsPlugin)
        XCTAssertFalse(unavailable.canLoadCatalog)
        XCTAssertFalse(unavailable.canFindEpisodes)
        XCTAssertTrue(unavailable.headers.isEmpty)
        XCTAssertNil(unavailable.ext)
        XCTAssertEqual(sites.compactMap(\.platform), [.huya, .series])
        XCTAssertEqual(sites.filter(\.canFindEpisodes).map(\.key), ["catpaw.biliys"])
    }

    func testVerifiedCollectorKeepsSavedKeyAndCannotReplaceDrivePanel() throws {
        let url = try XCTUnwrap(URL(string: "https://catalog.invalid/api.php/provide/vod/"))
        var directory = CatPawDirectory(homes: [:], hasCharts: false, hasDrives: true, feeds: [url])
        directory.manifest = [.init(key: "baseset", name: "设置"), .init(key: "cartoons", name: "动漫")]
        directory.feedBindings = ["cartoons": url, "baseset": url]
        let sites = try SourceConfiguration.decode(directory.configurationData()).sites
        XCTAssertEqual(sites.first?.drivePanel, .configuration)
        XCTAssertEqual(sites.filter(\.isDirectoryFeed).map(\.name), ["动漫"])
        XCTAssertEqual(sites.filter(\.canFindEpisodes).map(\.key), ["catpaw.feed.catalog.invalid"])
    }

    func testMultipleHomeDocumentsContributeAndOldestMirrorWins() async throws {
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/index.js"))
        let script = #"""
        ["/config","/spider/","https://a.invalid/ioswex.txt","https://b.invalid/ioswex.txt"]
        """#
        let directory = try await CatPawDirectory.resolve(origin, input: Data(script.utf8)) { url, _ in
            if url.path == "/ioswex.txt" { return Data(#"{"siteurl":"./homes"}"#.utf8) }
            if url.host == "a.invalid" { return Data(#"{"guazi":"https://first.invalid/"}"#.utf8) }
            return Data(#"{"guazi":"https://mirror.invalid/","pianku":"https://second.invalid/"}"#.utf8)
        }
        XCTAssertEqual(directory.homes["guazi"]?.compactMap(\.host), ["first.invalid", "mirror.invalid"])
        XCTAssertEqual(directory.homes["pianku"]?.first?.host, "second.invalid")
    }

    func testDeclaredModuleCanBindToUniqueAuthorizedEndpointWithoutBecomingAJar() throws {
        var directory = CatPawDirectory(homes: [:], hasCharts: false, hasDrives: false)
        directory.manifest = [.init(key: "Cartoons", name: "动漫"), .init(key: "学习.01", name: "课堂")]
        var doc = try ConfigurationDocument(name: "Cat", origin: URL(string: "https://list.invalid/index.js"),
                                            data: directory.configurationData())
        let source = try XCTUnwrap(doc.originalCSP().first)
        XCTAssertEqual(try doc.originalCSP().map(\.key), ["catpaw.Cartoons", "catpaw.学习.01"])
        XCTAssertFalse(source.isCSP)
        XCTAssertTrue(source.isCatPawModule)
        let target = try CSPRouting.direct(XCTUnwrap(URL(string: "https://service.invalid/spider/cartoons/3")),
                                           type: 4, name: "Catalog")
        let matches = CSPRouting.matches(sources: [source], targets: [target])
        XCTAssertEqual(matches.count, 1)
        XCTAssertTrue(CSPRouting.matches(sources: [source], targets: [target, target]).isEmpty)
        try doc.bindCSP(matches)
        let bound = try XCTUnwrap(doc.configuration().sites.first)
        XCTAssertEqual(bound.api, target.api)
        XCTAssertEqual(bound.key, source.key)
        XCTAssertTrue(bound.canFindEpisodes)
        XCTAssertTrue(bound.isCatPawServer)
        doc.resetCSP()
        XCTAssertFalse(try XCTUnwrap(doc.configuration().sites.first).canLoadCatalog)
    }
}
