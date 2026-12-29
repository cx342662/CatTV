import SwiftUI
import CatTVCore
import UIKit
import WebKit

struct DriveVisit: Identifiable {
    enum Purpose { case login, files }
    let id = UUID()
    let provider: CloudShare.Provider
    let purpose: Purpose

    init(provider: CloudShare.Provider, purpose: Purpose) {
        self.provider = provider
        self.purpose = purpose
    }

    init(provider: CloudShare.Provider, desktop: Bool) {
        self.init(provider: provider, purpose: desktop ? .login : .files)
    }

    // A retained profile also uses a desktop layout for files. Only an
    // explicit sign-in visit may focus an official login panel.
    func allowsLoginFocus(_ url: URL) -> Bool {
        guard purpose == .login, CloudShare.allowsPage(url, provider: provider) else { return false }
        let path = url.path.lowercased()
        let fragment = (url.fragment ?? "").lowercased()
        let blocked = ["s", "share", "preview", "play", "video", "view", "transfer"]
        let parts = (path + "/" + fragment).split(separator: "/")
        guard !parts.contains(where: { blocked.contains(String($0)) }) else { return false }
        if url.host == origin.host && (path.isEmpty || path == "/" || path == origin.path.lowercased()) {
            return fragment.isEmpty || fragment == origin.fragment?.lowercased() ||
                fragment.hasPrefix("/login") || fragment.hasPrefix("/signin")
        }
        let routes = ["login", "signin", "passport", "authorize", "sso", "auth"]
        return path.split(separator: "/").contains { routes.contains(String($0)) }
    }

    @MainActor
    func webConfiguration(using accounts: DriveAccounts) -> WKWebViewConfiguration {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = accounts.store(for: provider)
        // A saved login, its files and the corresponding share should use
        // the same website variant. A temporary file visit keeps mobile mode.
        config.defaultWebpagePreferences.preferredContentMode =
            (purpose == .login || accounts.enabled(provider)) ? .desktop : .recommended
        config.ignoresViewportScaleLimits = purpose == .login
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

/// Only the location of a visible sign-in control is returned. Do not
/// snapshot the code or reach into an identity provider's frame.
enum DriveLoginFocus {
    static let geometry = #"""
    const vp = window.visualViewport;
    const width = vp?.width || innerWidth, height = vp?.height || innerHeight;
    if (!width || !height) return [];
    const auth = '[class*="login" i],[id*="login" i],[class*="signin" i],[id*="signin" i],iframe[src*="/login" i],iframe[src*="passport." i]';
    const qr = '[class*="qrcode" i],[id*="qrcode" i],[class*="qr-code" i],[class*="qr_code" i],[class*="scan-code" i]';
    let result = [], best = 0;
    function consider(el, priority, code) {
        const r = el.getBoundingClientRect();
        if (r.width < (code ? 90 : 185) || r.height < (code ? 90 : 170) ||
            r.width > (code ? 360 : 640) || r.height > (code ? 380 : 820)) return;
        if (code && (r.width/r.height < 0.73 || r.width/r.height > 1.36)) return;
        if (r.right <= 0 || r.bottom <= 0 || r.left >= innerWidth || r.top >= innerHeight) return;
        if (el.closest('[hidden],[aria-hidden="true"],[class*="download" i],[class*="promotion" i]')) return;
        for (let p=el; p && p!==document; p=p.parentElement) {
            const style=getComputedStyle(p);
            if (style.display==='none' || style.visibility!=='visible' || Number(style.opacity)===0) return;
        }
        const score = priority + Math.min(r.width,r.height) / 1000;
        if (score <= best) return;
        best = score;
        const margin = code ? Math.max(20,r.width*0.22) : 12;
        result = [(r.left - (vp?.offsetLeft || 0) - margin)/width,
                  (r.top - (vp?.offsetTop || 0) - margin)/height,
                  (r.width+2*margin)/width, (r.height+2*margin)/height];
    }
    for (const panel of Array.from(document.querySelectorAll(auth)).slice(0,48)) {
        consider(panel,1,false);
        if (panel.matches(qr)) consider(panel,3,true);
        for (const el of Array.from(panel.querySelectorAll(qr+',canvas,iframe')).slice(0,16)) {
            if (el.tagName==='IFRAME') consider(el,2,false);
            else consider(el,3,true);
        }
    }
    return result;
    """#

    // JavaScript reports viewport fractions. UIScrollView.zoom(to:) needs
    // coordinates in the unscaled content, including the current scroll offset.
    static func target(_ values: [NSNumber], viewport: CGSize, offset: CGPoint,
                       scale: CGFloat, maximum: CGFloat) -> CGRect? {
        guard values.count == 4, viewport.width > 0, viewport.height > 0, scale > 0,
              maximum > scale, values.allSatisfy({ $0.doubleValue.isFinite }) else { return nil }
        let v = values.map { CGFloat($0.doubleValue) }
        guard v[2] > 0, v[3] > 0, v[0] + v[2] > 0, v[1] + v[3] > 0,
              v[0] < 1, v[1] < 1 else { return nil }
        let gain = min(4, maximum / scale, 1 / max(v[2], v[3]))
        guard gain > 1.1 else { return nil }
        let centerX = (offset.x + (v[0] + v[2]/2) * viewport.width) / scale
        let centerY = (offset.y + (v[1] + v[3]/2) * viewport.height) / scale
        let size = CGSize(width: viewport.width / scale / gain, height: viewport.height / scale / gain)
        return CGRect(x: centerX - size.width/2, y: centerY - size.height/2,
                      width: size.width, height: size.height)
    }
}

@MainActor
private final class FilePortal: NSObject, ObservableObject, WKNavigationDelegate {
    let view: WKWebView
    let visit: DriveVisit
    @Published var error: String?
    @Published var busy = false
    @Published var canGoBack = false
    @Published private(set) var focused = false
    @Published private(set) var focusAvailable = false
    private var focusTask: Task<Void, Never>?
    private var original: (scale: CGFloat, offset: CGPoint)?

    init(_ visit: DriveVisit) {
        self.visit = visit
        view = WKWebView(frame: .zero, configuration: visit.webConfiguration(using: .shared))
        super.init()
        view.navigationDelegate = self
        view.allowsBackForwardNavigationGestures = true
    }

    func start() {
        clearFocus()
        error = nil
        busy = true
        view.navigationDelegate = self
        view.load(URLRequest(url: visit.origin, timeoutInterval: 25))
    }

    func stop() {
        clearFocus()
        view.navigationDelegate = nil
        view.pauseAllMediaPlayback(completionHandler: nil)
        view.stopLoading()
        view.loadHTMLString("", baseURL: nil)
    }

    func toggleFocus() {
        if focused {
            clearFocus()
            lookForSignIn(automatic: false)
        } else {
            lookForSignIn()
        }
    }

    private func clearFocus() {
        focusTask?.cancel()
        focusTask = nil
        focusAvailable = false
        if let original {
            view.scrollView.setZoomScale(original.scale, animated: false)
            view.scrollView.setContentOffset(original.offset, animated: false)
        }
        original = nil
        focused = false
    }

    private func lookForSignIn(automatic: Bool = true) {
        guard let page = view.url, visit.allowsLoginFocus(page) else { return }
        focusTask?.cancel()
        // Dialogs and child frames may be created after didFinish. Recheck
        // only while this visit is visible. Never click or submit anything.
        focusTask = Task { [weak self] in
            var attempts = 0
            var misses = 0
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: !automatic || self?.focused == true ? 1_000_000_000 : 400_000_000) }
                catch { return }
                guard let self else { return }
                guard let url = self.view.url, self.visit.allowsLoginFocus(url) else {
                    self.clearFocus()
                    return
                }
                let scroll = self.view.scrollView
                guard !scroll.isDragging, !scroll.isZooming, !scroll.isDecelerating else { continue }
                let box: [NSNumber] = await withCheckedContinuation { continuation in
                    self.view.callAsyncJavaScript(DriveLoginFocus.geometry, arguments: [:], in: nil, in: .defaultClient) { result in
                        continuation.resume(returning: (try? result.get() as? [NSNumber]) ?? [])
                    }
                }
                guard !Task.isCancelled, self.view.url == url else { continue }
                if self.focused {
                    // A successful login can replace the modal with files in
                    // the same document. Do not leave the file list zoomed.
                    misses = box.isEmpty ? misses + 1 : 0
                    if misses >= 2 { self.clearFocus(); return }
                    continue
                }
                attempts += 1
                if let target = DriveLoginFocus.target(box, viewport: scroll.bounds.size, offset: scroll.contentOffset,
                                                       scale: scroll.zoomScale, maximum: scroll.maximumZoomScale) {
                    if !self.focusAvailable { self.focusAvailable = true }
                    if !automatic {
                        attempts = 0
                        continue
                    }
                    self.original = (scroll.zoomScale, scroll.contentOffset)
                    self.focused = true
                    scroll.zoom(to: target, animated: !UIAccessibility.isReduceMotionEnabled)
                } else {
                    if self.focusAvailable { self.focusAvailable = false }
                    if attempts >= 35 { return }
                }
            }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        clearFocus()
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
        lookForSignIn()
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
                if browser.focusAvailable {
                    Button { browser.toggleFocus() } label: {
                        Label(browser.focused ? "查看完整网页" : "放大登录区",
                              systemImage: browser.focused ? "arrow.down.right.and.arrow.up.left" : "viewfinder")
                            .font(.subheadline).frame(minHeight: 44)
                    }.accessibilityIdentifier("drive-login-focus")
                }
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
