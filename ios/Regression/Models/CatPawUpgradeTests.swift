import XCTest
import CatTVCore
@testable import CatTV

final class CatPawUpgradeTests: XCTestCase {
    @MainActor
    func testUpgradeKeepsSelectionAndExcludesIndexOnlyAndUnresolvedRowsFromPlayback() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("library.json")
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/index.js.md5"))
        let old = #"{"catpawSchema":6,"sites":[{"key":"catpaw.guazi","name":"A","type":3,"api":"catpaw:guazi","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        let doc = try ConfigurationDocument(name: "Catalog", origin: origin, data: Data(old.utf8))
        var saved = ConfigurationCollection()
        try saved.upsert(doc)
        try saved.selectSource("catpaw.guazi")
        try JSONEncoder().encode(saved).write(to: file)
        let updated = #"""
        {"homes":{"guazi":["https://catalog.invalid/"],"pianku":["https://charts.invalid/"]},
         "hasCharts":false,"hasDrives":false,"manifest":[
          {"key":"pianku","name":"Index","type":3,"searchable":true,"isIndexSource":true,"isHidden":false},
          {"key":"guazi","name":"A","type":3,"searchable":true,"isIndexSource":false,"isHidden":false},
          {"key":"extra","name":"Extra","type":3,"searchable":true,"isIndexSource":false,"isHidden":false}
        ]}
        """#
        let repo = CatalogRepository(directoryReader: { _ in throw SourceError.invalidURL })
        let model = LibraryModel(storage: file, catalog: repo, readDirectory: { _ in
            try JSONDecoder().decode(CatPawDirectory.self, from: Data(updated.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active?.id, doc.id)
        XCTAssertEqual(model.site?.key, "catpaw.guazi")
        XCTAssertEqual(model.configuration?.sites.map(\.name), ["Index", "A", "Extra"])
        XCTAssertEqual(model.searchSites.map(\.key), ["catpaw.guazi"])
        XCTAssertEqual(model.featureSources().map(\.key), ["catpaw.guazi"])
        let reopen = LibraryModel(storage: file, catalog: repo, readDirectory: { _ in
            XCTFail("The refreshed directory should reopen offline")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(reopen.updatingCatPaw)
        XCTAssertEqual(reopen.configuration?.sites.count, 3)
        XCTAssertEqual(reopen.site?.key, "catpaw.guazi")
    }

    @MainActor
    func testPartialRefreshDoesNotReplaceWorkingCatalogWithNames() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("library.json")
        let origin = try XCTUnwrap(URL(string: "https://catalog.invalid/index.js"))
        let old = #"{"catpawSchema":6,"sites":[{"key":"catpaw.pianku","type":3,"api":"catpaw:pianku","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        let doc = try ConfigurationDocument(name: "Saved", origin: origin, data: Data(old.utf8))
        var saved = ConfigurationCollection()
        try saved.upsert(doc)
        try JSONEncoder().encode(saved).write(to: file)
        let model = LibraryModel(storage: file, readDirectory: { _ in
            let partial = #"{"homes":{},"hasCharts":true,"hasDrives":true}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(partial.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active?.data, doc.data)
        XCTAssertTrue(model.site?.canLoadCatalog == true)
        XCTAssertEqual(try JSONDecoder().decode(ConfigurationCollection.self, from: Data(contentsOf: file)).active?.data, doc.data)
    }
}
