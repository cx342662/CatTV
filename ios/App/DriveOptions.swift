import CatTVCore
import SwiftUI
import UniformTypeIdentifiers
import WebKit

struct DriveOptions: View {
    let links: [CloudShare]
    @EnvironmentObject private var playback: PlaybackModel
    @State private var selected: CloudShare?
    @State private var showFiles = false
    @State private var playing = false
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("网盘线路").font(.headline)
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 130))], spacing: 10) {
                ForEach(links) { link in
                    let identical = links.filter { $0.provider == link.provider }
                    let index = (identical.firstIndex(of: link) ?? 0) + 1
                    Button {
                        playback.stop()
                        selected = link
                    } label: {
                        Label(link.provider.rawValue + (identical.count > 1 ? " \(index)" : ""), systemImage: "icloud")
                            .lineLimit(1).font(.subheadline.weight(.medium))
                            .padding(.vertical, 12).frame(maxWidth: .infinity)
                            .background { CatGlassSurface(shape: Capsule()) }
                    }.buttonStyle(.plain).accessibilityIdentifier("open-share-\(link.provider.rawValue)-\(index)")
                }
            }
            Text("点线路打开网盘官方分享页，按网盘提示选文件、登录或输入提取码。")
                .font(.footnote).foregroundStyle(.secondary)
            Button { showFiles = true } label: { Label("用 CatTV 播放「文件」中的视频", systemImage: "folder") }
                .font(.subheadline).buttonStyle(.bordered)
            if let error { Text(error).font(.footnote).foregroundStyle(.red) }
        }
        .fullScreenCover(item: $selected) { share in DriveSheet(share: share) }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: [.movie, .video, .audio]) { result in
            do {
                let url = try result.get()
                try playback.playPersonalMedia(url, title: url.lastPathComponent)
                error = nil
                playing = true
            } catch { self.error = error.localizedDescription }
        }
        .fullScreenCover(isPresented: $playing, onDismiss: { playback.stop() }) { ExpandedPlayer() }
    }
}

@MainActor
final class ShareBrowser: NSObject, ObservableObject, WKNavigationDelegate {
    let web: WKWebView
    @Published private(set) var failure: String?
    private var current: CloudShare?

    override init() {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = .all
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
    }

    func open(_ share: CloudShare) {
        failure = nil
        current = share
        web.navigationDelegate = self
        web.load(URLRequest(url: share.url, timeoutInterval: 20))
    }

    func stop() {
        current = nil
        web.navigationDelegate = nil
        web.pauseAllMediaPlayback(completionHandler: nil)
        web.stopLoading()
        web.loadHTMLString("", baseURL: nil)
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let share = current, let target = navigationAction.request.url else { decisionHandler(.cancel); return }
        if navigationAction.targetFrame?.isMainFrame == false {
            decisionHandler(["https", "about", "blob"].contains(target.scheme?.lowercased() ?? "") ? .allow : .cancel)
            return
        }
        guard share.allowsPage(target) else {
            failure = "网盘要打开外部页面，可点右上角前往官方应用或浏览器。"
            decisionHandler(.cancel)
            return
        }
        if navigationAction.targetFrame == nil {
            decisionHandler(.cancel)
            webView.load(navigationAction.request)
        } else {
            failure = nil
            decisionHandler(.allow)
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if current != nil && (error as? URLError)?.code != .cancelled {
            failure = "分享页打开失败，请重试或前往网盘查看。"
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if current != nil && (error as? URLError)?.code != .cancelled { failure = "网盘页面载入中断。" }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        if current != nil { failure = "网盘页面已退出，可重新载入。" }
    }
}

private struct ShareWebSurface: UIViewRepresentable {
    let browser: ShareBrowser
    func makeUIView(context: Context) -> WKWebView { browser.web }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct DriveSheet: View {
    let share: CloudShare
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @StateObject private var browser = ShareBrowser()

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let failure = browser.failure { Text(failure).font(.footnote).padding(10) }
                ShareWebSurface(browser: browser)
            }
            .navigationTitle(share.provider.rawValue)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { browser.stop(); dismiss() }.accessibilityIdentifier("close-cloud-share")
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    Button { browser.open(share) } label: { Image(systemName: "arrow.clockwise") }
                        .accessibilityLabel("重新载入")
                    Button {
                        browser.stop()
                        dismiss()
                        openURL(share.url)
                    } label: { Image(systemName: "safari") }
                        .accessibilityLabel("在网盘应用或浏览器打开")
                }
            }
        }
        .onAppear { browser.open(share) }
        .onDisappear { browser.stop() }
    }
}
