import XCTest
import CatTVCore
@testable import CatTV

final class CatPawLegacyFeedTests: XCTestCase {
    private let selected = "catpaw.feed.previous.invalid"

    private func storeLegacyFeed(at file: URL) throws -> ConfigurationDocument {
        let old = #"""
        {"catpawSchema":6,"sites":[
          {"key":"catpaw.feed.previous.invalid","type":1,"name":"旧直连","searchable":0,
           "api":"https://previous.invalid/api.php/provide/vod","header":{"X-Old":"discard-me"}},
          {"key":"catpaw.guazi","type":3,"api":"catpaw:guazi","ext":{"catpawHomes":["https://catalog.invalid/"]}}
        ]}
        """#
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/cat/index.js.md5"))
        let doc = try ConfigurationDocument(name: "Original", origin: origin, data: Data(old.utf8))
        var saved = ConfigurationCollection()
        try saved.upsert(doc)
        try saved.selectSource(selected)
        try JSONEncoder().encode(saved).write(to: file)
        return doc
    }

    @MainActor
    func testFailedCollectorProbeDoesNotRejectNewRegistryDuringUpgrade() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let old = try storeLegacyFeed(at: file)
        let catalog = CatalogRepository(directoryReader: { _ in throw SourceError.invalidURL })
        let model = LibraryModel(storage: file, catalog: catalog, readDirectory: { _ in
            let fresh = #"""
            {"homes":{"guazi":["https://catalog.invalid/"]},"hasCharts":false,"hasDrives":false,
             "manifest":[
               {"key":"baseset","name":"配置|中心","type":3,"searchable":false,"isIndexSource":false,"isHidden":false},
               {"key":"guazi","name":"瓜子|秒播","type":3,"searchable":true,"isIndexSource":false,"isHidden":false}
             ]}
            """#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(fresh.utf8))
        })
        await model.waitForCatPaw()
        let updated = try XCTUnwrap(model.collection.active)
        XCTAssertEqual(updated.id, old.id)
        XCTAssertFalse(String(decoding: updated.data, as: UTF8.self).contains("discard-me"))
        let sections = CatPawHomeIndex.split(try updated.configuration().sites)
        XCTAssertEqual(sections.homes.map(\.name), ["配置|中心", "瓜子|秒播"])
        XCTAssertEqual(sections.modules.map(\.key), [selected])
        XCTAssertEqual(model.site?.key, selected)
        XCTAssertEqual(model.site?.permitsSearch, false)
        let reopened = LibraryModel(storage: file, catalog: catalog, readDirectory: { _ in
            XCTFail("A successful upgrade should reopen offline")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(reopened.updatingCatPaw)
        XCTAssertEqual(reopened.collection.active, updated)
        XCTAssertEqual(reopened.site?.key, selected)
        // An explicit refresh may remove the old supplemental feed.
        model.refreshCatPaw()
        await model.waitForCatPaw()
        XCTAssertEqual(model.configuration?.sites.count, 2)
        XCTAssertEqual(model.site?.key, "catpaw.guazi")
    }

    @MainActor
    func testMissingFeedWithoutRegistryLeavesTheSavedDocumentUntouched() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let old = try storeLegacyFeed(at: file)
        let catalog = CatalogRepository(directoryReader: { _ in throw SourceError.invalidURL })
        let model = LibraryModel(storage: file, catalog: catalog, readDirectory: { _ in
            let fresh = #"{"homes":{"guazi":["https://catalog.invalid/"]},"hasCharts":false,"hasDrives":false}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(fresh.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active, old)
        XCTAssertEqual(model.site?.key, selected)
        XCTAssertEqual(try JSONDecoder().decode(ConfigurationCollection.self, from: Data(contentsOf: file)).active, old)
    }
}
