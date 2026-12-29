import XCTest

final class SpotlightTests: XCTestCase {
    private func capture(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    private func verifyChartRelaunch(_ app: XCUIApplication, server: FixtureServer) {
        app.terminate()
        app.launchArguments = ["-CatTV.keepPlayerControls", "YES"]
        app.launch()
        XCTAssertTrue(app.buttons["nav-settings"].waitForExistence(timeout: 30))
        app.buttons["nav-settings"].tap()
        let field = app.textFields["配置地址"]
        XCTAssertTrue(field.waitForExistence(timeout: 20))
        field.tap()
        field.typeText(server.baseURL + "/chart-test.json")
        app.buttons["导入配置"].tap()
        XCTAssertTrue(app.staticTexts["import-status"].waitForExistence(timeout: 30))
        XCTAssertTrue(app.buttons["配置二维码"].waitForExistence(timeout: 30))
        app.buttons["nav-home"].tap()
        XCTAssertTrue(app.buttons["spotlight-id:movie:41"].waitForExistence(timeout: 30), app.debugDescription)
        app.terminate()
        app.launch()
        let hero = app.buttons["spotlight-id:movie:41"]
        XCTAssertTrue(hero.waitForExistence(timeout: 40), app.debugDescription)
        let loaded = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", "海报已加载"), object: hero)
        XCTAssertEqual(XCTWaiter.wait(for: [loaded], timeout: 25), .completed)
        XCTAssertLessThanOrEqual(hero.frame.minY, app.frame.minY + 3)
        XCTAssertGreaterThan(hero.frame.height, app.frame.height * 0.6)
        XCTAssertTrue(app.buttons["source-picker"].isHittable)
        capture(app, "chart-immersive-cold-start")
        app.buttons["source-picker"].tap()
        let settings = app.descendants(matching: .any).matching(identifier: "local-drive-settings").firstMatch
        XCTAssertTrue(settings.waitForExistence(timeout: 12), app.debugDescription)
        XCTAssertFalse(app.descendants(matching: .any).matching(identifier: "catpaw-station-settings").firstMatch.exists)
        settings.tap()
        XCTAssertTrue(app.buttons["pan-refresh"].waitForExistence(timeout: 12))
        capture(app, "station-configuration")
        app.buttons["pan-tab-站源设置"].tap()
        XCTAssertTrue(app.buttons["pan-search-sources"].waitForExistence(timeout: 10))
        app.buttons["pan-tab-综合设置"].tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "pan-config-priority").firstMatch.waitForExistence(timeout: 10))
        app.buttons["pan-tab-备份数据"].tap()
        XCTAssertTrue(app.buttons["pan-backup-save"].waitForExistence(timeout: 10))
        app.buttons["pan-tab-网盘登录"].tap()
        XCTAssertTrue(app.buttons["pan-refresh"].waitForExistence(timeout: 10))
        app.navigationBars["本机网盘设置"].buttons.element(boundBy: 0).tap()
        let drives = app.buttons["shortcut-cloud"]
        XCTAssertTrue(drives.waitForExistence(timeout: 15), app.debugDescription)
        drives.tap()
        XCTAssertTrue(app.buttons["drive-center-close"].waitForExistence(timeout: 12))
        capture(app, "my-drives")
        app.buttons["drive-center-close"].tap()
        let emby = app.buttons["shortcut-emby"]
        XCTAssertTrue(emby.waitForExistence(timeout: 12))
        emby.tap()
        XCTAssertTrue(app.buttons["save-emby"].waitForExistence(timeout: 12), app.debugDescription)
        capture(app, "emby-servers")
        app.navigationBars["添加 Emby"].buttons["关闭"].tap()
        let scope = app.buttons["shortcut-scope"]
        XCTAssertTrue(scope.waitForExistence(timeout: 12))
        scope.tap()
        let apply = app.buttons["scope-apply"]
        XCTAssertTrue(apply.waitForExistence(timeout: 12), app.debugDescription)
        let all = apply.label
        app.buttons["全不选"].tap()
        XCTAssertNotEqual(all, apply.label)
        app.buttons["取消"].firstMatch.tap()
        XCTAssertTrue(scope.waitForExistence(timeout: 12))
        scope.tap()
        XCTAssertTrue(apply.waitForExistence(timeout: 12))
        XCTAssertEqual(all, apply.label)
        let row = app.buttons["CI 1"]
        XCTAssertTrue(row.waitForExistence(timeout: 12))
        row.tap()
        let count = apply.label
        XCTAssertNotEqual(count, all)
        capture(app, "scope-sheet")
        apply.tap()
        XCTAssertTrue(scope.waitForExistence(timeout: 12))
        scope.tap()
        XCTAssertTrue(apply.waitForExistence(timeout: 12))
        XCTAssertEqual(count, apply.label)
        app.buttons["全选"].tap()
        XCTAssertEqual(all, apply.label)
        apply.tap()
        XCTAssertTrue(app.buttons["source-close"].waitForExistence(timeout: 12))
        app.buttons["source-close"].tap()
        XCTAssertTrue(hero.waitForExistence(timeout: 12))
        hero.tap()
        let first = app.buttons["matched-source-route7"]
        let second = app.buttons["matched-source-route8"]
        XCTAssertTrue(first.waitForExistence(timeout: 35), app.debugDescription)
        XCTAssertTrue(second.waitForExistence(timeout: 30))
        XCTAssertFalse(app.buttons["matched-source-route3"].exists)
        XCTAssertFalse(app.buttons["matched-source-disabled"].exists)
        func result(_ id: String) -> XCUIElement {
            app.descendants(matching: .any).matching(identifier: "version-" + id).firstMatch
        }
        let edition = result("route7-item-7b")
        XCTAssertTrue(edition.waitForExistence(timeout: 12), app.debugDescription)
        let quick = app.buttons["play-matched-feature"]
        XCTAssertTrue(quick.waitForExistence(timeout: 8))
        capture(app, "chart-version-results")
        first.tap()
        quick.tap()
        let time = app.staticTexts["expanded-time"]
        let running = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: time)
        XCTAssertEqual(XCTWaiter.wait(for: [running], timeout: 60), .completed)
        app.buttons["退出全屏"].firstMatch.tap()
        XCTAssertTrue(quick.waitForExistence(timeout: 15))
        let restored = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in app.frame.height > app.frame.width }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [restored], timeout: 12), .completed)
        second.tap()
        XCTAssertTrue(result("route8-item-8").waitForExistence(timeout: 10))
        XCTAssertFalse(edition.exists)
        first.tap()
        XCTAssertTrue(result("route7-item-7").waitForExistence(timeout: 10))
        XCTAssertTrue(edition.waitForExistence(timeout: 10))
        edition.tap()
        let play = app.buttons["play-feature"]
        XCTAssertTrue(play.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertTrue(app.buttons["edition-line-1"].waitForExistence(timeout: 10))
        let episode = app.buttons["edition-episode-0"]
        XCTAssertTrue(episode.waitForExistence(timeout: 10))
        capture(app, "chart-edition-detail")
        episode.tap()
        let progress = app.staticTexts["expanded-time"]
        let tick = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [tick], timeout: 65), .completed)
        let wide = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in app.frame.width > app.frame.height }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [wide], timeout: 12), .completed)
        capture(app, "chart-landscape-playing")
        app.buttons["退出全屏"].firstMatch.tap()
        XCTAssertTrue(play.waitForExistence(timeout: 15))
        let tall = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in app.frame.height > app.frame.width }, object: app)
        XCTAssertEqual(XCTWaiter.wait(for: [tall], timeout: 12), .completed)
        let continued = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value MATCHES %@", ".*:[0-9][0-9]"), object: play)
        XCTAssertEqual(XCTWaiter.wait(for: [continued], timeout: 10), .completed)
        capture(app, "resume-capsule")
        app.buttons["season-picker"].tap()
        let nextSeason = app.buttons["第2季"].firstMatch
        XCTAssertTrue(nextSeason.waitForExistence(timeout: 10), app.debugDescription)
        nextSeason.tap()
        XCTAssertTrue(app.buttons["edition-episode-2"].waitForExistence(timeout: 10))
        XCTAssertFalse(episode.exists)
        capture(app, "season-two")
        let match = app.buttons["match-tmdb"]
        match.tap()
        let fourth = app.buttons["match-season-4"]
        XCTAssertTrue(fourth.waitForExistence(timeout: 10), app.debugDescription)
        fourth.tap()
        XCTAssertTrue(fourth.isSelected)
        capture(app, "match-season-four")
        app.buttons["match-confirm"].tap()
        let onlyFourth = app.buttons["edition-episode-3"]
        XCTAssertTrue(onlyFourth.waitForExistence(timeout: 10))
        XCTAssertFalse(episode.exists)
        XCTAssertFalse(app.buttons["edition-episode-2"].exists)
        capture(app, "season-four")
        match.tap()
        XCTAssertTrue(fourth.waitForExistence(timeout: 10))
        XCTAssertTrue(fourth.isSelected)
        app.buttons["match-season-1"].tap()
        app.buttons["match-cancel"].tap()
        XCTAssertTrue(onlyFourth.waitForExistence(timeout: 10))
        XCTAssertFalse(episode.exists)
        app.buttons["edition-back"].tap()
        XCTAssertTrue(edition.waitForExistence(timeout: 15))
        XCTAssertFalse(result("route8-item-8").exists)
        app.navigationBars.buttons.firstMatch.tap()
        XCTAssertTrue(hero.waitForExistence(timeout: 15))
    }

    private func verifyEpisodeGestures(_ app: XCUIApplication) {
        app.buttons["episode-0"].tap()
        let progress = app.staticTexts["playback-progress"]
        let advanced = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label MATCHES %@", "播放进度：[1-9][0-9]*秒"), object: progress)
        XCTAssertEqual(XCTWaiter.wait(for: [advanced], timeout: 110), .completed)
        app.buttons["全屏播放"].tap()
        let select = app.buttons["全屏选集"]
        XCTAssertTrue(select.waitForExistence(timeout: 20))
        select.tap()
        let line = app.buttons["expanded-line-1"]
        XCTAssertTrue(line.waitForExistence(timeout: 20))
        line.tap()
        let target = app.buttons["expanded-episode-1"]
        XCTAssertTrue(target.waitForExistence(timeout: 15))
        target.tap()
        let title = app.staticTexts["expanded-title"]
        let center = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.50))
        let lower = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.75))
        func awaitEpisode(_ label: String, adjacentID: String) {
            let button = app.buttons[adjacentID]
            let ready = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
                title.exists && title.label.contains(label) && button.exists && button.isEnabled
            }, object: app)
            XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 45), .completed)
        }
        awaitEpisode("Episode 2", adjacentID: "expanded-previous")
        center.press(forDuration: 0.08, thenDragTo: lower)
        awaitEpisode("Episode 1", adjacentID: "expanded-next")
        lower.press(forDuration: 0.08, thenDragTo: center)
        awaitEpisode("Episode 2", adjacentID: "expanded-previous")
        capture(app, "expanded-swipe-episode")
        app.buttons["关闭播放"].firstMatch.tap()
        XCTAssertTrue(app.buttons["episode-0"].waitForExistence(timeout: 15))
        XCTAssertFalse(app.buttons["close-playback"].exists)
    }

    func testImportQRManualSwipeAndRelaunchWithoutSpotlight() throws {
        continueAfterFailure = false
        let server = try FixtureServer()
        defer { server.stop() }
        let app = XCUIApplication()
        app.launchArguments = ["-CatTV.heroRotate", "NO", "-CatTV.heroCount", "7", "-CatTV.keepPlayerControls", "YES"]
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
        verifyEpisodeGestures(app)
        let follow = app.buttons["追剧"]
        XCTAssertTrue(follow.waitForExistence(timeout: 15))
        follow.tap()
        XCTAssertTrue(app.buttons["取消追剧"].waitForExistence(timeout: 15))
        app.terminate()
        app.launchArguments = ["-CatTV.immersivePosters", "NO"]
        app.launch()
        XCTAssertTrue(app.buttons["video-fixture-1"].waitForExistence(timeout: 45))
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH %@", "spotlight-")).firstMatch.exists)
        XCTAssertTrue(app.buttons["enable-immersive"].exists)
        capture(app, "dark-grid-relaunch")
        let records = app.buttons["nav-records"]
        XCTAssertTrue(records.waitForExistence(timeout: 15))
        records.tap()
        let following = app.buttons["nav-following"]
        XCTAssertTrue(following.waitForExistence(timeout: 15))
        following.tap()
        XCTAssertTrue(app.navigationBars["记录"].waitForExistence(timeout: 15))
        let saved = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "CI Fixture Video")).firstMatch
        XCTAssertTrue(saved.waitForExistence(timeout: 20))
        capture(app, "following-relaunch")
        saved.tap()
        XCTAssertTrue(app.buttons["取消追剧"].waitForExistence(timeout: 30))
        app.buttons["取消追剧"].tap()
        XCTAssertTrue(app.buttons["追剧"].waitForExistence(timeout: 15))
        verifyChartRelaunch(app, server: server)
        verifyCatSettings(app, server: server)
    }

    private func verifyCatSettings(_ app: XCUIApplication, server: FixtureServer) {
        app.terminate()
        app.launch()
        XCTAssertTrue(app.buttons["nav-settings"].waitForExistence(timeout: 30))
        app.buttons["nav-settings"].tap()
        let field = app.textFields["配置地址"]
        XCTAssertTrue(field.waitForExistence(timeout: 15))
        field.tap()
        field.typeText(server.baseURL + "/picker/config")
        app.buttons["导入配置"].tap()
        let settings = app.descendants(matching: .any).matching(identifier: "settings-catpaw").firstMatch
        XCTAssertTrue(settings.waitForExistence(timeout: 20))
        app.buttons["nav-home"].tap()
        XCTAssertTrue(app.buttons["source-picker"].waitForExistence(timeout: 15))
        app.buttons["source-picker"].tap()
        let movie = app.buttons["source-row-movies"]
        let center = app.buttons["source-row-settings"]
        let options = app.buttons["catpaw-options"]
        XCTAssertTrue(movie.waitForExistence(timeout: 15))
        XCTAssertTrue(center.exists)
        XCTAssertTrue(app.buttons["source-row-mypan"].exists)
        XCTAssertTrue(app.buttons["catpaw-count-全部"].label.contains("3"))
        XCTAssertTrue(app.buttons["catpaw-count-猫源"].label.contains("3"))
        XCTAssertTrue(app.buttons["catpaw-settings-direct"].isHittable)
        XCTAssertTrue(app.buttons["catpaw-close-direct"].isHittable)
        XCTAssertTrue(options.isHittable)
        XCTAssertTrue(app.buttons["catpaw-count-可搜片"].exists)
        XCTAssertLessThan(movie.frame.midX, center.frame.midX)
        capture(app, "catpaw-home-grid")
        let search = app.textFields["catpaw-search"]
        search.tap()
        search.typeText("pzzx")
        XCTAssertTrue(center.waitForExistence(timeout: 5))
        XCTAssertFalse(movie.exists)
        XCTAssertTrue(app.buttons["catpaw-count-全部"].label.contains("1"))
        app.buttons["catpaw-clear"].tap()
        XCTAssertTrue(movie.waitForExistence(timeout: 5))
        center.tap()
        XCTAssertTrue(app.webViews.firstMatch.staticTexts["Fixture service settings"].waitForExistence(timeout: 25))
        XCTAssertTrue(app.buttons["catpaw-settings-reload"].exists)
        XCTAssertTrue(app.buttons["catpaw-settings-external"].exists)
        let back = app.buttons["catpaw-settings-back"]
        back.tap()
        let returned = XCTNSPredicateExpectation(predicate: NSPredicate { _, _ in
            !back.exists && !app.navigationBars["配置中心"].exists && !app.keyboards.firstMatch.exists &&
                options.exists && options.isHittable
        }, object: app)
        guard XCTWaiter.wait(for: [returned], timeout: 15) == .completed else {
            return XCTFail("返回后首页设置按钮不可用\n\(app.debugDescription)")
        }
        options.tap()
        let interfaces = app.descendants(matching: .any).matching(identifier: "catpaw-interfaces").firstMatch
        XCTAssertTrue(interfaces.waitForExistence(timeout: 10))
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "catpaw-station-settings").firstMatch.exists)
        capture(app, "catpaw-options-panel")
        interfaces.tap()
        XCTAssertTrue(app.navigationBars["切换接口"].waitForExistence(timeout: 10))
    }
}
