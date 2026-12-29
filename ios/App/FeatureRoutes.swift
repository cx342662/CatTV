import SwiftUI
import UniformTypeIdentifiers
import CatTVCore

@MainActor
final class FeatureRoutes: ObservableObject {
    @Published private(set) var metadata: Video?
    @Published private(set) var choices: [SearchSourceResult] = []
    @Published private(set) var selected: SearchSourceResult?
    @Published private(set) var checked = 0
    @Published private(set) var total = 0
    @Published private(set) var failures = 0
    @Published private(set) var searching = false
    @Published var attempt = UUID()
    private var manual = false
    private var completed: UUID?

    func choose(_ result: SearchSourceResult?) {
        manual = true
        selected = result
    }

    func find(_ item: Video, source: SourceSite? = nil, library: LibraryModel, playback: PlaybackModel,
              episodesOnly: Bool = false, excluding key: String? = nil) async {
        let token = attempt
        guard completed != token else { return }
        let document = library.collection.active
        let companion = library.companionProfile
        total = library.matchTargets(episodesOnly: episodesOnly, excluding: key).count
        checked = 0
        failures = 0
        searching = true
        defer { if attempt == token { searching = false } }
        do {
            var target = item
            if let source, source.isDouban {
                let details = try? await library.detail(item, source: source)
                try Task.checkCancellation()
                guard attempt == token, library.sameSubscription(as: document, companion: companion) else { return }
                target = details ?? item
                metadata = target
            }
            await library.waitForCatPaw()
            try Task.checkCancellation()
            guard attempt == token, library.sameSubscription(as: document, companion: companion) else { return }
            total = library.matchTargets(episodesOnly: episodesOnly, excluding: key).count
            _ = try await library.matchingSources(target, episodesOnly: episodesOnly, excluding: key) { [weak self] result in
                guard let self, !Task.isCancelled, self.attempt == token else { return }
                self.checked += 1
                self.total = max(self.total, self.checked)
                if result.failure != nil { self.failures += 1 }
                guard !result.videos.isEmpty, !self.choices.contains(where: { $0.id == result.id }) else { return }
                let priority = result.playbackPriority
                if let index = self.choices.firstIndex(where: { $0.playbackPriority > priority }) {
                    self.choices.insert(result, at: index)
                } else {
                    self.choices.append(result)
                }
                if priority < (self.selected?.playbackPriority ?? 3) && !self.manual &&
                    playback.activeLineID == nil && playback.embeddedURL == nil {
                    self.selected = result
                }
            }
            try Task.checkCancellation()
            if attempt == token {
                if selected == nil && !manual && playback.activeLineID == nil && playback.embeddedURL == nil {
                    selected = choices.first { $0.videos.first?.cloudShares.isEmpty == false }
                }
                completed = token
            }
        } catch { return }
    }

    func retry() {
        manual = false
        metadata = nil
        selected = nil
        choices = []
        attempt = UUID()
    }
}

struct DetailView: View {
    let summary: Video
    let source: SourceSite?
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel
    @StateObject private var routes = FeatureRoutes()

    var body: some View {
        if source?.isDouban == true || source?.isIndexSource == true || (source?.isWidgetFeed == true && summary.lines.isEmpty) {
            FeatureResults(item: summary, chart: source, routes: routes)
        } else if let source, source.isCatPawCatalog {
            DirectoryFeature(summary: summary, source: source, routes: routes)
        } else {
            VideoDetails(summary: summary, source: source)
        }
    }
}

private struct DirectoryFeature: View {
    let summary: Video
    let source: SourceSite
    @ObservedObject var routes: FeatureRoutes
    @EnvironmentObject private var library: LibraryModel
    @State private var detail: Video?
    @State private var message: String?
    @State private var revision = 0
    @State private var lookElsewhere = false

    private func retryOriginal() {
        routes.retry()
        detail = nil
        message = nil
        lookElsewhere = false
        revision += 1
    }

    var body: some View {
        Group {
            if lookElsewhere {
                FeatureResults(item: detail ?? summary, chart: source, routes: routes, retryOriginal: retryOriginal)
            } else if let detail {
                if detail.firstFeature != nil, detail.cloudShares.isEmpty, source.isDirectoryFeed || source.catPawHasEpisodes {
                    EditionDetail(item: detail, site: source, routes: routes)
                } else {
                    // The detail request already completed. A second request
                    // could replace valid shares or one-use episode addresses.
                    VideoDetails(summary: detail, source: source, matched: true)
                }
            } else if let message {
                VStack(spacing: 14) {
                    Text(message).foregroundStyle(.secondary)
                    Button("重新加载选集") { retryOriginal() }
                }.padding()
            } else {
                ProgressView("正在获取选集")
            }
        }.task(id: revision) {
            guard detail == nil, !lookElsewhere else { return }
            message = nil
            let document = library.collection.active
            let companion = library.companionProfile
            do {
                let result = try await library.detail(summary, source: source)
                try Task.checkCancellation()
                guard library.sameSubscription(as: document, companion: companion) else {
                    message = "接口已切换，请返回重新选片。"
                    return
                }
                if result.firstFeature == nil, result.cloudShares.isEmpty, summary.firstFeature != nil {
                    detail = summary
                } else {
                    detail = result
                }
            } catch {
                guard !Task.isCancelled else { return }
                guard !(error is CancellationError), library.sameSubscription(as: document, companion: companion) else {
                    message = "接口已切换，请返回重新选片。"
                    return
                }
                if summary.hasDirectoryOptions { detail = summary }
                else {
                    message = error.localizedDescription
                    if case SourceError.httpStatus(let code) = error, [401, 403].contains(code) { return }
                }
            }
            // Reuse exact-title/year verification and the user's existing
            // search scope. Keep original shares, previews and manual choices.
            let target = detail ?? summary
            if !target.hasDirectoryOptions, !target.name.isEmpty,
               !library.matchTargets(episodesOnly: false, excluding: source.key).isEmpty {
                lookElsewhere = true
            }
        }
    }
}

struct FilmSources: View {
    let item: Video
    @ObservedObject var routes: FeatureRoutes
    private var title: String { item.name }
    @EnvironmentObject var library: LibraryModel
    @EnvironmentObject var playback: PlaybackModel
    @State private var scan = false
    @State private var showSearch = false
    @State private var showFiles = false
    @State private var showLink = false
    @State private var link = ""
    @State private var sources: [SourceSite] = []
    @State private var problem: String?

    private var unpaired: Int {
        library.configuration?.sites.filter { $0.needsPlugin && $0.permitsSearch }.count ?? 0
    }

    private func select(_ choice: SearchSourceResult?) {
        if (choice?.id != routes.selected?.id || playback.currentFeature?.site.key != choice?.id) && !playback.isLive { playback.stop() }
        routes.choose(choice)
    }

    private func searchSaved() {
        sources = library.featureSources()
        guard !sources.isEmpty || library.discoveringSources else {
            problem = library.focusedSources ? "当前\(library.focusName)没有可搜索的站点，请检查搜索来源或更新目录。" : "没有可搜索的点播源，请连接插件助手或添加可访问的接口。"
            return
        }
        problem = nil
        select(routes.selected)
        playback.stop()
        showSearch = true
    }

    private func chip(_ label: String, choice: SearchSourceResult?) -> some View {
        let current = (playback.currentFeature?.site.key ?? routes.selected?.id) == choice?.id
        return Button { select(choice) } label: {
            HStack(spacing: 4) {
                if current { Image(systemName: "checkmark") }
                Text(label).lineLimit(1)
            }.font(.subheadline.weight(.medium)).padding(.horizontal, 14).padding(.vertical, 10)
                .background { CatGlassSurface(shape: Capsule()) }
                .background(current ? Color.accentColor.opacity(0.22) : Color.clear, in: Capsule())
        }.buttonStyle(.plain).foregroundStyle(current ? Color.accentColor : Color.primary)
            .accessibilityAddTraits(current ? .isSelected : [])
            .accessibilityIdentifier(choice.map { "matched-source-" + $0.id } ?? "chart-info")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 9) {
            HStack {
                Text("播放站点").font(.headline)
                if routes.searching || library.importing { ProgressView().controlSize(.small) }
                if routes.total > 0 {
                    Text("已查 \(routes.checked)/\(routes.total)").font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Button { searchSaved() } label: { Label("全局搜索", systemImage: "magnifyingglass").font(.subheadline) }
                    .accessibilityIdentifier("find-feature")
            }
            if !routes.choices.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(routes.choices) { result in
                            let isFolder = result.videos.first?.firstFeature == nil && result.videos.first?.cloudShares.isEmpty == false
                            chip((result.site.platform?.rawValue ?? result.site.name) + (isFolder ? " · 网盘" : ""), choice: result)
                        }
                        chip("资料与预告", choice: nil)
                    }.padding(.vertical, 3)
                }
            } else if routes.searching {
                Text(library.updatingCatPaw ? "正在读取猫源目录…" : "正在核对《\(title)》的片名、年份和选集…").foregroundStyle(.secondary).font(.subheadline)
            } else {
                Text(routes.total == 0 ? "当前配置没有可搜索的点播站点。" :
                     "没找到同名且有选集或网盘分享的站点。" + (routes.failures > 0 ? "有 \(routes.failures) 个站点请求失败。" : ""))
                    .font(.subheadline).foregroundStyle(.secondary).accessibilityIdentifier("no-feature")
                if routes.total > 0 { Button("重新查找") { routes.retry() } }
            }
            if !item.watchLinks.isEmpty && routes.selected == nil {
                Text("平台观看").font(.subheadline.weight(.medium))
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(item.watchLinks) { link in
                            PlatformButton(url: link.url) {
                                Label(link.name + (link.paid ? " · 可能付费" : ""), systemImage: "arrow.up.right")
                                    .font(.subheadline.weight(.medium)).lineLimit(1)
                                    .padding(.horizontal, 14).padding(.vertical, 10)
                                    .background { CatGlassSurface(shape: Capsule()) }
                            }.accessibilityIdentifier("watch-platform-" + link.id)
                        }
                    }.padding(.vertical, 3)
                }
            }
            if !library.focusedSources && unpaired > 0 && routes.choices.isEmpty {
                NavigationLink("管理 CSP 站点") { CSPCenter().onDisappear { routes.retry() } }
                Text("另有 \(unpaired) 个站点需要安卓插件。用 CatTV 连接助手打开相同配置，扫码后自动重新找片。")
                    .font(.footnote).foregroundStyle(.secondary)
                Button { scan = true } label: { Label("扫码连接并找片", systemImage: "qrcode.viewfinder") }
                    .disabled(library.importing).accessibilityIdentifier("pair-and-match")
            }
            if routes.selected == nil {
                if !item.watchLinks.contains(where: { $0.id == "bilibili" }),
                   library.configuration?.sites.contains(where: { $0.platform == .series }) == true,
                   let url = PlatformCatalog.searchPage(title) {
                    PlatformButton(url: url) { Label("在哔哩哔哩搜索《\(title)》", systemImage: "magnifyingglass") }
                }
                HStack {
                    Button("本地视频") { select(nil); showFiles = true }
                    Button("播放直链") { select(nil); link = ""; showLink = true }
                }.buttonStyle(.bordered)
            }
            if let problem { Text(problem).foregroundStyle(.secondary).font(.footnote) }
        }
        .padding(.horizontal, 10)
        .sheet(isPresented: $showSearch) { GlobalSearchView(initialQuery: title, sites: sources, acrossSubscriptions: true) }
        .sheet(isPresented: $scan) {
            QRScannerSheet { code in
                Task { @MainActor in
                    do {
                        try await library.pairCurrentSubscription(code: code)
                        problem = nil
                        routes.retry()
                    } catch { problem = error.localizedDescription }
                }
            }
        }
        .onChange(of: playback.activeLineID) { value in
            if value != nil && routes.selected == nil { routes.choose(nil) }
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: UTType.catTVMedia, allowsMultipleSelection: true) { result in
            do {
                try playback.playFiles(try result.get())
                problem = nil
            } catch { problem = error.localizedDescription }
        }
        .alert("播放视频直链", isPresented: $showLink) {
            TextField("https://…", text: $link).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
            Button("取消", role: .cancel) { link = "" }
            Button("播放") {
                defer { link = "" }
                do {
                    let url = try ConfigurationImport.address(link)
                    try playback.playPersonalMedia(url, title: title)
                    problem = nil
                } catch { problem = error.localizedDescription }
            }
        } message: { Text("输入你有权访问的 MP4 或 HLS 视频地址。") }
    }
}
