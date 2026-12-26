import SwiftUI
import CatTVCore

struct EpisodeProgress: Codable {
    let addressID: String
    let seconds: Double
    var duration: Double? = nil
}

struct LibraryEntry: Codable, Identifiable {
    var episodes: [EpisodeProgress]?
    let source: SourceSite
    let video: Video
    var episodeAddress: String?
    var position: Double
    var updatedAt: Date
    var id: String { LibraryIdentity.video(source: source, videoID: video.id) }
}
@MainActor
final class UserLibrary: ObservableObject {
    @Published private(set) var history: [LibraryEntry] = []
    @Published private(set) var following: [LibraryEntry] = []
    @Published private(set) var favorites: [LibraryEntry] = []
    @Published var failure: String?
    private let file: URL
    private struct Snapshot: Codable { var history: [LibraryEntry]; var following: [LibraryEntry]; var favorites: [LibraryEntry]? }
    init(file: URL = URL.applicationSupportDirectory.appendingPathComponent("CatTV/library.json")) {
        self.file = file
        do {
            if FileManager.default.fileExists(atPath: file.path) {
                let snapshot = try JSONDecoder().decode(Snapshot.self, from: Data(contentsOf: file))
                history = snapshot.history
                following = snapshot.following
                favorites = snapshot.favorites ?? []
            }
        } catch { failure = "记录读取失败：\(error.localizedDescription)" }
    }
    func isFavorite(source: SourceSite, video: Video) -> Bool {
        favorites.contains { $0.id == LibraryIdentity.video(source: source, videoID: video.id) }
    }
    func toggleFavorite(source: SourceSite, video: Video) {
        let entry = LibraryEntry(source: source, video: video, position: 0, updatedAt: Date())
        if isFavorite(source: source, video: video) { favorites.removeAll { $0.id == entry.id } }
        else { favorites.insert(entry, at: 0) }
        save()
    }
    func isFollowing(source: SourceSite, video: Video) -> Bool {
        let id = LibraryIdentity.video(source: source, videoID: video.id)
        return following.contains { $0.id == id }
    }
    func toggleFollowing(source: SourceSite, video: Video) {
        let entry = LibraryEntry(source: source, video: video, position: 0, updatedAt: Date())
        if following.contains(where: { $0.id == entry.id }) { following.removeAll { $0.id == entry.id } }
        else { following.insert(entry, at: 0) }
        save()
    }
    func record(source: SourceSite, video: Video, episode: Episode, position: Double, duration: Double? = nil) {
        guard ProgressClock.remember, position.isFinite, position >= 0 else { return }
        var entry = LibraryEntry(source: source, video: video, episodeAddress: episode.address, position: position, updatedAt: Date())
        let previous = history.first { $0.id == entry.id }
        var saved = previous?.episodes ?? []
        if saved.isEmpty, let previous, let address = previous.episodeAddress, previous.position > 0 {
            saved = [EpisodeProgress(addressID: PrivateSettings.key([address]), seconds: previous.position)]
        }
        let key = PrivateSettings.key([episode.address])
        let previousDuration = saved.first { $0.addressID == key }?.duration
        let total = duration.flatMap { $0.isFinite && $0 > 0 ? $0 : nil } ?? previousDuration
        saved.removeAll { $0.addressID == key }
        saved.insert(EpisodeProgress(addressID: key, seconds: position, duration: total), at: 0)
        entry.episodes = Array(saved.prefix(500))
        history.removeAll { $0.id == entry.id }
        history.insert(entry, at: 0)
        save()
    }
    func percent(source: SourceSite, video: Video, episode: Episode) -> Int? {
        let id = LibraryIdentity.video(source: source, videoID: video.id)
        let key = PrivateSettings.key([episode.address])
        guard ProgressClock.remember,
              let value = history.first(where: { $0.id == id })?.episodes?.first(where: { $0.addressID == key }),
              let duration = value.duration, duration.isFinite, duration > 0, value.seconds.isFinite, value.seconds > 0 else { return nil }
        return Int(min(value.seconds / duration, 1) * 100)
    }

    func resumePosition(source: SourceSite, video: Video, episode: Episode) -> Double {
        guard ProgressClock.remember else { return 0 }
        let id = LibraryIdentity.video(source: source, videoID: video.id)
        guard let entry = history.first(where: { $0.id == id }) else { return 0 }
        if entry.episodeAddress == episode.address { return entry.position }
        let key = PrivateSettings.key([episode.address])
        return entry.episodes?.first { $0.addressID == key }?.seconds ?? 0
    }

    func lastViewed(source: SourceSite, video: Video, lines: [PlaybackLine]) -> (line: PlaybackLine, episode: Episode, seconds: Double)? {
        let id = LibraryIdentity.video(source: source, videoID: video.id)
        guard ProgressClock.remember, let entry = history.first(where: { $0.id == id }) else { return nil }
        if let address = entry.episodeAddress, entry.position > 0 {
            for line in lines {
                if let value = line.featureEpisodes.first(where: { $0.address == address }) { return (line, value, entry.position) }
            }
        }
        guard let records = entry.episodes, !records.isEmpty else { return nil }
        var lookup = [String: (PlaybackLine, Episode)]()
        for line in lines {
            for episode in line.featureEpisodes { lookup[PrivateSettings.key([episode.address])] = (line, episode) }
        }
        for record in records where record.seconds > 0 {
            if let item = lookup[record.addressID] { return (item.0, item.1, record.seconds) }
        }
        return nil
    }
    func removeHistory(at offsets: IndexSet) { history.remove(atOffsets: offsets); save() }
    private func save() {
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(Snapshot(history: history, following: following, favorites: favorites))
            try data.write(to: file, options: .atomic)
        } catch { failure = "记录保存失败：\(error.localizedDescription)" }
    }
}
