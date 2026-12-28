import XCTest
import CatTVCore
@testable import CatTV

final class LiveSubscriptionTests: XCTestCase {
    @MainActor
    func testLiveViewRefreshesWhenIndexArrivesAndClearsOnSubscriptionChange() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let stored = UserDefaults.standard.string(forKey: "CatTV.lastLiveSource")
        defer { UserDefaults.standard.set(stored, forKey: "CatTV.lastLiveSource") }
        let library = LibraryModel(storage: folder.appendingPathComponent("sources.json"))
        let live = LiveViewModel()
        defer { live.cancel() }
        let first = try ConfigurationDocument(name: "Mixed", origin: URL(string: server.baseURL + "/nested/home.json"),
            data: Data(#"{"sites":[{"key":"working","type":1,"api":"../api"},{"key":"plugin","type":3,"api":"csp_Test","ext":"../config.json"}]}"#.utf8))
        try library.save(first)
        live.configure(.init(library))
        XCTAssertTrue(live.sources.isEmpty)
        await library.waitForCatalogIndexes()
        live.configure(.init(library))
        XCTAssertEqual(library.site?.key, "working")
        XCTAssertEqual(library.liveIndexOrigin?.absoluteString, server.baseURL + "/config.json")
        XCTAssertEqual(live.selected?.name, "CI Live")
        let deadline = ContinuousClock.now + .seconds(5)
        while live.loading && ContinuousClock.now < deadline {
            try await Task.sleep(nanoseconds: 25_000_000)
        }
        XCTAssertEqual(live.channels.first?.name, "CI Live Channel")
        library.select(try XCTUnwrap(library.configuration?.sites.first { $0.key == "plugin" }))
        XCTAssertEqual(library.configuration?.lives?.count, 1)
        XCTAssertEqual(library.collection.active?.data, first.data)
        let second = try ConfigurationDocument(name: "Other", origin: URL(string: server.baseURL + "/other.json"),
            data: Data(#"{"sites":[{"key":"other","type":1,"api":"./api"}]}"#.utf8))
        try library.save(second)
        live.configure(.init(library))
        XCTAssertNil(library.liveIndexOrigin)
        XCTAssertTrue(live.sources.isEmpty)
        XCTAssertTrue(live.channels.isEmpty)
        XCTAssertNil(live.selected)
    }

    @MainActor
    func testExplicitLiveConfigurationWinsOverVerifiedVODIndex() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let library = LibraryModel(storage: folder.appendingPathComponent("sources.json"))
        let document = try ConfigurationDocument(name: "Mixed", origin: URL(string: server.baseURL + "/nested/main.json"),
            data: Data(#"{"sites":[{"key":"plugin","type":3,"api":"csp_Test","ext":"../config.json"}],"lives":[{"name":"Original","url":"./channels.m3u"}]}"#.utf8))
        try library.save(document)
        await library.waitForCatalogIndexes()
        XCTAssertNil(library.liveIndexOrigin)
        let resolved = LiveViewModel.Input(library)
        let lists = LiveCatalog.sources(resolved.definitions, baseURL: resolved.origin)
        XCTAssertEqual(lists.map(\.name), ["Original"])
        XCTAssertEqual(lists.first?.address, server.baseURL + "/nested/channels.m3u")
    }
}
