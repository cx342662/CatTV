import CatTVCore
import SwiftUI

enum ProgressClock {
    static var remember: Bool { UserDefaults.standard.object(forKey: "CatTV.rememberProgress") as? Bool ?? true }

    static func label(_ position: Double) -> String {
        let s = position.isFinite ? Int(max(0, min(31_536_000, position))) : 0
        return s >= 3600 ? String(format: "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) :
            String(format: "%02d:%02d", s / 60, s % 60)
    }

    static func save(_ position: Double, for key: String) {
        guard remember, position.isFinite, position > 0 else { return }
        UserDefaults.standard.set(position, forKey: "CatTV.filePosition." + key)
    }

    static func read(_ key: String) -> Double {
        guard remember else { return 0 }
        return UserDefaults.standard.double(forKey: "CatTV.filePosition." + key)
    }
}

struct ResumeFill: View {
    let percent: Int?
    var body: some View {
        GeometryReader { size in
            if let percent {
                Color.white.opacity(0.22)
                    .frame(width: size.size.width * CGFloat(percent) / 100)
            }
        }.clipShape(Capsule()).allowsHitTesting(false)
    }
}

struct ResumeCapsule: View {
    let last: (line: PlaybackLine, episode: Episode, seconds: Double)?
    var percent: Int? = nil
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 9) {
                Image(systemName: "play.fill")
                if let last {
                    VStack(alignment: .leading, spacing: 1) {
                        Text("继续播放 · " + ProgressClock.label(last.seconds) + (percent.map { " · \($0)%" } ?? "")).font(.subheadline.bold()).monospacedDigit()
                        Text(last.episode.name).font(.caption).lineLimit(1).truncationMode(.middle).foregroundStyle(.secondary)
                    }
                } else { Text("立即播放").font(.headline) }
            }.lineLimit(1).minimumScaleFactor(0.76)
                .padding(.horizontal, 16).frame(minHeight: last == nil ? 44 : 52)
                .background { ResumeFill(percent: percent) }
                .background { CatGlassSurface(shape: Capsule()) }
                .contentShape(Capsule())
        }.buttonStyle(.plain)
    }
}
