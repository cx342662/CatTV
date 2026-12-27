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
    private weak var trace: PlaybackTrace?
    private var inspected = Set<URL>()
    private var sawBlob = false
    private var sawProtected = false
    override init() {
        let controller = WKUserContentController()
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.userContentController = controller
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        webView = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        controller.add(WeakScriptHandler(self), contentWorld: .defaultClient, name: "catMedia")
        webView.navigationDelegate = self
    }
    private func installDetector() {
        let controller = webView.configuration.userContentController
        controller.removeAllUserScripts()
        let script = #"""
        (() => {
          const sent = new Set();
          const emit = (u, kind) => {
            if (typeof u !== 'string' || !u || u.length > 16384 || sent.size >= 64) return;
            if (/^blob:/i.test(u)) { kind = 'blob'; u = '-'; }
            if (kind !== 'blob' && kind !== 'protected' && !/^https?:/i.test(u)) return;
            if (kind === 'resource' && !/\.(m3u8|mp4|m4v|mov|webm|mp3|m4a|aac)(?:[?#]|$)/i.test(u)) return;
            const id = kind + ':' + u;
            if (sent.has(id)) return;
            sent.add(id);
            window.webkit.messageHandlers.catMedia.postMessage(["\#(generation.uuidString)", u, kind]);
          };
          let blocked = false;
          const scan = () => {
            if (blocked) return;
            for (const v of document.querySelectorAll('video,audio')) {
              if (v.mediaKeys) { blocked = true; emit('-', 'protected'); return; }
              if (v.currentSrc && v.readyState >= 1) emit(v.currentSrc, 'metadata');
              else {
                emit(v.currentSrc || v.src, 'resource');
                for (const source of v.querySelectorAll('source')) emit(source.src, 'resource');
              }
            }
          };
          document.addEventListener('encrypted', () => { blocked = true; emit('-', 'protected'); }, true);
          document.addEventListener('loadedmetadata', scan, true);
          document.addEventListener('DOMContentLoaded', scan, true);
          let pending = false;
          const observer = new MutationObserver(() => {
            if (pending) return;
            pending = true;
            setTimeout(() => { pending = false; scan(); }, 75);
          });
          observer.observe(document, {childList: true, subtree: true, attributes: true, attributeFilter: ['src']});
          const timer = setInterval(scan, 750);
          window.addEventListener('pagehide', () => { clearInterval(timer); observer.disconnect(); }, {once:true});
          scan();
          if (window.PerformanceObserver) new PerformanceObserver(items => {
            if (!blocked) items.getEntries().forEach(v => {
              if (['video','audio','fetch','xmlhttprequest'].includes(v.initiatorType)) emit(v.name, 'resource');
            });
          }).observe({entryTypes:['resource']});
        })();
        """#
        controller.addUserScript(WKUserScript(source: script, injectionTime: .atDocumentStart, forMainFrameOnly: false, in: .defaultClient))
    }
    func sniff(_ resource: ResolvedPlayback, timeout: Int = 30, trace: PlaybackTrace? = nil) async throws -> ResolvedPlayback {
        cancel()
        self.trace = trace
        inspected.removeAll()
        sawBlob = false
        sawProtected = false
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
                    do { try await Task.sleep(nanoseconds: UInt64(min(180, max(1, timeout))) * 1_000_000_000) }
                    catch { return }
                    guard let self, self.generation == expected else { return }
                    self.trace?.mark(self.sawBlob ? "网页仅提供 Blob" : "网页未返回可用媒体")
                    self.finish(.failure(SourceError.invalidConfiguration(self.sawBlob ? "网页只提供临时 Blob，无法作为独立媒体地址播放。" : "网页解析超时，未发现兼容的媒体请求。")))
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
        webView.configuration.userContentController.removeAllUserScripts()
        webView.pauseAllMediaPlayback(completionHandler: nil)
        webView.stopLoading()
        continuation.resume(with: result)
    }
    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard let payload = message.body as? [String], payload.count == 3, payload[0] == generation.uuidString,
              continuation != nil else { return }
        switch payload[2] {
        case "blob": sawBlob = true
        case "protected":
            sawProtected = true
            trace?.mark("网页要求受保护媒体播放环境")
            finish(.failure(SourceError.invalidConfiguration("网页要求使用受保护的播放器。")))
        case "metadata", "resource":
            guard let url = URL(string: payload[1]) else { return }
            accept(url, frame: message.frameInfo.request.url, confirmed: payload[2] == "metadata")
        default: break
        }
    }

    private func accept(_ url: URL, frame: URL? = nil, confirmed: Bool = true) {
        guard continuation != nil, !sawProtected, inspected.count < 64,
              let pageURL, MediaPolicy.webMedia(url, page: pageURL, confirmed: confirmed),
              inspected.insert(url).inserted else { return }
        trace?.mark(confirmed ? "网页媒体类型已确认" : "网页发现候选媒体")
        let expected = generation
        webView.configuration.websiteDataStore.httpCookieStore.getAllCookies { [weak self] cookies in
            Task { @MainActor [weak self] in
                guard let self, self.generation == expected, self.continuation != nil else { return }
                let input = self.headers
                let referer = frame ?? self.webView.url ?? pageURL
                var result = MediaPolicy.fields(input, from: pageURL, to: url)
                let safeRef = MediaPolicy.fields(["Referer": referer.absoluteString], from: referer, to: url)
                if let value = safeRef["Referer"] { MediaPolicy.put("Referer", value, into: &result) }
                self.trace?.mark("网页会话按媒体域名和路径筛选")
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
        if let http = navigationResponse.response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            if navigationResponse.isForMainFrame {
                trace?.http(.parser, code: http.statusCode, type: http.mimeType)
                finish(.failure(SourceError.httpStatus(http.statusCode)))
            }
            decisionHandler(.cancel)
            return
        }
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
