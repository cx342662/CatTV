import SwiftUI
import WebKit

@MainActor
final class OfficialWebPlayback: NSObject, ObservableObject, WKNavigationDelegate {
    enum State: Equatable {
        case loading, playing, waiting, failed
    }

    @Published private(set) var state: State = .loading
    let web: WKWebView
    private var check: Task<Void, Never>?
    private var active = false

    override init() {
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.websiteDataStore = .nonPersistent()
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
        web.isOpaque = false
        web.backgroundColor = .black
    }

    func start(_ url: URL) {
        guard url.scheme == "https", url.host == "player.bilibili.com", url.path == "/player.html",
              url.port == nil, url.user == nil, url.password == nil else { state = .failed; return }
        observe()
        web.load(URLRequest(url: url, timeoutInterval: 15))
    }

    func observe() {
        active = true
        web.navigationDelegate = self
        state = .loading
        check?.cancel()
        check = Task { [weak self] in
            for tick in 1...60 {
                do { try await Task.sleep(nanoseconds: 500_000_000) } catch { return }
                guard let self, self.active else { return }
                let script = """
                (() => {
                    const videos = Array.from(document.querySelectorAll('video'));
                    if (videos.some(v => v.readyState >= 2 && v.videoWidth > 0 && v.currentTime > 0 && !v.paused)) return 1;
                    return videos.length && videos.every(v => v.error) ? -1 : 0;
                })()
                """
                let result = try? await self.web.evaluateJavaScript(script)
                guard !Task.isCancelled, self.active else { return }
                if let code = result as? Int, code != 0 {
                    self.state = code == 1 ? .playing : .failed
                    return
                }
                if tick == 16 { self.state = .waiting }
            }
        }
    }

    func stop() {
        active = false
        check?.cancel()
        check = nil
        web.navigationDelegate = nil
        web.stopLoading()
        web.pauseAllMediaPlayback(completionHandler: nil)
        web.loadHTMLString("", baseURL: nil)
    }

    private func fail() {
        guard active else { return }
        check?.cancel()
        state = .failed
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if (error as? URLError)?.code != .cancelled { fail() }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if (error as? URLError)?.code != .cancelled { fail() }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { fail() }
}

private struct PlatformWebSurface: UIViewRepresentable {
    let session: OfficialWebPlayback
    func makeUIView(context: Context) -> WKWebView { session.web }
    func updateUIView(_ view: WKWebView, context: Context) {}
}

struct OfficialBiliPlayer: View {
    let url: URL
    let height: CGFloat
    @StateObject private var session = OfficialWebPlayback()
    @EnvironmentObject private var playback: PlaybackModel

    var body: some View {
        VStack(spacing: 6) {
            PlatformWebSurface(session: session).frame(height: height).background(.black)
            HStack {
                switch session.state {
                case .loading: Text("正在打开平台播放器，可点画面播放")
                case .playing: Text("已通过平台播放器出画")
                case .failed, .waiting:
                    Text(playback.officialEpisodePage != nil ? "未确认出画，可在选集栏打开本集官网" : "未确认出画，可重试或打开官方页面")
                    Spacer()
                    Button("重试") { session.start(url) }.buttonStyle(.bordered)
                }
            }.font(.footnote).foregroundStyle(.secondary)
        }
        .onAppear { session.start(url) }
        .onDisappear { session.stop() }
    }
}
