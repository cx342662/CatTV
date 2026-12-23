import Foundation
import CatTVCore

@MainActor
struct MatchDraft {
    private(set) var selection: MediaInformation.Selection
    private(set) var target: TMDBRef?
    private(set) var preview: TMDBItem?
    private(set) var candidate: TMDBItem?
    let counts: [Int: Int]
    let localSeasons: [Int]
    let sourceTitle: String
    private let preferred: Int?
    private let series: Bool

    init(item: Video, info: MediaInformation) {
        selection = info.choice
        sourceTitle = item.name
        let seasons = item.availableSeasons
        localSeasons = seasons
        preferred = item.preferredSeason(available: seasons, recent: nil)
        preview = info.details
        candidate = info.details
        target = info.choice.originalOnly ? nil : info.choice.ref ?? info.details?.id ?? item.automaticTMDB([])
        series = item.suggestedKind != .movie || !seasons.isEmpty
        var totals = [Int: Int]()
        for line in item.lines {
            var perLine = [Int: Int]()
            for episode in line.featureEpisodes {
                if let number = item.seasonNumber(of: episode, in: line) {
                    perLine[number, default: 0] += 1
                }
            }
            for (number, count) in perLine { totals[number] = max(totals[number] ?? 0, count) }
        }
        counts = totals
    }

    var isSeries: Bool { target?.kind == .tv || (target == nil && series) }
    var selected: Int? { selection.season }
    var title: String { preview?.title ?? candidate?.title ?? sourceTitle }
    var seasonTitle: String { selected.map(MediaSeason.caption) ?? "全部季" }
    var poster: URL? { preview?.poster ?? candidate?.poster }
    var options: [Int] {
        var values = Set(localSeasons)
        if let preview { values.formUnion(preview.seasons.map(\.id)) }
        if let selected { values.insert(selected) }
        return values.sorted()
    }

    func subtitle(_ number: Int) -> String {
        if let count = counts[number] { return "本站 \(count) 集" }
        if let season = preview?.seasons.first(where: { $0.id == number }) {
            return season.count > 0 ? "资料 \(season.count) 集" : "TMDB 资料"
        }
        return localSeasons.contains(number) ? "片源标记" : "手动指定"
    }

    var note: String? {
        guard isSeries, let selected else { return nil }
        if localSeasons.isEmpty { return "片源未标季，按所选季匹配资料，保留原选集。" }
        if !localSeasons.contains(selected) { return "本站未提供这一季。可切回「全部季」查看原有选集。" }
        return nil
    }

    mutating func pick(_ reference: TMDBRef, result: TMDBItem? = nil) {
        if reference != target {
            candidate = result
            preview = nil
            if reference.kind == .movie {
                selection.season = nil
                selection.manualSeason = false
            } else if !selection.manualSeason {
                selection.season = preferred
            }
        }
        target = reference
        selection.ref = reference
        selection.originalOnly = false
    }

    mutating func accept(_ item: TMDBItem) {
        guard target == item.id else { return }
        preview = item
        guard item.id.kind == .tv, !selection.manualSeason, selected == nil, localSeasons.isEmpty else { return }
        let regular = item.seasons.filter { $0.id > 0 }
        if regular.count == 1 { selection.season = regular[0].id }
    }

    mutating func chooseSeason(_ number: Int?) {
        if let number, !(0...999).contains(number) { return }
        selection.season = number
        selection.manualSeason = true
    }
}
