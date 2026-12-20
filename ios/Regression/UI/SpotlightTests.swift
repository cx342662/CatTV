import XCTest

final class SpotlightTests: XCTestCase {
    private func capture(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func testImportQRManualSwipeAndRelaunchWithoutSpotlight() throws {
        continueAfterFailure = false
        let server = try FixtureServer()
        defer { server.stop() }
        let app = XCUIApplication()
        app.launchArguments = ["-CatTV.heroRotate", "NO", "-CatTV.heroCount", "7"]
        app.launch()
        XCTAssertTrue(app.buttons["nav-settings"].waitForExistence(timeout: 30))
        app.buttons["nav-settings"].tap()
        let field = app.textFields["配置地址"]
        XCTAssertTrue(field.waitForExistence(timeout: 20))
        field.tap()
        field.typeText(server.baseURL + "/config.json")
        app.buttons["导入配置"].tap()
        XCTAssertTrue(app.buttons["配置二维码"].waitForExistence(timeout: 45))
        app.buttons["配置二维码"].tap()
        XCTAssertTrue(app.navigationBars["配置二维码"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.staticTexts["无法生成二维码"].exists)
        capture(app, "settings-qr")
        app.navigationBars.buttons["完成"].tap()
        XCTAssertTrue(app.buttons["nav-home"].waitForExistence(timeout: 15))
        app.buttons["nav-home"].tap()
        let first = app.buttons["spotlight-fixture-1"]
        XCTAssertTrue(first.waitForExistence(timeout: 30))
        let loaded = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "海报已加载"), object: first)
        XCTAssertEqual(XCTWaiter.wait(for: [loaded], timeout: 30), .completed)
        Thread.sleep(forTimeInterval: 6)
        XCTAssertTrue(first.isHittable)
        capture(app, "dark-spotlight-paused")
        first.swipeLeft()
        let second = app.buttons["spotlight-fixture-2"]
        let swiped = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in second.exists && second.isHittable }, object: second)
        XCTAssertEqual(XCTWaiter.wait(for: [swiped], timeout: 20), .completed)
        let secondLoaded = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "海报已加载"), object: second)
        XCTAssertEqual(XCTWaiter.wait(for: [secondLoaded], timeout: 25), .completed)
        capture(app, "dark-spotlight-swiped")
        second.tap()
        XCTAssertTrue(app.buttons["episode-0"].waitForExistence(timeout: 30))
        let follow = app.buttons["追剧"]
        XCTAssertTrue(follow.waitForExistence(timeout: 15))
        follow.tap()
        XCTAssertTrue(app.buttons["取消追剧"].waitForExistence(timeout: 15))
        app.terminate()
        app.launchArguments = ["-CatTV.immersivePosters", "NO"]
        app.launch()
        XCTAssertTrue(app.buttons["video-fixture-1"].waitForExistence(timeout: 45))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "spotlight-")).firstMatch.exists)
        capture(app, "dark-grid-relaunch")
        app.buttons["nav-following"].tap()
        XCTAssertTrue(app.navigationBars["追剧"].waitForExistence(timeout: 15))
        let saved = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "CI Fixture Video")).firstMatch
        XCTAssertTrue(saved.waitForExistence(timeout: 20))
        capture(app, "following-relaunch")
        saved.tap()
        XCTAssertTrue(app.buttons["取消追剧"].waitForExistence(timeout: 30))
        app.buttons["取消追剧"].tap()
        XCTAssertTrue(app.buttons["追剧"].waitForExistence(timeout: 15))
    }
}
