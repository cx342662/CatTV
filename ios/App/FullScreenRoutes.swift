import SwiftUI
import CatTVCore

struct FullScreenRoutes: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Binding var episodes: Bool
    let reveal: () -> Void

    var body: some View {
        HStack(spacing: 8) {
            Spacer(minLength: 0)
            if !playback.isLive && playback.playbackLines.count > 1 {
                Menu {
                    ForEach(playback.playbackLines) { line in
                        let same = playback.sameEpisode(on: line)
                        Button {
                            if let same { playback.choose(line: line, episode: same) }
                            else { episodes = true }
                            reveal()
                        } label: {
                            if line.id == playback.activeLineID {
                                Label(line.name, systemImage: "checkmark")
                            } else {
                                Text(line.name + (same == nil ? " · 手动选集" : ""))
                            }
                        }.disabled(line.id == playback.activeLineID)
                    }
                } label: {
                    chip("arrow.triangle.swap", "线路 · " + (playback.currentLineName ?? "选择"))
                }.disabled(playback.resolving).accessibilityIdentifier("expanded-routes")
            }
            if playback.canSwitchKernel {
                Menu {
                    ForEach(PlaybackModel.Kernel.allCases, id: \.self) { value in
                        Button {
                            playback.selectTemporaryKernel(value)
                            reveal()
                        } label: {
                            if playback.kernel == value { Label(value.rawValue, systemImage: "checkmark") }
                            else { Text(value.rawValue) }
                        }
                    }
                } label: {
                    chip("cpu", playback.kernel.rawValue)
                }.accessibilityIdentifier("expanded-kernels").accessibilityLabel("本次播放内核")
            }
        }.padding(.horizontal, 12)
    }

    private func chip(_ icon: String, _ title: String) -> some View {
        HStack(spacing: 6) {
            Image(systemName: icon)
            Text(title).lineLimit(1).truncationMode(.middle)
            Image(systemName: "chevron.down").font(.caption2)
        }.font(.caption.bold()).foregroundStyle(.white)
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(.ultraThinMaterial, in: Capsule())
            .environment(\.colorScheme, .dark)
            .frame(minHeight: 44).contentShape(Rectangle())
    }
}

struct LoadingDisc: View {
    let video: Video
    let site: SourceSite
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @StateObject private var artwork = PosterModel()

    var body: some View {
        Group {
            if let image = artwork.image {
                TimelineView(.animation(minimumInterval: 1.0 / 24, paused: reduceMotion)) { clock in
                    let t = clock.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 5)
                    Image(uiImage: image).resizable().scaledToFill()
                        .frame(width: 70, height: 70).clipShape(Circle())
                        .rotationEffect(.degrees(reduceMotion ? 0 : t * 72))
                        .overlay(Circle().stroke(.white.opacity(0.28), lineWidth: 1))
                        .overlay(Circle().fill(.black).frame(width: 14, height: 14)
                            .overlay(Circle().stroke(.white.opacity(0.5), lineWidth: 1)))
                        .padding(7).background(.black, in: Circle())
                }.accessibilityHidden(true)
            } else {
                ProgressView().tint(.white)
            }
        }.task(id: video.poster) { await artwork.load(address: video.poster, source: site) }
    }
}
