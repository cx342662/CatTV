import SwiftUI
import CatTVCore
import WebKit

struct DriveVisit: Identifiable {
    let id = UUID()
    let provider: CloudShare.Provider
    let desktop: Bool

    @MainActor
    func webConfiguration(using accounts: DriveAccounts) -> WKWebViewConfiguration {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = accounts.store(for: provider)
        // A saved login, its files and the corresponding share should use
        // the same website variant. A temporary file visit keeps mobile mode.
        config.defaultWebpagePreferences.preferredContentMode =
            (desktop || accounts.enabled(provider)) ? .desktop : .recommended
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = .all
        return config
    }

    var origin: URL {
        let site: String
        switch provider {
        case .quark: site = "https://pan.quark.cn/list#/list/all"
        case .uc: site = "https://drive.uc.cn/"
        case .ali: site = "https://www.alipan.com/drive/file/all"
        case .baidu: site = "https://pan.baidu.com/disk/main"
        case .drive115: site = "https://115.com/?ct=file"
        case .pan123: site = "https://www.123pan.com/"
        case .tianyi: site = "https://cloud.189.cn/"
        case .xunlei: site = "https://pan.xunlei.com/"
        }
        return URL(string: site)!
    }
}

@MainActor
private final class FilePortal: NSObject, ObservableObject, WKNavigationDelegate {
    let view: WKWebView
    let visit: DriveVisit
    @Published var error: String?
    @Published var busy = false
    @Published var canGoBack = false

    init(_ visit: DriveVisit) {
        self.visit = visit
        view = WKWebView(frame: .zero, configuration: visit.webConfiguration(using: .shared))
        super.init()
        view.navigationDelegate = self
        view.allowsBackForwardNavigationGestures = true
    }

    func start() {
        error = nil
        busy = true
        view.load(URLRequest(url: visit.origin, timeoutInterval: 25))
    }

    func stop() {
        view.navigationDelegate = nil
        view.pauseAllMediaPlayback(completionHandler: nil)
        view.stopLoading()
        view.loadHTMLString("", baseURL: nil)
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = action.request.url else { decisionHandler(.cancel); return }
        if action.targetFrame?.isMainFrame == false {
            decisionHandler(["https","about","blob"].contains(url.scheme?.lowercased() ?? "") ? .allow : .cancel)
            return
        }
        guard CloudShare.allowsPage(url, provider: visit.provider) else {
            error = "网盘请求打开外部应用或页面，可用右上角在浏览器中继续。"
            busy = false
            decisionHandler(.cancel)
            return
        }
        if action.targetFrame == nil {
            decisionHandler(.cancel)
            webView.load(action.request)
        } else {
            error = nil
            decisionHandler(.allow)
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        busy = false
        canGoBack = webView.canGoBack
    }

    private func failed(_ failure: Error) {
        if (failure as? URLError)?.code == .cancelled { return }
        busy = false
        error = "网盘页面加载失败，请刷新或使用浏览器。"
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) { failed(error) }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) { failed(error) }
}

private struct ProviderWebView: UIViewRepresentable {
    let browser: FilePortal
    func makeUIView(context: Context) -> WKWebView { browser.view }
    func updateUIView(_ view: WKWebView, context: Context) {}
}

struct DrivePortal: View {
    @Environment(\.dismiss) private var dismiss
    @StateObject private var browser: FilePortal

    @MainActor init(visit: DriveVisit) {
        _browser = StateObject(wrappedValue: FilePortal(visit))
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let error = browser.error { Text(error).font(.footnote).padding(10) }
                if browser.busy { ProgressView().padding(8) }
                ProviderWebView(browser: browser)
            }
            .navigationTitle(browser.visit.provider.rawValue).navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } }
                ToolbarItemGroup(placement: .primaryAction) {
                    if browser.canGoBack {
                        Button { browser.view.goBack() } label: { Image(systemName: "chevron.left") }.accessibilityLabel("上一级")
                    }
                    Button { browser.start() } label: { Image(systemName: "arrow.clockwise") }.accessibilityLabel("重新加载")
                    Link(destination: browser.visit.origin) { Image(systemName: "safari") }.accessibilityLabel("在浏览器打开")
                }
            }
            .onAppear { browser.start() }
            .onDisappear { browser.stop() }
        }
    }
}
