import CatTVCore
import SwiftUI
import WebKit

// A provider's public pages never share a data store with a logged-in drive.
// Only a user-selected, validated CloudShare is handed to the drive UI.
@MainActor
final class CSPWebSession: NSObject, ObservableObject, WKNavigationDelegate {
    let web: WKWebView
    private var origin: URL?
    private var generation = UUID()
    @Published private(set) var links = [CloudShare]()
    @Published private(set) var canGoBack = false
    @Published private(set) var notice: String?
    private(set) var playSelected = false
    @Published var selected: CloudShare?
    @Published var media: ResolvedPlayback?

    override init() {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.defaultWebpagePreferences.allowsContentJavaScript = false
        config.mediaTypesRequiringUserActionForPlayback = .all
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
    }

    func open(_ home: URL) {
        guard origin == nil else { return }
        origin = home
        web.navigationDelegate = self
        web.load(URLRequest(url: home))
    }

    func stop() {
        origin = nil
        generation = UUID()
        media = nil
        web.navigationDelegate = nil
        web.stopLoading()
        web.pauseAllMediaPlayback(completionHandler: nil)
        links = []
    }

    func finishOpening(_ url: URL, failed: Bool) {
        guard media?.url == url else { return }
        media = nil
        if failed { notice = "无法打开此视频，请检查站点是否允许直接播放。" }
    }

    func choose(_ share: CloudShare, play: Bool = false) {
        web.pauseAllMediaPlayback(completionHandler: nil)
        // Ordinary page links remain browse-only. Require a CatTV play gesture
        // and a share from this page before requesting automatic selection.
        playSelected = play && links.contains(share)
        selected = share
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let origin, let url = action.request.url, action.sourceFrame.isMainFrame,
              action.targetFrame?.isMainFrame != false, !action.shouldPerformDownload else {
            decisionHandler(.cancel)
            return
        }
        if action.navigationType == .linkActivated, let share = CloudShare(url.absoluteString) {
            decisionHandler(.cancel)
            choose(share)
            return
        }
        guard SourceConfiguration.sameServer(url, as: origin) else {
            notice = "已阻止跳转到其他网站。"
            decisionHandler(.cancel)
            return
        }
        if action.navigationType == .linkActivated, action.request.httpMethod == "GET",
           let page = webView.url, let resource = StaticMedia.publicLink(url, page: page, home: origin) {
            decisionHandler(.cancel)
            web.pauseAllMediaPlayback(completionHandler: nil)
            notice = nil
            media = resource
            return
        }
        if action.targetFrame == nil {
            decisionHandler(.cancel)
            if action.navigationType == .linkActivated { web.load(action.request) }
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        generation = UUID()
        media = nil
        links = []
        notice = nil
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        canGoBack = web.canGoBack
        guard let origin, let page = web.url, SourceConfiguration.sameServer(page, as: origin) else { return }
        let token = generation
        web.callAsyncJavaScript(Self.readLinks, arguments: [:], in: nil, in: .defaultClient) { [weak self] result in
            guard let self, self.generation == token, self.web.url == page else { return }
            if case let .success(value) = result, let raw = value as? String {
                self.links = CloudShare.extract(raw)
            }
            if self.links.isEmpty { self.notice = "本页未识别到网盘分享。可打开影片详情，或使用浏览器查看动态内容。" }
        }
    }

    static let readLinks = #"""
    const rows = [];
    let length = 0;
    for (const el of document.querySelectorAll('a[href],[data-clipboard-text],[data-clipboard]')) {
        if (rows.length >= 500 || length >= 100000) break;
        const value = [el.href, el.getAttribute('data-clipboard-text'), el.getAttribute('data-clipboard')]
            .filter(Boolean).join('\n').slice(0,2048);
        rows.push(value);
        length += value.length;
    }
    rows.push((document.body?.innerText ?? '').slice(0,50000));
    return rows.join('\n');
    """#

    private func failed(_ error: Error) {
        if (error as? URLError)?.code == .cancelled { return }
        generation = UUID()
        canGoBack = web.canGoBack
        links = []
        notice = "网页未能加载，请刷新或在浏览器中查看。"
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { failed(error) }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { failed(error) }
}

private struct CSPWebSurface: UIViewRepresentable {
    let session: CSPWebSession
    func makeUIView(context: Context) -> WKWebView { session.web }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct CSPWebsite: View {
    let home: URL
    let title: String
    @StateObject private var session = CSPWebSession()
    @ObservedObject private var accounts = DriveAccounts.shared
    @EnvironmentObject private var playback: PlaybackModel
    @State private var playing = false

    var body: some View {
        VStack(spacing: 8) {
            HStack {
                Button("后退") { session.web.goBack() }.disabled(!session.canGoBack)
                Text(home.host ?? "").font(.caption).lineLimit(1).foregroundStyle(.secondary)
                Spacer()
                Button("刷新") { session.web.reload() }
                Link("浏览器", destination: home)
            }.padding(.horizontal)
            CSPWebSurface(session: session)
            if let notice = session.notice {
                Text(notice).font(.footnote).foregroundStyle(.secondary).padding(.horizontal)
            }
            if !session.links.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(accounts.ordered(session.links)) { link in
                            let canPlay = accounts.enabled(link.provider)
                            Button {
                                guard session.links.contains(link) else { return }
                                if canPlay {
                                    playback.stop()
                                    playback.beginSharePlayback(link.provider)
                                }
                                session.choose(link, play: canPlay)
                            } label: {
                                Label(link.lineLabel(in: session.links), systemImage: canPlay ? "play.fill" : "icloud")
                            }.buttonStyle(.borderedProminent)
                                .contextMenu {
                                    Button("在网盘官网查看") { session.choose(link) }
                                }
                        }
                    }.padding(.horizontal)
                }
            }
        }
        .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
        .onAppear { session.open(home) }
        .onDisappear { if session.selected == nil && !playing { session.stop() } }
        .task(id: session.media?.url) {
            guard let resource = session.media else { return }
            do {
                try await playback.playLibraryMedia(resource, title: title, publicLink: true)
                session.finishOpening(resource.url, failed: false)
                playing = true
            } catch {
                guard !Task.isCancelled else { return }
                session.finishOpening(resource.url, failed: !(error is CancellationError))
            }
        }
        .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
        .fullScreenCover(item: $session.selected) { share in
            DriveSheet(share: share, choices: session.links, play: session.playSelected)
        }
    }
}
