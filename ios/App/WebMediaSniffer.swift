import SwiftUI
import WebKit
import CatTVCore

@MainActor
final class WebMediaSniffer: NSObject, WKScriptMessageHandler, WKNavigationDelegate {
    let webView: WKWebView
    private var continuation: CheckedContinuation<ResolvedPlayback, Error>?
    private var deadline: Task<Void, Never>?
    private var generation = UUID()
    private var activeNavigation: WKNavigation?
    private var pageURL: URL?
    private var headers: [String: String] = [:]
    override init() {
        let controller = WKUserContentController()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.userContentController = controller
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        webView = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        controller.add(WeakScriptHandler(self), name: "catMedia")
        webView.navigationDelegate = self
    }
    private func installDetector() {
        let controller = webView.configuration.userContentController
        controller.removeAllUserScripts()
        let script = #"""
        (() => {
          const sent = new Set();
          const emit = u => {
            if (typeof u !== 'string' || !/^https?:/i.test(u) || sent.has(u)) return;
            if (!/\.(m3u8|mp4|m4v|mov|mp3|m4a|aac)(?:[?#]|$)/i.test(u)) return;
            window.webkit.messageHandlers.catMedia.postMessage(["\#(generation.uuidString)", u]);
            sent.add(u);
          };
          const scan = () => {
            document.querySelectorAll('video,source,audio').forEach(v => emit(v.currentSrc || v.src));
            performance.getEntriesByType('resource').forEach(v => emit(v.name));
          };
          document.addEventListener('DOMContentLoaded', scan, true);
          document.addEventListener('loadedmetadata', scan, true);
          new MutationObserver(scan).observe(document, {childList: true, subtree: true, attributes: true, attributeFilter: ['src']});
          setInterval(scan, 500);
          scan();
          if (window.PerformanceObserver) new PerformanceObserver(items => items.getEntries().forEach(v => emit(v.name))).observe({entryTypes:['resource']});
        })();
        """#
        controller.addUserScript(WKUserScript(source: script, injectionTime: .atDocumentStart, forMainFrameOnly: false))
    }
    func sniff(_ resource: ResolvedPlayback, timeout: Int = 30) async throws -> ResolvedPlayback {
        cancel()
        generation = UUID()
        installDetector()
        let expected = generation
        pageURL = resource.url
        headers = resource.headers
        webView.customUserAgent = resource.userAgent
        for cookie in resource.cookies.prefix(64) where MediaPolicy.matches(cookie, url: resource.url) {
            await webView.configuration.websiteDataStore.httpCookieStore.setCookie(cookie)
            try Task.checkCancellation()
            guard generation == expected else { throw CancellationError() }
        }
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { continuation in
                self.continuation = continuation
                var request = URLRequest(url: resource.url)
                for (key, value) in headers { request.setValue(value, forHTTPHeaderField: key) }
                activeNavigation = webView.load(request)
                deadline = Task { [weak self] in
                    do { try await Task.sleep(nanoseconds: UInt64(max(1, timeout)) * 1_000_000_000) }
                    catch { return }
                    guard let self, self.generation == expected else { return }
                    self.finish(.failure(SourceError.invalidConfiguration("网页解析超时：未发现兼容的媒体请求")))
                }
            }
        } onCancel: {
            Task { @MainActor [weak self] in if self?.generation == expected { self?.cancel() } }
        }
    }
    func cancel() { finish(.failure(CancellationError())) }
    private func finish(_ result: Result<ResolvedPlayback, Error>) {
        guard let continuation else { return }
        self.continuation = nil
        deadline?.cancel(); deadline = nil
        activeNavigation = nil
        webView.pauseAllMediaPlayback(completionHandler: nil)
        webView.stopLoading()
        continuation.resume(with: result)
    }
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let payload = message.body as? [String], payload.count == 2, payload[0] == generation.uuidString else { return }
        inspect(payload[1])
    }
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard navigation === activeNavigation, continuation != nil else { return }
        let expected = generation
        webView.evaluateJavaScript("Array.from(document.querySelectorAll('video,source,audio'), v => v.currentSrc || v.src)") { [weak self] value, _ in
            guard let self, self.generation == expected, let sources = value as? [String] else { return }
            for source in sources { self.inspect(source) }
        }
    }
    private func inspect(_ text: String) {
        guard let url = URL(string: text), ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              ["m3u8", "mp4", "m4v", "mov", "mp3", "m4a", "aac"].contains(url.pathExtension.lowercased()) else { return }
        accept(url)
    }
    private func accept(_ url: URL) {
        guard continuation != nil else { return }
        let expected = generation
        webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self] cookies in
            Task { @MainActor [weak self] in
                guard let self, self.generation == expected, self.continuation != nil else { return }
                var input = self.headers
                if let referer = self.webView.url ?? self.pageURL {
                    MediaPolicy.put("Referer", referer.absoluteString, into: &input)
                }
                let result = MediaPolicy.fields(input, from: self.pageURL, to: url)
                let selected = cookies.filter { MediaPolicy.matches($0, url: url) }
                self.finish(.success(ResolvedPlayback(url: url, headers: result, cookies: selected)))
            }
        }
    }
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        finish(.failure(SourceError.invalidConfiguration("网页解析进程已退出，请重新播放或切换解析器")))
    }
    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation?, withError error: Error) {
        guard navigation === activeNavigation, (error as NSError).code != NSURLErrorCancelled else { return }
        finish(.failure(error))
    }
    func webView(_ webView: WKWebView, didFail navigation: WKNavigation?, withError error: Error) {
        guard navigation === activeNavigation, (error as NSError).code != NSURLErrorCancelled else { return }
        finish(.failure(error))
    }
    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse, decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        if let mime = navigationResponse.response.mimeType?.lowercased(), mime.hasPrefix("video/") || mime.hasPrefix("audio/") || mime.contains("mpegurl"), let url = navigationResponse.response.url {
            accept(url)
            decisionHandler(.cancel)
        } else { decisionHandler(.allow) }
    }
}
@MainActor
private final class WeakScriptHandler: NSObject, WKScriptMessageHandler {
    weak var owner: WebMediaSniffer?
    init(_ owner: WebMediaSniffer) { self.owner = owner }
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) { owner?.userContentController(userContentController, didReceive: message) }
}
struct WebSnifferHost: UIViewRepresentable {
    let sniffer: WebMediaSniffer
    func makeUIView(context: Context) -> WKWebView { sniffer.webView }
    func updateUIView(_ view: WKWebView, context: Context) {}
}
