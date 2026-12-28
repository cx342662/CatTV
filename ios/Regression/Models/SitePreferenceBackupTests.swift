import CatTVCore
import XCTest
@testable import CatTV

final class SitePreferenceBackupTests: XCTestCase {
    @MainActor
    private func withArchive(_ body: (SitePreferenceArchive) throws -> Void) throws {
        let name = UUID().uuidString
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(name, isDirectory: true)
        let preferences = try XCTUnwrap(UserDefaults(suiteName: name))
        defer {
            preferences.removePersistentDomain(forName: name)
            try? FileManager.default.removeItem(at: directory)
        }
        let accounts = DriveAccounts(preferences: preferences)
        try body(SitePreferenceArchive(directory: directory, preferences: preferences, accounts: accounts))
    }

    @MainActor
    func testLocalArchiveExcludesPrivateValuesAndRestoresOnlyPreferences() throws {
        try withArchive { archive in
            let defaults = archive.preferences
            XCTAssertNil(try archive.savedAt())
            defaults.set("excluded-url", forKey: "CatTV.epgURL")
            defaults.set("excluded-profile", forKey: "CatTV.webProfile." + CloudShare.Provider.quark.rawValue)
            defaults.set("excluded-history", forKey: "CatTV.history")
            defaults.set(false, forKey: "CatTV.immersivePosters")
            defaults.set(false, forKey: "CatTV.heroRotate")
            defaults.set(5, forKey: "CatTV.heroCount")
            defaults.set(3, forKey: "CatTV.homeColumns")
            archive.accounts.setOrder([.baidu, .quark])
            let order = archive.accounts.manualOrder
            _ = try archive.save()
            XCTAssertNotNil(try archive.savedAt())
            let bytes = try Data(contentsOf: archive.file)
            let object = try XCTUnwrap(JSONSerialization.jsonObject(with: bytes) as? [String: Any])
            XCTAssertEqual(Set(object.keys), ["version", "savedAt", "manualOrder", "immersivePosters",
                                              "heroRotate", "heroCount", "homeColumns"])
            XCTAssertFalse(String(decoding: bytes, as: UTF8.self).contains("excluded-"))
            defaults.set("current-url", forKey: "CatTV.epgURL")
            defaults.set(true, forKey: "CatTV.immersivePosters")
            defaults.set(true, forKey: "CatTV.heroRotate")
            defaults.set(10, forKey: "CatTV.heroCount")
            defaults.set(6, forKey: "CatTV.homeColumns")
            archive.accounts.setOrder([])
            try archive.restore()
            XCTAssertEqual(archive.accounts.manualOrder, order)
            XCTAssertEqual(DriveAccounts(preferences: defaults).manualOrder, order)
            XCTAssertFalse(defaults.bool(forKey: "CatTV.immersivePosters"))
            XCTAssertFalse(defaults.bool(forKey: "CatTV.heroRotate"))
            XCTAssertEqual(defaults.integer(forKey: "CatTV.heroCount"), 5)
            XCTAssertEqual(defaults.integer(forKey: "CatTV.homeColumns"), 3)
            XCTAssertEqual(defaults.string(forKey: "CatTV.epgURL"), "current-url")
            XCTAssertEqual(defaults.string(forKey: "CatTV.history"), "excluded-history")
            XCTAssertEqual(defaults.string(forKey: "CatTV.webProfile." + CloudShare.Provider.quark.rawValue),
                           "excluded-profile")
        }
    }

    @MainActor
    func testAutomaticOrderAndDefaultValuesSurviveRestore() throws {
        try withArchive { archive in
            _ = try archive.save()
            archive.accounts.setOrder([.ali])
            archive.preferences.set(false, forKey: "CatTV.heroRotate")
            try archive.restore()
            XCTAssertTrue(archive.accounts.manualOrder.isEmpty)
            XCTAssertTrue(archive.preferences.bool(forKey: "CatTV.heroRotate"))
            XCTAssertTrue(archive.preferences.bool(forKey: "CatTV.immersivePosters"))
            XCTAssertEqual(archive.preferences.integer(forKey: "CatTV.heroCount"), 7)
            XCTAssertEqual(archive.preferences.integer(forKey: "CatTV.homeColumns"), 0)
        }
    }

    @MainActor
    func testRejectsMissingCorruptOrUnsupportedSnapshotBeforeChangingSettings() throws {
        try withArchive { archive in
            XCTAssertThrowsError(try archive.restore())
            _ = try archive.save()
            let original = try JSONSerialization.jsonObject(with: Data(contentsOf: archive.file))
            let record = try XCTUnwrap(original as? [String: Any])
            archive.accounts.setOrder([.uc])
            let previousOrder = archive.accounts.manualOrder
            archive.preferences.set(10, forKey: "CatTV.heroCount")
            let changes: [String: Any] = ["version": 2, "heroCount": 800, "homeColumns": -1,
                                           "manualOrder": ["unknown"]]
            for (key, value) in changes {
                var invalid = record
                invalid[key] = value
                try JSONSerialization.data(withJSONObject: invalid).write(to: archive.file)
                XCTAssertThrowsError(try archive.restore())
                XCTAssertEqual(archive.accounts.manualOrder, previousOrder)
                XCTAssertEqual(archive.preferences.integer(forKey: "CatTV.heroCount"), 10)
            }
            try Data("broken".utf8).write(to: archive.file)
            XCTAssertThrowsError(try archive.restore())
            XCTAssertEqual(archive.accounts.manualOrder, previousOrder)
            XCTAssertEqual(archive.preferences.integer(forKey: "CatTV.heroCount"), 10)
        }
    }
}
