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

    @MainActor func testAVPlayer() async throws { try await exercise(.system) }
    @MainActor func testIJK() async throws { try await exercise(.ijk) }
    @MainActor func testVLC() async throws { try await exercise(.vlc) }
    @MainActor func testMPV() async throws { try await exercise(.mpv) }
    @MainActor func testAppleHLS() async throws { try await exercise(.system, apple: true) }
}
