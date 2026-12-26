import SwiftUI
import CatTVCore

struct SearchPoster: View {
    let address: String
    let site: SourceSite
    @StateObject private var poster = PosterModel()

    var body: some View {
        ZStack {
            Color.secondary.opacity(0.15)
            if let image = poster.image {
                Image(uiImage: image).resizable().scaledToFill()
            } else if poster.failure != nil {
                Image(systemName: "exclamationmark.triangle")
            }
        }
        .task(id: try? PosterRepository.makeRequest(address: address, site: site)) {
            await poster.load(address: address, source: site)
        }
    }
}

@MainActor
final class GlobalSearchModel: ObservableObject {
    @Published private(set) var results: [SearchSourceResult] = []
    @Published private(set) var busy = false
    @Published private(set) var total = 0
    @Published private(set) var history: [String] = UserDefaults.standard.stringArray(forKey: "CatTV.searchHistory") ?? []
    @Published private(set) var failure: String?
    @Published private(set) var lastQuery: String?
    private let search = CatalogSearch()
    private var task: Task<Void, Never>?
    private var generation = UUID()
    func start(sites: [SourceSite], query: String) {
        let query = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }
        task?.cancel()
        generation = UUID()
        let expected = generation
        lastQuery = query
        results = []
        failure = nil
        history.removeAll { $0 == query }
        history.insert(query, at: 0)
        history = Array(history.prefix(30))
        UserDefaults.standard.set(history, forKey: "CatTV.searchHistory")
        total = sites.filter(\.permitsSearch).count
        if total == 0 {
            busy = false
            failure = "没有可用的搜索来源，请检查勾选或影视源配置。"
            return
        }
        busy = true
        task = Task {
            do {
                _ = try await search.search(sites: sites, keyword: query) { [weak self] result in
                    guard let self, !Task.isCancelled, self.generation == expected else { return }
                    self.results.append(result)
                }
            } catch is CancellationError {} catch {
                if generation == expected { failure = error.localizedDescription }
            }
            if generation == expected { busy = false }
        }
    }
    func removeTerm(_ term: String) {
        history.removeAll { $0 == term }
        UserDefaults.standard.set(history, forKey: "CatTV.searchHistory")
    }
    func clearHistory() { history = []; UserDefaults.standard.removeObject(forKey: "CatTV.searchHistory") }
    func cancel() { task?.cancel(); generation = UUID(); busy = false }
}
struct GlobalSearchView: View {
    let initialQuery: String
    let sites: [SourceSite]
    @StateObject private var model = GlobalSearchModel()
    @State private var editingScope = false
    @State private var sourceID: String?

    private var shownResults: [SearchSourceResult] {
        if let sourceID, let result = model.results.first(where: { $0.id == sourceID }) { return [result] }
        return model.results.filter { !$0.videos.isEmpty } + model.results.filter { $0.videos.isEmpty }
    }

    private func submit(_ text: String) {
        sourceID = nil
        model.start(sites: SearchScope.filtered(sites), query: text)
    }

    private var filters: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            LazyHStack(spacing: 8) {
                Button("全部") { sourceID = nil }.buttonStyle(CatalogChipStyle(selected: sourceID == nil))
                ForEach(model.results.filter { !$0.videos.isEmpty }) { result in
                    Button {
                        sourceID = sourceID == result.id ? nil : result.id
                    } label: {
                        Text(result.site.name + " · " + String(result.videos.count))
                    }.buttonStyle(CatalogChipStyle(selected: sourceID == result.id))
                }
            }
        }
    }

    @State private var query = ""
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        NavigationStack {
            List {
                if model.busy {
                    HStack {
                        ProgressView()
                        Text("正在搜索 \(model.results.count)/\(model.total)").font(.footnote)
                        Spacer()
                        Button("停止") { model.cancel() }.buttonStyle(.borderless)
                    }
                }
                if let failure = model.failure { Text(failure).foregroundStyle(.secondary) }
                if sites.isEmpty { Text("请先导入影视源配置") }
                if query.isEmpty && !model.history.isEmpty {
                    Section("搜索历史") {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: 120), spacing: 8)], spacing: 8) {
                            ForEach(model.history, id: \.self) { term in
                                Button { query = term; submit(term) } label: {
                                    Text(term).lineLimit(1).frame(maxWidth: .infinity)
                                }.buttonStyle(CatalogChipStyle(selected: false))
                                    .contextMenu {
                                        Button("删除这条搜索", role: .destructive) { model.removeTerm(term) }
                                    }
                            }
                        }
                        Button("清空搜索历史", role: .destructive) { model.clearHistory() }
                    }
                }
                if model.results.contains(where: { !$0.videos.isEmpty }) { filters }
                ForEach(shownResults) { result in
                    Section(result.site.name) {
                        if let failure = result.failure { Text(failure).font(.caption).foregroundStyle(.secondary) }
                        else if result.videos.isEmpty { Text("无搜索结果").foregroundStyle(.secondary) }
                        if result.videos.isEmpty, result.site.platform == .series || result.site.biliCategories != nil,
                           let term = model.lastQuery, let url = PlatformCatalog.searchPage(term) {
                            PlatformButton(url: url) { Label("查看哔哩哔哩官方搜索", systemImage: "magnifyingglass") }
                        }
                        ForEach(result.videos) { video in
                            NavigationLink { DetailView(summary: video, source: result.site) } label: {
                                HStack(spacing: 12) {
                                    SearchPoster(address: video.poster, site: result.site)
                                        .frame(width: 60, height: 90).clipped().clipShape(RoundedRectangle(cornerRadius: 10))
                                    VStack(alignment: .leading, spacing: 6) {
                                        Text(video.name).lineLimit(2)
                                        Text(video.remarks).font(.caption).foregroundStyle(.secondary)
                                        MediaBadgeRow(text: video.name + " " + video.remarks)
                                    }
                                }
                            }
                        }
                    }
                }
            }.navigationTitle("搜索")
                .searchable(text: $query, prompt: "搜索影视")
                .onSubmit(of: .search) { submit(query) }
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("关闭") { model.cancel(); dismiss() } }
                    ToolbarItem(placement: .primaryAction) {
                        Button("搜索来源") { editingScope = true }.accessibilityIdentifier("search-scope")
                    }
                }
                .sheet(isPresented: $editingScope) {
                    SearchSources(sites: sites) { submit(query) }
                }
                .task { if model.lastQuery == nil { query = initialQuery; submit(query) } }
                .onDisappear { model.cancel() }
        }
    }
}
