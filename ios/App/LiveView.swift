import SwiftUI
import CatTVCore

@MainActor
final class LiveViewModel: ObservableObject {
    @Published private(set) var sources: [LiveSource] = []
    @Published private(set) var selected: LiveSource?
    @Published private(set) var channels: [LiveChannel] = []
    @Published private(set) var loading = false
    @Published private(set) var failure: String?
    private let repository = LiveRepository()
    private var task: Task<Void, Never>?
    private var generation = UUID()
    struct Input: Equatable {
        let subscription: UUID?
        let definitions: [JSONValue]
        let origin: URL?
        let indexed: Bool

        @MainActor init(_ library: LibraryModel) {
            subscription = library.collection.activeID
            definitions = library.configuration?.lives ?? []
            origin = library.liveIndexOrigin ?? library.collection.active?.origin
            indexed = library.liveIndexOrigin != nil
        }
    }
    private var input: Input?
    @Published private(set) var configured = false

    func reset() {
        cancel()
        input = nil
        configured = false
        selected = nil
        channels = []
        sources = []
        failure = nil
    }
    func configure(_ next: Input) {
        guard input != next else { return }
        reset()
        input = next
        configured = true
        sources = LiveCatalog.sources(next.definitions, baseURL: next.origin)
        if sources.isEmpty && !next.definitions.isEmpty { failure = "配置中的直播定义暂未识别" }
        let saved = UserDefaults.standard.string(forKey: "CatTV.lastLiveSource")
        guard let source = sources.first(where: { $0.id == saved }) ?? sources.first else { return }
        // An index was fetched to resolve a VOD site. Require a manual choice
        // before loading an unrelated host introduced by that index.
        if next.indexed, source.channels.isEmpty {
            guard let origin = next.origin, let address = source.address, let url = URL(string: address),
                  SourceConfiguration.sameServer(url, as: origin) else { return }
        }
        select(source)
    }
    func select(_ source: LiveSource) {
        task?.cancel(); generation = UUID()
        let expected = generation
        selected = source; channels = []; failure = nil; loading = true
        UserDefaults.standard.set(source.id, forKey: "CatTV.lastLiveSource")
        task = Task { [weak self, repository] in
            do {
                try Task.checkCancellation()
                let result = try await repository.channels(source: source)
                if !Task.isCancelled && self?.generation == expected { self?.channels = result }
            } catch is CancellationError {} catch {
                if !Task.isCancelled && self?.generation == expected { self?.failure = error.localizedDescription }
            }
            if self?.generation == expected { self?.loading = false }
        }
    }
    func cancel() { task?.cancel(); generation = UUID(); loading = false }
    deinit { task?.cancel() }
}
struct LiveView: View {
    @EnvironmentObject var library: LibraryModel
    @StateObject private var model = LiveViewModel()
    @Environment(\.dismiss) private var dismiss
    @State private var search = ""
    @State private var channel: LiveChannel?
    private var filtered: [LiveChannel] {
        model.channels.filter { search.isEmpty || $0.name.localizedCaseInsensitiveContains(search) || $0.group.localizedCaseInsensitiveContains(search) }
    }
    private var groups: [String] { filtered.reduce(into: []) { if !$0.contains($1.group) { $0.append($1.group) } } }
    var body: some View {
        NavigationStack {
            List {
                if !model.sources.isEmpty {
                    Menu(model.selected?.name ?? "选择直播源") { ForEach(model.sources) { source in Button(source.name) { model.select(source) } } }
                }
                if model.loading || !model.configured { ProgressView("正在加载直播列表") }
                if let failure = model.failure {
                    Text(failure).foregroundStyle(.secondary)
                    if let selected = model.selected { Button("重试") { model.select(selected) } }
                }
                if model.configured && model.sources.isEmpty && model.failure == nil {
                    Text("当前配置没有直播源").foregroundStyle(.secondary)
                }
                ForEach(groups, id: \.self) { group in
                    Section(group) {
                        ForEach(filtered.filter { $0.group == group }) { item in
                            Button { channel = item } label: {
                                HStack(spacing: 12) {
                                    if let logo = item.logo { AsyncImage(url: URL(string: logo)) { image in image.resizable().scaledToFit() } placeholder: { Color.clear }.frame(width: 44, height: 44) }
                                    Text(item.name).foregroundStyle(.primary)
                                }
                            }
                        }
                    }
                }
            }.navigationTitle("直播").navigationBarTitleDisplayMode(.inline)
                .searchable(text: $search, prompt: "搜索频道")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { model.cancel(); dismiss() } } }
                .task(id: LiveViewModel.Input(library)) {
                    guard !Task.isCancelled else { return }
                    let input = LiveViewModel.Input(library)
                    if input.definitions.isEmpty {
                        model.reset()
                        await library.waitForCatalogIndexes()
                    }
                    guard !Task.isCancelled else { return }
                    model.configure(LiveViewModel.Input(library))
                }
                .sheet(item: $channel) { item in
                    LivePlayerView(channel: item, epgAddress: model.selected?.epg, previous: { move(-1) }, next: { move(1) })
                }
        }
    }
    private func move(_ direction: Int) {
        guard let channel, !model.channels.isEmpty, let index = model.channels.firstIndex(where: { $0.id == channel.id }) else { return }
        self.channel = model.channels[(index + direction + model.channels.count) % model.channels.count]
    }
}
private struct LivePlayerView: View {
    let channel: LiveChannel
    let epgAddress: String?
    let previous: () -> Void
    let next: () -> Void
    @EnvironmentObject var playback: PlaybackModel
    @EnvironmentObject var library: LibraryModel
    @Environment(\.dismiss) private var dismiss
    @State private var stream = 0
    @State private var showEPG = false
    @AppStorage("CatTV.epgURL") private var epgURL = ""
    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                PlaybackSurface().frame(height: 240).background(.black)
                Text(channel.name).font(.title3.bold())
                HStack(spacing: 20) {
                    Button("节目单") { showEPG = true }
                    StopTimerButton()
                    KernelPicker().pickerStyle(.menu)
                }
                Text("播放进度：\(Int(playback.elapsedSeconds))秒").font(.caption).foregroundStyle(.secondary).accessibilityIdentifier("live-playback-progress")
                Menu("线路 \(stream + 1)") {
                    ForEach(channel.streams.indices, id: \.self) { index in Button("线路 \(index + 1)") { stream = index; play() } }
                }
                HStack(spacing: 24) { Button("上一频道", action: previous); Button("下一频道", action: next); Button("停止播放") { playback.stop() } }
                if playback.resolving { ProgressView("正在准备直播") }
                Spacer()
            }.padding(.horizontal, 6).navigationTitle("直播").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("返回频道") { playback.stop(); dismiss() } } }
                .onDisappear { if playback.isLive && !showEPG { playback.stop() } }
                .task(id: channel.id) { stream = 0; play() }
                .sheet(isPresented: $showEPG) { EPGView(channel: channel, address: epgURL.isEmpty ? (epgAddress ?? "") : epgURL) }
        }
    }
    private func play() {
        do {
            let (video, source) = try channel.playback(stream: stream)
            guard let line = video.lines.first, let episode = line.episodes.first else { throw SourceError.invalidConfiguration("直播地址缺失") }
            playback.start(video: video, source: source, line: line, episode: episode, isLive: true, resume: { _ in 0 }, progress: { _, _ in })
        } catch { library.error = error.localizedDescription }
    }
}
