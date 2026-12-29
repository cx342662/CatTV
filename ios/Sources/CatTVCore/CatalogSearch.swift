import Foundation

public extension Video {
    var firstFeature: (line: PlaybackLine, episode: Episode)? {
        for line in lines where !PlaybackLine.isPreview(line.name) {
            for episode in line.episodes where !PlaybackLine.isPreview(episode.name) {
                let address = episode.address.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !address.isEmpty, !["null", "undefined", "about:blank"].contains(address.lowercased()) else { continue }
                if CloudShare(address) != nil { continue }
                if let publicDurations, (publicDurations[address] ?? 0) <= 0 { continue }
                return (line, episode)
            }
        }
        return nil
    }
}

public struct SearchSourceResult: Identifiable, Sendable {
    public let site: SourceSite
    public let videos: [Video]
    public let failure: String?
    public var id: String { site.key }

    // A drive directory may also link a generic episode page. Its presence
    // alone does not establish that the page serves an independent stream.
    public var isDriveDirectory: Bool {
        site.isCatPawDirectory && !site.catPawHasEpisodes
    }

    public var playbackPriority: Int {
        if videos.contains(where: { $0.firstFeature != nil }) { return isDriveDirectory ? 2 : 0 }
        if videos.count == 1, videos.first?.singleSiteShare(for: site) != nil { return 1 }
        return 3
    }

    static func searchTitle(_ text: String) -> String {
        let suffix = #"(?:[（(【\[]\s*(?:臻彩|杜比视界|原画|超高清|蓝光|高清|4k|2160p|1080p|hdr10\+?|hdr|uhd|sdr)(?:[\s+·./_-]+(?:4k|hdr10\+?|hdr|sdr|uhd|原画|臻彩|杜比视界|2160p|1080p))*\s*[）)】\]]\s*)+$"#
        let clean = HTMLSummary.plainText(text).trimmingCharacters(in: .whitespacesAndNewlines)
        return clean.replacingOccurrences(of: suffix, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // Search cards may carry "第1集$null" until the detail request fills in
    // the episodes. A real trailer alone still must not qualify for playback.
    private func canCheckEdition(_ video: Video) -> Bool {
        if site.isCatPawCatalog ? !video.hasDirectoryOptions : video.lines.isEmpty { return true }
        return video.firstFeature != nil || !video.cloudShares.isEmpty
    }

    public func editions(for item: Video) -> [Video] {
        guard !site.isDouban, !site.isWidgetFeed else { return [] }
        func base(_ text: String) -> String {
            Self.searchTitle(text)
                .folding(options: [.caseInsensitive, .widthInsensitive], locale: Locale(identifier: "zh_CN"))
                .filter { !$0.isWhitespace && !"·・:：,，!！?？-—".contains($0) }
        }
        func year(_ text: String) -> Int? {
            guard let value = Int(text.prefix(4)), (1800...2200).contains(value) else { return nil }
            return value
        }
        let name = base(item.name)
        guard !name.isEmpty else { return [] }
        var seen = Set<String>()
        return videos.filter { video in
            guard !video.id.isEmpty, base(video.name) == name else { return false }
            if let a = year(video.year), let b = year(item.year), a != b { return false }
            guard canCheckEdition(video) else { return false }
            return seen.insert(video.id).inserted
        }
    }

    // Exclude attempted editions before checking for ambiguous matches.
    public func recoveryEdition(for item: Video, excluding attempted: Set<String>) -> Video? {
        let remaining = editions(for: item).filter {
            !attempted.contains(LibraryIdentity.video(source: site, videoID: $0.id)) && $0.firstFeature != nil
        }
        let filtered = SearchSourceResult(site: site, videos: remaining, failure: failure)
        return filtered.featureMatch(for: item) ?? (remaining.count == 1 ? remaining.first : nil)
    }

    // Check episode availability before resolving title ambiguity. Two editions
    // can have the same title but only one may actually carry the requested episode.
    public func recoveryMatch(for item: Video, episode: Episode, season: Int?, excluding attempted: Set<String>,
                              chartMovie: Video? = nil)
        -> (video: Video, line: PlaybackLine, episode: Episode)? {
        let sameSite = attempted.contains(LibraryIdentity.video(source: site, videoID: item.id))
        var matches = [(video: Video, line: PlaybackLine, episode: Episode)]()
        // On a movie chart a generic single “第1集” can represent the same
        // feature as “正片” or “HD”. Never generalize this to episodic TV.
        let canMatchMoviePart = chartMovie.map { chart -> Bool in
            guard season == nil, chart.id.hasPrefix("movie:"), chart.id.count > 6,
                  chart.id.dropFirst(6).allSatisfy({ $0.isNumber }), chart.mediaKind != "tv",
                  episode.isFirstMovieLabel, item.hasSingleMoviePart,
                  item.lines.contains(where: { $0.featureEpisodes.contains(where: { $0.address == episode.address }) }),
                  !SearchSourceResult(site: site, videos: [item], failure: nil).editions(for: chart).isEmpty else { return false }
            return true
        } ?? false
        for candidate in editions(for: item) {
            if let chartMovie {
                guard !SearchSourceResult(site: site, videos: [candidate], failure: nil)
                    .editions(for: chartMovie).isEmpty else { continue }
                if canMatchMoviePart && !candidate.hasSingleMoviePart { continue }
            }
            guard !attempted.contains(LibraryIdentity.video(source: site, videoID: candidate.id)) else { continue }
            for line in candidate.playbackLines(season: season).compactMap(\.mediaOnly) {
                guard !PlaybackLine.isPreview(line.name) else { continue }
                var resolved = candidate.equivalentEpisode(to: episode, season: season, on: line)
                if resolved == nil, canMatchMoviePart, candidate.hasSingleMoviePart,
                   let only = line.featureEpisodes.first, only.isFirstMovieLabel,
                   only.isGenericFirst != episode.isGenericFirst {
                    resolved = only
                }
                guard let same = resolved, !PlaybackLine.isPreview(same.name),
                      !(sameSite && same.address == episode.address) else { continue }
                if let durations = candidate.publicDurations, (durations[same.address] ?? 0) <= 0 { continue }
                matches.append((candidate, line, same))
                break
            }
        }
        let filtered = SearchSourceResult(site: site, videos: matches.map { $0.video }, failure: failure)
        guard let choice = filtered.recoveryEdition(for: item, excluding: attempted) else { return nil }
        return matches.first { $0.video.id == choice.id }
    }

    public func featureMatch(for item: Video) -> Video? {
        func normalized(_ value: String) -> String {
            HTMLSummary.plainText(value).folding(options: [.caseInsensitive, .widthInsensitive], locale: Locale(identifier: "zh_CN"))
                .filter { !$0.isWhitespace && !"·・:：,，!！?？-—".contains($0) }
        }
        func year(_ text: String) -> Int? {
            guard let value = Int(text.prefix(4)), (1800...2200).contains(value) else { return nil }
            return value
        }
        let title = normalized(item.name)
        guard !title.isEmpty, !site.isDouban, !site.isWidgetFeed else { return nil }
        let matches = videos.filter { result in
            guard normalized(result.name) == title else { return false }
            if let a = year(result.year), let b = year(item.year), a != b { return false }
            return canCheckEdition(result)
        }
        if let target = year(item.year) {
            let exact = matches.filter { year($0.year) == target }
            if exact.count == 1 { return exact.first }
        }
        return matches.count == 1 ? matches.first : nil
    }
}

private extension Episode {
    var isGenericFirst: Bool {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
            .range(of: #"^(?:第0*1集|0*1)$"#, options: .regularExpression) != nil
    }

    var isFirstMovieLabel: Bool {
        isGenericFirst || PlaybackLine.isMovieFeatureLabel(name)
    }
}

private extension Video {
    var hasSingleMoviePart: Bool {
        guard availableSeasons.isEmpty, mediaKind == nil || mediaKind == "movie",
              !["电视剧", "综艺", "连续剧", "剧集", "短剧", "动漫连载"].contains(where: { genre.contains($0) }) else { return false }
        let parts = lines.map(\.featureEpisodes).filter { !$0.isEmpty }
        return !parts.isEmpty && parts.allSatisfy { $0.count == 1 && $0[0].isFirstMovieLabel }
    }
}

public actor CatalogSearch {
    private let repository: CatalogRepository
    public init(repository: CatalogRepository = CatalogRepository()) { self.repository = repository }
    public func search(sites: [SourceSite], keyword: String, concurrency: Int = 3,
                       verifying item: Video? = nil,
                       onResult: (@MainActor @Sendable (SearchSourceResult) -> Void)? = nil) async throws -> [SearchSourceResult] {
        let keyword = item == nil ? keyword.trimmingCharacters(in: .whitespacesAndNewlines)
            : SearchSourceResult.searchTitle(keyword)
        guard !keyword.isEmpty else { return [] }
        let sources = sites.filter(\.permitsSearch)
        let repository = repository
        let limit = min(max(1, concurrency), sources.count)
        let results = await withTaskGroup(of: SearchSourceResult.self, returning: [SearchSourceResult].self) { group in
            for site in sources.prefix(limit) {
                group.addTask { await Self.fetch(site: site, keyword: keyword, repository: repository, verifying: item) }
            }
            var next = limit
            var results: [SearchSourceResult] = []
            for await result in group {
                if Task.isCancelled { group.cancelAll(); break }
                results.append(result)
                if let onResult { await onResult(result) }
                if next < sources.count {
                    let site = sources[next]; next += 1
                    group.addTask { await Self.fetch(site: site, keyword: keyword, repository: repository, verifying: item) }
                }
            }
            return results
        }
        try Task.checkCancellation()
        return sources.compactMap { site in results.first { $0.id == site.key } }
    }
    private static func fetch(site: SourceSite, keyword: String, repository: CatalogRepository, verifying item: Video?) async -> SearchSourceResult {
        do {
            try Task.checkCancellation()
            if let item, site.platform == .series, let link = item.watchLinks.first(where: { $0.id == "bilibili" }),
               let detail = try? await repository.linkedSeries(link) {
                try Task.checkCancellation()
                let linked = SearchSourceResult(site: site, videos: [detail], failure: nil)
                if detail.firstFeature == nil { return SearchSourceResult(site: site, videos: [], failure: nil) }
                if link.season == detail.id || linked.featureMatch(for: item) != nil { return linked }
            }
            try Task.checkCancellation()
            var querySite = site
            if item != nil { querySite.timeout = min(site.timeout ?? 10, 10) }
            let response = try await repository.request(site: querySite, query: CatalogQuery(search: keyword))
            let result = SearchSourceResult(site: site, videos: response.videos, failure: nil)
            guard let item else { return result }
            let empty = SearchSourceResult(site: site, videos: [], failure: nil)
            let candidates = result.editions(for: item)
            guard !candidates.isEmpty else { return empty }
            var versions: [Video] = []
            var lastError: Error?
            for summary in candidates.prefix(6) {
                try Task.checkCancellation()
                let detail: Video
                do { detail = try await repository.detail(summary, site: querySite) }
                catch { lastError = error; continue }
                let single = SearchSourceResult(site: site, videos: [detail], failure: nil)
                guard !single.editions(for: item).isEmpty else { continue }
                if let choice = detail.firstFeature {
                    if site.type != 4 && !site.isCatPawDirectory && !site.hasBiliPlayer && (site.playUrl ?? "").isEmpty && (site.parsers ?? []).isEmpty {
                        guard let base = URL(string: site.api),
                              let parsed = try? MediaAddress.marked(choice.episode.address),
                              MediaAddress.original(parsed.address, relativeTo: base) != nil else { continue }
                    }
                } else if detail.cloudShares.isEmpty { continue }
                if !versions.contains(where: { $0.id == detail.id }) { versions.append(detail) }
            }
            if versions.isEmpty, let lastError { throw lastError }
            return SearchSourceResult(site: site, videos: versions, failure: nil)
        } catch { return SearchSourceResult(site: site, videos: [], failure: error.localizedDescription) }
    }
}
