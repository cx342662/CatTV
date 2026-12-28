import Foundation
import XCTest
@testable import CatTVCore

final class PythonSourceTests: XCTestCase {
    private let origin = URL(string: "https://service.invalid/sub/config.json")!

    private func imported(_ json: String) throws -> SourceConfiguration {
        let result = try ConfigurationImport.prepare(Data(json.utf8), origin: origin)
        let document = try ConfigurationDocument(name: "Mixed", origin: origin, data: result.data)
        return try document.configuration()
    }

    private func assertPython(_ site: SourceSite, catalog: Bool, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(site.isPythonSource, file: file, line: line)
        XCTAssertEqual(site.isPythonCatalog, catalog, file: file, line: line)
        XCTAssertEqual(site.canLoadCatalog, catalog, file: file, line: line)
        XCTAssertTrue(site.executionMode.lowercased().contains("py"), file: file, line: line)
        XCTAssertFalse(site.executionMode.contains("fixture"), file: file, line: line)
    }

    func testMixedSubscriptionDistinguishesScriptPathsFromNamesAndQueryStrings() throws {
        let sites = try imported(#"""
        {"sites":[
          {"key":"relative","type":3,"api":"./plugins/library.PY?extend=fixture"},
          {"key":"absolute","type":3,"api":"https://service.invalid/plugin.py"},
          {"key":"py-demo","name":"Python 源","type":3,"api":"./plugins/view.js?path=library.py"},
          {"key":"py-list","name":"movies.py","type":1,"api":"/films?type=py"}
        ]}
        """#).sites
        XCTAssertEqual(sites.map(\.key), ["relative", "absolute", "py-demo", "py-list"])
        for site in sites.prefix(2) {
            assertPython(site, catalog: false)
            XCTAssertFalse(site.usesPlayerEndpoint)
            XCTAssertTrue(site.endpointCandidates(baseURL: origin).isEmpty)
        }
        for site in sites.suffix(2) {
            XCTAssertFalse(site.isPythonSource)
            XCTAssertFalse(site.isPythonCatalog)
        }
        XCTAssertTrue(sites.last?.canLoadCatalog == true)
    }

    func testDeclaredHTTPReplacementsKeepSourceIdentityAndSearchPolicy() throws {
        let config = try imported(#"""
        {"sites":[
          {"key":"movies","name":"Movies","type":3,"api":"./main.py?extend=fixture","searchable":0,
           "header":{"Authorization":"fixture","Cookie":"a=fixture"},"ext":{"api":"./catalog","type":1}},
          {"key":"shows","type":3,"api":"../main.Py","searchable":1,
           "headers":{"Cookie":"b=fixture"},"ext":{"api":"/episodes","type":4}}
        ]}
        """#)
        XCTAssertEqual(config.sites.map(\.key), ["movies","shows"])
        XCTAssertEqual(config.sites.map(\.type), [1,4])
        XCTAssertEqual(config.sites.map(\.api), ["https://service.invalid/sub/catalog","https://service.invalid/episodes"])
        XCTAssertEqual(config.sites.map(\.permitsSearch), [false,true])
        XCTAssertEqual(config.sites.map(\.usesPlayerEndpoint), [false,true])
        for site in config.sites {
            assertPython(site, catalog: true)
            let request = try CatalogRepository.makeRequest(site: site, address: site.api, parameters: ["ids":"17"])
            XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            XCTAssertFalse(try XCTUnwrap(request.url).absoluteString.contains("fixture"))
        }
        XCTAssertTrue(config.automaticGroups(origin: origin).isEmpty)
    }

    func testPythonWithCatPawServiceUsesModulePostAndIsolatesScriptHeaders() throws {
        let config = try imported(#"""
        {"sites":[
          {"key":"cloud","type":3,"api":"./archive.py","header":{"Cookie":"a=fixture","Authorization":"fixture"},
           "ext":{"api":"/spider/archive/3","type":4}},
          {"key":"native","type":4,"api":"/spider/local/3"}
        ]}
        """#)
        let cloud = try XCTUnwrap(config.sites.first { $0.key == "cloud" })
        assertPython(cloud, catalog: true)
        XCTAssertTrue(cloud.isCatPawServer)
        XCTAssertEqual(cloud.api, "https://service.invalid/spider/archive/3")
        let request = try CatPawAPI.request(site: cloud, parameters: ["play":"id+2","flag":"HD"])
        XCTAssertEqual(request.url?.path, "/spider/archive/3/play")
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(try JSONDecoder().decode([String:String].self, from: XCTUnwrap(request.httpBody)),
                       ["id":"id+2","flag":"HD"])
        XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        let native = try XCTUnwrap(config.sites.first { $0.key == "native" })
        XCTAssertTrue(native.isCatPawCatalog)
        XCTAssertFalse(native.isPythonSource)
    }

    func testCatalogIndexCarriesPythonLabelOnlyForMatchingSource() throws {
        let config = try imported(#"""
        {"sites":[
          {"key":"films","type":3,"api":"./films.py","ext":"./index.json","searchable":0},
          {"key":"books","type":3,"api":"./books.js","ext":"./index.json"}
        ]}
        """#)
        let group = try XCTUnwrap(config.automaticGroups(origin: origin).first)
        XCTAssertEqual(group.url.path, "/sub/index.json")
        let index = try imported(#"""
        {"sites":[
          {"key":"books","type":1,"api":"/library"},
          {"key":"films","type":1,"api":"/vod"}
        ]}
        """#)
        let pairs = group.candidates(in: index)
        let (source, target) = try XCTUnwrap(pairs.first { $0.0.key == "films" })
        assertPython(source, catalog: false)
        assertPython(target, catalog: true)
        XCTAssertEqual(target.key, source.key)
        XCTAssertEqual(target.catPawScope, source.catPawScope)
        XCTAssertEqual(target.api, "https://service.invalid/vod")
        XCTAssertFalse(target.permitsSearch)
        let other = try XCTUnwrap(pairs.first { $0.0.key == "books" })
        XCTAssertFalse(other.1.isPythonCatalog)
        XCTAssertFalse(other.1.isPythonSource)
        XCTAssertTrue(index.sites.allSatisfy { !$0.isPythonSource })
    }
}
