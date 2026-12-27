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
    @StateObject private var info = MediaInformation()
    @AppStorage("CatTV.tmdbRevision") private var revision = 0
    @State private var lineID: Int?
    @State private var showAll = false
    @State private var deferredEpisode: Episode?
    @State private var expanded = false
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
        let options = PlaybackAlternatives(owner: owner, history: history, library: library, routes: routes.choices.isEmpty ? nil : routes)
        lineID = line.id
        playback.start(video: entry, source: source, line: line, episode: episode,
                       alternatives: options, resume: { history.resumePosition(source: source, video: entry, episode: $0) },
                       progress: { [weak player = playback] in history.record(source: source, video: entry, episode: $0, position: $1, duration: player?.durationSeconds) },
                       season: info.filter)
        expanded = true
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
                let last = history.lastViewed(source: site, video: item, lines: [line])
                let restricted = last.map { value in
                    item.publicDurations.map { ($0[value.episode.address] ?? 0) <= 0 } ?? false
                } ?? false
                let resume = restricted ? nil : last
                let available = line.featureEpisodes.first { episode in
                    guard let durations = item.publicDurations else { return true }
                    return (durations[episode.address] ?? 0) > 0
                }
                if let episode = resume?.episode ?? available ?? line.featureEpisodes.first {
                    let percent = resume.flatMap { history.percent(source: site, video: item, episode: $0.episode) }
                    ResumeCapsule(last: resume, percent: percent) { play(line, episode) }
                        .accessibilityIdentifier("play-feature")
                        .accessibilityValue(resume.map { ProgressClock.label($0.seconds) } ?? "")
                }
            }
            let favorite = history.isFavorite(source: site, video: item)
            Button { history.toggleFavorite(source: site, video: item) } label: {
                Image(systemName: favorite ? "star.fill" : "star").frame(width: 44, height: 44)
                    .background { CatGlassSurface(shape: Circle()) }
            }.accessibilityLabel(favorite ? "取消收藏" : "收藏")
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
        let selected = history.lastViewed(source: site, video: item, lines: [line])?.episode.id ?? list.first?.id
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
                            VStack(spacing: 8) {
                                let still = info.entry(episode)?.still
                                if let still {
                                    AsyncImage(url: still) { phase in
                                        if let image = phase.image { image.resizable().scaledToFill() }
                                        else { Image(systemName: "film").foregroundStyle(.secondary) }
                                    }
                                    .frame(width: 176, height: 99)
                                    .background(.white.opacity(0.1))
                                    .clipShape(RoundedRectangle(cornerRadius: 12))
                                    .accessibilityHidden(true)
                                }
                                Text(info.caption(episode)).font(.subheadline.weight(.medium))
                                    .lineLimit(1).truncationMode(.middle).padding(.horizontal, 15)
                                    .frame(maxWidth: still == nil ? 320 : 176).frame(height: 44)
                                    .background { CatGlassSurface(shape: Capsule()) }
                                    .overlay(Capsule().stroke(.white.opacity(episode.id == selected ? 0.95 : 0.12)))
                            }
                        }.buttonStyle(.plain).accessibilityIdentifier("edition-episode-\(episode.id)")
                    }
                }.padding(.vertical, 2)
            }.id([line.id, info.filter ?? -1])
        }
        .sheet(isPresented: $showAll, onDismiss: {
            if let episode = deferredEpisode { deferredEpisode = nil; play(line, episode) }
        }) {
            NavigationStack {
                List(visible) { episode in
                    Button { deferredEpisode = episode; showAll = false } label: {
                        HStack {
                            Text(info.caption(episode)).multilineTextAlignment(.leading)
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
        let lines = item.playbackLines(season: info.filter).filter { !$0.featureEpisodes.isEmpty }
        let prior = history.lastViewed(source: site, video: item, lines: lines)?.line
        let first = lines.first { $0.id == item.firstFeature?.line.id }
        let line = lines.first { $0.id == lineID } ?? prior ?? first ?? lines.first
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left").frame(width: 44, height: 44)
                        .background { CatGlassSurface(shape: Circle()) }
                }.accessibilityLabel("返回站点列表").accessibilityIdentifier("edition-back")
                heading
                controls(line)
                InfoControls(info: info, item: item)
                if item.firstFeature == nil && !item.cloudShares.isEmpty {
                    QuickPlayButton(routes: routes)
                }
                if !item.cloudShares.isEmpty {
                    DriveOptions(links: item.cloudShares, playing: $expanded, source: site, video: item, resolve: { share in
                        guard let match = item.shareEpisode(share) else { return }
                        play(match.line, match.episode)
                    })
                }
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
        .onAppear { info.attach(item, site: site, recent: record?.episodeAddress) }
        .onChange(of: info.selected) { _ in lineID = nil }
        .onChange(of: revision) { _ in info.reload() }
        .task(id: item.poster) { await artwork.load(address: item.poster, source: site) }
        .onAppear { chrome.enter(owner) }
        .onDisappear { chrome.leave(owner) }
        .modifier(FeaturePlaybackCover(expanded: $expanded, owner: owner))
    }

    private func information(_ title: String, _ text: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.headline)
            Text(text).font(.body).lineSpacing(4).textSelection(.enabled)
        }
    }
}

struct FeaturePlaybackCover: ViewModifier {
    @Binding var expanded: Bool
    let owner: UUID
    @EnvironmentObject private var playback: PlaybackModel
    @State private var presentation: DrivePresentation?
    @StateObject private var restoring = ScreenOrientation()
    @AppStorage("CatTV.featureLandscape") private var landscape = true

    private func closePlayer() {
        restoring.restore()
        let request = playback.takeDrives(for: owner)
        playback.stop()
        if let request { presentation = request }
    }

    func body(content: Content) -> some View {
        content
        .fullScreenCover(isPresented: $expanded, onDismiss: closePlayer) {
            FeaturePlayer()
                .background {
                    if landscape && UIDevice.current.userInterfaceIdiom == .phone {
                        OrientationAnchor(policy: restoring).frame(width: 1, height: 1).allowsHitTesting(false)
                    }
                }
        }
        .fullScreenCover(item: $presentation) { route in DriveSheet(share: route.share, choices: route.shares, target: route.target) }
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

@MainActor
final class PlayerAppDelegate: NSObject, UIApplicationDelegate {
    static weak var landscapeScene: UIWindowScene?

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        if UIDevice.current.userInterfaceIdiom == .pad { return .all }
        if let scene = Self.landscapeScene, window == nil || window?.windowScene === scene { return .landscape }
        return .allButUpsideDown
    }
}

@MainActor
private final class ScreenOrientation: ObservableObject {
    private weak var scene: UIWindowScene?
    private var wasPortrait = false
    private var rotation: Task<Void, Never>?

    private func update(_ window: UIWindow, to mask: UIInterfaceOrientationMask) {
        guard let scene = window.windowScene else { return }
        var controller = window.rootViewController
        controller?.setNeedsUpdateOfSupportedInterfaceOrientations()
        while let modal = controller?.presentedViewController {
            modal.setNeedsUpdateOfSupportedInterfaceOrientations()
            controller = modal
        }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { error in
            NSLog("CatTV orientation request failed (%ld)", (error as NSError).code)
        }
    }

    func enter(_ window: UIWindow) {
        guard let scene = window.windowScene, self.scene == nil else { return }
        self.scene = scene
        wasPortrait = !scene.interfaceOrientation.isLandscape
        PlayerAppDelegate.landscapeScene = scene
        rotation = Task { [weak self, weak window] in
            for delay in [100_000_000, 850_000_000, 1_500_000_000] {
                do { try await Task.sleep(nanoseconds: UInt64(delay)) } catch { return }
                guard let self, let window, let active = self.scene, window.windowScene === active else { return }
                if active.interfaceOrientation.isLandscape { return }
                self.update(window, to: .landscape)
            }
        }
    }

    func restore() {
        rotation?.cancel()
        rotation = nil
        guard let scene, scene === PlayerAppDelegate.landscapeScene else { return }
        PlayerAppDelegate.landscapeScene = nil
        self.scene = nil
        if let window = scene.keyWindow {
            if wasPortrait { update(window, to: .portrait) }
            else { window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations() }
        }
    }
}

private struct OrientationAnchor: UIViewControllerRepresentable {
    let policy: ScreenOrientation

    final class Anchor: UIViewController {
        weak var policy: ScreenOrientation?
        override func viewDidAppear(_ animated: Bool) {
            super.viewDidAppear(animated)
            if let window = view.window { policy?.enter(window) }
        }
    }

    func makeUIViewController(context: Context) -> Anchor {
        let anchor = Anchor()
        anchor.policy = policy
        return anchor
    }

    func updateUIViewController(_ controller: Anchor, context: Context) {
        controller.policy = policy
    }
}
