import XCTest
import UIKit

final class NavigationTests: XCTestCase {
    func testNavigationAndInvalidConfigurationValidation() throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let app = XCUIApplication()
        app.launchArguments += ["-CatTV.keepPlayerControls", "YES"]
        if UIDevice.current.userInterfaceIdiom == .pad {
            app.launchArguments += ["-CatTV.heroRotate", "NO"]
        }
        continueAfterFailure = false
        app.launch()
        XCTAssertEqual(app.tabBars.count, 0)
        if UIDevice.current.userInterfaceIdiom == .pad {
            try verifyTablet(app, server: server)
            return
        }
        XCTAssertTrue(app.buttons["nav-home"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["nav-records"].exists)
        XCTAssertTrue(app.buttons["nav-brands"].exists)
        XCTAssertTrue(app.buttons["nav-settings"].exists)
        capture(app, name: "home-empty-state")
        app.buttons["nav-settings"].tap()
        XCTAssertTrue(app.buttons["手动新增"].waitForExistence(timeout: 5))
        app.buttons["手动新增"].tap()
        let name = app.textFields["配置名称"]
        XCTAssertTrue(name.waitForExistence(timeout: 5))
        name.tap()
        name.typeText("Invalid Test")
        let editor = app.textViews.firstMatch
        editor.tap()
        editor.typeText("broken-json")
        app.navigationBars.buttons["保存"].tap()
        XCTAssertTrue(app.alerts["配置错误"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.alerts["配置错误"].staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "未识别")).firstMatch.exists)
        capture(app, name: "configuration-validation")
        app.alerts["配置错误"].buttons["确定"].tap()
        XCTAssertTrue(app.navigationBars["新增配置"].exists)
        XCTAssertTrue(name.exists)
        app.navigationBars.buttons["取消"].tap()
        XCTAssertTrue(app.buttons["手动新增"].waitForExistence(timeout: 5))
        app.buttons["nav-brands"].tap()
        XCTAssertTrue(app.buttons["studio-c420"].waitForExistence(timeout: 5))
        app.buttons["nav-records"].tap()
        XCTAssertTrue(app.staticTexts["暂无播放记录"].waitForExistence(timeout: 5))
        capture(app, name: "records-empty-state")
        app.buttons["nav-favorites"].tap()
        XCTAssertTrue(app.staticTexts["暂无收藏"].waitForExistence(timeout: 5))
        app.buttons["nav-following"].tap()
        XCTAssertTrue(app.staticTexts["暂无追剧"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["following-calendar"].exists)
        app.buttons["nav-settings"].tap()
        XCTAssertTrue(app.buttons["手动新增"].waitForExistence(timeout: 10))
        app.buttons["手动新增"].tap()
        XCTAssertTrue(editor.waitForExistence(timeout: 10))
        editor.tap()
        editor.typeText(server.baseURL + "/warehouse.json")
        capture(app, name: "manual-link-in-json")
        app.navigationBars.buttons["保存"].tap()
        let subscription = app.buttons["CI Subscription"]
        // Allow the URLSession request to finish or report an error on slow simulators.
        let loadedWarehouse = subscription.waitForExistence(timeout: 70)
        XCTAssertTrue(loadedWarehouse, "Subscription import: \(app.debugDescription)")
        subscription.tap()
        XCTAssertTrue(app.images["active-configuration"].waitForExistence(timeout: 70))
        XCTAssertTrue(app.staticTexts["import-status"].label.contains("支持 1 个"))
        capture(app, name: "mixed-import-status")
        app.buttons["nav-home"].tap()
        let selectedHome = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "已选中"), object: app.buttons["nav-home"])
        XCTAssertEqual(XCTWaiter.wait(for: [selectedHome], timeout: 30), .completed, app.debugDescription)
        let video = app.buttons["video-fixture-1"]
        XCTAssertTrue(video.waitForExistence(timeout: 15))
        let posterLoaded = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "海报已加载"), object: video)
        let posterResult = XCTWaiter.wait(for: [posterLoaded], timeout: 15)
        capture(app, name: "catalog-from-ci-fixture-server")
        let spotlight = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "spotlight-")).firstMatch
        XCTAssertTrue(spotlight.waitForExistence(timeout: 15))
        let viewport = app.frame
        var initialSlide: String?
        let rotated = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            guard let current = try? spotlight.snapshot(), current.identifier.hasPrefix("spotlight-") else { return false }
            let rect = current.frame
            guard current.isEnabled, (current.value as? String) == "海报已加载",
                  rect.intersection(viewport).width > viewport.width * 0.85,
                  rect.intersection(viewport).height > viewport.height * 0.55,
                  abs(rect.midX - viewport.midX) < 3 else { return false }
            guard let first = initialSlide else { initialSlide = current.identifier; return false }
            return current.identifier != first
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [rotated], timeout: 35), .completed)
        capture(app, name: "spotlight-rotated")
        XCTAssertEqual(posterResult, .completed, "Poster state: \(String(describing: video.value))")
        app.buttons["source-picker"].tap()
        XCTAssertTrue(app.navigationBars["影视源（97）"].waitForExistence(timeout: 12))
        XCTAssertTrue(app.buttons["source-row-plugin"].waitForExistence(timeout: 8))
        capture(app, name: "all-plugin-sources")
        let cspCenter = app.descendants(matching: .any).matching(identifier: "source-csp-center").firstMatch
        XCTAssertTrue(cspCenter.waitForExistence(timeout: 10))
        cspCenter.tap()
        XCTAssertTrue(app.navigationBars["CSP 站点"].waitForExistence(timeout: 12))
        capture(app, name: "csp-center")
        app.buttons["close-csp-center"].tap()
        XCTAssertTrue(app.navigationBars["影视源（97）"].waitForExistence(timeout: 12))
        let sourceSearch = app.searchFields.firstMatch
        sourceSearch.tap()
        sourceSearch.typeText("Plugin 95")
        XCTAssertTrue(app.buttons["source-row-extra95"].waitForExistence(timeout: 10))
        app.buttons["source-row-extra95"].tap()
        XCTAssertTrue(app.navigationBars["Plugin 95"].waitForExistence(timeout: 12))
        app.navigationBars.buttons["关闭"].tap()
        XCTAssertTrue(video.waitForExistence(timeout: 10))
        XCTAssertGreaterThanOrEqual(video.frame.minX, app.frame.minX)
        XCTAssertLessThanOrEqual(video.frame.maxX, app.frame.maxX)
        XCTAssertLessThan(video.frame.width, app.frame.width / 2)
        let scrollStart = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72))
        let scrollEnd = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.43))
        scrollStart.press(forDuration: 0.1, thenDragTo: scrollEnd)
        capture(app, name: "catalog-glass-over-scrolled-posters")
        for _ in 0..<6 where !video.isHittable { app.swipeDown() }
        XCTAssertTrue(video.isHittable)
        video.tap()
        let episode = app.buttons["episode-0"]
        XCTAssertTrue(episode.waitForExistence(timeout: 15))
        episode.tap()
        let progress = app.staticTexts["playback-progress"]
        let advances = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: progress)
        let playbackResult = XCTWaiter.wait(for: [advances], timeout: 125)
        capture(app, name: "web-parser-proxy-native-playback-ci-fixture")
        XCTAssertEqual(playbackResult, .completed, "Playback state: \(app.debugDescription)")
        app.buttons["全屏播放"].tap()
        let picker = app.buttons["全屏选集"]
        XCTAssertTrue(picker.waitForExistence(timeout: 15))
        picker.tap()
        let backup = app.buttons["expanded-line-1"]
        XCTAssertTrue(backup.waitForExistence(timeout: 25))
        backup.tap()
        let order = app.buttons["expanded-episode-order"]
        XCTAssertTrue(order.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["continue-same-episode"].waitForExistence(timeout: 10))
        order.tap()
        let episodeOne = app.buttons["expanded-episode-0"]
        let episodeTwo = app.buttons["expanded-episode-1"]
        XCTAssertTrue(episodeTwo.waitForExistence(timeout: 5))
        let reversed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            episodeTwo.frame.midX < episodeOne.frame.midX || episodeTwo.frame.midY < episodeOne.frame.midY
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [reversed], timeout: 6), .completed)
        capture(app, name: "episode-descending-and-continue")
        order.tap()
        episodeTwo.tap()
        let title = app.staticTexts["expanded-title"]
        let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label CONTAINS %@", "Episode 2"), object: title)
        XCTAssertEqual(XCTWaiter.wait(for: [changed], timeout: 110), .completed)
        capture(app, name: "expanded-backup-episode")
        let exitPlayer = app.buttons["退出全屏"]
        if !exitPlayer.exists { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        let audio = app.buttons["音轨"]
        XCTAssertTrue(audio.waitForExistence(timeout: 5))
        audio.tap()
        XCTAssertTrue(app.navigationBars["音轨"].waitForExistence(timeout: 10))
        app.navigationBars.buttons["关闭"].tap()
        let subtitles = app.buttons["字幕"]
        if !exitPlayer.exists { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        XCTAssertTrue(subtitles.waitForExistence(timeout: 5))
        subtitles.tap()
        XCTAssertTrue(app.buttons["导入 SRT / WebVTT 文件"].waitForExistence(timeout: 10))
        let remoteCaption = app.textFields["网络字幕地址"]
        remoteCaption.tap()
        remoteCaption.typeText(server.baseURL + "/ci.vtt")
        app.buttons["加载网络字幕"].tap()
        XCTAssertTrue(app.staticTexts["ci.vtt"].waitForExistence(timeout: 15))
        app.navigationBars.buttons["关闭"].tap()
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        let landscape = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.width > app.frame.height
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [landscape], timeout: 15), .completed)
        if !exitPlayer.exists { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        let previous = app.buttons["expanded-previous"]
        let next = app.buttons["expanded-next"]
        XCTAssertTrue(previous.waitForExistence(timeout: 5))
        XCTAssertTrue(next.exists)
        XCTAssertTrue(previous.isEnabled)
        XCTAssertFalse(next.isEnabled)
        capture(app, name: "expanded-landscape-controls")
        XCUIDevice.shared.orientation = .portrait
        if !exitPlayer.exists { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        exitPlayer.tap()
        let resumed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [resumed], timeout: 30), .completed)
        let portrait = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.height > app.frame.width
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [portrait], timeout: 15), .completed)
        let intro = app.steppers["skip-intro"]
        func openPlaybackSettings() {
            let settings = app.buttons["播放设置"]
            if !settings.isHittable { app.swipeUp() }
            XCTAssertTrue(settings.waitForExistence(timeout: 5))
            settings.tap()
            XCTAssertTrue(app.navigationBars["播放设置"].waitForExistence(timeout: 10))
            XCTAssertTrue(intro.waitForExistence(timeout: 5))
        }
        func verifyIntro(_ seconds: Int) {
            let value = XCTNSPredicateExpectation(
                predicate: NSPredicate(format: "label == %@", "片头 \(seconds) 秒"), object: intro)
            XCTAssertEqual(XCTWaiter.wait(for: [value], timeout: 5), .completed)
        }
        openPlaybackSettings()
        verifyIntro(0)
        // SwiftUI can expose the whole row as one Stepper with no button
        // descendants. Its centre is the label, not a tappable part.
        let increment = intro.buttons.element(boundBy: 1)
        if increment.exists && increment.isHittable {
            increment.tap()
        } else {
            let row = intro.frame
            let plus = CGPoint(x: row.maxX - 38, y: row.midY)
            XCTAssertTrue(app.frame.contains(plus))
            app.coordinate(withNormalizedOffset: .zero)
                .withOffset(CGVector(dx: plus.x - app.frame.minX, dy: plus.y - app.frame.minY)).tap()
        }
        verifyIntro(5)
        app.navigationBars["播放设置"].buttons["关闭"].tap()
        openPlaybackSettings()
        verifyIntro(5)
        app.buttons["skip-reset"].tap()
        verifyIntro(0)
        let commentSettings = app.buttons["comment-settings"]
        if !commentSettings.isHittable { app.swipeUp() }
        XCTAssertTrue(commentSettings.waitForExistence(timeout: 10))
        commentSettings.tap()
        let commentAddress = app.textFields["弹幕地址"]
        XCTAssertTrue(commentAddress.waitForExistence(timeout: 10))
        commentAddress.tap()
        commentAddress.typeText(server.baseURL + "/comments.json")
        app.buttons["加载弹幕"].tap()
        let count = app.staticTexts["comment-count"]
        XCTAssertTrue(count.waitForExistence(timeout: 15))
        XCTAssertEqual(count.label, "已加载 2 条弹幕")
        capture(app, name: "comments-loaded")
        app.navigationBars["弹幕"].buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.buttons["关闭"].waitForExistence(timeout: 10))
        app.buttons["关闭"].tap()
        let stop = app.buttons["停止播放"]
        if !stop.isHittable { app.swipeUp() }
        stop.tap()
        let reset = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "播放进度：0秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [reset], timeout: 15), .completed)
        XCTAssertFalse(app.buttons["close-playback"].exists)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.buttons["nav-records"].waitForExistence(timeout: 5))
        app.buttons["nav-records"].tap()
        app.buttons["nav-live"].tap()
        let channel = app.buttons["CI Live Channel"]
        XCTAssertTrue(channel.waitForExistence(timeout: 15))
        channel.tap()
        let liveProgress = app.staticTexts["live-playback-progress"]
        let liveAdvances = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: liveProgress)
        XCTAssertEqual(XCTWaiter.wait(for: [liveAdvances], timeout: 30), .completed)
        capture(app, name: "live-channel-native-playback-ci-fixture")
        let timerButton = app.buttons["定时退出"]
        XCTAssertTrue(timerButton.waitForExistence(timeout: 10))
        timerButton.tap()
        XCTAssertTrue(app.staticTexts["定时未开启"].waitForExistence(timeout: 10))
        app.buttons["timer-preset-15"].tap()
        XCTAssertEqual(app.textFields["timer-minutes"].value as? String, "15")
        app.buttons["开启 / 修改"].tap()
        let activeTimer = app.buttons["定时已开启"]
        XCTAssertTrue(activeTimer.waitForExistence(timeout: 10))
        activeTimer.tap()
        XCTAssertTrue(app.staticTexts["timer-countdown"].waitForExistence(timeout: 10))
        capture(app, name: "stop-timer-countdown")
        app.buttons["取消定时"].tap()
        XCTAssertTrue(timerButton.waitForExistence(timeout: 10))
        app.buttons["节目单"].tap()
        XCTAssertTrue(app.staticTexts["CI Programme"].waitForExistence(timeout: 15))
        capture(app, name: "live-programme-guide-ci-fixture")
        XCTAssertEqual(app.staticTexts.matching(identifier: "epg-start-time").firstMatch.label, "00:00")
        XCTAssertEqual(app.staticTexts.matching(identifier: "epg-end-time").firstMatch.label, "23:59")
        app.buttons["关闭节目单"].tap()
        app.buttons["停止播放"].tap()
        app.buttons["返回频道"].tap()
        app.buttons["关闭"].tap()
    }
    private func verifyTablet(_ app: XCUIApplication, server: FixtureServer) throws {
        XCUIDevice.shared.orientation = .portrait
        defer { XCUIDevice.shared.orientation = .portrait }
        let settings = app.buttons["nav-settings"]
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.height > app.frame.width && settings.exists && settings.isHittable
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 25), .completed)
        settings.tap()
        let add = app.buttons["手动新增"]
        if !add.waitForExistence(timeout: 8),
           app.buttons["nav-home"].value as? String == "已选中", settings.isHittable {
            settings.tap()
        }
        XCTAssertTrue(add.waitForExistence(timeout: 15))
        XCTAssertEqual(settings.value as? String, "已选中")
        add.tap()
        let address = app.textFields["接口地址"]
        XCTAssertTrue(address.waitForExistence(timeout: 10))
        address.tap()
        address.typeText(server.baseURL + "/plugin-only.json")
        capture(app, name: "manual-address-only")
        app.navigationBars.buttons["保存"].tap()
        let active = app.images["active-configuration"]
        let terminal = XCTNSPredicateExpectation(predicate: NSPredicate { _,_ in
            active.exists || app.alerts["配置错误"].exists
        }, object: app)
        let completion = XCTWaiter.wait(for: [terminal], timeout: 20)
        guard completion == .completed, active.exists else {
            let phase = app.alerts["配置错误"].exists ? "error alert" :
                (app.activityIndicators["正在识别配置"].exists ? "still loading" : "activation not visible")
            return XCTFail("Plugin subscription import: \(phase)")
        }
        let home = app.buttons["nav-home"]
        let editorClosed = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            !address.exists && !app.keyboards.firstMatch.exists && home.exists && home.isHittable &&
                home.frame.midY > app.frame.maxY - 150
        }, object: app)
        guard XCTWaiter.wait(for: [editorClosed], timeout: 20) == .completed else {
            return XCTFail("保存配置后首页按钮没有回到底部")
        }
        home.tap()
        let switched = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "已选中"), object: home)
        guard XCTWaiter.wait(for: [switched], timeout: 10) == .completed else {
            return XCTFail("保存配置后无法切换到首页")
        }
        // The plugin's same-origin config must resolve without a user tap.
        let tile = app.buttons["video-fixture-1"]
        XCTAssertTrue(tile.waitForExistence(timeout: 20))
        let loaded = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "海报已加载"), object: tile)
        XCTAssertEqual(XCTWaiter.wait(for: [loaded], timeout: 20), .completed)
        XCTAssertLessThan(tile.frame.width, app.frame.width / 4)
        XCTAssertLessThan(abs(app.buttons["nav-live"].frame.midX - app.frame.midX), 12)
        waitForSpotlight(app)
        capture(app, name: "ipad-portrait-home")
        XCUIDevice.shared.orientation = .landscapeLeft
        let landscape = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.width > app.frame.height && tile.frame.width < app.frame.width / 5
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [landscape], timeout: 20), .completed)
        waitForSpotlight(app)
        capture(app, name: "ipad-landscape-home")
        app.buttons["source-picker"].tap()
        let station = app.descendants(matching: .any).matching(identifier: "local-drive-settings").firstMatch
        XCTAssertTrue(station.waitForExistence(timeout: 12))
        station.tap()
        XCTAssertTrue(app.buttons["pan-refresh"].waitForExistence(timeout: 10))
        XCTAssertTrue(app.buttons["pan-tab-站源设置"].isHittable)
        XCTAssertTrue(app.buttons["pan-tab-备份数据"].isHittable)
        capture(app, name: "ipad-station-settings")
        app.navigationBars["本机网盘设置"].buttons.element(boundBy: 0).tap()
        XCTAssertTrue(app.buttons["source-close"].waitForExistence(timeout: 10))
        app.buttons["source-close"].tap()
        waitForSpotlight(app)
        tile.tap()
        let episode = app.buttons["episode-0"]
        XCTAssertTrue(episode.waitForExistence(timeout: 20))
        let progress = app.staticTexts["playback-progress"]
        XCTAssertTrue(progress.waitForExistence(timeout: 10))
        XCTAssertGreaterThan(episode.frame.minX, app.frame.midX)
        XCTAssertLessThan(progress.frame.midX, app.frame.midX)
        let match = app.buttons["match-tmdb"]
        XCTAssertTrue(match.waitForExistence(timeout: 10))
        match.tap()
        let fourth = app.buttons["match-season-4"]
        XCTAssertTrue(fourth.waitForExistence(timeout: 10))
        fourth.tap()
        capture(app, name: "ipad-match-season")
        app.buttons["match-confirm"].tap()
        XCTAssertTrue(episode.waitForExistence(timeout: 10))
        episode.tap()
        let playing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [playing], timeout: 125), .completed)
        capture(app, name: "ipad-landscape-playback")
        XCUIDevice.shared.orientation = .portrait
        let stacked = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            app.frame.width < app.frame.height && progress.frame.maxY < episode.frame.minY
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [stacked], timeout: 20), .completed)
        capture(app, name: "ipad-portrait-detail")
        let close = app.buttons["close-playback"]
        XCTAssertTrue(close.waitForExistence(timeout: 10))
        close.tap()
        let stopped = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "播放进度：0秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [stopped], timeout: 10), .completed)
        XCTAssertFalse(close.exists)
        episode.tap()
        XCTAssertTrue(close.waitForExistence(timeout: 10))
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(tile.waitForExistence(timeout: 15))
        tile.tap()
        XCTAssertTrue(progress.waitForExistence(timeout: 15))
        XCTAssertFalse(close.exists)
        XCTAssertEqual(progress.label, "播放进度：0秒")
    }
    private func waitForSpotlight(_ app: XCUIApplication) {
        let visible = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            let current = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "spotlight-")).firstMatch
            guard current.exists, (current.value as? String) == "海报已加载" else { return false }
            let frame = current.frame
            return !frame.isEmpty && app.frame.contains(CGPoint(x: frame.midX, y: frame.midY)) && current.isHittable
        }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [visible], timeout: 35), .completed)
    }
    private func capture(_ app: XCUIApplication, name: String) {
        let screenshot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        screenshot.name = name
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}
