import XCTest
@testable import CatTVCore

final class CatPawWebSettingsTests: XCTestCase {
    private let origin = URL(string: "https://cat.invalid:8443/config")!
    private let module = #"{"key":"film","api":"/spider/film/3"}"#

    private func saved(_ source: String, at address: URL? = nil) throws -> ConfigurationDocument {
        let url = address ?? origin
        let imported = try ConfigurationImport.prepare(Data(source.utf8), origin: url)
        let doc = try ConfigurationDocument(name: "Service", origin: url, data: imported.data)
        return try JSONDecoder().decode(ConfigurationDocument.self, from: JSONEncoder().encode(doc))
    }

    func testDeclaredWebPageSurvivesEnvelopeImportAndOfflineReopen() throws {
        let payloads = [
            #"{"website":"/settings","sites":[\#(module)]}"#,
            #"{"webui":"/settings","data":{"video":{"sites":[\#(module)]}}}"#,
            #"{"data":{"video":{"configUrl":"/settings","sites":[\#(module)]}}}"#,
            #"{"data":{"webui":"https://cat.invalid:8443/settings","sites":[\#(module)]}}"#
        ]
        for input in payloads {
            let doc = try saved(input)
            XCTAssertEqual(doc.catPawSettingsURL?.absoluteString, "https://cat.invalid:8443/settings")
        }
    }

    func testNoImplicitPageFromStaticIndexPlainFeedOrLocalDriveAction() throws {
        XCTAssertNil(try saved(#"{"sites":[\#(module)]}"#).catPawSettingsURL)
        let page = #"{"website":"/settings","sites":[\#(module)]}"#
        XCTAssertNil(try saved(page, at: origin.deletingLastPathComponent().appendingPathComponent("index.js.md5")).catPawSettingsURL)
        let collector = #"{"website":"/settings","sites":[{"key":"plain","type":1,"api":"/json"}]}"#
        XCTAssertNil(try saved(collector).catPawSettingsURL)
        let local = #"{"website":"/settings","sites":[{"key":"panel","type":3,"api":"csp_PanConfigGuard"}]}"#
        XCTAssertNil(try saved(local).catPawSettingsURL)
    }

    func testSettingsOnlyServiceUsesTheDeclaredPageWithoutAPlayableCatalog() throws {
        let doc = try saved(#"{"webui":"/settings","sites":[{"key":"menu","api":"/spider/panconfig/3","indexs":1}]}"#)
        let site = try XCTUnwrap(doc.configuration().sites.first)
        XCTAssertEqual(site.drivePanel, .configuration)
        XCTAssertFalse(site.canLoadCatalog)
        XCTAssertEqual(doc.catPawSettingsURL?.absoluteString, "https://cat.invalid:8443/settings")
    }

    func testRejectedPathsDoNotTriggerDiscoveryOrOriginChanges() throws {
        for value in [
            "//elsewhere.invalid/settings", "https://cat.invalid:8444/settings",
            "https://user:pass@cat.invalid:8443/settings", "http://cat.invalid:8443/settings",
            "https://cat.invalid.evil.invalid:8443/settings", "/a/../settings", "/%2e%2e/settings",
            "/%252e%252e/settings", "/\\other.invalid/", "/settings?token=private", "/settings#x",
            "/config", "/index.js", "/script.py", "/logo.png", "javascript:alert(0)", "file:///settings"
        ] {
            XCTAssertNil(CatPawWebSettings.declaredURL(in: ["website": value], origin: origin))
        }
        XCTAssertNil(CatPawWebSettings.declaredURL(in: ["website": "/settings"], origin: URL(string: "https://cat.invalid/config?key=private")))
        XCTAssertNil(CatPawWebSettings.declaredURL(in: ["website": "/settings"], origin: URL(string: "http://cat.invalid/config")))
    }

    func testFragmentRoutesRemainLocalAndCannotChangeService() throws {
        let page = try XCTUnwrap(URL(string: "https://cat.invalid:8443/settings"))
        let tab = try XCTUnwrap(URL(string: "#/drives", relativeTo: page)?.absoluteURL)
        XCTAssertTrue(CatPawWebSettings.allowsNavigation(tab, from: page))
        XCTAssertFalse(CatPawWebSettings.allows(tab, from: page))
        for value in ["https://other.invalid:8443/settings#/drives", "/settings?token=secret#/drives", "#/drive?x=secret"] {
            let target = try XCTUnwrap(URL(string: value, relativeTo: page)?.absoluteURL)
            XCTAssertFalse(CatPawWebSettings.allowsNavigation(target, from: page))
        }
    }

    func testContentRulesMatchOnlyCurrentServiceIncludingPort() throws {
        let local = try XCTUnwrap(URL(string: "http://127.0.0.1:49510/config"))
        let page = try XCTUnwrap(CatPawWebSettings.declaredURL(in: ["website": "/webui/"], origin: local))
        XCTAssertEqual(page.port, 49510)
        XCTAssertTrue(CatPawWebSettings.allows(page, from: local))
        let rules = try XCTUnwrap(CatPawWebSettings.contentRules(for: page))
        let items = try JSONDecoder().decode([[String:[String:String]]].self, from: Data(rules.utf8))
        XCTAssertEqual(items.first?["action"]?["type"], "block")
        XCTAssertEqual(items.last?["action"]?["type"], "ignore-previous-rules")
        let pattern = try XCTUnwrap(items.last?["trigger"]?["url-filter"])
        XCTAssertNotNil(page.absoluteString.range(of: pattern, options: .regularExpression))
        for address in ["http://127.0.0.1:49511/webui/", "https://127.0.0.1:49510/webui/",
                        "http://127.0.0.1:495101/webui/", "http://127.0.0.1.evil.invalid:49510/"] {
            XCTAssertNil(address.range(of: pattern, options: .regularExpression))
            if let url = URL(string: address) { XCTAssertFalse(CatPawWebSettings.allows(url, from: page)) }
        }
    }
}
