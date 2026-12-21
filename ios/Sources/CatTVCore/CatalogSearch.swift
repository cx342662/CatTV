import Foundation

public extension Video {
    var firstFeature: (line: PlaybackLine, episode: Episode)? {
        func clip(_ name: String) -> Bool {
            let value = name.lowercased()
            return ["预告", "預告", "先导片", "花絮", "片花", "试看", "片段", "trailer", "teaser", "preview"].contains { value.contains($0) }
        }
        for line in lines where !clip(line.name) {
            for episode in line.episodes where !clip(episode.name) {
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
            return result.lines.isEmpty || result.firstFeature != nil || !result.cloudShares.isEmpty
        }
        if let target = year(item.year) {
            let exact = matches.filter { year($0.year) == target }
            if exact.count == 1 { return exact.first }
        }
        return matches.count == 1 ? matches.first : nil
    }
}
public actor CatalogSearch {
    private let repository: CatalogRepository
    public init(repository: CatalogRepository = CatalogRepository()) { self.repository = repository }
    public func search(sites: [SourceSite], keyword: String, concurrency: Int = 3,
                       verifying item: Video? = nil,
                       onResult: (@MainActor @Sendable (SearchSourceResult) -> Void)? = nil) async throws -> [SearchSourceResult] {
        let keyword = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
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
            guard let summary = result.featureMatch(for: item) else { return empty }
            try Task.checkCancellation()
            let detail = try await repository.detail(summary, site: querySite)
            let verified = SearchSourceResult(site: site, videos: [detail], failure: nil)
            guard verified.featureMatch(for: item) != nil else { return empty }
            guard let choice = detail.firstFeature else {
                return detail.cloudShares.isEmpty ? empty : verified
            }
            if site.type != 4 && !site.hasBiliPlayer && (site.playUrl ?? "").isEmpty && (site.parsers ?? []).isEmpty {
                guard let base = URL(string: site.api), let address = URL(string: choice.episode.address, relativeTo: base),
                      ["http", "https"].contains(address.scheme?.lowercased() ?? "") else { return empty }
            }
            return verified
        } catch { return SearchSourceResult(site: site, videos: [], failure: error.localizedDescription) }
    }
}
