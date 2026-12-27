import CatTVCore
import SwiftUI
import UniformTypeIdentifiers
import WebKit

extension UTType {
    static var catTVMedia: [UTType] {
        [.movie, .video, .audio] + ["mkv", "flv", "ts", "avi", "webm"].compactMap { UTType(filenameExtension: $0) }
    }
}

struct DriveOptions: View {
    let links: [CloudShare]
    @EnvironmentObject private var playback: PlaybackModel
    @State private var selected: CloudShare?
    @State private var showFiles = false
    @Binding var playing: Bool
    var source: SourceSite? = nil
    var video: Video? = nil
    var resolve: ((CloudPlaybackRoute) -> Void)? = nil
    @State private var error: String?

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
            if let source, let video, let resolve {
                let eligible = video.siteShareRoutes(for: source, links: links)
                if !eligible.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack {
                            ForEach(eligible) { route in
                                Button {
                                    resolve(route)
                                } label: {
                                    Label(siteLabel(route), systemImage: "play.fill")
                                        .lineLimit(1)
                                }.buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                                    .accessibilityIdentifier("site-share-\(route.id)")
                            }
                        }
                    }
                    Text("由当前站点解析分享。若仅返回文件夹，可在下方打开网盘。").font(.footnote).foregroundStyle(.secondary)
                }
            }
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
            if !links.isEmpty {
                Text("已授权的网盘会沿用本机网页会话。能否直接观看由网盘决定，登录过期或需转存时请按官网提示操作。")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Button { showFiles = true } label: { Label("从「文件」选集播放", systemImage: "folder") }
                .font(.subheadline).buttonStyle(.bordered)
            Text("支持多选，按文件名顺序连播。可选择本机视频或已接入「文件」的网盘视频。")
                .font(.footnote).foregroundStyle(.secondary)
            if let error { Text(error).font(.footnote).foregroundStyle(.red) }
        }
        .fullScreenCover(item: $selected) { share in
            DriveSheet(share: share, choices: links, target: video?.target(for: share))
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
    @Published private(set) var status: ShareVideoStatus?
    @Published private(set) var visitingAccount = false
    private var monitor: Task<Void, Never>?
    private var reading = false
    private var listingID = UUID()
    private var command: Task<Void, Never>?

    private func watchVideo() {
        monitor?.cancel()
        monitor = Task { @MainActor [weak self] in
            var tick = 0
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 800_000_000) } catch { return }
                guard let self, let share = self.current, let page = self.web.url else { return }
                guard !self.web.isLoading, ShareDirectory.sameFolder(page, share: share) else {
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
                if self.status != result { self.status = result }
                tick += 1
                guard result == nil, !self.reading, tick.isMultiple(of: 3) else { continue }
                let changed = await ShareDirectory.changed(self.web, at: page)
                guard !Task.isCancelled, !self.reading, self.web.url == page,
                      changed || self.listedURL != page else { continue }
                self.readFiles(automatic: true)
            }
        }
    }

    func control(_ action: ShareVideoControl.Action, value: Double = 0) {
        guard let share = current, let page = web.url, ShareDirectory.sameFolder(page, share: share) else { return }
        command?.cancel()
        command = Task { @MainActor [weak self] in
            guard let self, self.current == share, self.web.url == page, !Task.isCancelled else { return }
            do {
                let result = try await ShareVideoControl.send(action, value: value, web: self.web, page: page)
                guard !Task.isCancelled, self.web.url == page, self.current == share else { return }
                self.status = result
                self.failure = nil
            } catch {
                if !Task.isCancelled { self.failure = "请使用网盘页面的播放控件。" }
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
        refreshTask?.cancel()
        let requestID = UUID()
        listingID = requestID
        reading = false
        guard let share = current, let url = web.url, !web.isLoading,
              ShareDirectory.sameFolder(url, share: share) else { resetFolder(); return }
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
                let result = try await ShareDirectory.read(self.web, at: url, choosing: row)
                guard !Task.isCancelled, self.web.url == url, self.current == share else { return }
                if let row {
                    self.listingHint = result.first?.name == row.name ? nil : "文件列表已更新，请重新读取后选集。"
                    if result.isEmpty { self.files = [] }
                    return
                }
                self.listedURL = url
                if self.files != result { self.files = result }
                if !result.isEmpty { return }
                if !automatic { self.listingHint = "当前页面未显示视频文件名。请进入文件夹，或在网盘页面选文件。" }
            } catch {
                if !Task.isCancelled, !automatic { self?.listingHint = "请在网盘页面内选文件。" }
            }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        resetFolder()
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard current != nil, !visitingAccount else { return }
        readFiles(automatic: true)
        watchVideo()
    }

    func openAccount() {
        guard let share = current else { return }
        resetFolder()
        visitingAccount = true
        failure = nil
        web.pauseAllMediaPlayback(completionHandler: nil)
        web.load(URLRequest(url: DriveVisit(provider: share.provider, desktop: true).origin, timeoutInterval: 25))
    }

    func open(_ share: CloudShare) {
        visitingAccount = false
        resetFolder()
        failure = nil
        current = share
        web.navigationDelegate = self
        web.load(URLRequest(url: share.url, timeoutInterval: 20))
    }

    func stop() {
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

struct DrivePresentation: Identifiable {
    let id = UUID()
    let share: CloudShare
    let shares: [CloudShare]
    let target: CloudEpisodeTarget?
}

struct DriveSheet: View {
    let share: CloudShare
    var choices: [CloudShare] = []
    var target: CloudEpisodeTarget? = nil
    @State private var selection: CloudShare?
    @ObservedObject private var accounts = DriveAccounts.shared
    @State private var desktopOverride: Bool?
    @State private var temporaryStore = WKWebsiteDataStore.nonPersistent()

    var body: some View {
        let active = selection ?? share
        let retained = accounts.enabled(active.provider)
        let desktop = desktopOverride ?? retained
        DriveSession(share: active, choices: choices, target: active == share ? target : nil,
                     desktop: desktop, retained: retained, temporaryStore: temporaryStore,
                     changeMode: { desktopOverride = !desktop },
                     select: { temporaryStore = .nonPersistent(); desktopOverride = nil; selection = $0 })
            .id(active.id.absoluteString + (desktop ? "-desktop" : "-mobile") + (retained ? "-saved" : "-temporary"))
    }
}

private struct DriveSession: View {
    let share: CloudShare
    let choices: [CloudShare]
    let target: CloudEpisodeTarget?
    let desktop: Bool
    let retained: Bool
    let changeMode: () -> Void
    let select: (CloudShare) -> Void
    @State private var confirmSession = false
    @State private var suggested: ShareFileRow?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @StateObject private var browser: ShareBrowser

    @MainActor init(share: CloudShare, choices: [CloudShare], target: CloudEpisodeTarget?, desktop: Bool, retained: Bool, temporaryStore: WKWebsiteDataStore, changeMode: @escaping () -> Void, select: @escaping (CloudShare) -> Void) {
        self.share = share
        self.choices = choices
        self.target = target
        self.select = select
        self.desktop = desktop
        self.retained = retained
        self.changeMode = changeMode
        _browser = StateObject(wrappedValue: ShareBrowser(store: retained ? DriveAccounts.shared.store(for: share.provider) : temporaryStore, desktop: desktop))
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if let failure = browser.failure { Text(failure).font(.footnote).padding(10) }
                if browser.visitingAccount {
                    Button("登录完成，返回原分享") { browser.open(share) }
                        .buttonStyle(.borderedProminent).padding(8)
                }
                ShareWebSurface(browser: browser)
                if let status = browser.status {
                    ShareVideoBar(browser: browser, status: status)
                }
                if browser.inFolder {
                    Divider()
                    HStack {
                        Text(browser.files.isEmpty ? "网盘文件" : "已显示 \(browser.files.count) 个视频").font(.subheadline.bold())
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
                                    Button(row.name) { browser.readFiles(choosing: row) }
                                        .font(.subheadline).lineLimit(1).buttonStyle(.bordered)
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
                            ForEach(Array(choices.enumerated()), id: \.offset) { index, option in
                                Button {
                                    if option != share { browser.stop(); select(option) }
                                } label: {
                                    Label(option.provider.rawValue + " \(index + 1)", systemImage: option == share ? "checkmark" : "icloud")
                                }
                            }
                        } label: { Image(systemName: "list.bullet") }.accessibilityLabel("切换网盘线路")
                    }
                    Menu {
                        Button(retained ? "查看网盘账号 / 重新登录" : "在本次分享中登录") { browser.openAccount() }
                        if !retained {
                            Button("启用会话保留") { confirmSession = true }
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
            Button("启用并重新打开分享") {
                browser.stop()
                DriveAccounts.shared.set(true, for: share.provider)
            }
        }
        .onChange(of: browser.files) { files in
            // A visible, unique file is only a suggestion. Selecting it uses
            // the same user-driven, page- and row-checked action as the list.
            if let target, let index = target.uniqueFileIndex(in: files.map(\.name)) {
                suggested = files[index]
            } else { suggested = nil }
        }
        .onAppear { browser.open(share) }
        .onDisappear { browser.stop() }
    }
}
