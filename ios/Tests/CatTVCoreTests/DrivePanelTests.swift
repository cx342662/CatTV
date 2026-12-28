import XCTest
@testable import CatTVCore

final class DrivePanelTests: XCTestCase {
    func testSubscriptionConfigAndFilesKeepTheirDistinctRoles() throws {
        let raw = #"""
        {"sites":[
          {"key":"config","name":"设置","type":3,"api":"csp_PanConfigGuard","searchable":0},
          {"key":"files","name":"个人","type":3,"api":"csp_MyPanGuard","searchable":0},
          {"key":"other","name":"配置┃中心","type":3,"api":"csp_Other"},
          {"key":"web","name":"配置┃中心","type":4,"api":"https://example.invalid/csp_PanConfigGuard"}
        ]}
        """#
        let sites = try SourceConfiguration.decode(Data(raw.utf8)).sites
        XCTAssertEqual(sites.map(\.key), ["config", "files", "other", "web"])
        XCTAssertEqual(sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertEqual(sites.compactMap(\.localAction), [.shares, .shares])
        XCTAssertTrue(sites.prefix(2).allSatisfy { !$0.needsPlugin && !$0.canLoadCatalog && !$0.permitsSearch })
        XCTAssertTrue(sites[2].needsPlugin)
        XCTAssertTrue(sites[3].canLoadCatalog)
    }

    func testUnwrappedNamesAndNoMatchBySubstring() throws {
        let raw = #"{"sites":[{"key":"a","type":3,"api":"csp_PanConfig"},{"key":"b","type":3,"api":"CSP_MYPAN"},{"key":"c","type":3,"api":"csp_PanConfigGuardFake"}]}"#
        let config = try SourceConfiguration.decode(Data(raw.utf8))
        XCTAssertEqual(config.sites.compactMap(\.drivePanel), [.configuration, .files])
        XCTAssertNil(config.sites.last?.drivePanel)
    }
}
