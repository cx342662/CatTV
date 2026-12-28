import CatTVCore
import SwiftUI

@MainActor
struct QuickPlay {
    let site: SourceSite
    let video: Video
    let line: PlaybackLine
    let episode: Episode
    let seconds: Double

    static func preferred(_ results: [SearchSourceResult], siteKey: String? = nil, history: UserLibrary) -> QuickPlay? {
        var first: QuickPlay?
        var directory: QuickPlay?
        var share: QuickPlay?
        var recent: (pick: QuickPlay, date: Date)?
        for result in results where siteKey == nil || result.id == siteKey {
            let site = result.site
            guard result.failure == nil, !site.isDouban, !site.isWidgetFeed else { continue }
            for video in result.videos {
                let key = LibraryIdentity.video(source: site, videoID: video.id)
                let saved = history.history.first { $0.id == key }
                // History.lastViewed intentionally filters folders. Only reuse
                // a share the same source actually played, still present once.
                if let entry = saved, let address = entry.episodeAddress,
                   recent.map({ entry.updatedAt > $0.date }) ?? true,
                   let match = video.resumedSiteShare(for: site, address: address) {
                    let seconds = history.resumePosition(source: site, video: video, episode: match.episode)
                    if seconds.isFinite, seconds > 0 {
                        let pick = QuickPlay(site: site, video: video, line: match.line, episode: match.episode, seconds: seconds)
                        recent = (pick, entry.updatedAt)
                    }
                }
                guard let initial = video.firstFeature else {
                    if share == nil, result.videos.count == 1, let match = DriveAccounts.shared.preferredSiteShare(for: video, site: site) {
                        share = QuickPlay(site: site, video: video, line: match.line, episode: match.episode, seconds: 0)
                    }
                    continue
                }
                let initialPick = QuickPlay(site: site, video: video, line: initial.line, episode: initial.episode, seconds: 0)
                if result.isDriveDirectory {
                    if directory == nil { directory = initialPick }
                } else if first == nil {
                    first = initialPick
                }
                guard let entry = saved,
                      recent.map({ entry.updatedAt > $0.date }) ?? true,
                      let last = history.lastViewed(source: site, video: video, lines: video.lines),
                      last.seconds.isFinite, last.seconds > 0 else { continue }
                if let durations = video.publicDurations, (durations[last.episode.address] ?? 0) <= 0 { continue }
                let pick = QuickPlay(site: site, video: video, line: last.line, episode: last.episode, seconds: last.seconds)
                recent = (pick, entry.updatedAt)
            }
        }
        return recent?.pick ?? first ?? share ?? directory
    }

    func start(owner: UUID, routes: FeatureRoutes, library: LibraryModel, history: UserLibrary, playback: PlaybackModel) {
        let options = PlaybackAlternatives(owner: owner, history: history, library: library, routes: routes)
        playback.start(video: video, source: site, line: line, episode: episode, alternatives: options,
                       resume: { history.resumePosition(source: site, video: video, episode: $0) },
                       progress: { [weak playback] in history.record(source: site, video: video, episode: $0, position: $1, duration: playback?.durationSeconds) })
    }
}

struct CloudFeaturePlay: View {
    let item: Video
    @StateObject private var routes = FeatureRoutes()
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel

    var body: some View {
        QuickPlayButton(routes: routes)
            .task(id: item.id) {
                await routes.find(item, library: library, playback: playback, episodesOnly: true)
            }
    }
}

struct QuickPlayButton: View {
    @ObservedObject var routes: FeatureRoutes
    var siteKey: String? = nil
    @EnvironmentObject private var history: UserLibrary
    @EnvironmentObject private var library: LibraryModel
    @EnvironmentObject private var playback: PlaybackModel
    @State private var owner = UUID()
    @State private var expanded = false

    var body: some View {
        VStack(spacing: 0) {
            if let pick = QuickPlay.preferred(routes.choices, siteKey: siteKey, history: history) {
                let percent = history.percent(source: pick.site, video: pick.video, episode: pick.episode)
                let unverified = pick.site.isCatPawDirectory || CloudShare(pick.episode.address) != nil
                let title = unverified ? "尝试站内播放" : "播放正片"
                Button {
                    pick.start(owner: owner, routes: routes, library: library, history: history, playback: playback)
                    expanded = true
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: "play.fill")
                        Text(pick.seconds > 0 ? "继续播放" + (percent.map { " · \($0)%" } ?? "") : title).font(.headline).fixedSize()
                        Spacer(minLength: 0)
                        VStack(alignment: .trailing, spacing: 2) {
                            Text(pick.site.name).lineLimit(1)
                            Text(pick.episode.name + (pick.seconds > 0 ? " · " + ProgressClock.label(pick.seconds) : ""))
                                .lineLimit(1)
                        }.font(.caption)
                    }.padding(.horizontal, 18).frame(maxWidth: .infinity, minHeight: 54)
                        .foregroundStyle(.white).background { ResumeFill(percent: percent) }
                        .background(Color.accentColor, in: Capsule())
                }.buttonStyle(.plain).padding(.bottom, 10).accessibilityIdentifier("play-matched-feature")
            }
        }
        .modifier(FeaturePlaybackCover(expanded: $expanded, owner: owner))
    }
}
