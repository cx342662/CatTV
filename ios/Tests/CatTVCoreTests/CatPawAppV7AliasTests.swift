import XCTest
@testable import CatTVCore

final class CatPawAppV7AliasTests: XCTestCase {
    private func site(_ api: String, key: String = "local") throws -> SourceSite {
        let row: [String: Any] = ["api": api, "type": 3, "key": key, "name": "电影", "catpawDeclared": true]
        return try JSONDecoder().decode(SourceSite.self, from: JSONSerialization.data(withJSONObject: row))
    }

    private func target(_ code: String, key: String = "other") throws -> SourceSite {
        let endpoint = try XCTUnwrap(URL(string: "https://catalog.invalid/spider/\(code)/3"))
        var route = try CSPRouting.direct(endpoint, type: 4, name: "电影")
        route.key = key
        return route
    }

    func testConfigAliasesResolveToTheCorrespondingModuleOnly() throws {
        let codes = ["AppV7Dsx", "AppV7Fz", "AppV7Zjdr", "AppV7Xyz", "AppV7Mtq", "AppV7Xhr"]
        let canonical = ["appv7dashixiong", "appv7fenzhu", "appv7zhuijudaren",
                         "appv7xiaoyouzi", "appv7mengtaiqi", "appv7xiaohuangren"]
        let services = try codes.map { try target("csp_\($0)Guard", key: $0) }
        let declared = try codes.map { try site("catpaw:" + $0, key: "catpaw." + $0) }
        XCTAssertEqual(services.compactMap(\.moduleKey), canonical)
        XCTAssertEqual(declared.compactMap(\.moduleKey), canonical)
        let matches = CSPRouting.matches(sources: declared, targets: Array(services.reversed()))
        XCTAssertEqual(matches.map(\.target.key), codes)
    }

    func testConflictingNamesAndUnknownOrAmbiguousServicesCannotBind() throws {
        let local = try site("csp_AppV7DsxGuard")
        let wrong = try target("csp_AppV7FzGuard", key: local.key)
        XCTAssertTrue(CSPRouting.matches(sources: [local], targets: [wrong]).isEmpty)
        let unscoped = try target("csp_WexAppV7Guard", key: local.key)
        XCTAssertTrue(CSPRouting.matches(sources: [local], targets: [unscoped]).isEmpty)
        let aliases = try [target("AppV7Dsx"), target("csp_AppV7DsxGuard", key: "third")]
        XCTAssertTrue(CSPRouting.matches(sources: [local], targets: aliases).isEmpty)
        var unknown = try site("csp_WexAppV7")
        unknown.ext = .object(["config": .string("AppV7Unknown")])
        XCTAssertTrue(CSPRouting.matches(sources: [unknown], targets: [wrong]).isEmpty)
    }
}
