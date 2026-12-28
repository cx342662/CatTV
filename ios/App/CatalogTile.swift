import SwiftUI
import ImageIO
import CatTVCore

struct ChartCover {
    let address: String
    let source: SourceSite
}

@MainActor
final class PosterModel: ObservableObject {
    @Published private(set) var image: UIImage?
    @Published private(set) var failure: String?
    private var generation = UUID()
    func load(address: String, source: SourceSite?, chartCover: ChartCover? = nil) async {
        generation = UUID()
        let expected = generation
        image = nil; failure = nil
        do {
            let data = try await PosterRepository.shared.data(address: address, site: source)
            let decoded = try await Task.detached(priority: .utility) {
                try Task.checkCancellation()
                let options: [CFString: Any] = [kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceThumbnailMaxPixelSize: 1024, kCGImageSourceCreateThumbnailWithTransform: true, kCGImageSourceShouldCacheImmediately: true]
                guard let source = CGImageSourceCreateWithData(data as CFData, nil), let image = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) else { throw SourceError.invalidConfiguration("海报图片无法解码") }
                return image
            }.value
            try Task.checkCancellation()
            if generation == expected { image = UIImage(cgImage: decoded) }
        } catch is CancellationError {} catch {
            guard generation == expected, !Task.isCancelled else { return }
            if let chartCover, chartCover.address != address {
                await load(address: chartCover.address, source: chartCover.source)
            } else {
                failure = error.localizedDescription
            }
        }
    }
}
struct CatalogTile: View {
    let video: Video
    let source: SourceSite?
    @StateObject private var poster = PosterModel()
    private var requestID: URLRequest? { try? PosterRepository.makeRequest(address: video.poster, site: source) }
    private var displayNote: String? {
        let raw = video.remarks.trimmingCharacters(in: .whitespacesAndNewlines)
        let pattern = #"(?:评分|豆瓣)[:：]?\s*(\d+(?:\.\d+)?)|^(\d+(?:\.\d+)?)\s*分$"#
        let note: String
        if let span = raw.range(of: pattern, options: .regularExpression),
           let number = raw[span].range(of: #"\d+(?:\.\d+)?"#, options: .regularExpression) {
            note = String(raw[number])
        } else { note = raw }
        return note.isEmpty || Double(note) == 0 ? nil : note
    }
    private var isScore: Bool {
        guard let note = displayNote, let value = Double(note) else { return false }
        return value > 0 && value <= 10
    }
    var body: some View {
        NavigationLink { DetailView(summary: video, source: source) } label: {
            VStack(alignment: .leading, spacing: 6) {
                Rectangle().fill(Color.secondary.opacity(0.15))
                    .aspectRatio(2.0 / 3.0, contentMode: .fit)
                    .overlay {
                        GeometryReader { geometry in
                            Group {
                                if let image = poster.image { Image(uiImage: image).resizable().scaledToFill() }
                                else { Image(systemName: poster.failure == nil ? "film" : "exclamationmark.triangle") }
                            }.frame(width: geometry.size.width, height: geometry.size.height).clipped()
                        }
                    }
                    .overlay(alignment: .bottomLeading) {
                        if let note = displayNote, !isScore {
                            Text(note).font(.system(size: 11, weight: .medium)).lineLimit(2)
                                .foregroundStyle(.white).padding(.horizontal, 6).padding(.vertical, 4)
                                .frame(maxWidth: .infinity, alignment: .leading).background(.black.opacity(0.68))
                        }
                    }
                    .overlay(alignment: .topTrailing) {
                        if let note = displayNote, isScore {
                            Text(note).font(.caption.weight(.medium)).foregroundStyle(.white)
                                .padding(.horizontal, 8).padding(.vertical, 2)
                                .background(.black.opacity(0.68), in: Capsule()).padding(5)
                        }
                    }
                    .clipShape(RoundedRectangle(cornerRadius: 16)).contentShape(Rectangle())
                Text(video.name).font(.system(size: 13, weight: .semibold)).lineLimit(2)
                    .frame(maxWidth: .infinity).multilineTextAlignment(.center)
                MediaBadgeRow(text: video.name + " " + video.remarks)
            }.frame(maxWidth: .infinity).contentShape(Rectangle())
        }.buttonStyle(.plain).accessibilityIdentifier("video-\(video.id)")
            .accessibilityValue(poster.image != nil ? "海报已加载" : (poster.failure.map { "海报加载失败：" + $0 } ?? "海报加载中"))
            .task(id: requestID) { await poster.load(address: video.poster, source: source) }
    }
}
