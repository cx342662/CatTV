import CatTVCore
import SwiftUI
import UniformTypeIdentifiers
import WebKit

extension UTType {
    static var catTVMedia: [UTType] {
        [.movie, .video, .audio] + ["mkv", "flv", "ts", "avi", "webm"].compactMap { UTType(filenameExtension: $0) }
    }
}

extension CloudShare {
    func lineLabel(in choices: [CloudShare]) -> String {
        let group = choices.filter { $0.provider == provider }
        guard group.count > 1, let index = group.firstIndex(of: self) else { return provider.rawValue }
        return provider.rawValue + " \(index + 1)"
    }
}

extension Array where Element == CloudPlaybackRoute {
    func uniqueRoute(for link: CloudShare) -> CloudPlaybackRoute? {
        let matches = filter { $0.share == link }
        return matches.count == 1 ? matches.first : nil
    }
}

struct DriveOptions: View {
    let links: [CloudShare]
    @ObservedObject private var accounts = DriveAccounts.shared
    @EnvironmentObject private var playback: PlaybackModel
    @State private var selected: DrivePresentation?
    @State private var showFiles = false
    @Binding var playing: Bool
    var source: SourceSite? = nil
    var video: Video? = nil
    var resolve: ((CloudPlaybackRoute) -> Void)? = nil
    @State private var error: String?

    private var eligible: [CloudPlaybackRoute] {
        guard let video, let source, resolve != nil else { return [] }
        return accounts.ordered(video.siteShareRoutes(for: source, links: links), by: { $0.share.provider })
    }

    private func canRequestPlayback(_ link: CloudShare) -> Bool {
        guard links.contains(link) else { return false }
        guard let video else { return source == nil }
        return DrivePresentation.canPlay(link, in: video)
    }

    private func openShare(_ link: CloudShare, play: Bool) {
        playback.stop()
        let target = video?.target(for: link)
        let requested = play && canRequestPlayback(link)
        if requested && accounts.enabled(link.provider) { playback.beginSharePlayback(link.provider) }
        selected = DrivePresentation(share: link, shares: links, target: target, play: requested, video: video)
    }

    private func siteLabel(_ route: CloudPlaybackRoute) -> String {
        let name = route.episode.name
        let safe = !name.isEmpty && name.count <= 24 && !name.contains("://") && !name.contains("?") && !name.contains("=")
        let episode = safe ? name : "第\(route.episode.id + 1)项"
        return "站内播放 · \(route.share.provider.rawValue) · 线路\(route.line.id + 1) · \(episode)"
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !links.isEmpty {
                Text("网盘线路").font(.headline)
            }
            let routes = eligible
            if !routes.isEmpty, let resolve {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack {
                        ForEach(routes) { route in
                            Button { resolve(route) } label: {
                                Label(siteLabel(route), systemImage: "play.fill").lineLimit(1)
                            }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                                .accessibilityIdentifier("site-share-\(route.id)")
                        }
                    }
                }
            }
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 130))], spacing: 10) {
                ForEach(accounts.ordered(links)) { link in
                    let identical = links.filter { $0.provider == link.provider }
                    let index = (identical.firstIndex(of: link) ?? 0) + 1
                    let route = routes.uniqueRoute(for: link)
                    let play = route != nil || canRequestPlayback(link)
                    Button {
                        if let route, let resolve { resolve(route) }
                        else { openShare(link, play: play) }
                    } label: {
                        Label(link.lineLabel(in: links), systemImage: play ? "play.fill" : "icloud")
                            .lineLimit(1).font(.subheadline.weight(.medium))
                            .padding(.vertical, 12).frame(maxWidth: .infinity)
                            .background { CatGlassSurface(shape: Capsule()) }
                    }.buttonStyle(.plain).accessibilityIdentifier("open-share-\(link.provider.rawValue)-\(index)")
                        .accessibilityLabel((play ? "播放 · " : "浏览 · ") + link.lineLabel(in: links))
                        .contextMenu {
                            Button("在网盘官网查看") { openShare(link, play: false) }
                        }
                }
            }
            if !links.isEmpty {
                Text("点播放线路优先由本站解析。首次登录网盘后可继续播放原集。长按线路可浏览原分享。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Button { showFiles = true } label: { Label("从「文件」选集播放", systemImage: "folder") }
                .font(.subheadline).buttonStyle(.bordered)
            Text("支持多选，按文件名顺序连播。可选择本机视频或已接入「文件」的网盘视频。")
                .font(.footnote).foregroundStyle(.secondary)
            if let error { Text(error).font(.footnote).foregroundStyle(.red) }
        }
        .fullScreenCover(item: $selected) { route in
            DriveSheet(route: route)
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: UTType.catTVMedia, allowsMultipleSelection: true) { result in
            do {
                try playback.playFiles(try result.get())
                error = nil
                playing = true
            } catch { self.error = error.localizedDescription }
        }
    }
}

@MainActor
final class ShareBrowser: NSObject, ObservableObject, WKNavigationDelegate {
    let web: WKWebView
    @Published private(set) var failure: String?
    private var current: CloudShare?
    private var refreshTask: Task<Void, Never>?
    private var listedURL: URL?
    @Published private(set) var files: [ShareFileRow] = []
    @Published private(set) var listingHint: String?
    @Published private(set) var inFolder = false
    @Published private(set) var unavailable = false
    @Published private(set) var status: ShareVideoStatus?
    @Published private(set) var visitingAccount = false
    private var monitor: Task<Void, Never>?
    private var reading = false
    private var listingID = UUID()
    private var command: Task<Void, Never>?
    private var attempt: SharePlayAttempt?
    private var playTrace: PlaybackTrace?
    private var recordedFrame = false
    private var observedPosition: Double?

    private func finishAttempt(_ message: String) {
        if attempt != nil {
            playTrace?.set("网盘播放", message)
            playTrace?.set("播放状态", message)
            playTrace?.mark(message)
        }
        attempt = nil
    }

    // The provider can replace a listing with a denial after navigation.
    // Invalidate pending clicks as well as the player command for this page.
    private func canRead(_ share: CloudShare, page: URL) async -> Bool {
        guard !Task.isCancelled, current == share, !visitingAccount, !unavailable,
              web.url == page, !web.isLoading else { return false }
        let blocked = await ShareDirectory.isUnavailable(web, at: page, share: share)
        guard !Task.isCancelled, current == share, !visitingAccount, !unavailable,
              web.url == page, !web.isLoading else { return false }
        guard blocked else { return true }
        finishAttempt("网盘提示分享不可用")
        playTrace?.set("播放状态", "网盘拒绝访问或分享已失效")
        resetFolder()
        web.pauseAllMediaPlayback(completionHandler: nil)
        failure = nil
        unavailable = true
        return false
    }

    // Only a play gesture with a shared profile authorizes a one-shot choice.
    // Never forward the provider session or its media URL to a catalog site.
    private func advance(_ rows: [ShareFileRow], share: CloudShare, url: URL, requestID: UUID) async throws {
        guard var active = attempt, !active.awaitingVideo, !rows.isEmpty else { return }
        guard !active.expired(), let row = active.choose(rows) else {
            finishAttempt("需要手动选择文件")
            return
        }
        try await Task.sleep(nanoseconds: 500_000_000)
        guard await canRead(share, page: url) else { return }
        guard !Task.isCancelled, current == share, web.url == url, !web.isLoading, !unavailable,
              status == nil, listingID == requestID, attempt != nil, !active.expired() else { return }
        guard web.window?.windowScene?.activationState == .foregroundActive else {
            finishAttempt("页面未在前台，停止自动选择")
            return
        }
        // A folder navigation may cancel the suspended call. Consume this
        // step first, but never authorize video start until a file is confirmed.
        if row.isFolder { attempt = active }
        let result = try await ShareDirectory.read(web, at: url, choosing: row, checking: rows)
        guard !Task.isCancelled, current == share, web.url == url, listingID == requestID, attempt != nil else { return }
        guard result.first?.name == row.name else {
            finishAttempt("页面状态已变或需用户操作")
            return
        }
        attempt = active
        playTrace?.mark(row.isFolder ? "进入唯一文件夹" : "已选择匹配文件，等待官网视频")
        if row.isFolder {
            files = []
            listedURL = nil
        }
    }

    private func watchVideo() {
        monitor?.cancel()
        monitor = Task { @MainActor [weak self] in
            var tick = 0
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 800_000_000) } catch { return }
                guard let self, let share = self.current, let page = self.web.url else { return }
                if self.attempt?.expired() == true { self.finishAttempt("未找到可自动播放的视频") }
                if self.web.window?.windowScene?.activationState != .foregroundActive {
                    self.finishAttempt("页面未在前台，停止自动选择")
                    continue
                }
                if !self.web.isLoading && tick.isMultiple(of: 3) &&
                    (self.status?.paused != false || !self.recordedFrame || tick.isMultiple(of: 15)) {
                    guard await self.canRead(share, page: page) else { continue }
                }
                tick += 1
                guard !self.web.isLoading, !self.unavailable, ShareDirectory.sameFolder(page, share: share) else {
                    self.status = nil
                    if self.inFolder {
                        self.files = []
                        self.inFolder = false
                        self.listedURL = nil
                        self.listingHint = nil
                    }
                    continue
                }
                let result = try? await ShareVideoControl.send(.inspect, web: self.web, page: page)
                guard !Task.isCancelled, self.current == share else { return }
                guard self.web.url == page else { continue }
                if let trace = self.playTrace, let result, result.presented {
                    if !self.recordedFrame {
                        self.recordedFrame = true
                        trace.set("官网视频帧回调", "请求后 \(trace.elapsed) ms 内观测到视频帧")
                        trace.mark("官网播放器视频帧已提交")
                    }
                    if let last = self.observedPosition, !result.paused, result.elapsed > last {
                        trace.set("播放状态", "官网视频已提交画面且进度推进")
                    } else if result.paused { trace.set("播放状态", "官网视频暂停") }
                    self.observedPosition = result.elapsed
                }
                if self.status != result { self.status = result }
                if let result, !self.reading, self.attempt?.awaitingVideo == true {
                    self.finishAttempt("已识别官网视频元素")
                    if result.paused { self.control(.start) }
                    else { self.playTrace?.mark("官网视频元素已开始播放，首帧未确认") }
                }
                guard result == nil, !self.reading, tick.isMultiple(of: 3) else { continue }
                let changed = await ShareDirectory.changed(self.web, at: page)
                guard !Task.isCancelled, !self.reading, self.web.url == page,
                      changed || self.listedURL != page else { continue }
                self.readFiles(automatic: true)
            }
        }
    }

    func control(_ action: ShareVideoControl.Action, value: Double = 0) {
        guard !unavailable, let share = current, let page = web.url, ShareDirectory.sameFolder(page, share: share) else { return }
        if action != .inspect && action != .start { finishAttempt("已切换为手动控制") }
        command?.cancel()
        command = Task { @MainActor [weak self] in
            guard let self, self.current == share, self.web.url == page, !Task.isCancelled else { return }
            if action == .start {
                guard await self.canRead(share, page: page),
                      self.web.window?.windowScene?.activationState == .foregroundActive else { return }
            }
            do {
                let result = try await ShareVideoControl.send(action, value: value, web: self.web, page: page)
                guard !Task.isCancelled, self.web.url == page, self.current == share else { return }
                if action == .start {
                    self.playTrace?.mark(result?.paused == false ? "官网已接受播放请求，首帧未确认" : "需使用官网控件播放")
                }
                self.status = result
                self.failure = nil
            } catch {
                if !Task.isCancelled {
                    if action == .start { self.playTrace?.mark("官网未接受自动播放") }
                    self.failure = "请使用网盘页面的播放控件。"
                }
            }
        }
    }

    init(store: WKWebsiteDataStore? = nil, desktop: Bool = false) {
        let config = WKWebViewConfiguration()
        config.websiteDataStore = store ?? .nonPersistent()
        config.defaultWebpagePreferences.preferredContentMode = desktop ? .desktop : .recommended
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = .all
        web = WKWebView(frame: .zero, configuration: config)
        super.init()
    }

    private func resetFolder() {
        monitor?.cancel()
        monitor = nil
        command?.cancel()
        command = nil
        status = nil
        unavailable = false
        refreshTask?.cancel()
        refreshTask = nil
        listingID = UUID()
        reading = false
        files = []
        listedURL = nil
        listingHint = nil
        inFolder = false
    }

    func readFiles(choosing row: ShareFileRow? = nil, automatic: Bool = false) {
        if !automatic { finishAttempt("已切换为手动选择") }
        refreshTask?.cancel()
        let requestID = UUID()
        listingID = requestID
        reading = false
        guard !unavailable, let share = current, let url = web.url, !web.isLoading,
              ShareDirectory.sameFolder(url, share: share) else { return }
        inFolder = true
        if let row, listedURL != url || !files.contains(row) {
            files = []
            listingHint = "页面已切换，请重新读取当前文件夹。"
            return
        }
        listingHint = nil
        reading = true
        refreshTask = Task { [weak self] in
            defer { if self?.listingID == requestID { self?.reading = false } }
            do {
                if automatic { try await Task.sleep(nanoseconds: 350_000_000) }
                guard let self, self.current == share, self.web.url == url, !self.web.isLoading else { return }
                guard await self.canRead(share, page: url), self.listingID == requestID else { return }
                let result = try await ShareDirectory.read(self.web, at: url, choosing: row)
                guard !Task.isCancelled, self.listingID == requestID, !self.unavailable,
                      self.web.url == url, self.current == share else { return }
                if let row {
                    self.listingHint = result.first?.name == row.name ? nil : "文件列表已更新，请重新读取后选集。"
                    if result.isEmpty || row.isFolder {
                        self.files = []
                        self.listedURL = nil
                    }
                    return
                }
                self.listedURL = url
                if self.files != result { self.files = result }
                if !result.isEmpty {
                    if automatic { try await self.advance(result, share: share, url: url, requestID: requestID) }
                    return
                }
                if !automatic { self.listingHint = "当前页面未显示视频文件名。请进入文件夹，或在网盘页面选文件。" }
            } catch {
                if !Task.isCancelled, self?.listingID == requestID {
                    self?.finishAttempt("无法读取文件列表")
                    if !automatic { self?.listingHint = "请在网盘页面内选文件。" }
                }
            }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        resetFolder()
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard let current, !visitingAccount else { return }
        if let url = webView.url, !ShareDirectory.sameFolder(url, share: current) {
            finishAttempt("网盘已离开分享路径")
        }
        readFiles(automatic: true)
        watchVideo()
    }

    func openAccount() {
        guard let share = current else { return }
        resetFolder()
        finishAttempt("网盘账号页面需用户操作")
        visitingAccount = true
        failure = nil
        web.pauseAllMediaPlayback(completionHandler: nil)
        web.load(URLRequest(url: DriveVisit(provider: share.provider, desktop: true).origin, timeoutInterval: 25))
    }

    func open(_ share: CloudShare, attempt: SharePlayAttempt? = nil,
              trace: PlaybackTrace? = nil) {
        self.attempt = attempt
        playTrace = trace
        recordedFrame = false
        observedPosition = nil
        if self.attempt != nil {
            trace?.set("网盘", share.provider.rawValue)
            trace?.set("内核", "网盘官网 WebKit")
            trace?.set("播放状态", "正在读取分享")
            trace?.mark("用本机共用会话请求官网分享")
        }
        visitingAccount = false
        resetFolder()
        failure = nil
        current = share
        web.navigationDelegate = self
        web.load(URLRequest(url: share.url, timeoutInterval: 20))
    }

    func stop() {
        finishAttempt("已关闭网盘")
        playTrace?.mark("已关闭网盘播放页面")
        playTrace = nil
        current = nil
        visitingAccount = false
        resetFolder()
        web.navigationDelegate = nil
        web.pauseAllMediaPlayback(completionHandler: nil)
        web.stopLoading()
        web.loadHTMLString("", baseURL: nil)
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let share = current, let target = navigationAction.request.url else { decisionHandler(.cancel); return }
        if attempt != nil, navigationAction.shouldPerformDownload {
            finishAttempt("网盘仅提供下载或需手动操作")
            decisionHandler(.cancel)
            return
        }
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
            finishAttempt("分享页请求失败")
            failure = "分享页打开失败，请重试或前往网盘查看。"
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        if current != nil && (error as? URLError)?.code != .cancelled { failure = "网盘页面载入中断。" }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        finishAttempt("网盘页面进程退出")
        resetFolder()
        if current != nil { failure = "网盘页面已退出，可重新载入。" }
    }
}

private struct ShareWebSurface: UIViewRepresentable {
    let browser: ShareBrowser
    func makeUIView(context: Context) -> WKWebView { browser.web }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

struct DrivePresentation: Identifiable {
    let id = UUID()
    let share: CloudShare
    let shares: [CloudShare]
    let target: CloudEpisodeTarget?
    let play: Bool
    let sameEpisode: [CloudShare]

    // Keep the user's explicit play request across the first login. A shared
    // provider profile gates the attempt separately in DriveSheet.
    static func canPlay(_ link: CloudShare, in video: Video) -> Bool {
        guard let selected = video.shareEpisode(link) else { return false }
        return SharePlayAttempt.permits(video: video, line: selected.line, episode: selected.episode,
                                        target: video.target(for: link))
    }

    func hasPlayRequest(for link: CloudShare) -> Bool {
        play && (link == share || sameEpisode.contains(link))
    }

    init(share: CloudShare, shares: [CloudShare], target: CloudEpisodeTarget?, play: Bool = false, video: Video? = nil) {
        self.share = share
        self.shares = shares
        self.target = target
        self.play = play
        // The share menu may contain a whole season. Carry intent only for
        // a unique non-preview episode with the same explicit season and number.
        if play, let video, let target, target.season != nil, shares.count <= 32 {
            self.sameEpisode = shares.filter { $0 != share && video.target(for: $0) == target }
        } else {
            self.sameEpisode = []
        }
    }
}

struct DriveSheet: View {
    let route: DrivePresentation
    @EnvironmentObject private var playback: PlaybackModel
    @State private var consumed = false
    @State private var selection: CloudShare?
    @ObservedObject private var accounts = DriveAccounts.shared
    @State private var desktopOverride: Bool?
    @State private var loginFirst = false
    @State private var temporaryStore = WKWebsiteDataStore.nonPersistent()

    init(route: DrivePresentation) {
        self.route = route
    }

    init(share: CloudShare, choices: [CloudShare], play: Bool) {
        self.init(route: DrivePresentation(share: share, shares: choices, target: nil, play: play))
    }

    var body: some View {
        let active = selection ?? route.share
        let retained = accounts.enabled(active.provider)
        let desktop = desktopOverride ?? retained
        let requested = route.hasPlayRequest(for: active)
        DriveSession(share: active, choices: accounts.ordered(route.shares), target: requested || active == route.share ? route.target : nil,
                     desktop: desktop, retained: retained, temporaryStore: temporaryStore, canResume: requested,
                     takePlayTrace: {
                         guard !consumed else { return nil }
                         consumed = true
                         return requested && retained ? playback.trace : nil
                     },
                     loginFirst: $loginFirst,
                     changeMode: { desktopOverride = !desktop },
                     select: { next in
                         if next.provider != active.provider { temporaryStore = .nonPersistent() }
                         desktopOverride = nil
                         loginFirst = false
                         let returning = next == route.share && route.target?.season != nil
                         if route.play, returning || route.sameEpisode.contains(next), accounts.enabled(next.provider) {
                             playback.beginSharePlayback(next.provider)
                             consumed = false
                         }
                         selection = next
                     })
            .id(active.id.absoluteString + (desktop ? "-desktop" : "-mobile") + (retained ? "-saved" : "-temporary"))
    }
}

private struct DriveSession: View {
    let share: CloudShare
    let choices: [CloudShare]
    let target: CloudEpisodeTarget?
    let desktop: Bool
    let retained: Bool
    let canResume: Bool
    let takePlayTrace: () -> PlaybackTrace?
    let changeMode: () -> Void
    let select: (CloudShare) -> Void
    @Binding var loginFirst: Bool
    @State private var confirmSession = false
    @State private var sharedLogin: DriveVisit?
    @State private var resumeRequested = false
    @State private var started = false
    @State private var suggested: ShareFileRow?
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @StateObject private var browser: ShareBrowser

    @MainActor init(share: CloudShare, choices: [CloudShare], target: CloudEpisodeTarget?, desktop: Bool, retained: Bool, temporaryStore: WKWebsiteDataStore, canResume: Bool, takePlayTrace: @escaping () -> PlaybackTrace?, loginFirst: Binding<Bool>, changeMode: @escaping () -> Void, select: @escaping (CloudShare) -> Void) {
        self.share = share
        self.choices = choices
        self.target = target
        self.select = select
        self.desktop = desktop
        self.retained = retained
        self.canResume = canResume
        self.takePlayTrace = takePlayTrace
        self.changeMode = changeMode
        _loginFirst = loginFirst
        _browser = StateObject(wrappedValue: ShareBrowser(store: DriveAccounts.shared.store(for: share.provider, temporary: temporaryStore), desktop: desktop))
    }

    private func openSharedLogin() {
        browser.stop()
        resumeRequested = false
        sharedLogin = DriveVisit(provider: share.provider, purpose: .login)
    }

    private func returnFromLogin() {
        // Closing or swiping away the official page only restores browsing.
        // A new tap starts a fresh, bounded attempt for the original episode.
        let resume = resumeRequested && canResume && DriveAccounts.shared.enabled(share.provider)
        resumeRequested = false
        if resume {
            playback.beginSharePlayback(share.provider)
            browser.open(share, attempt: SharePlayAttempt(target: target), trace: playback.trace)
        } else {
            browser.open(share)
        }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let failure = browser.failure { Text(failure).font(.footnote).padding(10) }
                if browser.visitingAccount {
                    Button("登录完成，返回原分享") { browser.open(share) }
                        .buttonStyle(.borderedProminent).padding(8)
                } else if canResume && !retained && !browser.unavailable && browser.status == nil {
                    Button { confirmSession = true } label: {
                        Label("登录并共用，继续播放", systemImage: "qrcode")
                            .frame(maxWidth: .infinity, minHeight: 32)
                    }.buttonStyle(.borderedProminent).padding(.horizontal).padding(.vertical, 8)
                        .accessibilityIdentifier("drive-first-login")
                }
                if browser.unavailable {
                    ScrollView {
                        VStack(spacing: 16) {
                            Image(systemName: "icloud.slash").font(.largeTitle).foregroundStyle(.secondary)
                            Text("此分享无法查看").font(.title3.bold())
                            Text("\(share.provider.rawValue)已限制此链接或分享已失效。重新扫码不会恢复此链接。")
                                .font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
                            if choices.contains(where: { $0 != share }) {
                                LazyVGrid(columns: [GridItem(.adaptive(minimum: 144))], spacing: 12) {
                                    ForEach(choices.filter { $0 != share }) { option in
                                        Button("换到" + option.lineLabel(in: choices)) {
                                            browser.stop()
                                            select(option)
                                        }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                                    }
                                }
                            }
                            Button("返回选择其他来源") { browser.stop(); dismiss() }
                        }.frame(maxWidth: 540).padding(24).frame(maxWidth: .infinity)
                    }.accessibilityIdentifier("share-access-denied")
                } else {
                    ShareWebSurface(browser: browser)
                    if let status = browser.status {
                        ShareVideoBar(browser: browser, status: status)
                    }
                }
                if !browser.unavailable && browser.inFolder {
                    Divider()
                    HStack {
                        Text(browser.files.isEmpty ? "网盘文件" : "网盘文件 · \(browser.files.count) 项").font(.subheadline.bold())
                        Spacer()
                        Button("读取当前文件夹") { browser.readFiles() }.font(.subheadline)
                    }.padding(.horizontal).padding(.vertical, 9)
                    if let hint = browser.listingHint { Text(hint).font(.footnote).foregroundStyle(.secondary).padding(.horizontal) }
                    if let suggested, browser.status == nil, browser.files.contains(suggested) {
                        Button { browser.readFiles(choosing: suggested) } label: {
                            Label("打开本集 · " + suggested.name, systemImage: "play.fill")
                                .lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity)
                        }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                            .padding(.horizontal).accessibilityIdentifier("open-matching-share-episode")
                    }
                    if !browser.files.isEmpty {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack {
                                ForEach(browser.files) { row in
                                    Button { browser.readFiles(choosing: row) } label: {
                                        if row.isFolder {
                                            Label("进入文件夹 · " + row.name, systemImage: "folder")
                                        } else {
                                            Text(row.name)
                                        }
                                    }.font(.subheadline).lineLimit(1).buttonStyle(.bordered)
                                        .accessibilityIdentifier("share-file-\(row.id)")
                                }
                            }.padding(.horizontal)
                        }.padding(.bottom, 6)
                    }
                }
            }
            .navigationTitle(share.provider.rawValue)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { browser.stop(); dismiss() }.accessibilityIdentifier("close-cloud-share")
                }
                ToolbarItemGroup(placement: .primaryAction) {
                    if choices.count > 1 {
                        Menu {
                            ForEach(choices) { option in
                                Button {
                                    if option != share { browser.stop(); select(option) }
                                } label: {
                                    Label(option.lineLabel(in: choices), systemImage: option == share ? "checkmark" : "icloud")
                                }
                            }
                        } label: { Image(systemName: "list.bullet") }.accessibilityLabel("切换网盘线路")
                    }
                    Menu {
                        if retained {
                            Button("查看共用账号 / 重新登录") { openSharedLogin() }
                        } else {
                            Button("登录并在各站点共用") { confirmSession = true }
                            Button("仅本次登录") { browser.openAccount() }
                        }
                        Button(desktop ? "切换为默认网页" : "切换为桌面网页") {
                            browser.stop()
                            changeMode()
                        }
                    } label: { Image(systemName: "person.crop.circle") }.accessibilityLabel("网盘账号与网页模式")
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
        .confirmationDialog("启用后将切换到该网盘的独立会话，临时登录不会迁移。iOS 16 仅在运行期间保留。", isPresented: $confirmSession, titleVisibility: .visible) {
            Button("在官网登录并共用") {
                browser.stop()
                loginFirst = true
                DriveAccounts.shared.set(true, for: share.provider)
            }
        }
        .sheet(item: $sharedLogin, onDismiss: returnFromLogin) { visit in
            DrivePortal(visit: visit)
                .safeAreaInset(edge: .bottom) {
                    Button {
                        resumeRequested = canResume
                        sharedLogin = nil
                    } label: {
                        Text(canResume ? "登录完成，继续播放" : "返回原分享").frame(maxWidth: .infinity, minHeight: 32)
                    }
                    .buttonStyle(.borderedProminent).padding(.horizontal).padding(.vertical, 8)
                    .accessibilityIdentifier("drive-return-from-login")
                }
        }
        .onChange(of: browser.files) { files in
            // Keep a manual choice available even if automatic playback is blocked.
            let videos = files.filter { !$0.isFolder }
            if let target, let index = target.uniqueFileIndex(in: videos.map(\.name)) {
                suggested = videos[index]
            } else { suggested = nil }
        }
        .onAppear {
            guard !started else { return }
            started = true
            let startWithAccount = retained && loginFirst
            loginFirst = false
            let playTrace = takePlayTrace()
            if startWithAccount { openSharedLogin(); return }
            let attempt = playTrace != nil ? SharePlayAttempt(target: target) : nil
            browser.open(share, attempt: attempt, trace: playTrace)
        }
        .onDisappear { browser.stop() }
    }
}
