import Foundation
import XCTest
@testable import CatTVCore

final class CatPawInitializationTests: XCTestCase {
    private let origin = URL(string: "https://catalog.invalid/config")!

    private func site(_ value: Any, at address: URL? = nil) throws -> SourceSite {
        let root = address ?? origin
        let row: [String: Any] = ["key":"films", "api":"/spider/films/3", "ext":value]
        let input = try JSONSerialization.data(withJSONObject: ["video":["sites":[row]]])
        let first = try ConfigurationImport.prepare(input, origin: root)
        let second = try ConfigurationImport.prepare(first.data, origin: root)
        let config = try SourceConfiguration.decode(second.data, baseURL: root)
        return try XCTUnwrap(config.sites.first)
    }

    private func initialization(_ site: SourceSite) throws -> String {
        let request = try CatPawAPI.request(site: site, parameters: nil)
        XCTAssertEqual(request.httpMethod, "POST")
        XCTAssertEqual(request.url?.path, "/spider/films/3/init")
        let body = try JSONDecoder().decode([String:String].self, from: XCTUnwrap(request.httpBody))
        XCTAssertEqual(body.count, 1)
        return try XCTUnwrap(body["ext"])
    }

    func testDeclaredModuleInitializesWithProfileOrCanonicalOptions() throws {
        XCTAssertEqual(try initialization(site(" original ")), "original")
        let options: [String: Any] = ["config":"series", "pageSize":24, "filter":true]
        let object = try site(options)
        let string = try site(#"{"pageSize":24,"config":"series","filter":true}"#)
        let payload = try initialization(object)
        XCTAssertEqual(try initialization(string), payload)
        XCTAssertEqual(CatalogRepository.ModuleKey(object), CatalogRepository.ModuleKey(string))
        let map = try JSONDecoder().decode([String:JSONValue].self, from: Data(payload.utf8))
        XCTAssertEqual(map, ["config":.string("series"), "pageSize":.number(24), "filter":.bool(true)])
        let play = try CatPawAPI.request(site: object, parameters: ["play":"id", "flag":"main"])
        let body = try JSONDecoder().decode([String:JSONValue].self, from: XCTUnwrap(play.httpBody))
        XCTAssertEqual(body, ["id":.string("id"), "flag":.string("main"), "vipFlags":.array([])])
    }

    func testUnsupportedOptionsNeverBecomeInitializationData() throws {
        let cases: [Any] = [
            "https://catalog.invalid/other", "http://127.0.0.1", "../file", "./module.js",
            "secret", "eyJpayload", "javascript:void(0)", "file:///private", "abc%2Fkey",
            ["mode":"films", "cookie":"private"], ["config":"localhost"], ["config":"a.b"],
            ["type":"secret"], ["area":["token":"private"]], ["mode":["films", "series"]],
            ["pageSize":1234567], ["lang":"film\nline"], String(repeating:"a", count:1025)
        ]
        for (index, input) in cases.enumerated() {
            let entry = try site(input)
            XCTAssertEqual(try initialization(entry), "", "Case \(index)")
            XCTAssertFalse(entry.ext?.serialized.contains("initExt") == true)
        }
        for host in ["http://catalog.invalid", "https://localhost", "https://192.168.1.8", "https://office.internal"] {
            let base = try XCTUnwrap(URL(string: host + "/config"))
            XCTAssertEqual(try initialization(site("original", at: base)), "")
        }
    }

    func testProfileCannotFollowAnotherEndpointOrARebasedSubscription() throws {
        var source = try site("original")
        let data = try JSONEncoder().encode(["sites":[source]])
        let foreign = try XCTUnwrap(URL(string: "https://other.invalid/config"))
        let moved = try XCTUnwrap(SourceConfiguration.decode(data, baseURL: foreign).sites.first)
        XCTAssertEqual(try initialization(moved), "")
        let offline = try XCTUnwrap(SourceConfiguration.decode(data).sites.first)
        XCTAssertEqual(try initialization(offline), "")
        source.api = "https://other.invalid/spider/films/3"
        XCTAssertEqual(try initialization(source), "")
        source.api = "https://catalog.invalid/spider/films/3"
        source.catpawDeclared = nil
        XCTAssertEqual(try initialization(source), "")
        let play = try CatPawAPI.request(site: source, parameters: ["play":"id"])
        let body = try JSONDecoder().decode([String:String].self, from: XCTUnwrap(play.httpBody))
        XCTAssertEqual(body, ["id":"id","flag":""])
    }

    private actor Requests {
        private var profiles: [String] = []
        func read(_ request: URLRequest) throws -> Data {
            switch request.url?.lastPathComponent {
            case "init":
                let body = try JSONDecoder().decode([String:String].self, from: XCTUnwrap(request.httpBody))
                profiles.append(try XCTUnwrap(body["ext"]))
                return Data("{}".utf8)
            case "search":
                return Data(#"{"list":[{"vod_id":"1","vod_name":"Example"}]}"#.utf8)
            default: throw SourceError.invalidURL
            }
        }

        func recorded() -> [String] { profiles }
    }

    func testInitializationAndSessionAreIsolatedByProfileAndResetOnDispose() async throws {
        let calls = Requests()
        let repo = CatalogRepository(directoryReader: { try await calls.read($0) })
        let a = try site("films")
        let b = try site("series")
        XCTAssertNotEqual(CatalogRepository.ModuleKey(a), CatalogRepository.ModuleKey(b))
        for source in [a, a, b, a] {
            _ = try await repo.request(site: source, parameters: ["wd":"Example"])
        }
        await repo.dispose()
        _ = try await repo.request(site: a, parameters: ["wd":"Example"])
        let profiles = await calls.recorded()
        XCTAssertEqual(profiles, ["films", "series", "films"])
    }
}
