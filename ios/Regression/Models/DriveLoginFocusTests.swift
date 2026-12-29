import XCTest
import CatTVCore
import WebKit
@testable import CatTV

final class DriveLoginFocusTests: XCTestCase {
    func testOnlyLoginVisitsAndApprovedRoutesCanFocus() throws {
        for provider in CloudShare.Provider.allCases {
            let login = DriveVisit(provider: provider, purpose: .login)
            let files = DriveVisit(provider: provider, purpose: .files)
            XCTAssertTrue(login.allowsLoginFocus(login.origin), provider.rawValue)
            XCTAssertFalse(files.allowsLoginFocus(login.origin))
        }
        let login = DriveVisit(provider: .quark, purpose: .login)
        for address in ["https://pan.quark.cn/s/fixture", "https://pan.quark.cn/preview/123",
                        "https://pan.quark.cn/list#/preview/123", "https://pan.quark.cn/file/123",
                        "https://pan.quark.cn/login/share/123", "https://pan.baidu.com/login",
                        "http://pan.quark.cn/login", "https://pan.quark.cn.invalid/login"] {
            XCTAssertFalse(login.allowsLoginFocus(try XCTUnwrap(URL(string: address))))
        }
        XCTAssertTrue(login.allowsLoginFocus(try XCTUnwrap(URL(string: "https://pan.quark.cn/login"))))
    }

    @MainActor
    func testDesktopFileAccessDoesNotInheritSignInZoom() throws {
        let name = UUID().uuidString
        let preferences = try XCTUnwrap(UserDefaults(suiteName: name))
        let profiles = DriveAccounts(preferences: preferences)
        defer {
            profiles.set(false, for: .quark)
            preferences.removePersistentDomain(forName: name)
        }
        profiles.set(true, for: .quark)
        let login = DriveVisit(provider: .quark, purpose: .login).webConfiguration(using: profiles)
        let files = DriveVisit(provider: .quark, purpose: .files).webConfiguration(using: profiles)
        XCTAssertTrue(login.ignoresViewportScaleLimits)
        XCTAssertFalse(files.ignoresViewportScaleLimits)
        XCTAssertTrue(login.websiteDataStore === files.websiteDataStore)
        XCTAssertEqual(files.defaultWebpagePreferences.preferredContentMode, .desktop)
        let other = DriveVisit(provider: .baidu, purpose: .login).webConfiguration(using: profiles)
        XCTAssertFalse(login.websiteDataStore === other.websiteDataStore)
    }

    func testGeometryUsesCurrentZoomOffsetAndMaximum() throws {
        let size = CGSize(width: 390, height: 844)
        let box: [NSNumber] = [0.4, 0.2, 0.2, 0.4]
        let target = try XCTUnwrap(DriveLoginFocus.target(box, viewport: size, offset: CGPoint(x: 20, y: 80),
                                                        scale: 0.5, maximum: 4))
        XCTAssertEqual(target.midX, 430, accuracy: 0.01)
        XCTAssertEqual(target.midY, 835.2, accuracy: 0.01)
        XCTAssertEqual(target.width, 312, accuracy: 0.01)
        let capped = try XCTUnwrap(DriveLoginFocus.target(box, viewport: size, offset: .zero, scale: 1, maximum: 1.5))
        XCTAssertEqual(capped.width, 260, accuracy: 0.01)
    }

    func testIgnoreMissingInvisibleOrAlreadyFullSizeGeometry() {
        let boxes: [[NSNumber]] = [[], [0, 0, 1, 1], [0, 0, 0, 0.1], [0, 0, 0.2],
                                   [1.1, 0, 0.2, 0.3], [-1, 0, 0.1, 0.1], [0, 0, 0.4, NSNumber(value: Double.nan)]]
        for box in boxes {
            XCTAssertNil(DriveLoginFocus.target(box, viewport: CGSize(width: 390, height: 844),
                                               offset: .zero, scale: 1, maximum: 4))
        }
    }
}
