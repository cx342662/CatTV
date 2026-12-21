import Foundation

public struct SearchSourceResult: Identifiable, Sendable {
    public let site: SourceSite
    public let videos: [Video]
    public let failure: String?
    public var id: String { site.key }

    public func featureMatch(for item: Video) -> Video? {
        func normalized(_ value: String) -> String {
            HTMLSummary.plainText(value).folding(options: [.caseInsensitive, .widthInsensitive], locale: Locale(identifier: "zh_CN"))
                .filter { !$0.isWhitespace }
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
            let episodes = result.lines.flatMap(\.episodes)
            return episodes.isEmpty || episodes.contains(where: { !$0.name.contains("预告") })
        }
        if let target = year(item.year), let exact = matches.first(where: { year($0.year) == target }) { return exact }
        return matches.count == 1 ? matches.first : nil
    }
}
public actor CatalogSearch {
    private let repository: CatalogRepository
    public init(repository: CatalogRepository = CatalogRepository()) { self.repository = repository }
    public func search(sites: [SourceSite], keyword: String, concurrency: Int = 3,
                       onResult: (@MainActor @Sendable (SearchSourceResult) -> Void)? = nil) async throws -> [SearchSourceResult] {
        let keyword = keyword.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !keyword.isEmpty else { return [] }
        let sources = sites.filter(\.permitsSearch)
        let repository = repository
        let limit = min(max(1, concurrency), sources.count)
        let results = await withTaskGroup(of: SearchSourceResult.self, returning: [SearchSourceResult].self) { group in
            for site in sources.prefix(limit) {
                group.addTask { await Self.fetch(site: site, keyword: keyword, repository: repository) }
            }
            var next = limit
            var results: [SearchSourceResult] = []
            for await result in group {
                if Task.isCancelled { group.cancelAll(); break }
                results.append(result)
                if let onResult { await onResult(result) }
                if next < sources.count {
                    let site = sources[next]; next += 1
                    group.addTask { await Self.fetch(site: site, keyword: keyword, repository: repository) }
                }
            }
            return results
        }
        try Task.checkCancellation()
        return sources.compactMap { site in results.first { $0.id == site.key } }
    }
    private static func fetch(site: SourceSite, keyword: String, repository: CatalogRepository) async -> SearchSourceResult {
        do {
            let response = try await repository.request(site: site, query: CatalogQuery(search: keyword))
            return SearchSourceResult(site: site, videos: response.videos, failure: nil)
        } catch { return SearchSourceResult(site: site, videos: [], failure: error.localizedDescription) }
    }
}
