import CatTVCore
import SwiftUI

struct EditionDetail: View {
    let item: Video
    let site: SourceSite
    @ObservedObject var routes: FeatureRoutes
    @EnvironmentObject private var playback: PlaybackModel
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var history: UserLibrary
    @EnvironmentObject private var chrome: NavigationChrome
    @Environment(\.dismiss) private var dismiss
    @StateObject private var artwork = PosterModel()
    @State private var owner = UUID()
    @State private var lineID: Int?
    @State private var showAll = false
    @State private var deferredEpisode: Episode?
    @State private var expanded = false
    @State private var presentation: DrivePresentation?
    @State private var restoring = ScreenOrientation()
    @AppStorage("CatTV.episodeDescending") private var descending = false
    @AppStorage("CatTV.featureLandscape") private var landscape = true

    private var record: LibraryEntry? {
        let key = LibraryIdentity.video(source: site, videoID: item.id)
        return history.history.first { $0.id == key }
    }

    private func play(_ line: PlaybackLine, _ episode: Episode) {
        let history = history
        let source = site
        let entry = item
        let options = PlaybackAlternatives(owner: owner, history: history, library: library, routes: routes)
        lineID = line.id
        playback.start(video: entry, source: source, line: line, episode: episode,
                       alternatives: options, resume: { history.resumePosition(source: source, video: entry, episode: $0) },
                       progress: { history.record(source: source, video: entry, episode: $0, position: $1) })
        expanded = true
    }

    private func closePlayer() {
        restoring.restore()
        let request = playback.takeDrives(for: owner)
        playback.stop()
        if let request { presentation = request }
    }

    private var backdrop: some View {
        GeometryReader { bounds in
            Color(red: 0.08, green: 0.08, blue: 0.12)
            if let image = artwork.image {
                Image(uiImage: image).resizable().scaledToFill()
                    .frame(width: bounds.size.width, height: bounds.size.height).clipped()
                    .scaleEffect(1.14).blur(radius: 32).opacity(0.8)
            }
            LinearGradient(colors: [.black.opacity(0.31), .black.opacity(0.57), .black.opacity(0.8)],
                           startPoint: .top, endPoint: .bottom)
        }.ignoresSafeArea().allowsHitTesting(false)
    }

    private var heading: some View {
        HStack(alignment: .center, spacing: 18) {
            Group {
                if let image = artwork.image {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    Image(systemName: "film").frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(.ultraThinMaterial)
                }
            }.frame(width: 124, height: 182).clipShape(RoundedRectangle(cornerRadius: 14))
                .shadow(color: .black.opacity(0.25), radius: 12, y: 6)
            VStack(alignment: .leading, spacing: 8) {
                Text(item.name).font(.title2.bold()).fixedSize(horizontal: false, vertical: true)
                Text(site.platform?.rawValue ?? site.name).font(.subheadline)
                let info = [item.year, item.area, item.genre].filter { !$0.isEmpty && $0 != "0" }.joined(separator: " · ")
                if !info.isEmpty { Text(info).font(.footnote).foregroundStyle(.secondary) }
                if !item.remarks.isEmpty { Text(item.remarks).font(.subheadline) }
                MediaBadgeRow(text: item.name + " " + item.remarks, player: true)
            }.frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func controls(_ line: PlaybackLine?) -> some View {
        HStack(spacing: 12) {
            if let line {
                let resume = line.featureEpisodes.first { $0.address == record?.episodeAddress }
                let available = line.featureEpisodes.first { episode in
                    guard let durations = item.publicDurations else { return true }
                    return (durations[episode.address] ?? 0) > 0
                }
                if let episode = resume ?? available ?? line.featureEpisodes.first {
                    Button { play(line, episode) } label: {
                        Label(resume != nil && (record?.position ?? 0) > 0 ? "继续播放" : "播放", systemImage: "play.fill")
                            .font(.headline).padding(.horizontal, 18).frame(height: 44)
                            .background { CatGlassSurface(shape: Capsule()) }
                    }.accessibilityIdentifier("play-feature")
                }
            }
            let saved = history.isFollowing(source: site, video: item)
            Button { history.toggleFollowing(source: site, video: item) } label: {
                Image(systemName: saved ? "heart.fill" : "heart").frame(width: 44, height: 44)
                    .background { CatGlassSurface(shape: Circle()) }
            }.accessibilityLabel(saved ? "取消追剧" : "追剧")
            Spacer()
            if line != nil {
                Button { landscape.toggle() } label: {
                    Label(landscape ? "横屏" : "随系统", systemImage: "rotate.right")
                        .font(.subheadline).frame(minHeight: 44)
                }.accessibilityIdentifier("feature-orientation")
            }
        }.buttonStyle(.plain)
    }

    private func sourceBar(_ lines: [PlaybackLine], selected: PlaybackLine) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("播放源").font(.headline)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(lines) { line in
                        let active = line.id == selected.id
                        Button { lineID = line.id } label: {
                            HStack(spacing: 8) {
                                Text(line.name).lineLimit(1)
                                Text("\(line.featureEpisodes.count)").font(.caption.bold().monospacedDigit())
                                    .padding(.horizontal, 6).padding(.vertical, 2)
                                    .background(.black.opacity(0.35), in: Capsule())
                            }.font(.subheadline.weight(.medium)).padding(.horizontal, 14).frame(height: 44)
                                .background { CatGlassSurface(shape: Capsule()) }
                                .background(.white.opacity(active ? 0.24 : 0), in: Capsule())
                                .overlay(Capsule().stroke(.white.opacity(active ? 0.95 : 0.1)))
                        }.buttonStyle(.plain).accessibilityIdentifier("edition-line-\(line.id)")
                            .accessibilityAddTraits(active ? .isSelected : [])
                    }
                }.padding(.vertical, 1)
            }
        }
    }

    private func episodeBar(_ line: PlaybackLine) -> some View {
        let list = line.featureEpisodes
        let visible = descending ? Array(list.reversed()) : list
        let selected = list.first(where: { $0.address == record?.episodeAddress })?.id ?? list.first?.id
        return VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text("选集").font(.headline)
                Spacer()
                Button("更多") { showAll = true }.frame(minWidth: 54, minHeight: 44)
                    .accessibilityIdentifier("edition-more")
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 10) {
                    ForEach(visible) { episode in
                        Button { play(line, episode) } label: {
                            Text(episode.name).font(.subheadline.weight(.medium))
                                .lineLimit(1).truncationMode(.middle).frame(maxWidth: 320)
                                .padding(.horizontal, 15).frame(height: 44)
                                .background { CatGlassSurface(shape: Capsule()) }
                                .overlay(Capsule().stroke(.white.opacity(episode.id == selected ? 0.95 : 0.12)))
                        }.buttonStyle(.plain).accessibilityIdentifier("edition-episode-\(episode.id)")
                    }
                }.padding(.vertical, 2)
            }.id(line.id)
        }
        .sheet(isPresented: $showAll, onDismiss: {
            if let episode = deferredEpisode { deferredEpisode = nil; play(line, episode) }
        }) {
            NavigationStack {
                List(visible) { episode in
                    Button { deferredEpisode = episode; showAll = false } label: {
                        HStack {
                            Text(episode.name).multilineTextAlignment(.leading)
                            Spacer()
                            if episode.id == selected { Image(systemName: "checkmark") }
                        }
                    }.accessibilityIdentifier("edition-list-\(episode.id)")
                }
                .navigationTitle(line.name + " · \(visible.count) 集").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("关闭") { showAll = false } }
                    ToolbarItem(placement: .primaryAction) { EpisodeOrderButton(descending: $descending) }
                }
            }
        }
    }

    var body: some View {
        let lines = item.lines.filter { !$0.featureEpisodes.isEmpty }
        let prior = lines.first { line in line.featureEpisodes.contains { $0.address == record?.episodeAddress } }
        let line = lines.first { $0.id == lineID } ?? prior ?? item.firstFeature?.line ?? lines.first
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left").frame(width: 44, height: 44)
                        .background { CatGlassSurface(shape: Circle()) }
                }.accessibilityLabel("返回站点列表").accessibilityIdentifier("edition-back")
                heading
                controls(line)
                if !item.cloudShares.isEmpty { DriveOptions(links: item.cloudShares, playing: $expanded) }
                if let line {
                    sourceBar(lines, selected: line)
                    episodeBar(line)
                }
                if let error = playback.failure { Text(error).font(.footnote) }
                if !item.content.isEmpty { information("简介", HTMLSummary.plainText(item.content)) }
                if !item.actors.isEmpty { information("演员", item.actors) }
                if !item.director.isEmpty { information("导演", item.director) }
            }.padding(.horizontal, 20).padding(.top, 4).padding(.bottom, 40)
                .frame(maxWidth: 760, alignment: .leading).frame(maxWidth: .infinity)
        }
        .background { backdrop }
        .toolbar(.hidden, for: .navigationBar)
        .environment(\.colorScheme, .dark).tint(.white)
        .task(id: item.poster) { await artwork.load(address: item.poster, source: site) }
        .onAppear { chrome.enter(owner) }
        .onDisappear { chrome.leave(owner) }
        .fullScreenCover(isPresented: $expanded, onDismiss: closePlayer) {
            FeaturePlayer()
                .task {
                    guard landscape, UIDevice.current.userInterfaceIdiom == .phone else { return }
                    try? await Task.sleep(nanoseconds: 280_000_000)
                    if !Task.isCancelled && expanded { restoring.enter() }
                }
        }
        .fullScreenCover(item: $presentation) { route in DriveSheet(share: route.share, choices: route.shares) }
    }

    private func information(_ title: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.headline)
            Text(text).font(.body).lineSpacing(4).textSelection(.enabled)
        }
    }
}

private struct FeaturePlayer: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        if let url = playback.embeddedURL {
            OfficialBiliPlayer(url: url, height: UIScreen.main.bounds.height)
                .frame(maxWidth: .infinity, maxHeight: .infinity).background(.black)
                .overlay(alignment: .topLeading) {
                    Button { playback.stop(); dismiss() } label: {
                        Image(systemName: "xmark.circle.fill").font(.largeTitle)
                            .foregroundStyle(.white).frame(width: 54, height: 54)
                    }.accessibilityLabel("关闭播放")
                }
        } else {
            ExpandedPlayer().onAppear {
                if playback.pendingDrive != nil || playback.activeLineID == nil { dismiss() }
            }
        }
    }
}

private struct ScreenOrientation {
    private var scene: UIWindowScene?
    @MainActor mutating func enter() {
        guard let window = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive && $0.keyWindow != nil }),
              window.interfaceOrientation == .portrait else { return }
        scene = window
        window.requestGeometryUpdate(.iOS(interfaceOrientations: .landscape)) { _ in }
    }
    @MainActor mutating func restore() {
        scene?.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) { _ in }
        scene = nil
    }
}
