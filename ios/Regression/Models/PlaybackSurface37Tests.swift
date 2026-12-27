import SwiftUI
import UIKit
import XCTest
@testable import CatTV

final class PlaybackSurface37Tests: XCTestCase {
    // During a full-screen presentation SwiftUI may replace the underlying
    // detail view. The replacement must not take ownership until dismissal.
    @MainActor
    func testLateInlineHostCannotStealFullScreenVideoAndGetsItOnDismissal() async throws {
        let root = try XCTUnwrap(Bundle(for: FixtureServer.self).resourceURL)
        let media = root.appendingPathComponent("fixtures/test.mp4")
        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        let container = UIViewController()
        window.rootViewController = container
        window.isHidden = false
        let player = PlaybackModel()
        let initial = player.kernel
        defer { player.stop(); player.selectKernel(initial); window.isHidden = true }
        player.selectKernel(.mpv)
        try player.playPersonalMedia(media, title: "Render handoff")
        let surface = try XCTUnwrap(player.engineSurface)
        @MainActor func mount(fullscreen: Bool) -> UIViewController {
            let view = PlaybackSurface(inlineControls: !fullscreen).environmentObject(player)
            let host = UIHostingController(rootView: view)
            container.addChild(host)
            host.view.frame = CGRect(x: 0, y: 0, width: 320, height: fullscreen ? 330 : 180)
            if fullscreen { container.view.addSubview(host.view) }
            else { container.view.insertSubview(host.view, at: 0) }
            host.didMove(toParent: container)
            host.view.layoutIfNeeded()
            return host
        }
        @MainActor func unmount(_ host: UIViewController) {
            host.willMove(toParent: nil)
            host.view.removeFromSuperview()
            host.removeFromParent()
        }
        let first = mount(fullscreen: false)
        for _ in 0..<100 {
            if player.hasVideoOutput || player.failure != nil { break }
            try await Task.sleep(nanoseconds: 100_000_000)
        }
        XCTAssertEqual(player.kernel, .mpv)
        XCTAssertTrue(player.hasVideoOutput)
        XCTAssertNotNil(player.displayedFrame)
        XCTAssertTrue(surface.isDescendant(of: first.view))
        let full = mount(fullscreen: true)
        try await Task.sleep(nanoseconds: 250_000_000)
        XCTAssertTrue(surface.isDescendant(of: full.view))
        unmount(first)
        let rebuilt = mount(fullscreen: false)
        try await Task.sleep(nanoseconds: 250_000_000)
        XCTAssertTrue(surface.isDescendant(of: full.view))
        unmount(full)
        try await Task.sleep(nanoseconds: 250_000_000)
        XCTAssertTrue(surface.isDescendant(of: rebuilt.view))
        XCTAssertTrue(player.hasVideoOutput)
        XCTAssertEqual(player.kernel, .mpv)
        player.stop()
        try await Task.sleep(nanoseconds: 200_000_000)
        XCTAssertNil(surface.superview)
        XCTAssertNil(surface.layer.contents)
    }
}
