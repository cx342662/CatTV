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
