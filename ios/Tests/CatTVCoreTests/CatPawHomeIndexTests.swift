import XCTest
@testable import CatTVCore

final class CatPawHomeIndexTests: XCTestCase {
    func testDeclaredOrderIncludesActionsAndUnavailableRowsWithoutCountingFallbacks() throws {
        let extra = try XCTUnwrap(URL(string: "https://extra.invalid/"))
        var directory = CatPawDirectory(homes: ["muou": [extra]], hasCharts: true, hasDrives: true)
        let leading: [CatPawManifest.Entry] = [
            .init(key: "douban", name: "豆瓣|首页", isIndexSource: true),
            .init(key: "date", name: "日期", searchable: false),
            .init(key: "baseset", name: "配置|中心", searchable: false),
            .init(key: "mypan", name: "我的|网盘", searchable: false)
        ]
        let rows = (0..<93).reversed().map { CatPawManifest.Entry(key: "row\($0)", name: "栏目\($0)") }
        directory.manifest = leading + rows
        let sites = try SourceConfiguration.decode(directory.configurationData()).sites
        let index = CatPawHomeIndex(sites: sites)
        XCTAssertEqual(index.homes.map(\.name), (leading + rows).map(\.name))
        XCTAssertEqual(index.homes.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(index.modules.map(\.key), ["catpaw.muou"])
        XCTAssertFalse(try XCTUnwrap(index.homes.last).canLoadCatalog)
    }

    func testLegacyDirectoryAndUnmarkedHTTPRemainAccessibleSeparatelyFromPython() throws {
        let sites = try SourceConfiguration.decode(Data(#"""
        {"sites":[
            {"key":"drive","name":"配置中心","type":3,"api":"csp_PanConfigGuard","searchable":0},
            {"key":"python","name":"本地脚本","type":3,"api":"example.py"},
            {"key":"cat","name":"来源","type":4,"api":"https://site.invalid/spider/movie/3","ext":{"format":"catpaw-http"}},
            {"key":"other","name":"其他","type":1,"api":"https://other.invalid/api"}
        ]}
        """#.utf8))
        let index = CatPawHomeIndex(sites: sites.sites)
        XCTAssertEqual(index.homes.map(\.key), ["drive", "cat"])
        XCTAssertEqual(index.modules.map(\.key), ["python", "other"])
    }

    func testSearchByPinyinInitialsAndOriginalTitleAcrossDelimiters() throws {
        var directory = CatPawDirectory(homes: [:], hasCharts: false, hasDrives: true)
        directory.manifest = [.init(key: "baseset", name: "配置|中心"), .init(key: "wogg", name: "玩偶｜4K")]
        let index = CatPawHomeIndex(sites: try SourceConfiguration.decode(directory.configurationData()).sites)
        let settings = try XCTUnwrap(index.homes.first)
        for word in ["配置中心", "配置 | 中心", "PZzX", "pèi zhì zhōng xīn", "peizhizhongxin", "panconfig", "  "] {
            XCTAssertTrue(index.matches(settings, query: word), word)
        }
        let video = try XCTUnwrap(index.homes.last)
        for word in ["玩偶4k", "wanou", "WO4K", "ｗｏ４ｋ"] {
            XCTAssertTrue(index.matches(video, query: word), word)
        }
        XCTAssertFalse(index.matches(video, query: "配置"))
    }

    func testURLSearchOnlyIndexesHost() throws {
        let site = try JSONDecoder().decode(SourceSite.self, from: Data(#"""
        {"key":"id","name":"示例","type":1,"api":"https://user:pass@catalog.invalid/secret?token=private#fragment",
         "header":{"Cookie":"session"},"ext":"argument"}
        """#.utf8))
        let index = CatPawHomeIndex(sites: [site])
        XCTAssertTrue(index.matches(site, query: "CATALOG.invalid"))
        for secret in ["user", "pass", "secret", "private", "fragment", "session", "argument"] {
            XCTAssertFalse(index.matches(site, query: secret), secret)
        }
    }
}
