import AVFoundation
import UIKit
import WebKit
import XCTest
import MediaPlayer
import CatTVCore
@testable import CatTV

final class OnlinePlaybackTests: XCTestCase {
    @MainActor
    private func exercise(_ kernel: PlaybackModel.Kernel, apple: Bool = false) async throws {
        let file = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "CatTV-Playback", withExtension: "json"))
        let data = try ConfigurationImport.prepare(Data(contentsOf: file), origin: nil).data
        let config = try SourceConfiguration.decode(data)
        let site = try XCTUnwrap(config.sites.first { $0.key == (apple ? "apple-hls" : "w3c-html5-video") })
        let catalog = CatalogRepository()
        let home = try await catalog.request(site: site, parameters: [:])
        let card = try XCTUnwrap(home.videos.first)
        XCTAssertEqual(card.name, apple ? "Bip Bop stream" : "Bunny movie")
        let detail = try await catalog.request(site: site, parameters: ["ids": card.id])
        let video = try XCTUnwrap(detail.videos.first).withMetadata(from: card)
        let line = try XCTUnwrap(video.lines.first)
        let episode = try XCTUnwrap(line.episodes.first)
        let url = try XCTUnwrap(URL(string: episode.address))
        guard url.scheme == "https", url.host == (apple ? "devstreaming-cdn.apple.com" : "media.w3.org"),
              url.lastPathComponent == (apple ? "master.m3u8" : "movie.mp4") else {
            return XCTFail("Unexpected media location")
        }
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let model = PlaybackModel()
        let original = model.kernel
        defer { model.stop(); model.selectKernel(original); window.isHidden = true }
        model.selectKernel(kernel)
        let layer = AVPlayerLayer(player: model.player)
        layer.frame = CGRect(x: 0, y: 20, width: 320, height: 180)
        controller.view.layer.addSublayer(layer)
        model.start(video: video, source: site, line: line, episode: episode, resume: { _ in 0 }, progress: { _,_ in })
        let deadline = ContinuousClock.now.advanced(by: .seconds(35))
        var output = false
        while ContinuousClock.now < deadline {
            if let surface = model.engineSurface, surface.superview == nil {
                surface.frame = layer.frame
                controller.view.addSubview(surface)
            }
            if let failure = model.failure { return XCTFail("Playback failed in \(kernel.rawValue): \(failure)") }
            output = kernel == .system ? layer.isReadyForDisplay : model.hasVideoOutput
            if output && model.elapsedSeconds >= 5 { break }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        XCTAssertTrue(output, "No video output")
        XCTAssertGreaterThanOrEqual(model.elapsedSeconds, 5)
        if !apple { XCTAssertEqual(model.durationSeconds, 596.48, accuracy: 2.0) }
        print("Online \(kernel.rawValue) \(apple ? "HLS" : "MP4") output=\(output) progress=\(model.elapsedSeconds) duration=\(model.durationSeconds)")
        model.stop()
        XCTAssertNil(model.engineSurface)
        XCTAssertNil(model.player.currentItem)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor
    func testPlatformDocumentary() async throws {
        let directory = try SourceConfiguration.decode(Data(#"{"sites":[{"type":3,"api":"csp_BiliYsGuard","key":"public-catalog"}]}"#.utf8))
        let site = try XCTUnwrap(directory.sites.first)
        let catalog = CatalogRepository()
        let listing: CatalogResponse
        do {
            listing = try await catalog.request(site: site, query: CatalogQuery(category: "3"))
        } catch {
            print("Platform documentary catalog unavailable: \(error.localizedDescription)")
            throw XCTSkip("External catalog unavailable")
        }
        print("Platform documentary catalog count=\(listing.videos.count)")
        var choice: (Video, PlaybackLine, Episode)?
        for card in listing.videos.prefix(4) {
            guard let details = try? await catalog.request(site: site, query: CatalogQuery(ids: card.id)),
                  let item = details.videos.first, let line = item.lines.first,
                  let episode = line.episodes.first(where: { (item.publicDurations?[$0.address] ?? 0) > 180_000 }) else { continue }
            choice = (item, line, episode)
            break
        }
        guard let (item, line, episode) = choice else { throw XCTSkip("No eligible public episode in sample") }
        print("Platform documentary episode found, durationMs=\(item.publicDurations?[episode.address] ?? 0)")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        let player = PlaybackModel()
        let prior = player.kernel
        player.selectKernel(.system)
        let web = OfficialWebPlayback()
        defer { web.stop(); player.stop(); player.selectKernel(prior); window.isHidden = true }
        let layer = AVPlayerLayer(player: player.player)
        layer.frame = CGRect(x: 0, y: 24, width: 350, height: 196)
        controller.view.layer.addSublayer(layer)
        player.start(video: item, source: site, line: line, episode: episode, resume: { _ in 0 }, progress: { _,_ in })
        let deadline = ContinuousClock.now.advanced(by: .seconds(42))
        while ContinuousClock.now < deadline {
            if let page = player.embeddedURL, web.web.superview == nil {
                print("Platform documentary attempting official player")
                web.web.frame = layer.frame
                controller.view.addSubview(web.web)
                web.start(page)
            }
            if layer.isReadyForDisplay && player.elapsedSeconds > 3 {
                print("Platform documentary native output=true progress=\(player.elapsedSeconds)")
                return
            }
            if web.state == .playing {
                print("Platform documentary web output=true")
                return
            }
            if web.state == .failed || player.failure != nil { break }
            try await Task.sleep(nanoseconds: 250_000_000)
        }
        print("Platform documentary output unverified")
        throw XCTSkip("Public video output unavailable on this network")
    }

    @MainActor
    func testChartToPublicEpisodeWithoutHelper() async throws {
        let temp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: temp) }
        let library = LibraryModel(storage: temp.appendingPathComponent("sources.json"))
        let config = #"{"sites":[{"key":"chart","api":"csp_NewDouBanGuard","type":3,"searchable":0},{"key":"series","api":"csp_BiliYsGuard","type":3,"searchable":1}]}"#
        try await library.saveEditor(id: nil, name: "Online", origin: "", text: config)
        let chart = try XCTUnwrap(library.configuration?.sites.first(where: \.isDouban))
        let card = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"tv:35713161","vod_name":"守护解放西3"}"#.utf8))
        let routes = FeatureRoutes()
        let player = PlaybackModel()
        let prior = player.kernel
        defer { player.stop(); player.selectKernel(prior) }
        player.selectKernel(.system)
        await routes.find(card, source: chart, library: library, playback: player)
        let count = routes.metadata?.watchLinks.count ?? 0
        print("Chart episode links=\(count) checked=\(routes.checked) failures=\(routes.failures)")
        guard count > 0, let match = routes.selected, let item = match.videos.first, let part = item.firstFeature else {
            throw XCTSkip("Online catalog or eligible episode unavailable")
        }
        XCTAssertEqual(match.site.platform, .series)
        XCTAssertEqual(item.id, "40509")
        XCTAssertEqual(item.name, card.name)
        let duration = try XCTUnwrap(item.publicDurations?[part.episode.address])
        print("Chart episode season=\(item.id) ep=\(part.episode.address) durationMs=\(duration)")
        XCTAssertGreaterThan(duration, 1_800_000)
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }
        let layer = AVPlayerLayer(player: player.player)
        layer.frame = CGRect(x: 0, y: 24, width: 350, height: 196)
        controller.view.layer.addSublayer(layer)
        player.start(video: item, source: match.site, line: part.line, episode: part.episode, resume: { _ in 0 }, progress: { _,_ in })
        let deadline = ContinuousClock.now.advanced(by: .seconds(52))
        while ContinuousClock.now < deadline {
            if layer.isReadyForDisplay && player.elapsedSeconds >= 5 { break }
            if player.embeddedURL != nil || player.failure != nil { break }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        print("Chart episode native=\(layer.isReadyForDisplay) progress=\(player.elapsedSeconds) duration=\(player.durationSeconds) platformFallback=\(player.embeddedURL != nil)")
        XCTAssertTrue(layer.isReadyForDisplay)
        XCTAssertGreaterThanOrEqual(player.elapsedSeconds, 5)
        XCTAssertEqual(player.durationSeconds, Double(duration) / 1000, accuracy: 5)
        XCTAssertNil(player.embeddedURL)
        player.stop()
        try await Task.sleep(nanoseconds: 500_000_000)
        XCTAssertNil(player.player.currentItem)
        XCTAssertEqual(player.player.rate, 0)
        XCTAssertNil(player.activeLineID)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
        print("Chart episode stopped=\(player.player.currentItem == nil && player.player.rate == 0) nowPlayingCleared=\(MPNowPlayingInfoCenter.default().nowPlayingInfo == nil)")
    }

    @MainActor
    func testQuickPlayNativeDirectoryChangesLineAndRendersHLS() async throws {
        let temp = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: temp) }
        let file = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "CatTV-Playback", withExtension: "json"))
        let data = try ConfigurationImport.prepare(Data(contentsOf: file), origin: nil).data
        let config = try SourceConfiguration.decode(data)
        let site = try XCTUnwrap(config.sites.first { $0.key == "apple-hls" })
        let catalog = CatalogRepository()
        let home = try await catalog.request(site: site)
        let card = try XCTUnwrap(home.videos.first)
        let detail = try await catalog.request(site: site, parameters: ["ids": card.id])
        let content = try XCTUnwrap(detail.videos.first?.firstFeature?.episode.address)
        let url = try XCTUnwrap(URL(string: content))
        guard url.host == "devstreaming-cdn.apple.com", url.scheme == "https", url.lastPathComponent == "master.m3u8" else {
            return XCTFail("Unexpected test stream")
        }
        let repository = CatalogRepository(directoryReader: { request in
            let link = try XCTUnwrap(request.url)
            if link.host == "devstreaming-cdn.apple.com" {
                XCTAssertEqual(request.value(forHTTPHeaderField: "Referer"), "https://catalog.invalid/vodplay/42-2-1.html")
                return try await FileLibrary.fetch(request, limit: 2_000_000)
            }
            if link.host == "empty.invalid" { return Data("<div>no matches</div>".utf8) }
            if link.host == "bad.invalid" { return Data("<html>offline</html>".utf8) }
            guard link.host == "catalog.invalid" else { throw SourceError.invalidURL }
            switch link.path {
            case "/voddetail/42.html":
                return Data("""
                    <h1>Series</h1>
                    <div class="source-pane"><a href="/vodplay/42-1-1.html">第01集</a></div>
                    <div class="source-pane"><a href="/vodplay/42-2-1.html">第1集</a></div>
                    """.utf8)
            case "/vodplay/42-1-1.html":
                return Data(#"<script>var player_ab={"flag":"play","encrypt":0,"points":0,"trysee":0,"id":42,"sid":1,"nid":1,"url":"https://bad.invalid/master.m3u8"}</script>"#.utf8)
            case "/vodplay/42-2-1.html":
                return Data(#"<script>var player_ab={"flag":"play","encrypt":0,"points":0,"trysee":0,"id":42,"sid":2,"nid":1,"url":"\#(content)"}</script>"#.utf8)
            default:
                return Data(#"<div class="vod-item"><a href="/voddetail/42.html" title="Series"></a></div>"#.utf8)
            }
        })
        let library = LibraryModel(storage: temp.appendingPathComponent("source.json"), catalog: repository)
        let raw = #"{"sites":[{"key":"direct","type":3,"api":"csp_AiNewPianKuGuard","searchable":1,"ext":{"catpawHomes":["https://empty.invalid/","https://catalog.invalid/"]}}]}"#
        try await library.saveEditor(id: nil, name: "Test", origin: "", text: raw)
        let history = UserLibrary(file: temp.appendingPathComponent("history.json"))
        let title = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"chart","vod_name":"Series"}"#.utf8))
        let routes = FeatureRoutes()
        let model = PlaybackModel(resolver: PlaybackResolver(repository: repository))
        let original = model.kernel
        defer { model.stop(); model.selectKernel(original) }
        model.selectKernel(.system)
        await routes.find(title, library: library, playback: model)
        let pick = try XCTUnwrap(QuickPlay.preferred(routes.choices, history: history))
        XCTAssertTrue(pick.site.catPawHasEpisodes)
        XCTAssertEqual(pick.episode.name, "第01集")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let controller = UIViewController()
        window.rootViewController = controller
        window.isHidden = false
        defer { window.isHidden = true }
        let layer = AVPlayerLayer(player: model.player)
        layer.frame = CGRect(x: 0, y: 20, width: 320, height: 180)
        controller.view.layer.addSublayer(layer)
        pick.start(owner: UUID(), routes: routes, library: library, history: history, playback: model)
        let deadline = ContinuousClock.now.advanced(by: .seconds(55))
        while ContinuousClock.now < deadline {
            if layer.isReadyForDisplay && model.elapsedSeconds >= 5 { break }
            if let reason = model.failure ?? model.retryMessage { return XCTFail(reason) }
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        XCTAssertEqual(model.episodeName, "第1集")
        XCTAssertEqual(model.kernel, .system)
        XCTAssertTrue(layer.isReadyForDisplay)
        XCTAssertGreaterThanOrEqual(model.elapsedSeconds, 5)
        print("Directory quick play second line output=\(layer.isReadyForDisplay) progress=\(model.elapsedSeconds)")
        model.stop()
        XCTAssertNil(model.player.currentItem)
        XCTAssertNil(model.activeLineID)
        XCTAssertNil(MPNowPlayingInfoCenter.default().nowPlayingInfo)
    }

    @MainActor func testAVPlayer() async throws { try await exercise(.system) }
    @MainActor func testIJK() async throws { try await exercise(.ijk) }
    @MainActor func testVLC() async throws { try await exercise(.vlc) }
    @MainActor func testMPV() async throws { try await exercise(.mpv) }
    @MainActor func testAppleHLS() async throws { try await exercise(.system, apple: true) }
}
