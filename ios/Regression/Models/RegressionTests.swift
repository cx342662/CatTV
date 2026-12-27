import XCTest
import Combine
import SwiftUI
import UIKit
import WebKit
import AVFoundation
import MediaPlayer
import CoreImage
import CatTVCore
@testable import CatTV

final class RegressionTests: XCTestCase {
    override func setUp() {
        super.setUp()
        UserDefaults.standard.removeObject(forKey: "CatTV.kernel")
    }

    private func directory() throws -> URL {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        addTeardownBlock { try FileManager.default.removeItem(at: folder) }
        return folder
    }

    @MainActor
    private func waitUntil(seconds: Int = 25, _ predicate: () -> Bool) async throws {
        let limit = ContinuousClock.now.advanced(by: .seconds(seconds))
        while !predicate() {
            if ContinuousClock.now >= limit { throw URLError(.timedOut) }
            try await Task.sleep(nanoseconds: 150_000_000)
        }
    }

    @MainActor
    func testKernelRecoveryKeepsPreferenceAndClosesOldSession() async throws {
        let media = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL).appendingPathComponent("fixtures/test.mp4")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let player = PlaybackModel()
        defer { player.stop(); window.isHidden = true }
        try player.playPersonalMedia(media, title: "Fallback")
        try await waitUntil { player.isPlaying && player.elapsedSeconds >= 1 }
        let item = try XCTUnwrap(player.player.currentItem)
        NotificationCenter.default.post(name: .AVPlayerItemFailedToPlayToEndTime, object: item)
        try await waitUntil { player.engineSurface != nil }
        XCTAssertEqual(player.kernel, .mpv)
        let surface = try XCTUnwrap(player.engineSurface)
        surface.frame = CGRect(x: 0, y: 20, width: 320, height: 180)
        controller.view.addSubview(surface)
        try await waitUntil { player.hasVideoOutput && player.isPlaying && player.elapsedSeconds >= 1 }
        XCTAssertNil(UserDefaults.standard.string(forKey: "CatTV.kernel"))
        player.stop()
        NotificationCenter.default.post(name: .AVPlayerItemFailedToPlayToEndTime, object: item)
        try await Task.sleep(nanoseconds: 500_000_000)
        XCTAssertNil(player.engineSurface)
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.recoveryNotice)
        XCTAssertEqual(player.kernel, .system)
        XCTAssertFalse(player.isPlaying)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testRetryLineSkipsTrailerAndResumesSameEpisode() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"vod","name":"Test","type":1,"api":"\#(server.baseURL)/api"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"line-test","vod_name":"Feature","vod_play_from":"A$$$预告$$$B","vod_play_url":"第2集$noscheme:bad$$$EP2$\#(server.baseURL)/test.mp4$$$EP1$\#(server.baseURL)/missing#EP02$\#(server.baseURL)/test.mp4"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let player = PlaybackModel()
        defer { player.stop() }
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 12 }, progress: { _,_ in })
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds >= 11 }
        XCTAssertEqual(player.activeLineID, 2)
        XCTAssertEqual(player.activeEpisodeID, 1)
        XCTAssertEqual(player.episodeName, "EP02")
        XCTAssertNil(player.failure)
        XCTAssertTrue(MPRemoteCommandCenter.shared().previousTrackCommand.isEnabled)
        XCTAssertFalse(MPRemoteCommandCenter.shared().nextTrackCommand.isEnabled)
        player.stop()
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 0 }, progress: { _,_ in })
        player.stop()
        try await Task.sleep(nanoseconds: 600_000_000)
        XCTAssertNil(player.activeLineID)
        XCTAssertNil(player.player.currentItem)
        XCTAssertFalse(player.resolving)
    }

    @MainActor
    func testDirectoryFeedFailureFindsSameEpisodeAndStops() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("sources.json"))
        library.configurationURL = server.baseURL + "/chart-test.json"
        await library.importConfiguration()
        let history = UserLibrary(file: try directory().appendingPathComponent("history.json"))
        let raw = #"{"sites":[{"key":"catpaw.feed.test.invalid","name":"Test","type":1,"api":"https://test.invalid/api.php/provide/vod/"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        XCTAssertTrue(source.isDirectoryFeed)
        let original = #"{"vod_id":"failed","vod_name":"CI Route","vod_year":2026,"vod_play_url":"第01集$https://stream.invalid/master.m3u8"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(original.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let repository = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.host, "stream.invalid")
            return Data("<html>not a playlist</html>".utf8)
        })
        let player = PlaybackModel(resolver: PlaybackResolver(repository: repository))
        defer { player.stop() }
        let options = PlaybackAlternatives(owner: UUID(), history: history, library: library, routes: nil)
        player.start(video: video, source: source, line: first.line, episode: first.episode, alternatives: options,
                     resume: { _ in 8 }, progress: { _,_ in XCTFail("The invalid playlist should not be recorded") })
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds >= 7 }
        let key = try XCTUnwrap(player.currentFeature?.site.key)
        XCTAssertTrue(["route7", "route8"].contains(key))
        XCTAssertEqual(player.episodeName, "Episode 1")
        player.stop()
        XCTAssertNil(player.currentFeature)
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testTemporaryKernelKeepsDefault() async throws {
        let file = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL).appendingPathComponent("fixtures/test.mp4")
        let model = PlaybackModel()
        let original = model.defaultKernel
        defer { model.stop(); model.selectKernel(original) }
        model.selectKernel(.system)
        try model.playPersonalMedia(file, title: "Local")
        try await waitUntil { model.isPlaying && model.elapsedSeconds > 1 }
        XCTAssertTrue(model.canSwitchKernel)
        model.selectTemporaryKernel(.mpv)
        XCTAssertEqual(model.kernel, .mpv)
        XCTAssertEqual(model.defaultKernel, .system)
        XCTAssertNotNil(model.engineSurface)
        model.stop()
        XCTAssertEqual(model.kernel, .system)
        XCTAssertFalse(model.canSwitchKernel)
    }

    @MainActor
    func testSearchAfterFailureRecordsOnlyReplacement() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("sources.json"))
        library.configurationURL = server.baseURL + "/chart-test.json"
        await library.importConfiguration()
        let history = UserLibrary(file: try directory().appendingPathComponent("history.json"))
        let source = try XCTUnwrap(library.configuration?.sites.first(where: { $0.key == "route1" }))
        let original = #"{"vod_id":"failed","vod_name":"CI Route","vod_year":2026,"vod_play_url":"第01集$noscheme:bad"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(original.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let player = PlaybackModel()
        defer { player.stop() }
        let options = PlaybackAlternatives(owner: UUID(), history: history, library: library, routes: nil)
        player.start(video: video, source: source, line: first.line, episode: first.episode, alternatives: options,
                     resume: { _ in 8 }, progress: { _,_ in XCTFail("Original did not play") })
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds >= 7 }
        let key = try XCTUnwrap(player.currentFeature?.site.key)
        XCTAssertTrue(["route7", "route8"].contains(key))
        XCTAssertEqual(player.episodeName, "Episode 1")
        let candidates = await player.matchingEpisodes()
        let backup = try XCTUnwrap(candidates.first)
        XCTAssertNotEqual(backup.site.key, key)
        XCTAssertTrue(player.switchSource(backup))
        XCTAssertFalse(player.switchSource(backup))
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds >= 7 }
        XCTAssertEqual(player.currentFeature?.site.key, backup.site.key)
        player.stop()
        XCTAssertFalse(player.switchSource(backup))
        XCTAssertEqual(history.history.first?.source.key, backup.site.key)
        XCTAssertEqual(Set(history.history.map { $0.source.key }), Set([key, backup.site.key]))
    }

    @MainActor
    func testUserRetryRestoresPositionWhenAutomaticSwitchWasOff() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"retry","name":"Test","type":1,"api":"\#(server.baseURL)/api"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"retry","vod_name":"Retry","vod_play_from":"A$$$B","vod_play_url":"EP1$noscheme:bad$$$EP01$\#(server.baseURL)/test.mp4"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let player = PlaybackModel()
        let settings = UserDefaults.standard
        settings.set(false, forKey: "CatTV.autoLine")
        settings.set(false, forKey: "CatTV.autoSource")
        defer {
            player.stop()
            settings.removeObject(forKey: "CatTV.autoLine")
            settings.removeObject(forKey: "CatTV.autoSource")
        }
        let library = LibraryModel(storage: try directory().appendingPathComponent("sources.json"))
        let history = UserLibrary(file: try directory().appendingPathComponent("history.json"))
        player.start(video: video, source: site, line: first.line, episode: first.episode,
                     alternatives: PlaybackAlternatives(owner: UUID(), history: history, library: library, routes: nil),
                     resume: { _ in 16 }, progress: { _,_ in })
        try await waitUntil { player.retryMessage != nil }
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
        XCTAssertEqual(player.activeLineID, first.line.id)
        XCTAssertEqual(player.elapsedSeconds, 16)
        settings.set(true, forKey: "CatTV.autoLine")
        player.retry()
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds >= 15 }
        XCTAssertEqual(player.activeLineID, 1)
        XCTAssertNil(player.retryMessage)
        player.stop()
        player.retry()
        XCTAssertNil(player.activeLineID)
    }

    @MainActor
    func testNextAssetIsPreparedAndClearedOnStop() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let settings = UserDefaults.standard
        settings.set(60, forKey: "CatTV.prepareNext")
        settings.set(2.5, forKey: "CatTV.holdSpeed")
        settings.set(1.25, forKey: "CatTV.defaultSpeed")
        let player = PlaybackModel()
        defer {
            player.stop()
            for key in ["CatTV.prepareNext", "CatTV.holdSpeed", "CatTV.defaultSpeed", "CatTV.playNext"] {
                settings.removeObject(forKey: key)
            }
        }
        let config = #"{"sites":[{"key":"prep","name":"Test","type":1,"api":"\#(server.baseURL)/api"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"prep","vod_name":"Preload","vod_play_url":"EP1$\#(server.baseURL)/test.mp4#EP2$\#(server.baseURL)/test.mp4?next=2"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil(seconds: 45) { player.isPlaying && player.durationSeconds > 60 }
        XCTAssertEqual(player.selectedSpeed, 1.25)
        player.setTemporarySpeed(true)
        XCTAssertEqual(player.player.rate, 2.5)
        player.setTemporarySpeed(false)
        XCTAssertEqual(player.player.rate, 1.25)
        player.seek(seconds: player.durationSeconds - 40)
        try await waitUntil(seconds: 30) { player.preparedEpisode == "EP2" }
        player.advance(1)
        try await waitUntil(seconds: 45) { player.activeEpisodeID == 1 && player.elapsedSeconds > 0.2 && player.isPlaying }
        XCTAssertNil(player.preparedEpisode)
        settings.set(false, forKey: "CatTV.playNext")
        player.advance(-1)
        try await waitUntil(seconds: 45) { player.activeEpisodeID == 0 && player.isPlaying && player.elapsedSeconds > 0.2 }
        let item = try XCTUnwrap(player.player.currentItem)
        NotificationCenter.default.post(name: .AVPlayerItemDidPlayToEndTime, object: item)
        try await waitUntil { player.activeLineID == nil }
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.preparedEpisode)
    }

    @MainActor
    func testPersonalSettingsAndIndependentEpisodeHistory() throws {
        let suite = UUID().uuidString
        let prefs = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { prefs.removePersistentDomain(forName: suite) }
        let profile = try EmbyProfile.make("https://server.invalid", name: "Test", user: "reader", remember: false)
        try profile.put(password: "test-only", prefs: prefs)
        XCTAssertEqual(EmbyProfile.load(prefs), [profile])
        let bytes = try XCTUnwrap(prefs.data(forKey: "CatTV.Emby.profiles"))
        XCTAssertFalse(String(decoding: bytes, as: UTF8.self).contains("test-only"))
        try profile.delete(prefs: prefs)
        XCTAssertTrue(EmbyProfile.load(prefs).isEmpty)
        let data = #"{"sites":[{"key":"fixture","name":"Test","api":"https://test.invalid/api","type":1}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(data.utf8)).sites.first)
        let row = #"{"vod_id":"s","vod_name":"星海","vod_play_url":"S01E01$a#S02E01$b"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(row.utf8))
        let one = try XCTUnwrap(video.playbackLines(season: 1).first?.episodes.first)
        let two = try XCTUnwrap(video.playbackLines(season: 2).first?.episodes.first)
        let secondLine = try XCTUnwrap(video.playbackLines(season: 2).first)
        let playback = PlaybackModel()
        playback.start(video: video, source: site, line: secondLine, episode: two, resume: { _ in 0 }, progress: { _, _ in }, season: 2)
        playback.choose(line: secondLine, episode: two)
        XCTAssertEqual(playback.playbackLines.flatMap(\.episodes).map(\.address), [two.address])
        playback.stop()
        let file = try directory().appendingPathComponent("capsule.json")
        let store = UserLibrary(file: file)
        store.record(source: site, video: video, episode: one, position: 84, duration: 200)
        XCTAssertEqual(store.percent(source: site, video: video, episode: one), 42)
        store.record(source: site, video: video, episode: one, position: 95)
        store.record(source: site, video: video, episode: two, position: 3740)
        let reopened = UserLibrary(file: file)
        XCTAssertEqual(reopened.history.count, 1)
        XCTAssertEqual(reopened.percent(source: site, video: video, episode: one), 47)
        XCTAssertNil(reopened.percent(source: site, video: video, episode: two))
        let flag = "CatTV.rememberProgress"
        let settings = UserDefaults.standard
        let prior = settings.object(forKey: flag)
        defer { settings.set(prior, forKey: flag) }
        settings.set(false, forKey: flag)
        reopened.record(source: site, video: video, episode: one, position: 170)
        XCTAssertEqual(reopened.resumePosition(source: site, video: video, episode: one), 0)
        XCTAssertNil(reopened.lastViewed(source: site, video: video, lines: video.lines))
        settings.set(true, forKey: flag)
        XCTAssertEqual(reopened.resumePosition(source: site, video: video, episode: one), 95)
        XCTAssertEqual(reopened.lastViewed(source: site, video: video, lines: video.playbackLines(season: 2))?.seconds, 3740)
        XCTAssertEqual(ProgressClock.label(3740), "01:02:20")
        let selector = MediaInformation(preferences: prefs)
        selector.attach(video, site: site, recent: two.address)
        XCTAssertEqual(selector.filter, 2)
        selector.select(TMDBRef(kind: .tv, number: 201))
        selector.selectSeason(1)
        let restored = MediaInformation(preferences: prefs)
        restored.attach(video, site: site, recent: two.address)
        XCTAssertEqual(restored.choice.ref?.number, 201)
        XCTAssertEqual(restored.filter, 1)
        for provider in CloudShare.Provider.allCases {
            XCTAssertTrue(CloudShare.allowsPage(DriveVisit(provider: provider, desktop: true).origin, provider: provider))
        }
    }

    @MainActor
    func testStagedTMDBSeasonSelectionAndRestore() async throws {
        let suite = UUID().uuidString
        let prefs = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { prefs.removePersistentDomain(forName: suite) }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [TestSeasonsProtocol.self]
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        let client = TMDBClient(token: "unit-fixture", session: session)
        let raw = #"{"vod_id":"v","vod_name":"星海","vod_year":"2020","vod_play_url":"S02E01$b#S04E01$d"}"#
        let item = try JSONDecoder().decode(Video.self, from: Data(raw.utf8))
        let info = MediaInformation(preferences: prefs, client: client)
        info.attach(item, site: nil, recent: "b")
        try await waitUntil { !info.busy }
        XCTAssertNil(info.details)
        XCTAssertEqual(info.filter, 2)
        var draft = MatchDraft(item: item, info: info)
        let hits = try await client.search(item.name)
        let split = try XCTUnwrap(hits.last)
        draft.pick(split.id, result: split)
        let stale = try await client.detail(TMDBRef(kind: .tv, number: 41))
        draft.accept(stale)
        XCTAssertNil(draft.preview)
        let chosen = try await client.detail(split.id)
        draft.accept(chosen)
        XCTAssertEqual(draft.options, [0,1,2,3,4])
        draft.chooseSeason(3)
        XCTAssertNotNil(draft.note)
        draft.chooseSeason(4)
        XCTAssertNil(draft.note)
        XCTAssertNil(info.choice.ref)
        XCTAssertEqual(info.filter, 2)
        info.confirm(draft)
        try await waitUntil { !info.busy }
        XCTAssertEqual(info.filter, 4)
        XCTAssertEqual(info.choice.ref, split.id)
        let episodes = item.playbackLines(season: info.filter).flatMap(\.episodes)
        XCTAssertEqual(episodes.map(\.address), ["d"])
        let episode = try XCTUnwrap(episodes.first)
        XCTAssertTrue(info.caption(episode).contains("第四季首集"))
        XCTAssertNil(info.entry(try XCTUnwrap(item.lines.first?.episodes.first)))
        let restored = MediaInformation(preferences: prefs, client: client)
        restored.attach(item, site: nil, recent: "b")
        try await waitUntil { !restored.busy }
        XCTAssertEqual(restored.filter, 4)
        XCTAssertEqual(restored.details?.id, split.id)
        var cancelled = MatchDraft(item: item, info: restored)
        cancelled.chooseSeason(1)
        XCTAssertEqual(restored.filter, 4)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        defer { window.isHidden = true }
        window.rootViewController = UIHostingController(rootView: MatchEditor(item: item, info: restored))
        window.overrideUserInterfaceStyle = .light
        window.isHidden = false
        window.layoutIfNeeded()
        try await Task.sleep(nanoseconds: 600_000_000)
        let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        let capture = XCTAttachment(image: image)
        capture.name = "tmdb-season-grid"
        capture.lifetime = .keepAlways
        add(capture)
    }

    @MainActor
    func testManualSeasonKeepsUnmarkedEpisodesAndResets() throws {
        let suite = UUID().uuidString
        let prefs = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { prefs.removePersistentDomain(forName: suite) }
        let item = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"v","vod_name":"星海","vod_play_url":"01$a#02$b"}"#.utf8))
        let info = MediaInformation(preferences: prefs, client: TMDBClient(token: ""))
        info.attach(item, site: nil, recent: nil)
        var draft = MatchDraft(item: item, info: info)
        XCTAssertTrue(draft.isSeries)
        draft.chooseSeason(4)
        draft.chooseSeason(1000)
        XCTAssertEqual(draft.options, [4])
        info.confirm(draft)
        XCTAssertEqual(info.selected, 4)
        XCTAssertNil(info.filter)
        XCTAssertEqual(item.playbackLines(season: info.filter).first?.episodes.count, 2)
        draft.pick(TMDBRef(kind: .movie, number: 1))
        XCTAssertFalse(draft.isSeries)
        XCTAssertNil(draft.selected)
        info.select(nil, reset: true)
        XCTAssertNil(info.selected)
    }

    @MainActor
    func testSearchScopeAndThemeRendering() async throws {
        let suite = UUID().uuidString
        let prefs = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { prefs.removePersistentDomain(forName: suite) }
        let data = #"{"sites":[{"key":"a","name":"影视资料","type":1,"api":"https://one.invalid/"},{"key":"b","name":"家庭影库","type":1,"api":"https://two.invalid/"}]}"#
        let sites = try SourceConfiguration.decode(Data(data.utf8)).sites
        let first = try XCTUnwrap(sites.first)
        SearchScope.apply([SearchScope.identity(first)], defaults: prefs)
        XCTAssertEqual(SearchScope.filtered(sites, defaults: prefs).map(\.key), ["b"])
        XCTAssertEqual(sites.count, 2)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        defer { window.isHidden = true }
        for dark in [false, true] {
            let view = SearchSources(sites: sites, defaults: prefs).environment(\.colorScheme, dark ? .dark : .light)
            let host = UIHostingController(rootView: view)
            window.overrideUserInterfaceStyle = dark ? .dark : .light
            window.rootViewController = host
            window.isHidden = false
            window.layoutIfNeeded()
            try await Task.sleep(nanoseconds: 600_000_000)
            let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
                window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
            }
            let capture = XCTAttachment(image: image)
            capture.name = dark ? "scope-dark" : "scope-light"
            capture.lifetime = .keepAlways
            add(capture)
        }
    }

    @MainActor
    func testStaticVideoPageStartsWithoutWebView() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"api","type":1,"name":"Test","api":"\#(server.baseURL)/api","playUrl":"\#(server.baseURL)/parser?url="}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"p","vod_name":"Plain","vod_play_url":"Part 1$fixture-video"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let player = PlaybackModel()
        defer { player.stop() }
        var openedBrowser = false
        let monitor = player.$sniffer.sink { if $0 != nil { openedBrowser = true } }
        defer { monitor.cancel() }
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil(seconds: 35) { player.isPlaying && player.elapsedSeconds > 1 }
        XCTAssertNil(player.failure)
        XCTAssertFalse(openedBrowser)
        player.stop()
        XCTAssertNil(player.player.currentItem)
    }

    @MainActor
    func testProtectedRedirectRendersAndSeeks() async throws {
        let server = try FixtureServer()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        let canvas = FullScreenCanvas(frame: CGRect(x: 0, y: 0, width: 320, height: 180))
        root.view.addSubview(canvas)
        let model = PlaybackModel()
        model.fullCanvas = canvas
        canvas.videoLayer.player = model.player
        defer { model.stop(); window.isHidden = true; server.stop() }
        let config = #"{"sites":[{"key":"protected","type":1,"name":"Test","api":"\#(server.baseURL)/api","header":{"User-Agent":"CatTVFixture","Referer":"\#(server.baseURL)/entry","Origin":"\#(server.baseURL)","Cookie":"initial=one"}}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"stream","vod_name":"Protected","vod_play_url":"Episode 1$\#(server.baseURL)/gate.mp4"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let part = try XCTUnwrap(video.firstFeature)
        model.start(video: video, source: source, line: part.line, episode: part.episode, resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil { model.outputConfirmed && model.hasVideoOutput && model.elapsedSeconds > 0 }
        XCTAssertEqual(model.kernel, .system)
        XCTAssertTrue(canvas.videoLayer.isReadyForDisplay)
        model.seek(seconds: 7)
        model.seek(seconds: 1)
        model.seek(seconds: 9)
        try await waitUntil { model.currentSeconds > 10 && model.hasVideoOutput && model.elapsedSeconds >= 9 }
        XCTAssertTrue(model.trace.report.contains("定位完成"))
        let report = model.trace.report
        XCTAssertTrue(report.contains("视频首帧输出"))
        XCTAssertTrue(report.contains("206"))
        XCTAssertFalse(report.contains("initial=one"))
        XCTAssertFalse(report.contains("grant=two"))
        XCTAssertFalse(report.contains(server.baseURL))
        let id = model.trace.id
        try model.playPersonalMedia(try XCTUnwrap(URL(string: server.baseURL + "/test.mp4")), title: "Next")
        XCTAssertNotEqual(id, model.trace.id)
        XCTAssertFalse(model.outputConfirmed)
        try await waitUntil { model.outputConfirmed && model.elapsedSeconds >= 1 }
    }

    @MainActor
    func testAddressRecoveryAndQualityChange() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"api","type":4,"name":"Test","api":"\#(server.baseURL)/qualities"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"q","vod_name":"Quality","vod_play_url":"Part 1$file-id"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let player = PlaybackModel()
        let original = player.kernel
        defer { player.stop(); player.selectKernel(original) }
        player.selectKernel(.system)
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 6 }, progress: { _,_ in })
        try await waitUntil(seconds: 45) { player.isPlaying && player.qualityIndex == 1 && player.elapsedSeconds >= 7 }
        XCTAssertEqual(player.qualityNames, ["高清", "原画", "备用"])
        XCTAssertEqual(player.kernel, .system)
        let oldTime = player.elapsedSeconds
        player.selectQuality(2)
        try await waitUntil(seconds: 30) {
            player.isPlaying && player.qualityIndex == 2 && player.elapsedSeconds >= oldTime &&
                (player.player.currentItem?.asset as? AVURLAsset)?.url.query == "backup=1"
        }
        XCTAssertNil(player.failure)
        player.stop()
        XCTAssertTrue(player.qualityNames.isEmpty)
        XCTAssertNil(player.player.currentItem)
    }

    @MainActor
    func testIsolatedOptInWebProfiles() throws {
        let name = UUID().uuidString
        let preferences = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { preferences.removePersistentDomain(forName: name) }
        let profiles = DriveAccounts(preferences: preferences)
        XCTAssertFalse(profiles.store(for: .quark).isPersistent)
        profiles.set(true, for: .quark)
        let first = profiles.store(for: .quark)
        XCTAssertTrue(first === profiles.store(for: .quark))
        XCTAssertFalse(first === profiles.store(for: .ali))
        XCTAssertTrue(DriveAccounts(preferences: preferences).enabled(.quark))
        profiles.set(false, for: .quark)
        XCTAssertFalse(profiles.store(for: .quark).isPersistent)
        XCTAssertFalse(first === profiles.store(for: .quark))
        XCTAssertFalse(DriveAccounts(preferences: preferences).enabled(.quark))
    }

    @MainActor
    func testDriveReturnedByPlaybackEndpointNotSentToDecoder() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"api","type":4,"name":"Test","api":"\#(server.baseURL)/share-play"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"share","vod_name":"Share","vod_play_url":"Part 1$file-id"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        let library = LibraryModel(storage: try directory().appendingPathComponent("config.json"))
        let history = UserLibrary(file: try directory().appendingPathComponent("history.json"))
        let owner = UUID()
        let player = PlaybackModel()
        defer { player.stop() }
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     alternatives: PlaybackAlternatives(owner: owner, history: history, library: library, routes: nil),
                     resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil { player.pendingDrive != nil || player.failure != nil }
        XCTAssertNil(player.failure)
        XCTAssertNil(player.takeDrive(for: UUID()))
        XCTAssertEqual(player.takeDrive(for: owner)?.url.absoluteString, "https://pan.quark.cn/s/testShare")
        XCTAssertNil(player.takeDrive(for: owner))
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.engine)
        XCTAssertNil(player.activeLineID)
    }

    @MainActor
    private func verifyPlayer(_ kernel: PlaybackModel.Kernel) async throws {
        let media = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL).appendingPathComponent("fixtures/test.mp4")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let model = PlaybackModel()
        let original = model.kernel
        defer { model.stop(); model.selectKernel(original); window.isHidden = true }
        model.selectKernel(kernel)
        try model.playPersonalMedia(media, title: "Kernel test")
        let surface = try XCTUnwrap(model.engineSurface)
        surface.frame = CGRect(x: 0, y: 20, width: 320, height: 180)
        controller.view.addSubview(surface)
        try await waitUntil(seconds: 30) {
            model.failure != nil || (model.hasVideoOutput && model.elapsedSeconds >= 1 && model.durationSeconds > 20)
        }
        XCTAssertNil(model.failure)
        XCTAssertGreaterThanOrEqual(model.elapsedSeconds, 1)
        XCTAssertTrue(model.hasVideoOutput)
        if kernel == .ijk {
            let frame = try XCTUnwrap(model.displayedFrame)
            XCTAssertEqual(frame.size.width, 320)
            XCTAssertEqual(frame.size.height, 180)
            let evidence = XCTAttachment(image: frame)
            evidence.name = "ijk-decoded-frame"
            evidence.lifetime = .keepAlways
            add(evidence)
        }
        XCTAssertEqual(model.kernel, kernel)
        XCTAssertNil(model.player.currentItem)
        model.toggle()
        try await waitUntil { !model.isPlaying }
        model.toggle()
        try await waitUntil { model.isPlaying }
        model.seek(seconds: 12)
        try await waitUntil { model.elapsedSeconds >= 10 && model.elapsedSeconds < 19 }
        model.selectKernel(.system)
        try await waitUntil { model.player.currentItem != nil && model.elapsedSeconds >= 10 && model.isPlaying }
        XCTAssertNil(model.engineSurface)
        XCTAssertNil(surface.superview)
        model.stop()
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
        XCTAssertFalse(model.isPlaying)
        XCTAssertNil(model.player.currentItem)
    }

    @MainActor
    func testIJKPlayback() async throws { try await verifyPlayer(.ijk) }

    @MainActor
    func testVLCPlayback() async throws { try await verifyPlayer(.vlc) }

    @MainActor
    func testMPVPlayback() async throws { try await verifyPlayer(.mpv) }

    @MainActor
    func testBrowserOnlyQiWeiIndexCanUpgradeToVerifiedCatalog() async throws {
        let path = try directory().appendingPathComponent("browser-index.json")
        let origin = try XCTUnwrap(URL(string:"https://catalog.invalid/cat/index.js.md5"))
        let old = #"{"catpawSchema":5,"sites":[{"key":"catpaw.qwmkv","type":3,"api":"catpaw:qwmkv","ext":{"catpawHomes":["https://library.invalid/"]},"searchable":0}]}"#
        let doc = try ConfigurationDocument(name:"Saved", origin:origin, data:Data(old.utf8))
        var collection = ConfigurationCollection()
        try collection.upsert(doc)
        try JSONEncoder().encode(collection).write(to:path)
        let repo = CatalogRepository(directoryReader: { _ in Data("<html></html>".utf8) })
        let model = LibraryModel(storage:path, catalog:repo, readDirectory: { url in
            XCTAssertEqual(url, origin)
            let updated = #"{"homes":{"qwmkv":["https://library.invalid/"]},"hasCharts":false,"hasDrives":false,"verifiedCatalogs":["qwmkv"]}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from:Data(updated.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.catPawURL, origin)
        XCTAssertEqual(model.collection.active?.id, doc.id)
        XCTAssertTrue(model.configuration?.sites.first?.catPawHasEpisodes == true)
        XCTAssertTrue(model.configuration?.sites.first?.permitsSearch == true)
        let restored = LibraryModel(storage:path, catalog:repo, readDirectory: { _ in
            XCTFail("The new index must also work offline")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(restored.updatingCatPaw)
        XCTAssertTrue(restored.site?.catPawHasEpisodes == true)
    }

    @MainActor
    func testOldCatPawIndexRefreshesOnceAndKeepsOriginalSubscription() async throws {
        let path = try directory().appendingPathComponent("old-index.json")
        let origin = try XCTUnwrap(URL(string: "https://movies.invalid/old.json"))
        let raw = #"{"sites":[{"key":"one","type":3,"api":"csp_AiNewHuBanGuard"},{"key":"two","type":3,"api":"csp_AiNewWoggGuard"},{"key":"three","type":3,"api":"csp_AiNewPianKuGuard"},{"key":"four","type":3,"api":"csp_WexAiGuaZiGuard"}]}"#
        var doc = try ConfigurationDocument(name: "Saved", origin: origin, data: Data(raw.utf8))
        let old = #"{"homes":{"pianku":["https://catalog.invalid/"]},"hasCharts":false,"hasDrives":false,"schema":3}"#
        doc.catPawDirectory = try JSONDecoder().decode(CatPawDirectory.self, from: Data(old.utf8))
        var collection = ConfigurationCollection()
        try collection.upsert(doc)
        try collection.selectSource("three")
        try JSONEncoder().encode(collection).write(to: path)
        let model = LibraryModel(storage: path, readDirectory: { _ in
            let updated = #"{"homes":{"pianku":["https://catalog.invalid/"],"guazi":["https://video.invalid/"]},"hasCharts":false,"hasDrives":false,"schema":\#(CatPawDirectory.currentSchema)}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(updated.utf8))
        })
        await model.waitForCatPaw()
        XCTAssertEqual(model.collection.active?.data, doc.data)
        XCTAssertEqual(model.site?.key, "three")
        XCTAssertTrue(model.configuration?.sites.first { $0.key == "four" }?.catPawHasEpisodes == true)
        let restored = LibraryModel(storage: path, readDirectory: { _ in
            XCTFail("Already upgraded")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(restored.updatingCatPaw)
    }

    @MainActor
    func testOldJSONWaitsForCatPawBeforeMatchingThenReopensOffline() async throws {
        let path = try directory().appendingPathComponent("csp.json")
        let origin = "https://movies.invalid/old.json"
        let raw = #"{"sites":[{"key":"one","type":3,"api":"csp_AiNewHuBanGuard"},{"key":"two","type":3,"api":"csp_AiNewWoggGuard"},{"key":"three","type":3,"api":"csp_AiNewPianKuGuard"},{"key":"plugin","type":3,"api":"csp_Unknown"}]}"#
        let repo = CatalogRepository(directoryReader: { request in
            guard let url = request.url else { throw SourceError.invalidURL }
            if url.path == "/voddetail/12.html" {
                return Data(#"<h1>Series</h1><div class="source-pane"><a href="/vodplay/12-1-1.html">EP1</a></div>"#.utf8)
            }
            if url.host == "catalog.invalid" {
                return Data(#"<div class="vod-item"><a href="/voddetail/12.html" title="Series"></a></div>"#.utf8)
            }
            throw SourceError.httpStatus(404)
        })
        let library = LibraryModel(storage: path, catalog: repo, readDirectory: { url in
            XCTAssertEqual(url.absoluteString, "https://movies.invalid/cat/index.js.md5")
            try await Task.sleep(nanoseconds: 40_000_000)
            let data = #"{"homes":{"pianku":["https://catalog.invalid/"],"wogg":["https://second.invalid/"]},"hasCharts":false,"hasDrives":false}"#
            return try JSONDecoder().decode(CatPawDirectory.self, from: Data(data.utf8))
        })
        try await library.saveEditor(id: nil, name: "Cat", origin: origin, text: raw)
        let old = try XCTUnwrap(library.configuration?.sites.first { $0.key == "three" })
        let card = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"list","vod_name":"Series"}"#.utf8))
        let routes = FeatureRoutes()
        let player = PlaybackModel()
        defer { player.stop() }
        await routes.find(card, library: library, playback: player)
        XCTAssertEqual(routes.total, 2)
        XCTAssertEqual(routes.selected?.site.key, "three")
        XCTAssertEqual(routes.selected?.videos.first?.firstFeature?.episode.name, "EP1")
        library.select(old)
        XCTAssertNil(library.pluginToInspect)
        XCTAssertEqual(library.site?.key, "three")
        XCTAssertEqual(library.collection.active?.catPawDirectory?.schema, CatPawDirectory.currentSchema)
        let restored = LibraryModel(storage: path, catalog: repo, readDirectory: { _ in
            XCTFail("Loading a saved directory should work offline")
            throw SourceError.invalidURL
        })
        XCTAssertFalse(restored.updatingCatPaw)
        XCTAssertTrue(restored.site?.catPawHasEpisodes == true)
        XCTAssertEqual(restored.configuration?.sites.count, 4)
    }

    @MainActor
    func testRedirectedPlayerContentRelativeURLAndPathCookieRender() async throws {
        let server = try FixtureServer()
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        let canvas = FullScreenCanvas(frame: CGRect(x: 0, y: 0, width: 320, height: 180))
        root.view.addSubview(canvas)
        let player = PlaybackModel()
        let original = player.kernel
        player.selectKernel(.system)
        player.fullCanvas = canvas
        canvas.videoLayer.player = player.player
        defer { player.stop(); player.selectKernel(original); window.isHidden = true; server.stop() }
        let config = #"{"sites":[{"key":"r","type":4,"name":"Redirect","api":"\#(server.baseURL)/redirect-vod"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let raw = #"{"vod_id":"one","vod_name":"Session","vod_play_from":"Main","vod_play_url":"01$opaque+id%2F"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(raw.utf8))
        let first = try XCTUnwrap(video.firstFeature)
        player.start(video: video, source: source, line: first.line, episode: first.episode,
                     resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil(seconds: 30) {
            player.failure != nil || (player.hasVideoOutput && player.outputConfirmed && player.elapsedSeconds >= 1)
        }
        XCTAssertNil(player.failure)
        XCTAssertTrue(player.hasVideoOutput)
        let trace = player.trace.report
        XCTAssertTrue(trace.contains("302 同源"))
        XCTAssertTrue(trace.contains("视频首帧输出"))
        XCTAssertFalse(trace.contains("stage=play"))
        XCTAssertFalse(trace.contains("opaque+id"))
        XCTAssertFalse(trace.contains(server.baseURL))
    }

    func testCatPawSessionContinuityToProtectedMediaRange() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let endpoint = try XCTUnwrap(URL(string: server.baseURL + "/spider/session/3"))
        let source = try CSPRouting.direct(endpoint, type:4, name:"Session")
        let repository = CatalogRepository()
        let page = try await repository.request(site: source, parameters: ["ids":"one"])
        let choice = try XCTUnwrap(page.videos.first?.firstFeature)
        let resolver = PlaybackResolver(repository: repository)
        let (media, _) = try await resolver.prepare(site:source, episode:choice.episode, line:choice.line.name)
        XCTAssertEqual(media.url.path, "/session/test.mp4")
        XCTAssertTrue(media.cookies.contains { $0.name == "stage" && $0.value == "play" })
        let proxy = MediaHTTPProxy(origin: media.url, headers: media.headers, cookies: media.cookies)
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        var range = URLRequest(url: local)
        range.setValue("bytes=0-15", forHTTPHeaderField:"Range")
        let (bytes, response) = try await URLSession.shared.data(for:range)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 206)
        XCTAssertEqual(bytes.count, 16)
        XCTAssertEqual(String(decoding: bytes.dropFirst(4).prefix(4), as: UTF8.self), "ftyp")
    }

    @MainActor
    func testCatPawServerImportMatchPlayAndStop() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let path = try directory().appendingPathComponent("catpaw.json")
        let library = LibraryModel(storage: path)
        try await library.saveEditor(id: nil, name: "Library", origin: server.baseURL + "/cat/config", text: "")
        try await waitUntil { !library.busy }
        let card = try XCTUnwrap(library.videos.first)
        let player = PlaybackModel()
        defer { player.stop() }
        let routes = FeatureRoutes()
        await routes.find(card, library: library, playback: player)
        let match = try XCTUnwrap(routes.selected)
        let item = try XCTUnwrap(match.videos.first)
        XCTAssertTrue(match.site.isCatPawServer)
        let line = try XCTUnwrap(item.lines.first)
        XCTAssertEqual(line.episodes.map(\.name), ["EP1", "EP2"])
        let episode = try XCTUnwrap(line.episodes.last)
        let history = UserLibrary(file: path.deletingLastPathComponent().appendingPathComponent("history.json"))
        XCTAssertNil(QuickPlay.preferred(routes.choices, siteKey: "missing", history: history))
        let fresh = try XCTUnwrap(QuickPlay.preferred(routes.choices, history: history))
        XCTAssertEqual(fresh.episode.name, "EP1")
        history.record(source: match.site, video: item, episode: episode, position: 2)
        let pick = try XCTUnwrap(QuickPlay.preferred(routes.choices, history: history))
        XCTAssertEqual(pick.seconds, 2)
        XCTAssertEqual(pick.episode.name, "EP2")
        pick.start(owner: UUID(), routes: routes, library: library, history: history, playback: player)
        try await waitUntil(seconds: 45) { player.isPlaying && player.elapsedSeconds > 2 }
        XCTAssertEqual(player.episodeName, "EP2")
        XCTAssertNil(player.failure)
        player.stop()
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.activeEpisodeID)
        XCTAssertTrue(LibraryModel(storage: path).site?.isCatPawServer == true)
    }

    @MainActor
    func testCSPMatchServerPlayAndRestoreOriginal() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let path = try directory().appendingPathComponent("csp.json")
        let library = LibraryModel(storage: path)
        let json = #"{"sites":[{"key":"movies","name":"Test","type":3,"api":"csp_SampleGuard"},{"key":"other","name":"Other","type":3,"api":"csp_UnknownGuard"}]}"#
        try await library.saveEditor(id: nil, name: "Original", origin: "", text: json)
        let raw = library.collection.active?.data
        let targets = try await library.loadCSPList(server.baseURL + "/cat/config")
        let matches = library.cspMatches(targets: targets, includeNative: false)
        XCTAssertEqual(matches.map(\.id), ["movies"])
        try library.changeCSP { try $0.bindCSP(matches) }
        try await waitUntil { !library.busy }
        XCTAssertTrue(library.configuration?.sites.last?.needsPlugin == true)
        XCTAssertEqual(library.cspSources.count, 2)
        let card = try XCTUnwrap(library.videos.first)
        let player = PlaybackModel()
        defer { player.stop() }
        let routes = FeatureRoutes()
        await routes.find(card, library: library, playback: player)
        let match = try XCTUnwrap(routes.selected)
        let item = try XCTUnwrap(match.videos.first)
        XCTAssertTrue(match.site.isCatPawServer)
        let line = try XCTUnwrap(item.lines.first)
        let episode = try XCTUnwrap(line.episodes.last)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let root = UIViewController()
        window.rootViewController = root
        window.isHidden = false
        defer { window.isHidden = true }
        let canvas = FullScreenCanvas(frame: CGRect(x: 0, y: 0, width: 320, height: 180))
        root.view.addSubview(canvas)
        player.fullCanvas = canvas
        canvas.videoLayer.player = player.player
        player.start(video: item, source: match.site, line: line, episode: episode, resume: { _ in 0 }, progress: { _,_ in })
        try await waitUntil(seconds: 45) {
            player.isPlaying && player.elapsedSeconds > 0 && player.outputConfirmed && player.hasVideoOutput
        }
        XCTAssertTrue(canvas.videoLayer.isReadyForDisplay)
        XCTAssertEqual(player.episodeName, "EP2")
        player.stop()
        XCTAssertNil(player.player.currentItem)
        let reopened = LibraryModel(storage: path)
        XCTAssertTrue(reopened.site?.isCatPawServer == true)
        try reopened.changeCSP { $0.resetCSP() }
        XCTAssertEqual(reopened.collection.active?.data, raw)
        XCTAssertEqual(reopened.configuration?.sites.filter(\.needsPlugin).count, 2)
    }

    @MainActor
    func testHuBanBindingSearchSharesAndRestore() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let path = try directory().appendingPathComponent("sites.json")
        let library = LibraryModel(storage: path)
        let raw = #"{"sites":[{"key":"hb","name":"虎斑","type":3,"api":"csp_AiNewHuBanGuard","searchable":1}]}"#
        try await library.saveEditor(id: nil, name: "Local", origin: "", text: raw)
        let original = try XCTUnwrap(library.configuration?.sites.first)
        let initialData = library.collection.active?.data
        XCTAssertFalse(original.canLoadCatalog)
        do {
            try await library.setHuBanHome(server.baseURL + "/films", for: original)
            XCTFail("Invalid site must not be saved")
        } catch { XCTAssertEqual(library.configuration?.sites.first, original) }
        try await library.setHuBanHome(server.baseURL, for: original)
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.collection.active?.data, initialData)
        let card = try XCTUnwrap(library.videos.first)
        XCTAssertEqual(card.name, "Series")
        let player = PlaybackModel()
        defer { player.stop() }
        let routes = FeatureRoutes()
        await routes.find(card, library: library, playback: player)
        let item = try XCTUnwrap(routes.selected?.videos.first)
        XCTAssertNil(item.firstFeature)
        XCTAssertEqual(item.cloudShares.map(\.provider), [.quark, .drive115, .ali])
        XCTAssertNil(player.player.currentItem)
        XCTAssertEqual(routes.selected?.site.key, "hb")
        try await library.saveEditor(id: library.collection.active?.id, name: "Refresh", origin: "", text: raw)
        let restored = LibraryModel(storage: path)
        let active = try XCTUnwrap(restored.site)
        XCTAssertTrue(active.canLoadCatalog)
        try await restored.setHuBanHome(nil, for: active)
        XCTAssertEqual(restored.configuration?.sites.first, original)
    }

    @MainActor
    func testChartMatchesPlatformIDWhenKeywordSearchIsUnavailable() async throws {
        let settings = URLSessionConfiguration.ephemeral
        settings.protocolClasses = [LinkedSeriesTestProtocol.self]
        let session = URLSession(configuration: settings)
        defer { session.invalidateAndCancel() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("links.json"), catalog: CatalogRepository(session: session))
        let config = #"{"sites":[{"key":"chart","api":"csp_NewDouBanGuard","type":3,"searchable":0},{"key":"series","api":"csp_BiliYsGuard","type":3,"searchable":1}]}"#
        try await library.saveEditor(id: nil, name: "Chart", origin: "", text: config)
        let chart = try XCTUnwrap(library.configuration?.sites.first(where: \.isDouban))
        library.select(chart)
        try await waitUntil { !library.busy }
        let item = try XCTUnwrap(library.videos.first)
        XCTAssertTrue(item.watchLinks.isEmpty)
        let player = PlaybackModel()
        defer { player.stop() }
        let routes = FeatureRoutes()
        await routes.find(item, source: chart, library: library, playback: player)
        XCTAssertEqual(routes.metadata?.watchLinks.count, 1)
        XCTAssertEqual(routes.checked, 1)
        XCTAssertEqual(routes.failures, 0)
        XCTAssertEqual(routes.selected?.site.key, "series")
        XCTAssertEqual(routes.selected?.videos.first?.firstFeature?.episode.address, "108")
        XCTAssertEqual(library.site?.key, "chart")
        routes.choose(nil)
        XCTAssertFalse(routes.metadata?.lines.isEmpty ?? true)
        XCTAssertNil(routes.selected)
    }

    @MainActor
    func testDoubanAutomaticRouteSkipsTrailersAndChecksPastSixSites() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let settings = URLSessionConfiguration.ephemeral
        settings.protocolClasses = [ChartTestProtocol.self]
        let session = URLSession(configuration: settings)
        defer { session.invalidateAndCancel() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("routes.json"), catalog: CatalogRepository(session: session))
        library.configurationURL = server.baseURL + "/chart-test.json"
        await library.importConfiguration()
        let chart = try XCTUnwrap(library.configuration?.sites.first(where: \.isDouban))
        library.select(chart)
        try await waitUntil { !library.busy }
        let item = try XCTUnwrap(library.videos.first)
        XCTAssertEqual(item.year, "2026")
        XCTAssertEqual(library.categoryPosters.count, 4)
        XCTAssertTrue(library.showingHome)
        XCTAssertEqual(library.automaticFeatureSources.count, 8)
        let routes = FeatureRoutes()
        let player = PlaybackModel()
        defer { player.stop() }
        await routes.find(item, library: library, playback: player)
        XCTAssertEqual(routes.checked, 8)
        XCTAssertEqual(routes.failures, 0)
        XCTAssertEqual(Set(routes.choices.map(\.id)), Set(["route7","route8"]))
        XCTAssertEqual(routes.choices.first { $0.id == "route7" }?.videos.map(\.id), ["item-7", "item-7b"])
        let selected = try XCTUnwrap(routes.selected)
        let feature = try XCTUnwrap(selected.videos.first)
        let choice = try XCTUnwrap(feature.firstFeature)
        XCTAssertEqual(choice.episode.name, "Episode 1")
        XCTAssertEqual(library.site?.key, chart.key)
        player.start(video: feature, source: selected.site, line: choice.line, episode: choice.episode, resume: { _ in 0 }, progress: { _, _ in })
        try await waitUntil { player.isPlaying && player.elapsedSeconds > 0.5 }
        player.stop()
        routes.choose(nil)
        await routes.find(item, library: library, playback: player)
        XCTAssertNil(routes.selected)
        library.load(category: "movie")
        XCTAssertFalse(library.showingHome)
        try await waitUntil { !library.busy }
    }

    @MainActor
    func testMixedPluginIndexVerifiesBothSitesWithoutReplacingTheSelectedSite() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let path = try directory().appendingPathComponent("sources.json")
        let library = LibraryModel(storage: path)
        let input = #"{"sites":[{"key":"working","type":1,"api":"./api"},{"key":"first","name":"One","type":3,"api":"csp_One","ext":"./embedded-index.json"},{"key":"second","name":"Two","type":3,"api":"csp_Two","ext":"./embedded-index.json"}]}"#
        try await library.saveEditor(id: nil, name: "Mixed", origin: server.baseURL + "/source.json", text: input)
        let original = try XCTUnwrap(library.collection.active)
        let pending = try XCTUnwrap(try original.configuration().sites.last)
        let chart = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"chart","vod_name":"Test"}"#.utf8))
        let matches = try await library.matchingSources(chart)
        XCTAssertEqual(matches.map(\.site.key), ["second"])
        await library.waitForCatalogIndexes()
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.site?.key, "working")
        XCTAssertEqual(library.configuration?.sites.map(\.type), [1,1,4])
        let second = try XCTUnwrap(library.configuration?.sites.last)
        library.select(pending)
        XCTAssertNil(library.pluginToInspect)
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.site?.key, "second")
        let card = try XCTUnwrap(library.videos.first)
        let item = try await library.detail(card, source: second)
        let option = try XCTUnwrap(item.firstFeature)
        let (media, _) = try await PlaybackResolver().prepare(site: second, episode: option.episode, line: option.line.name)
        XCTAssertEqual(media.url.absoluteString, server.baseURL + "/test.mp4")
        XCTAssertEqual(library.collection.active, original)
        let stored = try JSONDecoder().decode(ConfigurationCollection.self, from: Data(contentsOf: path))
        XCTAssertEqual(try stored.active?.configuration().sites.map(\.type), [1,3,3])
        XCTAssertEqual(stored.active?.data, original.data)
        let reopened = LibraryModel(storage: path)
        reopened.load()
        await reopened.waitForCatalogIndexes()
        try await waitUntil { !reopened.busy }
        XCTAssertEqual(reopened.site?.key, "second")
        XCTAssertEqual(reopened.videos.first?.name, "Test")
    }

    @MainActor
    func testGlobalSearchIncludesVerifiedSourcesOnceWithoutWritingHistory() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("search.json"))
        let input = #"{"sites":[{"key":"working","type":1,"api":"./api"},{"key":"second","type":3,"api":"csp_Two","ext":"./embedded-index.json"}]}"#
        try await library.saveEditor(id: nil, name: "Mixed", origin: server.baseURL + "/source.json", text: input)
        let search = GlobalSearchModel()
        defer { search.cancel() }
        let previous = search.history
        search.start(query: "Test", library: library, remember: false)
        try await waitUntil { !search.busy }
        XCTAssertEqual(search.total, 2)
        XCTAssertEqual(search.results.map(\.site.key).sorted(), ["second", "working"])
        XCTAssertEqual(search.results.first(where: { $0.site.key == "second" })?.videos.first?.name, "Test")
        XCTAssertEqual(search.history, previous)
    }

    @MainActor
    func testOldIndexCannotTakeOverANewSubscription() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let path = try directory().appendingPathComponent("sources.json")
        let library = LibraryModel(storage: path)
        let document = try ConfigurationDocument(name: "First", origin: URL(string: server.baseURL + "/first.json"),
            data: Data(#"{"sites":[{"key":"first","type":3,"api":"csp_One","ext":"./config.json"}]}"#.utf8))
        try library.save(document)
        let current = try ConfigurationDocument(name: "Second", origin: URL(string: server.baseURL + "/next.json"),
            data: Data(#"{"sites":[{"key":"first","type":4,"api":"./t4"}]}"#.utf8))
        try library.save(current)
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.collection.active?.id, current.id)
        XCTAssertEqual(library.site?.api, server.baseURL + "/t4")
        XCTAssertEqual(library.videos.first?.name, "Test")
    }

    @MainActor
    func testRulesAndT4ThroughImportSearchDetailAndPlayback() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("subscriptions.json"))
        library.configurationURL = server.baseURL + "/rules-subscription"
        await library.importConfiguration()
        try await waitUntil { !library.busy }
        XCTAssertNil(library.error)
        XCTAssertEqual(library.site?.key, "html")
        XCTAssertEqual(library.categories.first?.name, "Films")
        let card = try XCTUnwrap(library.videos.first)
        XCTAssertEqual(card.poster, server.baseURL + "/poster.png")
        let matches = try await library.matchingSources(card)
        XCTAssertEqual(matches.map(\.site.key), ["html", "t4"])
        let player = PlaybackModel()
        defer { player.stop() }
        for match in matches {
            let summary = try XCTUnwrap(match.featureMatch(for: card))
            let item = try await library.detail(summary, source: match.site)
            XCTAssertEqual(item.name, "Test")
            let line = try XCTUnwrap(item.lines.first)
            if match.site.key == "html" {
                XCTAssertEqual(item.lines.count, 2)
                XCTAssertEqual(line.episodes.map(\.name), ["Part A","Part B"])
            }
            let episode = try XCTUnwrap(line.episodes.first)
            player.start(video: item, source: match.site, line: line, episode: episode, resume: { _ in 0 }, progress: { _, _ in })
            try await waitUntil(seconds: 45) { player.elapsedSeconds > 0 || player.failure != nil }
            XCTAssertNil(player.failure)
            XCTAssertGreaterThan(player.durationSeconds, 20)
            player.stop()
            XCTAssertNil(player.player.currentItem)
            XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
        }
    }

    @MainActor
    func testCatalogChecksAndAutomaticCategoryPlayback() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("catalog.json"))
        library.configurationURL = #"{"sites":[{"key":"direct","type":1,"api":"\#(server.baseURL)/category-only"},{"key":"broken","type":3,"api":"csp_Unavailable"},{"key":"second","type":4,"api":"\#(server.baseURL)/t4"}]}"#
        await library.importConfiguration()
        try await waitUntil { !library.busy }
        XCTAssertNil(library.error)
        XCTAssertEqual(library.categories.first?.id, "101")
        XCTAssertEqual(library.query.category, "101")
        let video = try XCTUnwrap(library.videos.first)
        XCTAssertEqual(video.name, "Category entry")
        let config = try XCTUnwrap(library.configuration)
        let check = SourceCheck()
        check.start(config.sites)
        try await waitUntil { !check.busy }
        XCTAssertEqual(check.total, 2)
        XCTAssertEqual(check.results["direct"], .categories(1))
        XCTAssertNil(check.results["broken"])
        XCTAssertEqual(check.results["second"], .videos(1))
        check.start(config.sites)
        check.cancel()
        XCTAssertFalse(check.busy)
        XCTAssertTrue(check.results.isEmpty)
        let line = try XCTUnwrap(video.lines.first)
        let player = PlaybackModel()
        defer { player.stop() }
        player.start(video: video, source: try XCTUnwrap(library.site), line: line, episode: try XCTUnwrap(line.episodes.first), resume: { _ in 0 }, progress: { _, _ in })
        try await waitUntil { player.elapsedSeconds > 0 || player.failure != nil }
        XCTAssertNil(player.failure)
        XCTAssertGreaterThan(player.elapsedSeconds, 0)
    }

    @MainActor
    func testRealFileSelectionNextPreviousAndClose() async throws {
        let fixture = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL).appendingPathComponent("fixtures/test.mp4")
        let folder = try directory()
        let first = folder.appendingPathComponent("Part 2.mp4")
        let second = folder.appendingPathComponent("Part 10.mp4")
        for file in [first, second] { try FileManager.default.copyItem(at: fixture, to: file) }
        let player = PlaybackModel()
        defer { player.stop() }
        try player.playFiles([second, first, first])
        let line = try XCTUnwrap(player.playbackLines.first)
        XCTAssertEqual(line.episodes.map(\.name), ["Part 2", "Part 10"])
        try await waitUntil(seconds: 40) { player.isPlaying && player.elapsedSeconds >= 0.5 }
        XCTAssertEqual(player.activeEpisodeID, 0)
        XCTAssertTrue(player.hasAdjacent(1))
        player.advance(1)
        try await waitUntil(seconds: 40) { player.isPlaying && player.activeEpisodeID == 1 && player.elapsedSeconds >= 0.5 }
        XCTAssertEqual((player.player.currentItem?.asset as? AVURLAsset)?.url.lastPathComponent, second.lastPathComponent)
        XCTAssertFalse(player.hasAdjacent(1))
        player.advance(-1)
        XCTAssertEqual(player.activeEpisodeID, 0)
        player.choose(line: line, episode: line.episodes[1])
        try await waitUntil(seconds: 40) { player.isPlaying && player.activeEpisodeID == 1 && player.elapsedSeconds >= 0.5 }
        player.stop()
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.activeLineID)
        XCTAssertTrue(player.playbackLines.isEmpty)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testCSPPlaybackFailureOnlyAppliesToCurrentSelection() async throws {
        let session = CSPWebSession()
        let old = try XCTUnwrap(URL(string: "https://films.invalid/previous.mp4"))
        let current = try XCTUnwrap(URL(string: "https://films.invalid/current.mp4"))
        session.media = ResolvedPlayback(url: current, headers: [:])
        session.finishOpening(old, failed: true)
        XCTAssertEqual(session.media?.url, current)
        XCTAssertNil(session.notice)
        session.finishOpening(current, failed: true)
        XCTAssertNil(session.media)
        XCTAssertNotNil(session.notice)
        session.media = ResolvedPlayback(url: current, headers: [:])
        session.stop()
        XCTAssertNil(session.media)
    }

    @MainActor
    func testPublicCSPWebLinksStayIsolatedUntilSelected() async throws {
        let session = CSPWebSession()
        defer { session.stop() }
        XCTAssertFalse(session.web.configuration.websiteDataStore.isPersistent)
        XCTAssertFalse(session.web.configuration.defaultWebpagePreferences.allowsContentJavaScript)
        let html = """
        <title>Public</title><body>
        <a href="https://pan.quark.cn/s/demo123">Folder</a>
        <span data-clipboard-text="https://115.com/s/demo456">Copy</span>
        <a href="https://pan.quark.cn.invalid/s/spoofed">Fake</a>
        <script>document.title = 'Unexpected'</script></body>
        """
        session.web.loadHTMLString(html, baseURL: nil)
        try await waitUntil { session.web.title == "Public" && !session.web.isLoading }
        let value: String = try await withCheckedThrowingContinuation { continuation in
            session.web.callAsyncJavaScript(CSPWebSession.readLinks, arguments: [:], in: nil, in: .defaultClient) { result in
                switch result {
                case .success(let raw): continuation.resume(returning: raw as? String ?? "")
                case .failure(let error): continuation.resume(throwing: error)
                }
            }
        }
        let links = CloudShare.extract(value)
        XCTAssertEqual(links.map(\.provider), [.quark, .drive115])
        XCTAssertNil(session.selected)
        session.choose(try XCTUnwrap(links.first))
        XCTAssertEqual(session.selected?.provider, .quark)
    }

    @MainActor
    func testShareBrowserIsolationAndDismissal() async throws {
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let browser = ShareBrowser()
        defer { browser.stop(); window.isHidden = true }
        XCTAssertFalse(browser.web.configuration.websiteDataStore.isPersistent)
        browser.web.frame = CGRect(x: 0, y: 24, width: 340, height: 200)
        controller.view.addSubview(browser.web)
        for raw in ["https://pan.quark.cn/s/sample1","https://115.com/s/sample2","https://www.alipan.com/s/sample3"] {
            let share = try XCTUnwrap(CloudShare(raw))
            XCTAssertTrue(ShareDirectory.sameFolder(share.url, share: share))
            XCTAssertFalse(ShareDirectory.sameFolder(share.url.deletingLastPathComponent().appendingPathComponent("other"), share: share))
            XCTAssertFalse(ShareDirectory.sameFolder(share.url.deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("login"), share: share))
        }
        let html = """
        <title>Folder</title><body>
        <div><button>Part 10.mkv</button><button onclick="document.title='Selected'">Part 2.mp4</button></div>
        <div hidden><span>secret.mp4</span></div><form><button>submit.mp4</button></form>
        <a href="https://other.invalid/path">other.mp4</a><p>notes.txt</p><video controls playsinline></video>
        </body>
        """
        browser.web.loadHTMLString(html, baseURL: nil)
        try await waitUntil { browser.web.title == "Folder" && !browser.web.isLoading }
        let page = try await browser.web.evaluateJavaScript("location.href")
        let url = try XCTUnwrap(URL(string: try XCTUnwrap(page as? String)))
        let rows = try await ShareDirectory.read(browser.web, at: url)
        XCTAssertEqual(rows.map(\.name), ["Part 2.mp4", "Part 10.mkv"])
        let selection = try XCTUnwrap(rows.first)
        let chosen = try await ShareDirectory.read(browser.web, at: url, choosing: selection)
        XCTAssertEqual(chosen.first?.name, selection.name)
        try await waitUntil { browser.web.title == "Selected" }
        _ = try await browser.web.evaluateJavaScript("document.querySelectorAll('button')[1].innerText = 'changed.mp4'")
        let dirty = await ShareDirectory.changed(browser.web, at: url)
        XCTAssertTrue(dirty)
        let stale = try await ShareDirectory.read(browser.web, at: url, choosing: selection)
        XCTAssertTrue(stale.isEmpty)
        _ = try await browser.web.evaluateJavaScript("document.body.insertAdjacentHTML('beforeend','<span title=Episode03.mp4>Episode…</span>')")
        let updatedFiles = try await ShareDirectory.read(browser.web, at: url)
        XCTAssertTrue(updatedFiles.contains { $0.name == "Episode03.mp4" })
        _ = try await browser.web.evaluateJavaScript("""
        document.body.insertAdjacentHTML('beforeend',
            '<button data-name="Series.S01E04.mkv"><span>Series…04.mkv</span></button>' +
            '<button aria-label="Series.S01E05.mkv"><span>Series…06.mkv</span></button>' +
            '<button data-name="Series.S01E07.mkv" title="Series.S02E07.mkv">Series…07.mkv</button>')
        """)
        let expanded = try await ShareDirectory.read(browser.web, at: url)
        XCTAssertEqual(expanded.filter { $0.name.hasPrefix("Series") }.map { $0.name }, ["Series.S01E04.mkv"])
        let clean = await ShareDirectory.changed(browser.web, at: url)
        XCTAssertFalse(clean)
        let count = "document.querySelectorAll('video').length"
        let before = try await browser.web.evaluateJavaScript(count)
        XCTAssertEqual(before as? Int, 1)
        browser.stop()
        try await waitUntil { browser.web.title != "Selected" && !browser.web.isLoading }
        let after = try await browser.web.evaluateJavaScript(count)
        XCTAssertEqual(after as? Int, 0)
        XCTAssertNil(browser.web.navigationDelegate)
    }

    @MainActor
    func testWebVideoOutputAndDismissal() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let session = OfficialWebPlayback()
        defer { session.stop(); window.isHidden = true }
        session.web.frame = CGRect(x: 0, y: 24, width: 340, height: 200)
        controller.view.addSubview(session.web)
        session.start(try XCTUnwrap(URL(string: "https://example.invalid/player.html")))
        XCTAssertEqual(session.state, .failed)
        session.observe()
        let page = try XCTUnwrap(URL(string: server.baseURL + "/parser"))
        session.web.load(URLRequest(url: page))
        try await waitUntil { session.state == .playing || session.state == .failed }
        XCTAssertEqual(session.state, .playing)
        let pause = try await ShareVideoControl.send(.toggle, web: session.web, page: page)
        XCTAssertEqual(pause?.paused, true)
        let speed = try await ShareVideoControl.send(.speed, value: 1.5, web: session.web, page: page)
        XCTAssertEqual(speed?.speed, 1.5)
        let seek = try await ShareVideoControl.send(.seek, value: 10, web: session.web, page: page)
        XCTAssertEqual(try XCTUnwrap(seek?.elapsed), 10, accuracy: 1)
        let incorrectPage = try await ShareVideoControl.send(.inspect, web: session.web, page: page.appendingPathComponent("other"))
        XCTAssertNil(incorrectPage)
        session.stop()
        try await waitUntil { !session.web.isLoading }
        let count = try await session.web.evaluateJavaScript("document.querySelectorAll('video').length")
        XCTAssertEqual(count as? Int, 0)
        XCTAssertNil(session.web.navigationDelegate)
    }

    @MainActor
    func testRestrictedEpisodeUsesInlinePlayerAndCanBeClosed() async throws {
        let config = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"b","type":3,"api":"csp_BiliYsGuard"}]}"#.utf8))
        let source = try XCTUnwrap(config.sites.first)
        let video = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"123","vod_name":"Test","vod_play_from":"Bili","vod_play_url":"会员$456"}"#.utf8))
        let line = try XCTUnwrap(video.lines.first)
        let episode = try XCTUnwrap(line.episodes.first)
        let player = PlaybackModel()
        player.start(video: video, source: source, line: line, episode: episode, resume: { _ in 0 }, progress: { _, _ in })
        try await waitUntil { !player.resolving }
        XCTAssertEqual(player.embeddedURL?.host, "player.bilibili.com")
        XCTAssertEqual(player.officialEpisodePage?.path, "/bangumi/play/ep456")
        XCTAssertNil(player.player.currentItem)
        player.stop()
        XCTAssertNil(player.embeddedURL)
        XCTAssertNil(player.officialEpisodePage)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testPersonalLibraryRequestsWidgetImportAndPlaybackStop() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let library = LibraryModel(storage: try directory().appendingPathComponent("configurations.json"))
        library.configurationURL = server.baseURL + "/widget-feed"
        await library.importConfiguration()
        try await waitUntil { !library.busy }
        XCTAssertNil(library.error)
        XCTAssertEqual(library.videos.map(\.name), ["Info", "Clip"])
        XCTAssertTrue(library.featureSources().isEmpty)
        let selected = try XCTUnwrap(library.videos.last)
        let detail = try await library.detail(selected, source: library.site)
        XCTAssertEqual(detail.lines.first?.episodes.first?.address, server.baseURL + "/test.mp4")
        let dav = try FileLibrary(action: .webdav, address: server.baseURL + "/dav")
        let listing = try await dav.list()
        XCTAssertEqual(listing.files.map(\.name), ["test.mp4"])
        let alist = try FileLibrary(action: .alist, address: server.baseURL + "/files")
        let page = try await alist.list()
        let file = try XCTUnwrap(page.files.first)
        let resource = try await alist.play(file)
        XCTAssertEqual(resource.url.absoluteString, server.baseURL + "/test.mp4")
        let player = PlaybackModel()
        defer { player.stop() }
        try await player.playLibraryMedia(resource, title: file.name)
        try await waitUntil(seconds: 45) { player.elapsedSeconds > 0 && player.durationSeconds > 20 }
        player.stop()
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testFileImportNextPageAndCategory() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let root = try directory()
        let file = root.appendingPathComponent("input.json")
        let text = #"{"sites":[{"key":"pages","type":1,"name":"Pages","api":"\#(server.baseURL)/pages"}]}"#
        try Data(text.utf8).write(to: file)
        let library = LibraryModel(storage: root.appendingPathComponent("configurations.json"))
        await library.importFile(file)
        try await waitUntil { !library.busy }
        XCTAssertNil(library.error)
        XCTAssertEqual(library.videos.map(\.id), ["first", "second"])
        XCTAssertTrue(library.canLoadMore)
        library.prefetchIfNeeded(visibleID: "unrelated")
        XCTAssertEqual(library.query.page, 1)
        library.prefetchIfNeeded(visibleID: "second")
        library.loadMore()
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.videos.map(\.id), ["first", "second", "third"])
        XCTAssertFalse(library.canLoadMore)
        XCTAssertEqual(library.query.page, 2)
        XCTAssertEqual(library.categories.first?.id, "film")
        XCTAssertEqual(library.filters["film"]?.first?.key, "year")
        library.load(category: "film")
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.videos.map(\.id), ["movie"])
        XCTAssertEqual(library.query.page, 1)
        XCTAssertFalse(library.canLoadMore)
        XCTAssertEqual(library.categories.first?.id, "film")
    }

    @MainActor
    func testEditFailureSwitchAndRemovalAcrossRestarts() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let storage = try directory().appendingPathComponent("configurations.json")
        let library = LibraryModel(storage: storage)
        library.configurationURL = server.baseURL + "/config.json"
        await library.importConfiguration()
        try await waitUntil { !library.busy }
        let first = try XCTUnwrap(library.collection.activeID)
        XCTAssertEqual(library.videos.count, 36)
        try await library.saveEditor(id: first, name: "Renamed", origin: library.configurationURL, text: "")
        try await waitUntil { !library.busy }
        XCTAssertEqual(library.collection.active?.name, "Renamed")
        library.configurationURL = "{invalid"
        await library.importConfiguration()
        XCTAssertNotNil(library.error)
        XCTAssertEqual(library.collection.activeID, first)
        XCTAssertEqual(library.videos.count, 36)
        let source = #"{"sites":[{"key":"other","name":"Other","type":1,"api":"\#(server.baseURL)/pages"}]}"#
        try await library.saveEditor(id: nil, name: "Other", origin: "", text: source)
        try await waitUntil { !library.busy }
        let second = try XCTUnwrap(library.collection.activeID)
        XCTAssertNotEqual(first, second)
        XCTAssertEqual(library.featureSources().count, 2)
        let results = try await CatalogSearch().search(sites: library.featureSources(), keyword: "CI")
        XCTAssertEqual(results.count, 2)
        XCTAssertTrue(results.allSatisfy { !$0.videos.isEmpty && $0.failure == nil })
        library.activate(first)
        try await waitUntil { !library.busy }
        let reopened = LibraryModel(storage: storage)
        XCTAssertEqual(reopened.collection.activeID, first)
        XCTAssertEqual(reopened.site?.key, "fixture")
        reopened.removeConfiguration(first)
        try await waitUntil { !reopened.busy }
        XCTAssertEqual(reopened.collection.activeID, second)
        reopened.removeConfiguration(second)
        XCTAssertTrue(LibraryModel(storage: storage).collection.documents.isEmpty)
    }

    @MainActor
    func testUnavailableSourceAndRecovery() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let storage = try directory().appendingPathComponent("configurations.json")
        let library = LibraryModel(storage: storage)
        library.configurationURL = #"{"sites":[{"key":"broken","name":"Broken","type":1,"api":"\#(server.baseURL)/missing"},{"key":"ok","name":"OK","type":1,"api":"\#(server.baseURL)/api"}]}"#
        await library.importConfiguration()
        try await waitUntil { !library.busy }
        XCTAssertNotNil(library.catalogFailure)
        XCTAssertTrue(library.videos.isEmpty)
        library.select(try XCTUnwrap(library.configuration?.sites.last))
        try await waitUntil { !library.busy }
        XCTAssertNil(library.catalogFailure)
        XCTAssertEqual(library.videos.count, 36)
        XCTAssertEqual(LibraryModel(storage: storage).site?.key, "ok")
    }

    @MainActor
    func testHistoryResumeAndFollowingOnDisk() async throws {
        let file = try directory().appendingPathComponent("history.json")
        let config = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"sample","type":1,"name":"Sample","api":"https://example.invalid/api"}]}"#.utf8))
        let source = try XCTUnwrap(config.sites.first)
        let data = Data(#"{"vod_id":"same","vod_name":"Sample","vod_play_url":"A$one#B$two"}"#.utf8)
        let video = try JSONDecoder().decode(Video.self, from: data)
        let episodes = try XCTUnwrap(video.lines.first?.episodes)
        let a = try XCTUnwrap(episodes.first)
        let b = try XCTUnwrap(episodes.last)
        let library = UserLibrary(file: file)
        library.toggleFollowing(source: source, video: video)
        for position in [1, 42.5, -1, Double.nan] {
            library.record(source: source, video: video, episode: a, position: position)
        }
        XCTAssertNil(library.failure)
        // Reopen a pre-favorites snapshot, then save a separate collection.
        var legacy = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any])
        legacy.removeValue(forKey: "favorites")
        try JSONSerialization.data(withJSONObject: legacy).write(to: file)
        let migrated = UserLibrary(file: file)
        XCTAssertTrue(migrated.favorites.isEmpty)
        migrated.toggleFavorite(source: source, video: video)
        let reopened = UserLibrary(file: file)
        XCTAssertTrue(reopened.isFavorite(source: source, video: video))
        XCTAssertTrue(reopened.isFollowing(source: source, video: video))
        XCTAssertEqual(reopened.history.count, 1)
        XCTAssertEqual(reopened.resumePosition(source: source, video: video, episode: a), 42.5)
        XCTAssertEqual(reopened.resumePosition(source: source, video: video, episode: b), 0)
        reopened.toggleFollowing(source: source, video: video)
        reopened.removeHistory(at: IndexSet(integer: 0))
        let empty = UserLibrary(file: file)
        XCTAssertTrue(empty.history.isEmpty)
        XCTAssertTrue(empty.following.isEmpty)
        XCTAssertTrue(empty.isFavorite(source: source, video: video))
        empty.toggleFavorite(source: source, video: video)
        XCTAssertTrue(UserLibrary(file: file).favorites.isEmpty)
    }

    @MainActor
    func testBadgePreferencesPackAndRollback() async throws {
        let file = try directory().appendingPathComponent("badges.json")
        let badges = BadgeStore(file: file)
        XCTAssertTrue(badges.matches("2160p HDR10+").contains { $0.label == "4K" })
        badges.update {
            $0.cards = false
            $0.packs["custom"] = Data(#"{"filters":[{"name":"Ultra","pattern":"uhd","groupId":"resolution"}]}"#.utf8)
            $0.selected = "custom"
        }
        XCTAssertNil(badges.failure)
        badges.update { $0.selected = "missing" }
        XCTAssertNotNil(badges.failure)
        let reopened = BadgeStore(file: file)
        XCTAssertTrue(reopened.matches("UHD").isEmpty)
        XCTAssertEqual(reopened.matches("UHD", player: true).first?.label, "Ultra")
        reopened.update { $0.selected = ""; $0.cards = true }
        XCTAssertTrue(BadgeStore(file: file).matches("HDR10+").contains { $0.label == "HDR10+" })
    }

    @MainActor
    func testQRAddressRoundTrip() async throws {
        let text = "https://example.invalid/sub/config.json?one=1&two=2"
        let image = try XCTUnwrap(ConfigurationQRCode(text: text).image?.cgImage)
        let detector = try XCTUnwrap(CIDetector(ofType: CIDetectorTypeQRCode, context: nil, options: [CIDetectorAccuracy: CIDetectorAccuracyHigh]))
        let features = detector.features(in: CIImage(cgImage: image))
        XCTAssertEqual((features.first as? CIQRCodeFeature)?.messageString, text)
    }

    @MainActor
    func testLocalPlaybackSeekingTextTracksAndStop() async throws {
        let media = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL).appendingPathComponent("fixtures/test.mp4")
        let player = PlaybackModel()
        defer { player.stop() }
        let invalid = try XCTUnwrap(URL(string: "unknown://invalid"))
        XCTAssertThrowsError(try player.playPersonalMedia(invalid, title: "Invalid"))
        try player.playPersonalMedia(media, title: "Local")
        try await waitUntil(seconds: 45) { player.elapsedSeconds > 0 && player.durationSeconds > 20 }
        player.selectScale(.crop)
        player.selectSpeed(1.5)
        XCTAssertEqual(player.selectedSpeed, 1.5)
        XCTAssertEqual(player.screenScale, .crop)
        player.seek(seconds: 15)
        try await waitUntil { player.elapsedSeconds > 12 }
        let root = try directory()
        let subtitle = root.appendingPathComponent("local.srt")
        try Data("1\n00:00:01,000 --> 00:00:08,000\nTest\n".utf8).write(to: subtitle)
        try await player.importSubtitles(from: subtitle)
        XCTAssertEqual(player.subtitleCues.count, 1)
        let comments = root.appendingPathComponent("comments.json")
        try Data(#"{"comments":[{"progress":1000,"text":"Local"}]}"#.utf8).write(to: comments)
        try await player.loadText(comments, comments: true, local: true)
        XCTAssertEqual(player.comments.count, 1)
        player.setStopTimer(minutes: 1)
        XCTAssertNotNil(player.stopDeadline)
        player.stop()
        try await Task.sleep(nanoseconds: 750_000_000)
        XCTAssertNil(player.player.currentItem)
        XCTAssertNil(player.stopDeadline)
        XCTAssertTrue(player.comments.isEmpty)
        XCTAssertTrue(player.subtitleCues.isEmpty)
        XCTAssertNil(player.activeLineID)
        XCTAssertTrue(player.title.isEmpty)
        XCTAssertEqual(player.elapsedSeconds, 0)
        XCTAssertFalse(player.isPlaying)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testEpisodeResumeAutomaticNextAndCancelPendingPlayback() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let config = #"{"sites":[{"key":"vod","name":"Test","type":1,"api":"\#(server.baseURL)/api"}]}"#
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(config.utf8)).sites.first)
        let text = #"{"vod_id":"episodes","vod_name":"Episodes","vod_play_from":"Local","vod_play_url":"A$\#(server.baseURL)/test.mp4#B$\#(server.baseURL)/test.mp4"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(text.utf8))
        let line = try XCTUnwrap(video.lines.first)
        let first = try XCTUnwrap(line.episodes.first)
        let second = try XCTUnwrap(line.episodes.last)
        XCTAssertNotEqual(first.id, second.id)
        let player = PlaybackModel()
        defer { player.stop() }
        var saved: [Int: Double] = [:]
        player.start(video: video, source: source, line: line, episode: first,
                     resume: { $0.id == first.id ? 30 : 0 }, progress: { saved[$0.id] = $1 })
        try await waitUntil(seconds: 60) { player.isPlaying && !player.resolving && player.durationSeconds > 60 && player.elapsedSeconds >= 28 }
        XCTAssertTrue(player.hasAdjacent(1))
        player.toggle()
        try await waitUntil { !player.isPlaying }
        XCTAssertGreaterThanOrEqual(saved[first.id] ?? 0, 28)
        player.setSkip(intro: 0, outro: 20)
        player.seek(seconds: player.durationSeconds - 10)
        player.toggle()
        try await waitUntil(seconds: 60) { !player.resolving && player.activeEpisodeID == second.id && player.isPlaying }
        XCTAssertTrue(player.hasAdjacent(-1))
        XCTAssertFalse(player.hasAdjacent(1))
        player.setSkip(intro: 0, outro: 0)
        player.advance(-1)
        player.stop()
        try await Task.sleep(nanoseconds: 1_000_000_000)
        XCTAssertNil(player.player.currentItem)
        XCTAssertFalse(player.isPlaying)
        XCTAssertFalse(player.resolving)
        XCTAssertTrue(player.title.isEmpty)
    }

    @MainActor
    func testRealMinuteTimerStopsHTTPPlayback() async throws {
        let server = try FixtureServer()
        defer { server.stop() }
        let player = PlaybackModel()
        defer { player.stop() }
        try player.playPersonalMedia(try XCTUnwrap(URL(string: server.baseURL + "/test.mp4")), title: "Timer")
        try await waitUntil(seconds: 45) { player.elapsedSeconds > 0 }
        player.setStopTimer(minutes: 5)
        player.setStopTimer(minutes: nil)
        XCTAssertNil(player.stopDeadline)
        player.setStopTimer(minutes: 1)
        let deadline = try XCTUnwrap(player.stopDeadline)
        try await waitUntil(seconds: 80) { player.player.currentItem == nil }
        XCTAssertGreaterThanOrEqual(ContinuousClock.now, deadline.end)
        XCTAssertNil(player.stopDeadline)
        XCTAssertTrue(player.title.isEmpty)
        XCTAssertFalse(player.isPlaying)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }
}

private final class TestSeasonsProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url, let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type":"application/json"]) else {
            client?.urlProtocol(self, didFailWithError: URLError(.badURL))
            return
        }
        let payload: String
        switch url.path {
        case "/3/search/multi":
            payload = #"{"results":[{"id":41,"media_type":"tv","first_air_date":"2020-08-01","name":"星海"},{"id":42,"media_type":"tv","first_air_date":"2020-08-01","name":"星海（分季版）"}]}"#
        case "/3/tv/41":
            payload = #"{"id":41,"name":"星海","seasons":[{"season_number":1}]}"#
        case "/3/tv/42":
            payload = #"{"id":42,"name":"星海（分季版）","seasons":[{"season_number":0,"episode_count":3},{"season_number":1,"episode_count":12},{"season_number":2},{"season_number":3,"episode_count":10},{"season_number":4}]}"#
        case "/3/tv/42/season/4":
            payload = #"{"season_number":4,"episodes":[{"episode_number":1,"season_number":4,"name":"第四季首集"}]}"#
        default:
            client?.urlProtocol(self, didFailWithError: URLError(.unsupportedURL))
            return
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(payload.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

private final class ChartTestProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "m.douban.com" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url, let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type":"application/json"]) else {
            client?.urlProtocol(self, didFailWithError: URLError(.badURL))
            return
        }
        let payload = #"{"subject_collection_items":[{"id":"41","type":"movie","title":"CI Route","year":2026,"pic":{"large":"https://example.invalid/cover.jpg"}}]}"#
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(payload.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

private final class LinkedSeriesTestProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url else { return }
        let payload: String
        if url.host == "m.douban.com", url.path.hasSuffix("/tv/71") {
            payload = #"{"id":"71","type":"tv","title":"Series","vendors":[{"id":"bilibili","url":"https://m.bilibili.com/bangumi/play/ep106","uri":"bilibili://pgc/season/20","is_paid":true}],"trailers":[{"video_url":"https://vt1.doubanio.com/clip.mp4"}]}"#
        } else if url.host == "m.douban.com", url.path.hasSuffix("/items") {
            payload = #"{"subject_collection_items":[{"id":"71","type":"tv","title":"Series"}]}"#
        } else if url.host == "api.bilibili.com", url.path == "/pgc/view/web/season", url.query == "ep_id=106" {
            payload = #"{"code":0,"result":{"season_id":20,"title":"Series","episodes":[{"id":106,"status":13,"duration":900000,"badge":"会员"},{"id":107,"pv":1,"status":2,"duration":100000},{"id":108,"status":2,"duration":900000,"badge":"限免"}]}}"#
        } else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotLoadFromNetwork))
            return
        }
        guard let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type":"application/json"]) else { return }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(payload.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
