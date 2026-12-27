import Foundation
import XCTest
@testable import CatTVCore

final class CatalogIndexTests: XCTestCase {
    private func decode(_ text: String) throws -> SourceConfiguration {
        let origin = try XCTUnwrap(URL(string: "https://unit.invalid/library/root.json"))
        return try SourceConfiguration.decode(Data(text.utf8), baseURL: origin)
    }

    func testMixedCatalogRetainsPendingEntriesAndDeduplicatesSharedIndex() throws {
        let origin = try XCTUnwrap(URL(string: "https://unit.invalid/library/root.json"))
        let data = Data(#"""
        {"sites":[
          {"key":"working","type":1,"api":"./working"},
          {"key":"a","type":3,"name":"One","api":"csp_Missing","ext":"./index.json","searchable":0},
          {"key":"b","type":3,"name":"Two","api":"csp_Another","ext":"./index.json","header":{"Cookie":"private"}},
          {"key":"skip","type":3,"api":"csp_Foreign","ext":"https://other.invalid/index.json"}
        ]}
        """#.utf8)
        let doc = try ConfigurationDocument(name:"Mixed",origin:origin,data:data)
        let source = try doc.configuration()
        let groups = source.automaticGroups(origin: origin)
        XCTAssertEqual(groups.count, 1)
        let group = try XCTUnwrap(groups.first)
        XCTAssertEqual(group.url.path, "/library/index.json")
        XCTAssertEqual(group.sites.map(\.key), ["a","b"])
        let nested = try decode(#"""
        {"sites":[
          {"key":"b","type":4,"name":"Generic","api":"./t4"},
          {"key":"ignored","type":1,"api":"./unrelated"},
          {"key":"a","type":0,"api":"./xml"}
        ]}
        """#)
        let matches = group.candidates(in: nested).map { $0.1 }
        XCTAssertEqual(matches.map(\.key), ["a","b"])
        XCTAssertEqual(matches.map(\.type), [0,4])
        XCTAssertEqual(matches.map(\.name), ["One","Two"])
        XCTAssertEqual(matches.map(\.permitsSearch), [false,true])
        XCTAssertEqual(matches.last?.catPawScope, doc.id)
        XCTAssertTrue(matches.last?.headers.isEmpty == true)
        XCTAssertEqual(doc.data, data)
        let unrelated = try decode(#"{"sites":[{"key":"other","type":1,"api":"./a"}]}"#)
        XCTAssertTrue(group.candidates(in: unrelated).isEmpty)
    }

    func testIndexRefusesConflictingCATProtocolAndUnsafeNestedTargets() throws {
        let base = try XCTUnwrap(URL(string:"https://unit.invalid/library/root.json"))
        let source = try decode(#"{"sites":[{"key":"a","type":3,"api":"csp_AiNewPianKuGuard","ext":"./index.json"}]}"#)
        let group = try XCTUnwrap(source.automaticGroups(origin: base).first)
        for row in [
            #"{"key":"a","type":1,"api":"https://foreign.invalid/feed"}"#,
            #"{"key":"a","type":1,"api":"http://unit.invalid/endpoint"}"#,
            #"{"key":"a","type":4,"api":"./index.js"}"#,
            #"{"key":"a","type":4,"api":"./t4","ext":"https://foreign.invalid/secret.json"}"#,
            #"{"key":"a","type":4,"api":"./spider/huban/3"}"#,
            #"{"key":"a","type":3,"api":"csp_Unknown","ext":"./another.json"}"#
        ] {
            let conf = try decode("{\"sites\":[" + row + "]}")
            XCTAssertTrue(group.candidates(in: conf).isEmpty, row)
        }
        let matching = try decode(#"{"sites":[{"key":"other","type":4,"api":"./spider/pianku/3"}]}"#)
        XCTAssertTrue(group.candidates(in: matching).first?.1.isCatPawServer == true)
    }

    func testWebOnlyOverlayPreservesDeclaredSameOriginIndex() throws {
        let base = try XCTUnwrap(URL(string:"https://unit.invalid/library/root.json"))
        let original = try decode(#"{"sites":[{"key":"seven","type":3,"api":"csp_AiQwMkvGuard","ext":"./index.json"}]}"#)
        var current = original
        let home = try XCTUnwrap(URL(string:"https://other.invalid/"))
        CatPawDirectory(homes: ["qwmkv":[home]], hasCharts: false, hasDrives: false).apply(to: &current)
        let groups = current.automaticGroups(origin: base, original: original)
        XCTAssertEqual(groups.map(\.url.absoluteString), ["https://unit.invalid/library/index.json"])
        XCTAssertEqual(groups.first?.sites.first, current.sites.first)
    }

    func testExactKeyReservesItsEndpointAcrossModuleFallbacks() throws {
        let base = try XCTUnwrap(URL(string:"https://unit.invalid/library/root.json"))
        let config = try decode(#"{"sites":[{"key":"directory","type":3,"api":"csp_AiNewPianKuGuard","ext":"./index.json"},{"key":"bound","type":3,"api":"./plugin.js","ext":"./index.json"}]}"#)
        let group = try XCTUnwrap(config.automaticGroups(origin: base).first)
        let index = try decode(#"{"sites":[{"key":"bound","type":4,"api":"./spider/pianku/3"}]}"#)
        XCTAssertEqual(group.candidates(in: index).map { $0.0.key }, ["bound"])
    }

    func testUnrelatedSitesNeverWinByIndexOrder() throws {
        let base = try XCTUnwrap(URL(string:"https://unit.invalid/library/root.json"))
        let source = try decode(#"{"sites":[{"key":"missing","type":3,"api":"csp_Test","ext":"./index.json"}]}"#)
        let group = try XCTUnwrap(source.automaticGroups(origin: base).first)
        let many = try decode(#"{"sites":[{"key":"one","type":1,"api":"./a"},{"key":"two","type":1,"api":"./b"}]}"#)
        XCTAssertTrue(group.candidates(in: many).isEmpty)
        let single = try decode(#"{"sites":[{"key":"one","type":1,"api":"./a"}]}"#)
        XCTAssertEqual(group.candidates(in: single).first?.1.key, "missing")
    }

    func testSeekingRestartsFrozenAndWaitingClocksWithoutInventingFirstFrame() {
        var watchdog = FrameWatchdog()
        func observe(_ t: Double, running: Bool = true, seek: Bool = false) -> FrameWatchdog.Signal {
            watchdog.observe(interval: 1, running: running, time: t, picture: true, serial: 1,
                             audioOnly: false, suspended: false, didSeek: seek)
        }
        XCTAssertEqual(observe(0), .firstVideo)
        for i in 1...19 { XCTAssertEqual(observe(Double(i)), .playing) }
        XCTAssertEqual(observe(180, seek: true), .waiting)
        XCTAssertEqual(observe(181), .waiting)
        XCTAssertEqual(observe(182), .playing)
        for _ in 1...19 { XCTAssertEqual(observe(182, running: false), .waiting) }
        XCTAssertEqual(observe(5, seek: true), .waiting)
        for _ in 1...19 { XCTAssertEqual(observe(5, running: false), .waiting) }
        XCTAssertEqual(observe(5, running: false), .stalled)
        var audio = FrameWatchdog()
        for (time, seek) in [(0.0,false),(60.0,true),(60.0,false)] {
            let state = audio.observe(interval: 1, running: true, time: time, picture: false, serial: nil,
                                      audioOnly: true, suspended: false, didSeek: seek)
            XCTAssertNotEqual(state, .audioOnly)
        }
    }
}
