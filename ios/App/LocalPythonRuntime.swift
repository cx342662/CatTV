import CatTVCore
import Foundation
import SwiftUI
import WebKit

/// Only the app's explicit, reviewed local-file path creates references.
/// One interpreter at a time keeps Spider state between home/detail/player.
@MainActor
final class LocalPythonRuntime: ObservableObject, LocalPythonExecuting {
    static let shared = LocalPythonRuntime()
    @Published private(set) var browser: WKWebView?
    private var page: PythonPage?
    private var tail: Task<Data, Error>?
    private var latest = UUID()
    private var generation = UUID()

    func invoke(_ reference: LocalPythonReference, method: String, parameters: [String:String]) async throws -> Data {
        let prior = tail
        let token = UUID()
        latest = token
        let version = generation
        let task = Task<Data, Error> { @MainActor in
            if let prior { _ = await prior.result }
            try Task.checkCancellation()
            guard self.generation == version else { throw CancellationError() }
            let input = try await Task.detached {
                try LocalPythonStorage.load(reference)
            }.value
            try Task.checkCancellation()
            guard self.generation == version else { throw CancellationError() }
            let target: PythonPage
            if let current = self.page, current.reference == reference, current.usable {
                target = current
            } else {
                self.clear()
                let fresh = try PythonPage(reference, approved: Set(input.domains))
                self.page = fresh
                self.browser = fresh.view
                target = fresh
                do {
                    _ = try await fresh.call(method: "load", parameters: [:], source: input.source)
                    fresh.usable = true
                } catch {
                    if self.page === fresh { self.clear() }
                    throw error
                }
            }
            try Task.checkCancellation()
            guard self.generation == version else { throw CancellationError() }
            if method == "load" { return Data("{}".utf8) }
            return try await target.call(method: method, parameters: parameters)
        }
        tail = task
        defer { if latest == token { tail = nil } }
        return try await withTaskCancellationHandler(operation: { try await task.value }, onCancel: { task.cancel() })
    }

    func discard(_ reference: LocalPythonReference) {
        generation = UUID()
        if page?.reference == reference { clear() }
    }

    func dispose() async {
        generation = UUID()
        tail?.cancel()
        tail = nil
        clear()
    }

    private func clear() {
        page?.invalidate()
        page = nil
        browser = nil
    }
}

struct LocalPythonHost: View {
    @ObservedObject var runtime: LocalPythonRuntime
    var body: some View {
        if let view = runtime.browser {
            Surface(view: view).id(ObjectIdentifier(view)).frame(width: 1, height: 1)
                .opacity(0.001).allowsHitTesting(false).accessibilityHidden(true)
        }
    }
    private struct Surface: UIViewRepresentable {
        let view: WKWebView
        func makeUIView(context: Context) -> WKWebView { view }
        func updateUIView(_ view: WKWebView, context: Context) {}
    }
}

@MainActor
private final class PythonPage: NSObject, WKUIDelegate, WKNavigationDelegate {
    let reference: LocalPythonReference
    let view: WKWebView
    let entry: URL
    let approved: Set<String>
    var usable = false
    private var token = UUID()
    private var continuation: CheckedContinuation<Data, Error>?
    private var deadline: Task<Void, Never>?
    private var transfer: Task<Void, Never>?
    private var budget = 0
    private var initialPayload: [String:Any]?

    init(_ reference: LocalPythonReference, approved: Set<String>) throws {
        guard let url = Bundle.main.url(forResource: "index", withExtension: "html", subdirectory: "PythonRuntime") else {
            throw SourceError.invalidConfiguration("安装包缺少本地 Python 环境。")
        }
        entry = url
        self.reference = reference
        self.approved = approved
        let config = WKWebViewConfiguration()
        config.websiteDataStore = .nonPersistent()
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        config.allowsInlineMediaPlayback = false
        view = WKWebView(frame: .zero, configuration: config)
        super.init()
        view.navigationDelegate = self
        view.uiDelegate = self
    }

    func call(method: String, parameters: [String:String], source: String? = nil) async throws -> Data {
        try Task.checkCancellation()
        let id = UUID()
        token = id
        budget = 8
        return try await withTaskCancellationHandler(operation: {
            try await withCheckedThrowingContinuation { pending in
                self.continuation = pending
                self.deadline = Task { @MainActor [weak self] in
                    do { try await Task.sleep(nanoseconds: 25_000_000_000) } catch { return }
                    guard let self, self.token == id else { return }
                    self.invalidate(URLError(.timedOut))
                }
                var payload: [String:Any] = ["method": method, "parameters": parameters]
                if let source {
                    payload["source"] = source
                    self.initialPayload = payload
                    self.view.loadFileURL(self.entry, allowingReadAccessTo: self.entry.deletingLastPathComponent())
                } else {
                    self.run(payload)
                }
            }
        }, onCancel: { [weak self] in
            Task { @MainActor in
                guard let self, self.token == id, self.continuation != nil else { return }
                self.invalidate()
            }
        })
    }

    private func run(_ payload: [String:Any]) {
        let id = token
        view.callAsyncJavaScript("return await globalThis.catCall(payload)", arguments: ["payload":payload],
                                 in: nil, in: .page) { [weak self] result in
            guard let self, self.token == id, self.continuation != nil else { return }
            guard case let .success(value) = result, let text = value as? String, text.utf8.count <= 4 * 1024 * 1024,
                  let object = try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String:Any] else {
                self.invalidate(SourceError.invalidConfiguration("本地 Python 环境未返回有效结果。"))
                return
            }
            if let result = object["value"] as? [String:Any],
               let bytes = try? JSONSerialization.data(withJSONObject: result) {
                self.complete(.success(bytes))
            } else {
                let problem: String
                switch object["error"] as? String {
                case "network": problem = "本地 PY 请求失败，请检查授权的 HTTPS 域名和接口状态。"
                case "dependency":
                    let module = object["module"] as? String ?? ""
                    let safe = module.range(of: #"^[A-Za-z_][A-Za-z0-9_]{0,39}$"#, options: .regularExpression) != nil
                    problem = safe ? "本地 Python 缺少模块 \(module)。" : "本地 Python 缺少脚本需要的模块。"
                case "syntax": problem = "PY 第 \(object["line"] as? Int ?? 0) 行附近语法错误。"
                default: problem = "本地 Spider 执行失败，请检查依赖和方法返回格式。"
                }
                self.complete(.failure(SourceError.invalidConfiguration(problem)))
            }
        }
    }

    private func complete(_ result: Result<Data,Error>) {
        let pending = continuation
        continuation = nil
        initialPayload = nil
        deadline?.cancel()
        deadline = nil
        transfer?.cancel()
        transfer = nil
        pending?.resume(with: result)
    }

    func invalidate(_ error: Error = CancellationError()) {
        usable = false
        token = UUID()
        view.stopLoading()
        view.uiDelegate = nil
        view.navigationDelegate = nil
        complete(.failure(error))
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        let allowed = initialPayload != nil && action.targetFrame?.isMainFrame == true && action.request.url == entry
        decisionHandler(allowed ? .allow : .cancel)
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard let payload = initialPayload, webView.url == entry else { return }
        initialPayload = nil
        run(payload)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        invalidate(SourceError.invalidConfiguration("本地 Python 进程已结束，请重试。"))
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        invalidate(SourceError.invalidConfiguration("无法加载本地 Python 环境。"))
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        invalidate(SourceError.invalidConfiguration("无法打开本地 Python 环境。"))
    }

    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String,
                 defaultText: String?, initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping (String?) -> Void) {
        guard prompt == "cat-http", frame.isMainFrame, webView.url == entry, continuation != nil,
              budget > 0, transfer == nil, let text = defaultText, text.utf8.count <= 400_000,
              let request = try? JSONDecoder().decode(LocalPythonRequest.self, from: Data(text.utf8)) else {
            completionHandler(nil)
            return
        }
        budget -= 1
        let id = token
        transfer = Task { @MainActor [weak self, approved] in
            let response = try? await request.perform(permitted: approved)
            guard let self, self.token == id, self.continuation != nil, !Task.isCancelled else {
                completionHandler(nil)
                return
            }
            self.transfer = nil
            completionHandler(response)
        }
    }
}
