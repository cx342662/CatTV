import CatTVCore
import SwiftUI

struct FeatureResults: View {
    let item: Video
    let chart: SourceSite?
    @ObservedObject var routes: FeatureRoutes
    var retryOriginal: (() -> Void)? = nil
    @EnvironmentObject private var chrome: NavigationChrome
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel
    @State private var navigationID = UUID()
    @State private var selection: String?
    @State private var showSearch = false
    @State private var searchTask: Task<Void, Never>?
    @State private var attempt: UUID?

    // Only these title/year-matched editions share the chart's cover.
    // Keep the original site for this request. Never forward an edition’s
    // cookies or custom headers to the chart image server.
    private var chartCover: ChartCover? {
        guard let chart, chart.isDouban else { return nil }
        let address = routes.metadata?.poster.isEmpty == false ? (routes.metadata?.poster ?? "") : item.poster
        guard let url = URL(string: address), url.scheme?.lowercased() == "https",
              url.user == nil, url.password == nil, url.port == nil,
              url.host?.lowercased().hasSuffix(".doubanio.com") == true else { return nil }
        return ChartCover(address: address, source: chart)
    }

    private func search() {
        guard attempt != routes.attempt else { return }
        searchTask?.cancel()
        attempt = routes.attempt
        selection = nil
        let excluded = retryOriginal == nil ? nil : chart?.key
        searchTask = Task { await routes.find(item, source: chart, library: library, playback: playback, excluding: excluded) }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                Button { showSearch = true } label: {
                    Label(item.name, systemImage: "magnifyingglass")
                        .lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 14).frame(height: 40)
                        .background { CatGlassSurface(shape: Capsule()) }
                }.buttonStyle(.plain).accessibilityIdentifier("feature-query")
                Button { routes.retry() } label: { Image(systemName: "arrow.clockwise").frame(width: 40, height: 42) }
                    .accessibilityLabel("重新查找")
            }.padding(.horizontal, 12).padding(.bottom, 8)
            HStack(spacing: 6) {
                if routes.searching { ProgressView().controlSize(.small) }
                Text((retryOriginal == nil ? "" : "原站未返回选集 · ") + "已查 \(routes.checked)/\(routes.total) · \(routes.choices.count) 个站点")
                    .foregroundStyle(.secondary)
                Spacer()
                if let retryOriginal {
                    Button("重试原站") { searchTask?.cancel(); retryOriginal() }
                        .accessibilityIdentifier("retry-original-site")
                } else {
                    NavigationLink {
                        VideoDetails(summary: routes.metadata ?? item, source: chart,
                                     chooser: FilmSources(item: routes.metadata ?? item, routes: routes))
                    } label: { Text("资料与预告") }
                    .accessibilityIdentifier("chart-info-link")
                }
            }.font(.subheadline).padding(.horizontal, 16).padding(.bottom, 10)
            QuickPlayButton(routes: routes, siteKey: selection)
                .padding(.horizontal, 12)
            if routes.choices.isEmpty {
                if routes.searching {
                    Spacer()
                    ProgressView("正在查找同名影片和选集…")
                    Spacer()
                } else {
                    ScrollView {
                        FilmSources(item: routes.metadata ?? item, routes: routes)
                        if playback.activeLineID != nil {
                            PlaybackSurface(inlineControls: true).frame(height: 205)
                            Button("停止播放") { playback.stop() }
                        }
                    }
                }
            } else {
                GeometryReader { bounds in
                    HStack(alignment: .top, spacing: 10) {
                        ScrollView {
                            VStack(spacing: 9) {
                                filter("全部", id: nil)
                                ForEach(routes.choices) { source in
                                    filter(source.site.platform?.rawValue ?? source.site.name, id: source.id)
                                }
                            }.padding(.bottom, 40)
                        }.frame(width: min(174, max(88, bounds.size.width * 0.27)))
                        ScrollView {
                            LazyVStack(spacing: 10) {
                                ForEach(routes.choices.filter { selection == nil || $0.id == selection }) { result in
                                    ForEach(result.videos) { video in
                                        NavigationLink {
                                            EditionDetail(item: video, site: result.site, routes: routes, chartCover: chartCover)
                                        } label: {
                                            FeatureRow(video: video, site: result.site, chartCover: chartCover)
                                        }.buttonStyle(.plain)
                                            .accessibilityIdentifier("version-" + result.id + "-" + video.id)
                                    }
                                }
                            }.padding(.bottom, 40)
                        }.id(selection).frame(maxWidth: .infinity)
                    }.padding(.horizontal, 12)
                }
            }
        }
        .navigationTitle("播放站点").navigationBarTitleDisplayMode(.inline)
        .toolbar(.visible, for: .navigationBar)
        .sheet(isPresented: $showSearch) { GlobalSearchView(initialQuery: item.name, sites: library.featureSources(), acrossSubscriptions: true) }
        .onAppear { chrome.enter(navigationID); search() }
        .onChange(of: routes.attempt) { _ in search() }
        .onDisappear {
            chrome.leave(navigationID)
            if playback.activeLineID != nil && !playback.isLive && playback.currentFeature == nil { playback.stop() }
        }
    }

    private func filter(_ title: String, id: String?) -> some View {
        let active = selection == id
        return Button { selection = id } label: {
            Text(title).font(.subheadline.weight(.medium)).lineLimit(2).minimumScaleFactor(0.8)
                .padding(.horizontal, 5).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 44)
                .foregroundStyle(active ? Color.accentColor : Color.primary)
                .background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 13)) }
                .background(active ? Color.accentColor.opacity(0.16) : .clear, in: RoundedRectangle(cornerRadius: 13))
        }.buttonStyle(.plain).accessibilityIdentifier("matched-source-" + (id ?? "all"))
            .accessibilityAddTraits(active ? .isSelected : [])
    }
}

private struct FeatureRow: View {
    let video: Video
    let site: SourceSite
    let chartCover: ChartCover?

    var body: some View {
        HStack(spacing: 10) {
            SearchPoster(address: video.poster, site: site, chartCover: chartCover)
                .frame(width: 72, height: 104).clipShape(RoundedRectangle(cornerRadius: 10))
            VStack(alignment: .leading, spacing: 6) {
                Text(video.name).font(.headline).lineLimit(2)
                let lines = video.lines.filter { !$0.featureEpisodes.isEmpty }
                let count = lines.map { $0.featureEpisodes.count }.max() ?? 0
                let shares = video.cloudShares.count
                let note = count == 0 ? "\(shares) 个网盘分享" :
                    "\(lines.count) 条线路 · \(count) 集" + (shares > 0 ? " · \(shares) 个分享" : "")
                Text(note).font(.subheadline).lineLimit(2)
                    .foregroundStyle(count > 0 ? Color.accentColor : Color.secondary)
                if !video.remarks.isEmpty {
                    Text(video.remarks).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                }
                Text(site.platform?.rawValue ?? site.name).font(.caption).lineLimit(2)
                    .foregroundStyle(.secondary)
            }.frame(maxWidth: .infinity, alignment: .leading)
        }.padding(8).background { CatGlassSurface(shape: RoundedRectangle(cornerRadius: 15)) }
    }
}
