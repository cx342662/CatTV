import Foundation
import CatTVCore

@MainActor
final class PlaybackAlternatives {
    let owner: UUID
    weak var history: UserLibrary?
    private weak var library: LibraryModel?
    private weak var routes: FeatureRoutes?
    private let chart: Bool
    private var results: [SearchSourceResult]?

    init(owner: UUID, history: UserLibrary, library: LibraryModel, routes: FeatureRoutes?) {
        self.owner = owner
        self.history = history
        self.library = library
        self.routes = routes
        chart = routes != nil
    }

    func choices(for item: Video) async -> [SearchSourceResult] {
        if chart {
            if routes?.searching == true {
                for _ in 0..<40 {
                    guard routes?.searching == true, !Task.isCancelled else { break }
                    try? await Task.sleep(nanoseconds: 100_000_000)
                }
            }
            return routes?.choices ?? []
        }
        if let results { return results }
        guard let library else { return [] }
        let matches = (try? await library.matchingSources(item)) ?? []
        if !Task.isCancelled { results = matches }
        return matches
    }
}

struct PlaybackRecovery {
    var kernels = Set<PlaybackModel.Kernel>()
    var lines = Set<Int>()
    var sources = Set<String>()
    var remaining = 12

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
    var id: String { site.key }

    static func candidates(_ results: [SearchSourceResult], session: UUID, video: Video, episode: Episode,
                           season: Int?, excluding: Set<String>) -> [MatchingEpisode] {
        results.compactMap { result in
            guard !excluding.contains(result.id), !result.site.hasBiliPlayer, result.site.platform == nil,
                  let replacement = result.featureMatch(for: video) else { return nil }
            for line in replacement.playbackLines(season: season).compactMap(\.mediaOnly) {
                if let same = replacement.equivalentEpisode(to: episode, season: season, on: line) {
                    return MatchingEpisode(session: session, site: result.site, video: replacement, line: line, episode: same)
                }
            }
            return nil
        }
    }
}
