import CatTVCore
import SwiftUI
import WebKit

/// Follow the active subscription, never a URL from a catalogue item or a
/// previous account. A standalone index does not run a web service on iOS.
struct CatPawSettingsDestination: View {
    @EnvironmentObject private var library: LibraryModel
    var close: (() -> Void)? = nil

    var body: some View {
        Group {
            switch library.catPawSettings {
            case .web(let page) where library.showsCatPawSettings:
                CatPawSettingsPage(url: page, close: close)
            case .scriptIndex, .serviceWithoutPage:
                DriveCenter(panel: .configuration)
            default:
                Text("当前接口未提供猫源配置。")
            }
        }
        .toolbar(.visible, for: .navigationBar)
    }
}

struct CatPawSettingsPage: View {
    let url: URL
    var close: (() -> Void)? = nil

    var body: some View {
        CatPawSettingsBrowser(url: url, close: close).id(url)
            .navigationTitle("配置中心").navigationBarTitleDisplayMode(.inline)
            .navigationBarBackButtonHidden(true)
    }
}

@MainActor
private struct CatPawSettingsBrowser: View {
    let url: URL
    let close: (() -> Void)?
    @StateObject private var session = SettingsWebSession()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    var body: some View {
        VStack(spacing: 0) {
            ViewThatFits(in: .horizontal) {
                HStack { controls }
                VStack { controls }
            }.buttonStyle(.bordered).padding(.top, 8)
            Label((url.host ?? "") + (url.port.map { ":\($0)" } ?? ""), systemImage: "globe")
                .font(.footnote).lineLimit(1).truncationMode(.middle)
                .padding(.horizontal).padding(.vertical, 8)
            Divider()
            if let issue = session.issue {
                Text(issue).font(.footnote).foregroundStyle(.secondary).padding(10)
            }
            ZStack {
                SettingsWebSurface(web: session.web)
                if session.loading { ProgressView("正在打开站源配置").padding().background(.regularMaterial, in: RoundedRectangle(cornerRadius: 12)) }
            }
        }
        .onAppear { session.open(url) }
        .onDisappear { session.stop() }
    }

    @ViewBuilder private var controls: some View {
        Button("返回") {
            if let close { close() } else { dismiss() }
        }.accessibilityIdentifier("catpaw-settings-back")
        Button("重新加载") { session.open(url) }.accessibilityIdentifier("catpaw-settings-reload")
        Button("浏览器打开") {
            // Never pass along a login redirect, fragment, cookies or request headers.
            if CatPawWebSettings.allows(url, from: url) { openURL(url) }
        }.accessibilityIdentifier("catpaw-settings-external")
    }
}

private struct SettingsWebSurface: UIViewRepresentable {
    let web: WKWebView
    func makeUIView(context: Context) -> WKWebView { web }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

@MainActor
private final class SettingsWebSession: NSObject, ObservableObject, WKNavigationDelegate {
    let web: WKWebView
    @Published private(set) var issue: String?
    @Published private(set) var loading = false
    private var page: URL?
    private var generation = UUID()
    private var active: WKNavigation?
    private var configured = false

    override init() {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.mediaTypesRequiringUserActionForPlayback = .all
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
    }

    func open(_ url: URL) {
        stop()
        issue = nil
        guard let rules = CatPawWebSettings.contentRules(for: url) else {
            issue = "站源没有提供可用的同源配置页。"
            return
        }
        page = url
        loading = true
        web.navigationDelegate = self
        if configured { load(url); return }
        let marker = generation
        let store: WKContentRuleListStore? = WKContentRuleListStore.default()
        guard let store else { fail(); return }
        let id = "CatTV-Settings-" + marker.uuidString
        store.compileContentRuleList(forIdentifier: id, encodedContentRuleList: rules) { [weak self] list, _ in
            defer { store.removeContentRuleList(forIdentifier: id) { _ in } }
            guard let self, self.generation == marker else { return }
            guard let list else { self.fail(); return }
            self.web.configuration.userContentController.add(list)
            self.configured = true
            self.load(url)
        }
    }

    private func load(_ url: URL) {
        // No site headers, drive cookies, injected script or native message bridge.
        active = web.load(URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20))
        if active == nil { fail() }
    }

    func stop() {
        generation = UUID()
        active = nil
        page = nil
        loading = false
        web.navigationDelegate = nil
        web.stopLoading()
    }

    private func fail() {
        loading = false
        issue = "未能加载站源配置页。请检查当前服务后重新加载。"
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let page, let target = action.request.url,
              action.targetFrame?.isMainFrame == true, !action.shouldPerformDownload,
              CatPawWebSettings.allowsNavigation(target, from: page) else {
            if action.targetFrame?.isMainFrame != false {
                loading = false
                issue = "只允许打开当前站源的配置页面。"
            }
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, decidePolicyFor response: WKNavigationResponse,
                 decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        guard let page, let http = response.response as? HTTPURLResponse,
               let target = http.url, CatPawWebSettings.allowsNavigation(target, from: page),
              response.isForMainFrame, response.canShowMIMEType,
              (200..<300).contains(http.statusCode),
              ["text/html", "application/xhtml+xml"].contains(http.mimeType?.lowercased() ?? ""),
              http.value(forHTTPHeaderField: "Content-Disposition")?.lowercased().contains("attachment") != true else {
            fail()
            decisionHandler(.cancel)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ webView: WKWebView, didReceive challenge: URLAuthenticationChallenge,
                 completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust {
            completionHandler(.performDefaultHandling, nil)
        } else {
            completionHandler(.cancelAuthenticationChallenge, nil)
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        guard page != nil else { return }
        active = navigation
        issue = nil
        loading = true
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard let active, active === navigation else { return }
        loading = false
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        guard let active, active === navigation else { return }
        if (error as? URLError)?.code != .cancelled { fail() }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        guard let active, active === navigation else { return }
        if (error as? URLError)?.code != .cancelled { fail() }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { fail() }
}
