import XCTest
@testable import CatTVCore

final class CatPawServiceTests: XCTestCase {
    private func imported(_ json: String) throws -> [SourceSite] {
        let origin = try XCTUnwrap(URL(string: "https://catalog.invalid/config"))
        let data = try ConfigurationImport.prepare(Data(json.utf8), origin: origin).data
        return try SourceConfiguration.decode(data, baseURL: origin).sites
    }

    private func body(_ request: URLRequest) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: XCTUnwrap(request.httpBody)) as? [String: Any])
    }

    func testNestedVideoTakesPrecedenceAndRetainsOrderAndIndexSources() throws {
        let rows = try imported(#"""
        {"sites":[{"key":"old","type":1,"api":"/old"}],"video":{"sites":[
          {"key":"a","api":"/spider/first/3"},
          null, 17, {"key":"bad"},
          {"key":"rank","name":"Chart","api":"/spider/custom.chart/v2","indexs":"1"},
          {"key":" a ","api":"/spider/last/3","hide":1},
          {"key":"json","type":1,"api":"/api.php/provide/vod/"},
          {"key":"files","api":"/spider/mypan/3","indexs":true,"headers":{"Cookie":"test=fixture"}},
          {"key":"settings","api":"/spider/baseset/3","searchable":0},
          {"key":"movie","api":"/spider/movie"}
        ]}}
        """#)
        XCTAssertEqual(rows.map(\.key), ["a","rank","json","files","settings","movie"])
        XCTAssertEqual(rows.filter(\.isHidden).map(\.key), ["a"])
        XCTAssertEqual(rows.filter(\.isIndexSource).map(\.key), ["rank"])
        XCTAssertTrue(rows.allSatisfy(\.isCatPawDeclared))
        XCTAssertEqual(rows.filter(\.isCatPawServer).map(\.key), ["a","rank","settings","movie"])
        XCTAssertEqual(rows.first?.api, "https://catalog.invalid/spider/last/3")
        let chart = try XCTUnwrap(rows.first { $0.key == "rank" })
        XCTAssertTrue(chart.isCatPawCatalog)
        XCTAssertEqual(try CatPawAPI.request(site: chart, parameters: [:]).url?.path, "/spider/custom.chart/v2/home")
        let files = try XCTUnwrap(rows.first { $0.key == "files" })
        XCTAssertEqual(files.drivePanel, .files)
        XCTAssertTrue(files.headers.isEmpty)
        XCTAssertNil(files.ext)
        XCTAssertEqual(rows.first { $0.key == "settings" }?.permitsSearch, false)
        XCTAssertEqual(rows.first { $0.key == "json" }?.type, 1)
        let restored = try JSONDecoder().decode([SourceSite].self, from: JSONEncoder().encode(rows))
        XCTAssertEqual(restored, rows)
    }

    func testWrappedRowsCannotExtendTheServiceOriginOrBecomeScripts() throws {
        let rows = try imported(#"""
        {"sites":[],"data":{"video":{"sites":[
          {"key":"good","api":"/spider/films/3"},
          {"key":"foreign","api":"//elsewhere.invalid/spider/other/3"},
          {"key":"port","api":"https://catalog.invalid:444/spider/other/3"},
          {"key":"user","api":"https://a@catalog.invalid/spider/other/3"},
          {"key":"escape","api":"/spider/bad/../other/3"},
          {"key":"encoded","api":"/spider/bad/%2e%2e/other/3"},
          {"key":"script","type":4,"api":"/spider/test.js"},
          {"key":"query","type":4,"api":"/spider/test/3?q=1"},
          {"key":"anchor","api":"/spider/test/3#x"},
          {"key":"unknown","type":3,"api":"csp_Unknown"}
        ]}}}
        """#)
        XCTAssertEqual(rows.map(\.key), ["good"])
        XCTAssertThrowsError(try imported(#"{"code":403,"data":{"video":{"sites":[null,{"key":"s","api":"/spider/a"}]}}}"#))
        XCTAssertThrowsError(try imported(#"{"sites":[{"key":"a","type":1,"api":"/a"},{"key":"a","type":1,"api":"/b"}]}"#))
    }

    func testNodePayloadPreservesOpaqueIDsFlagsFiltersAndOlderModules() throws {
        let site = try XCTUnwrap(imported(#"{"video":{"flags":["line"],"sites":[{"key":"a","api":"/spider/name/3"}]}}"#).first)
        let home = try body(CatPawAPI.request(site: site, parameters: [:]))
        XCTAssertEqual(home["filter"] as? Bool, true)
        let search = try body(CatPawAPI.request(site: site, parameters: ["wd":"title","quick":"1","pg":"2"]))
        XCTAssertEqual(search["quick"] as? Bool, true)
        XCTAssertEqual(search["page"] as? Int, 2)
        let detail = try body(CatPawAPI.request(site: site, parameters: ["ids":"a,b%2F+c"]))
        XCTAssertEqual(detail["id"] as? [String], ["a,b%2F+c"])
        let play = try body(CatPawAPI.request(site: site, parameters: ["play":"abc&123", "flag":"line"]))
        XCTAssertEqual(play["id"] as? String, "abc&123")
        XCTAssertEqual(play["vipFlags"] as? [String], ["line"])
        let legacy = try CSPRouting.direct(XCTUnwrap(URL(string: site.api)), type: 4, name: "Original")
        XCTAssertEqual(try body(CatPawAPI.request(site: legacy, parameters: ["ids":"42"]))["id"] as? String, "42")
        XCTAssertNil(try body(CatPawAPI.request(site: legacy, parameters: ["play":"abc"]))["vipFlags"])
    }

    func testOptionalInitAndSeparateHomeVideosOnlyFallBackOnMissingRoutes() async throws {
        let site = try XCTUnwrap(imported(#"{"sites":[{"key":"a","api":"/spider/name/3"}]}"#).first)
        let repository = CatalogRepository(directoryReader: { request in
            switch request.url?.lastPathComponent {
            case "init","homeVod": throw SourceError.httpStatus(404)
            case "home": return Data(#"{"class":[{"type_id":"tv","type_name":"Shows"}]}"#.utf8)
            case "homeVideo": return Data(#"{"list":[{"vod_id":"1","vod_name":"Program"}]}"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let page = try await repository.request(site: site, query: CatalogQuery())
        XCTAssertEqual(page.categories.first?.id, "tv")
        XCTAssertEqual(page.videos.first?.name, "Program")
        for status in [401,403,404,500] {
            let denied = CatalogRepository(directoryReader: { request in
                guard request.url?.lastPathComponent == "init" else { throw SourceError.invalidURL }
                if status == 404 { return Data(#"{"code":404}"#.utf8) }
                throw SourceError.httpStatus(status)
            })
            do {
                _ = try await denied.request(site: site, query: CatalogQuery())
                XCTFail("Rejected init must stop requests")
            } catch SourceError.httpStatus(let code) {
                XCTAssertEqual(code, status)
            }
        }
    }

    func testOnlySchemaRejectionRetriesDetailWithScalarID() async throws {
        let site = try XCTUnwrap(imported(#"{"sites":[{"key":"a","api":"/spider/name/3"}]}"#).first)
        let repository = CatalogRepository(directoryReader: { request in
            if request.url?.lastPathComponent == "init" { return Data("{}".utf8) }
            XCTAssertEqual(request.url?.lastPathComponent, "detail")
            let args = try JSONDecoder().decode([String:JSONValue].self, from: XCTUnwrap(request.httpBody))
            if args["id"] == .array([.string("42")]) { throw SourceError.httpStatus(422) }
            XCTAssertEqual(args["id"], .string("42"))
            return Data(#"{"list":[{"vod_id":"42","vod_name":"Program"}]}"#.utf8)
        })
        let page = try await repository.request(site: site, query: CatalogQuery(ids: "42"))
        XCTAssertEqual(page.videos.first?.id, "42")
    }
}
