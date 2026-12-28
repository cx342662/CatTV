import SwiftUI
import WebKit

struct ShareVideoStatus: Equatable {
    let paused: Bool
    let elapsed: Double
    let duration: Double
    let speed: Double
    let presented: Bool
}

@MainActor
enum ShareVideoControl {
    enum Action: String { case inspect, start, toggle, seek, speed, fullscreen }

    private static let action = #"""
    if (location.href !== expected || !document.body || document.querySelector('input[type=password]')) return null;
    const videos = Array.from(document.querySelectorAll('video')).filter(v => {
      const rect = v.getBoundingClientRect();
      return rect.width >= 120 && rect.height >= 64 && !v.closest('[hidden],form,[inert]') &&
        getComputedStyle(v).visibility === 'visible' && !v.error &&
        (v.readyState > 0 || v.currentSrc || v.getAttribute('src') || v.querySelector('source[src]'));
    });
    if (videos.length !== 1) return null;
    const video = videos[0];
    // Only a callback from the visible video counts as a presented frame.
    // The element and its URL never leave the isolated WebKit world.
    const listing = globalThis.catTVListing;
    if (listing?.openedVideo === expected && video.requestVideoFrameCallback) {
      if (listing.output?.element !== video) {
        const output = {element:video,presented:false};
        listing.output = output;
        video.requestVideoFrameCallback((_time,frame)=>{
          if (frame.presentedFrames>0 && frame.width>0 && frame.height>0) output.presented=true;
        });
        video.addEventListener('emptied',()=>{
          if (listing.output===output) listing.output=null;
        },{once:true});
      }
    }
    if (op === 'start') {
      // Never toggle an already playing video, start a muted ad, or
      // dismiss a provider's login, transfer, or subscription prompt.
      if (document.visibilityState !== 'visible' || globalThis.catTVListing?.openedVideo !== expected ||
          globalThis.catTVListing.interacted ||
          video.ended || video.muted || video.mediaKeys || video.closest('[aria-hidden="true"],[aria-disabled="true"]') ||
          document.querySelector('dialog[open], [aria-modal="true"], input[type="password"]') ||
          getComputedStyle(video).opacity === '0') return null;
      if (video.paused) await video.play();
    }
    if (op === 'fullscreen') {
      if (video.webkitEnterFullscreen && video.readyState > 0) video.webkitEnterFullscreen();
      else if (video.requestFullscreen) await video.requestFullscreen();
      else throw new Error('Fullscreen unavailable');
    }
    if (op === 'toggle') {
      if (video.paused) { await video.play(); } else { video.pause(); }
    }
    if (op === 'seek' && Number.isFinite(video.duration)) {
      video.currentTime = Math.max(0, Math.min(video.duration, value));
    }
    if (op === 'speed' && value >= 0.5 && value <= 3) video.playbackRate = value;
    const presented = listing?.openedVideo === expected && listing.output?.element === video &&
        listing.output.presented && video.readyState>=2 && video.videoWidth>0;
    return {paused: video.paused, elapsed: video.currentTime || 0, presented:!!presented,
            duration: Number.isFinite(video.duration) ? video.duration : 0, speed: video.playbackRate};
    """#

    static func send(_ op: Action, value: Double = 0, web: WKWebView, page: URL) async throws -> ShareVideoStatus? {
        guard value.isFinite else { return nil }
        let args: [String: Any] = ["expected": page.absoluteString, "op": op.rawValue, "value": value]
        return try await withCheckedThrowingContinuation { continuation in
            web.callAsyncJavaScript(action, arguments: args, in: nil, in: .defaultClient) { result in
                do {
                    guard let item = try result.get() as? [String: Any], let paused = item["paused"] as? Bool,
                          let elapsed = item["elapsed"] as? Double, let duration = item["duration"] as? Double,
                          let speed = item["speed"] as? Double else { continuation.resume(returning: nil); return }
                    continuation.resume(returning: ShareVideoStatus(paused: paused, elapsed: elapsed, duration: duration, speed: speed, presented: item["presented"] as? Bool ?? false))
                } catch { continuation.resume(throwing: error) }
            }
        }
    }
}

struct ShareVideoBar: View {
    @ObservedObject var browser: ShareBrowser
    let status: ShareVideoStatus
    @State private var preview: Double?

    var body: some View {
        HStack(spacing: 10) {
            Button { browser.control(.seek, value: status.elapsed - 10) } label: { Image(systemName: "gobackward.10") }
                .disabled(status.duration <= 0).accessibilityLabel("快退十秒")
            Button { browser.control(.toggle) } label: {
                Image(systemName: status.paused ? "play.fill" : "pause.fill").frame(width: 30, height: 44)
            }.accessibilityLabel(status.paused ? "播放" : "暂停")
            Button { browser.control(.seek, value: status.elapsed + 10) } label: { Image(systemName: "goforward.10") }
                .disabled(status.duration <= 0).accessibilityLabel("快进十秒")
            Slider(value: Binding(get: { min(status.duration, preview ?? status.elapsed) }, set: { preview = $0 }),
                   in: 0...max(1, status.duration)) { editing in
                if !editing, let preview { browser.control(.seek, value: preview); self.preview = nil }
            }.disabled(status.duration <= 0).accessibilityLabel("网盘播放进度")
            Menu(String(format: "%g×", status.speed)) {
                ForEach(PlaybackModel.speeds, id: \.self) { rate in
                    Button(String(format: "%g×", Double(rate))) { browser.control(.speed, value: Double(rate)) }
                }
            }.accessibilityLabel("网盘播放倍速")
            Button { browser.control(.fullscreen) } label: {
                Image(systemName: "arrow.up.left.and.arrow.down.right").frame(width: 32, height: 44)
            }.accessibilityLabel("网盘视频全屏")
        }.padding(.horizontal, 12).background { CatGlassSurface(shape: Capsule()) }
            .padding(.horizontal, 8).padding(.vertical, 5)
    }
}
