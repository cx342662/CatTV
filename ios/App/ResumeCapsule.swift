import CatTVCore
import SwiftUI

enum ProgressClock {
    static func label(_ position: Double) -> String {
        let s = position.isFinite ? Int(max(0, min(31_536_000, position))) : 0
        return s >= 3600 ? String(format: "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) :
            String(format: "%02d:%02d", s / 60, s % 60)
    }

    static func save(_ position: Double, for key: String) {
        guard position.isFinite, position > 0 else { return }
        UserDefaults.standard.set(position, forKey: "CatTV.filePosition." + key)
    }

    static func read(_ key: String) -> Double {
        UserDefaults.standard.double(forKey: "CatTV.filePosition." + key)
    }
}

struct ResumeCapsule: View {
    let last: (line: PlaybackLine, episode: Episode, seconds: Double)?
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 9) {
                Image(systemName: "play.fill")
                if let last {
                    VStack(alignment: .leading, spacing: 1) {
                        Text("继续播放 · " + ProgressClock.label(last.seconds)).font(.subheadline.bold()).monospacedDigit()
                        Text(last.episode.name).font(.caption).lineLimit(1).truncationMode(.middle).foregroundStyle(.secondary)
                    }
                } else { Text("播放").font(.headline) }
            }.lineLimit(1).minimumScaleFactor(0.76)
                .padding(.horizontal, 16).frame(minHeight: last == nil ? 44 : 52)
                .background { CatGlassSurface(shape: Capsule()) }
                .contentShape(Capsule())
        }.buttonStyle(.plain)
    }
}
