import CatTVCore
import SwiftUI
import UIKit
import UniformTypeIdentifiers
import XCTest
@testable import CatTV

final class ConfigurationFilePickerTests: XCTestCase {
    @MainActor
    func testPickerAcceptsPythonAndGenericProviderTypesAndForwardsOnlyTheSelection() throws {
        let types = ConfigurationFilePicker.contentTypes
        XCTAssertTrue(types.contains(.item))
        XCTAssertTrue(types.contains(.data))
        XCTAssertTrue(types.contains(.json))
        let python = try XCTUnwrap(UTType(filenameExtension: "py"))
        XCTAssertTrue(types.contains(python))
        var shown = true
        var picked: [URL] = []
        let wrapper = ConfigurationFilePicker(presented: Binding(get: { shown }, set: { shown = $0 })) {
            picked.append($0)
        }
        let coordinator = wrapper.makeCoordinator()
        let controller = UIDocumentPickerViewController(forOpeningContentTypes: types, asCopy: true)
        coordinator.documentPickerWasCancelled(controller)
        XCTAssertFalse(shown)
        XCTAssertTrue(picked.isEmpty)
        shown = true
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("本地 接口.PY")
        coordinator.documentPicker(controller, didPickDocumentsAt: [file])
        XCTAssertFalse(shown)
        XCTAssertEqual(picked, [file])
    }

    @MainActor
    func testPythonFileImportsFromMainPickerAndFailedReplacementDoesNotChangeSubscription() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let storage = root.appendingPathComponent("configurations.json")
        let url = root.appendingPathComponent("本地 接口.PY")
        let code = """
        from base.spider import Spider
        class Spider(Spider):
            host = 'https://py.invalid'
            def homeContent(self, filter):
                return self.fetch(self.host + '/home').json()
            def detailContent(self, ids):
                return self.fetch(self.host + '/detail', params={'ids':ids[0]}).json()
            def playerContent(self, flag, id, vipFlags):
                return self.fetch(self.host + '/play', params={'episode':id, 'line':flag}).json()
        """
        try Data(("\u{feff}" + code.replacingOccurrences(of: "\n", with: "\r\n")).utf8).write(to: url)
        XCTAssertEqual(try ConfigurationFileReader.pythonText(at: url), code)
        let large = String(repeating: "#" + String(repeating: "x", count: 1022) + "\n", count: 128) + code
        try Data(large.utf8).write(to: url)
        XCTAssertEqual(try ConfigurationFileReader.pythonText(at: url), large)
        let repo = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.host, "py.invalid")
            return Data(#"{"list":[{"vod_id":"1","vod_name":"Sample"}]}"#.utf8)
        })
        let model = LibraryModel(storage: storage, catalog: repo)
        await model.importFile(url)
        let previous = model.collection
        let document = try XCTUnwrap(previous.active)
        XCTAssertNil(document.origin)
        XCTAssertEqual(document.name, "本地 接口")
        XCTAssertTrue(model.site?.isPythonCatalog == true)
        XCTAssertFalse(String(decoding: document.data, as: UTF8.self).contains("self.fetch"))
        XCTAssertLessThan(document.data.count, 96 * 1024)
        let saved = try Data(contentsOf: storage)
        for bytes in [Data(), Data("print('unused')".utf8),
                      Data(#"{"sites":[{"type":1,"api":"https://other.invalid/"}]}"#.utf8),
                      Data(repeating: 32, count: ConfigurationImport.pythonFileLimit + 1)] {
            try bytes.write(to: url)
            await model.importFile(url)
            XCTAssertTrue(model.importMessage?.contains("PY") == true)
            XCTAssertEqual(model.collection, previous)
            XCTAssertEqual(try Data(contentsOf: storage), saved)
        }
    }

    @MainActor
    func testDynamicSpiderCanOnlyOfferAnIndependentActiveCatalogAfterUserAction() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let storage = folder.appendingPathComponent("library.json")
        let file = folder.appendingPathComponent("unrelated.py")
        let script = """
        class GuaziClient: pass
        def setup():
            client = GuaziClient()
        class Spider(_BaseSpider):
            def homeContent(self, filter): return client.api()
            def detailContent(self, ids): return client.api()
            def playerContent(self, flag, id, vipFlags): return unknown(id)
        """
        try Data(script.utf8).write(to: file)
        let origin = try XCTUnwrap(URL(string: "https://service.invalid/config"))
        let raw = #"{"sites":[{"key":"first","api":"/spider/first/3"},{"key":"second","api":"/spider/guazi/3"}]}"#
        let imported = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let doc = try ConfigurationDocument(name: "Service", origin: origin, data: imported.data)
        var collection = ConfigurationCollection()
        try collection.upsert(doc)
        try collection.selectSource("first")
        let before = try JSONEncoder().encode(collection)
        try before.write(to: storage)
        let unavailable = LibraryModel(storage: storage, catalog: CatalogRepository(directoryReader: { _ in
            throw SourceError.invalidURL
        }))
        await unavailable.importFile(file)
        let failedOption = try XCTUnwrap(unavailable.pythonAlternative)
        do {
            try await unavailable.openPythonAlternative(failedOption)
            XCTFail("An unreachable alternative must not change the active catalog")
        } catch {
            XCTAssertFalse(unavailable.importing)
            XCTAssertEqual(unavailable.site?.key, "first")
            XCTAssertEqual(try Data(contentsOf: storage), before)
        }
        let repo = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.host, "service.invalid")
            switch request.url?.path {
            case "/spider/guazi/3/init": return Data("{}".utf8)
            case "/spider/guazi/3/home": return Data(#"{"list":[{"vod_id":"1","vod_name":"Example"}]}"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let model = LibraryModel(storage: storage, catalog: repo)
        await model.importFile(file)
        let option = try XCTUnwrap(model.pythonAlternative)
        XCTAssertEqual(option.key, "second")
        XCTAssertEqual(model.site?.key, "first")
        XCTAssertEqual(try Data(contentsOf: storage), before)
        try await model.openPythonAlternative(option)
        XCTAssertEqual(model.site?.key, "second")
        XCTAssertEqual(model.collection.documents, [doc])
        XCTAssertNil(model.pythonAlternative)
        XCTAssertEqual(model.collection.active?.data, imported.data)
    }

    @MainActor
    func testRejectedPythonImportKeepsSelectedCatPawSourceAndFile() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: root) }
        let storage = root.appendingPathComponent("subscriptions.json")
        let file = root.appendingPathComponent("large.py")
        let raw = #"{"sites":[{"key":"movie","type":4,"api":"https://catalog.invalid/spider/movie/3"}]}"#
        let origin = try XCTUnwrap(URL(string: "https://catalog.invalid/config"))
        var collection = ConfigurationCollection()
        try collection.upsert(ConfigurationDocument(name: "Cat", origin: origin, data: Data(raw.utf8)))
        try collection.selectSource("movie")
        let before = try JSONEncoder().encode(collection)
        try before.write(to: storage)
        let model = LibraryModel(storage: storage, catalog: CatalogRepository(directoryReader: { _ in
            throw SourceError.invalidURL
        }))
        XCTAssertEqual(model.site?.key, "movie")
        let padded = String(repeating: "# metadata\n", count: 10_000)
        let invalid = Data((padded + "class Spider(Spider):\n    def init(self): run_unknown()\n").utf8)
        for bytes in [invalid, Data(repeating: 35, count: ConfigurationImport.pythonFileLimit + 1)] {
            try bytes.write(to: file)
            await model.importFile(file)
            XCTAssertTrue(model.importMessage?.contains("PY") == true)
            if bytes.count > ConfigurationImport.pythonFileLimit {
                XCTAssertTrue(model.importMessage?.contains(ConfigurationImport.pythonTooLarge.localizedDescription) == true)
            }
            XCTAssertEqual(model.site?.key, "movie")
            XCTAssertEqual(model.collection, collection)
            XCTAssertEqual(try Data(contentsOf: storage), before)
        }
    }

    func testReaderRefusesDirectoriesAndPreservesOrdinaryConfigBytes() throws {
        let folder = FileManager.default.temporaryDirectory
        XCTAssertThrowsError(try ConfigurationFileReader.data(at: folder))
        let url = folder.appendingPathComponent(UUID().uuidString + ".json")
        defer { try? FileManager.default.removeItem(at: url) }
        let data = Data(#"{"sites":[]}"#.utf8)
        try data.write(to: url)
        XCTAssertEqual(try ConfigurationFileReader.data(at: url), data)
        XCTAssertThrowsError(try ConfigurationFileReader.pythonText(at: url))
    }
}
