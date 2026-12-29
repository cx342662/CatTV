import XCTest
import CatTVCore
@testable import CatTV

final class CatPawUpgradeTests: XCTestCase {
    func testDirectoryRecoveryDistinguishesPlaceholdersFromManualChoices() throws {
        func video(_ address: String) throws -> Video {
            let fields = ["vod_id": "a", "vod_name": "Series", "vod_play_url": address]
            return try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: fields))
        }
        for address in ["", "#", "正片$", "第1集$ NULL #第2集$undefined", "HD$about:blank$$$#"] {
            XCTAssertFalse(try video(address).hasDirectoryOptions, address)
        }
        for address in ["预告$https://media.invalid/trailer.mp4", "第1集$null#第2集$opaque-id",
                        "分享$https://pan.quark.cn/s/123456789abc"] {
            XCTAssertTrue(try video(address).hasDirectoryOptions, address)
        }
    }

    @MainActor
    func testEmptyDetailRecoveryExcludesFailedSiteAndRejectsWrongYear() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let raw = #"""
        {"catpawSchema":9,"sites":[
            {"key":"catpaw.guazi","type":3,"api":"catpaw:guazi","catpawDeclared":true,"ext":{"catpawHomes":["https://failed.invalid/"]}},
            {"key":"catpaw.feed.other.invalid","type":1,"api":"https://other.invalid/api.php/provide/vod","catpawDeclared":true},
            {"key":"disabled","type":1,"api":"https://disabled.invalid/api","catpawDeclared":true,"searchable":0}
        ]}
        """#
        _ = try saveIndex(raw, at: file)
        let repository = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertEqual(url.host, "other.invalid")
            let params = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems)
            if params.contains(where: { $0.name == "wd" && $0.value == "Series" }) {
                return Data(#"{"list":[{"vod_id":"wrong","vod_name":"Series","vod_year":"2001"},{"vod_id":"right","vod_name":"Series","vod_year":"2025","vod_play_url":"EP1$null"}]}"#.utf8)
            }
            XCTAssertTrue(params.contains(where: { $0.name == "ids" && $0.value == "right" }))
            return Data(#"{"list":[{"vod_id":"right","vod_name":"Series","vod_year":"2025","vod_play_from":"HD","vod_play_url":"EP1$https://media.invalid/one.mp4"}]}"#.utf8)
        })
        let model = LibraryModel(storage: file, catalog: repository)
        let item = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"old","vod_name":"Series","vod_year":"2025"}"#.utf8))
        let routes = FeatureRoutes()
        await routes.find(item, source: model.site, library: model, playback: PlaybackModel(), excluding: "catpaw.guazi")
        XCTAssertEqual(routes.total, 1)
        XCTAssertEqual(routes.choices.map(\.id), ["catpaw.feed.other.invalid"])
        XCTAssertEqual(routes.selected?.videos.map(\.id), ["right"])
        XCTAssertEqual(model.site?.key, "catpaw.guazi")
    }

    private func saveIndex(_ raw: String, at file: URL) throws -> ConfigurationDocument {
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/index.js.md5"))
        let doc = try ConfigurationDocument(name: "Catalog", origin: origin, data: Data(raw.utf8))
        var saved = ConfigurationCollection()
        try saved.upsert(doc)
        try saved.selectSource("catpaw.guazi")
        try JSONEncoder().encode(saved).write(to: file)
        return doc
    }

    @MainActor
    func testVersionEightFallbackRefreshesOnceAndCountsRegistrySeparately() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let old = #"{"catpawSchema":8,"sites":[{"key":"catpaw.guazi","type":3,"api":"catpaw:guazi","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        let doc = try saveIndex(old, at: file)
        let repo = CatalogRepository(directoryReader: { _ in throw SourceError.invalidURL })
        let model = LibraryModel(storage: file, catalog: repo, readDirectory: { _ in
            let new = #"""
            {"homes":{"guazi":["https://catalog.invalid/"],"pianku":["https://extra.invalid/"]},
             "hasCharts":false,"hasDrives":false,"manifest":[
                {"key":"baseset","name":"配置|中心","type":3,"searchable":false,"isIndexSource":false,"isHidden":false},
                {"key":"guazi","name":"瓜子|秒播","type":3,"searchable":true,"isIndexSource":false,"isHidden":false}
             ]}
            """#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(new.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active?.id, doc.id)
        XCTAssertEqual(model.site?.key, "catpaw.guazi")
        XCTAssertEqual(model.configuration?.sites.filter(\.isCatPawDeclared).map(\.name), ["配置|中心", "瓜子|秒播"])
        XCTAssertTrue(model.catPawStatus?.contains("猫源首页 2 个 · 模块首页 1 个") == true)
        let reopened = LibraryModel(storage: file, catalog: repo, readDirectory: { _ in
            XCTFail("Do not re-fetch an upgraded directory")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(reopened.updatingCatPaw)
        XCTAssertEqual(reopened.configuration?.sites.count, 3)
    }

    @MainActor
    func testCompleteVersionEightReopensOfflineAndRejectsMissingRegistration() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let old = #"{"catpawSchema":8,"sites":[{"key":"catpaw.guazi","type":3,"api":"catpaw:guazi","catpawDeclared":true,"ext":{"catpawHomes":["https://catalog.invalid/"]}},{"key":"catpaw.extra","type":3,"api":"catpaw:extra","catpawDeclared":true}]}"#
        let doc = try saveIndex(old, at: file)
        let model = LibraryModel(storage: file, readDirectory: { _ in
            let fallback = #"{"homes":{"guazi":["https://catalog.invalid/"]},"hasCharts":false,"hasDrives":false}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(fallback.utf8))
        })
        XCTAssertFalse(model.updatingCatPaw)
        model.refreshCatPaw()
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active, doc)
        XCTAssertEqual(try JSONDecoder().decode(ConfigurationCollection.self, from: Data(contentsOf: file)).active, doc)
        XCTAssertTrue(model.catPawStatus?.contains("注册列表") == true)
    }

    @MainActor
    func testSmallerDeclaredListCanReplaceOlderList() async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let old = #"{"catpawSchema":8,"sites":[{"key":"catpaw.guazi","type":3,"api":"catpaw:guazi","catpawDeclared":true,"ext":{"catpawHomes":["https://catalog.invalid/"]}},{"key":"catpaw.extra","type":3,"api":"catpaw:extra","catpawDeclared":true}]}"#
        _ = try saveIndex(old, at: file)
        let repo = CatalogRepository(directoryReader: { _ in throw SourceError.invalidURL })
        let model = LibraryModel(storage: file, catalog: repo, readDirectory: { _ in
            let updates = #"""
            {"homes":{"guazi":["https://catalog.invalid/"]},"hasCharts":false,"hasDrives":false,
             "manifest":[{"key":"guazi","name":"瓜子|秒播","type":3,"searchable":true,"isIndexSource":false,"isHidden":false}]}
            """#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(updates.utf8))
        })
        model.refreshCatPaw()
        await model.waitForCatPaw()
        XCTAssertEqual(model.configuration?.sites.map(\.name), ["瓜子|秒播"])
        XCTAssertEqual(model.site?.key, "catpaw.guazi")
    }

    @MainActor
    func testSettingsBeforeCatalogDoesNotReplaceHomeOrAlterSavedConfiguration() throws {
        let origin = try XCTUnwrap(URL(string: "https://service.invalid/config"))
        let payload = #"""
        {"data":{"video":{"webui":"/settings","sites":[
          {"key":"settings","api":"/spider/baseset/3","indexs":1},
          {"key":"films","api":"/spider/films/3"}
        ]}}}
        """#
        let input = try ConfigurationImport.prepare(Data(payload.utf8), origin: origin)
        let doc = try ConfigurationDocument(name: "Service", origin: origin, data: input.data)
        var saved = ConfigurationCollection()
        try saved.upsert(doc)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let bytes = try JSONEncoder().encode(saved)
        try bytes.write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }

        let model = LibraryModel(storage: file)
        XCTAssertEqual(model.site?.key, "films")
        XCTAssertTrue(model.showsCatPawSettings)
        XCTAssertEqual(model.stationSettingsURL?.absoluteString, "https://service.invalid/settings")
        XCTAssertEqual(model.searchSites.map(\.key), ["films"])
        let control = try XCTUnwrap(model.configuration?.sites.first)
        model.select(control)
        XCTAssertEqual(model.pluginToInspect?.drivePanel, .configuration)
        XCTAssertEqual(model.site?.key, "films")
        XCTAssertEqual(model.collection, saved)
        XCTAssertEqual(try Data(contentsOf: file), bytes)
    }

    @MainActor
    func testSwitchingToAnOrdinarySubscriptionDropsTheCatSettingsRoute() throws {
        let origin = try XCTUnwrap(URL(string: "https://service.invalid/config"))
        let payload = #"{"website":"/website","video":{"sites":[{"key":"settings","api":"/spider/baseset/3"}]}}"#
        let imported = try ConfigurationImport.prepare(Data(payload.utf8), origin: origin)
        let service = try ConfigurationDocument(name: "Service", origin: origin, data: imported.data)
        let plain = try ConfigurationDocument(name: "Plain", origin: nil,
            data: Data(#"{"sites":[{"key":"menu","name":"配置中心","api":"csp_PanConfigGuard","type":3}]}"#.utf8))
        var saved = ConfigurationCollection()
        try saved.upsert(plain)
        try saved.upsert(service)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        try JSONEncoder().encode(saved).write(to: file)
        let model = LibraryModel(storage: file)
        XCTAssertEqual(model.stationSettingsURL?.path, "/website")
        model.activate(plain.id)
        XCTAssertFalse(model.showsCatPawSettings)
        XCTAssertNil(model.stationSettingsURL)
        model.activate(service.id)
        XCTAssertTrue(model.showsCatPawSettings)
        XCTAssertEqual(model.stationSettingsURL?.path, "/website")
    }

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
        XCTAssertTrue(reopen.showsCatPawSettings)
        XCTAssertEqual(reopen.catPawSettings, .scriptIndex)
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
