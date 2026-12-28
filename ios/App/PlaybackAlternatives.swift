import Foundation
import Combine
import CatTVCore

@MainActor
final class PlaybackAlternatives {
    let owner: UUID
    weak var history: UserLibrary?
    private weak var library: LibraryModel?
    private weak var routes: FeatureRoutes?
    private var results: [SearchSourceResult]?

    init(owner: UUID, history: UserLibrary, library: LibraryModel, routes: FeatureRoutes?) {
        self.owner = owner
        self.history = history
        self.library = library
        self.routes = routes
    }

    var chartMovie: Video? {
        guard let chart = routes?.metadata, chart.id.hasPrefix("movie:") else { return nil }
        return chart
    }

    func choices(for item: Video, ready: (([SearchSourceResult]) -> Bool)? = nil) async -> [SearchSourceResult] {
        if let routes {
            if routes.searching {
                // A count of two can mean two failed editions. Observe the active
                // search until it has a usable match or actually finishes.
                let attempt = routes.attempt
                let updates = routes.$choices.combineLatest(routes.$searching, routes.$attempt)
                for await (choices, searching, generation) in updates.values {
                    guard !Task.isCancelled, generation == attempt else { return [] }
                    if !searching || (ready?(choices) ?? (choices.count > 1)) { return choices }
                }
                return []
            }
            // The chart may still contain only the failed edition. Keep its
            // verified results, but let a cancelled/empty chart recover too.
            let count = routes.choices.reduce(0) { $0 + $1.videos.count }
            if count > 1 || (count == 1 && !routes.searching && routes.failures == 0) {
                return routes.choices
            }
        }
        if let results { return results }
        let existing = routes?.choices ?? []
        guard !Task.isCancelled, let library else { return existing }
        await library.waitForCatPaw()
        guard !Task.isCancelled else { return [] }
        let matches = (try? await library.matchingSources(item)) ?? []
        guard !Task.isCancelled else { return [] }
        let current = routes?.choices ?? existing
        let combined = matches + current.filter { prior in !matches.contains(where: { $0.id == prior.id }) }
        if !combined.isEmpty { results = combined }
        return combined
    }
}

struct PlaybackRecovery {
    var kernels = Set<PlaybackModel.Kernel>()
    var lines = Set<Int>()
    var sources = Set<String>()
    var remaining = 12
    // Retain only the user's original directory while trying other sites.
    var originalDriveVideo: Video?
    var originalTarget: CloudEpisodeTarget?

    func retryPresentation(for share: CloudShare) -> DrivePresentation? {
        guard let video = originalDriveVideo else { return nil }
        let choices = video.cloudShares
        guard choices.contains(share) else { return nil }
        let target = video.target(for: share)
        let same = target?.season != nil && target == originalTarget
        return DrivePresentation(share: share, shares: choices, target: same ? target : nil, play: same, video: video)
    }

    mutating func beginSource(_ key: String) {
        sources.insert(key)
        lines.removeAll()
    }

    mutating func beginLine(_ id: Int) {
        lines.insert(id)
        kernels.removeAll()
    }

    mutating func nextKernel(after current: PlaybackModel.Kernel) -> PlaybackModel.Kernel? {
        kernels.insert(current)
        guard remaining > 0,
              let next = [PlaybackModel.Kernel.mpv, .system, .vlc, .ijk].first(where: { !kernels.contains($0) }) else { return nil }
        remaining -= 1
        return next
    }
}

struct MatchingEpisode: Identifiable {
    let session: UUID
    let site: SourceSite
    let video: Video
    let line: PlaybackLine
    let episode: Episode
    var id: String { LibraryIdentity.video(source: site, videoID: video.id) }

    static func candidates(_ results: [SearchSourceResult], session: UUID, video: Video, episode: Episode,
                           season: Int?, excluding: Set<String>, chartMovie: Video? = nil) -> [MatchingEpisode] {
        let ordered = results.filter { !$0.isDriveDirectory } + results.filter { $0.isDriveDirectory }
        return ordered.compactMap { result in
            guard !result.site.hasBiliPlayer, result.site.platform == nil,
                  let match = result.recoveryMatch(for: video, episode: episode, season: season, excluding: excluding, chartMovie: chartMovie) else { return nil }
            return MatchingEpisode(session: session, site: result.site, video: match.video, line: match.line, episode: match.episode)
        }
    }
}
