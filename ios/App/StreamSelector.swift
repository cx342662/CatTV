import AVKit
import SwiftUI

struct StreamSelector: View {
    @EnvironmentObject private var playback: PlaybackModel
    var compact = false

    var body: some View {
        let choices = playback.qualityNames
        if choices.count > 1, choices.indices.contains(playback.qualityIndex) {
            Menu {
                ForEach(choices.indices, id: \.self) { index in
                    Button { playback.selectQuality(index) } label: {
                        if index == playback.qualityIndex { Label(choices[index], systemImage: "checkmark") }
                        else { Text(choices[index]) }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    if !compact { Text("清晰度与备用地址") }
                    Text(choices[playback.qualityIndex]).lineLimit(1).minimumScaleFactor(0.75)
                    Image(systemName: "chevron.down").font(.caption2)
                }.frame(minHeight: 44).font(.subheadline)
            }.disabled(playback.resolving).accessibilityLabel("切换清晰度和备用地址")
        }
    }
}

struct StreamInfo: View {
    @EnvironmentObject private var playback: PlaybackModel
    private var description: String {
        var fields = [playback.currentFeature?.site.name, playback.currentLineName, playback.kernel.rawValue].compactMap { $0 }
        if playback.kernel == .system, let item = playback.player.currentItem {
            let size = item.presentationSize
            if size.width > 0 && size.height > 0 && size.width.isFinite && size.height.isFinite {
                fields.append(String(format: "%.0f×%.0f", Double(size.width), Double(size.height)))
            }
            if let bps = item.accessLog()?.events.last?.observedBitrate, bps.isFinite && bps > 0 {
                fields.append(String(format: "%.1f MB/s", bps / 8_000_000))
            }
        }
        return fields.joined(separator: " · ")
    }
    var body: some View {
        TimelineView(.periodic(from: .now, by: 2)) { _ in Text(description) }
    }
}

struct StreamStatus: View {
    @EnvironmentObject private var playback: PlaybackModel

    private var message: String? {
        if playback.resolving { return "解析中" }
        if playback.player.timeControlStatus == .waitingToPlayAtSpecifiedRate {
            let buffer = playback.bufferedSeconds - playback.elapsedSeconds
            return buffer > 0.2 ? String(format: "缓冲中 · 已缓冲 %.1f 秒", buffer) : "缓冲中"
        }
        return playback.waitingForFirstFrame ? "加载中" : nil
    }
    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.5)) { _ in
            if let message {
                VStack(spacing: 10) {
                    if let feature = playback.currentFeature, !feature.video.poster.isEmpty, !playback.isLive,
                       playback.resolving || playback.waitingForFirstFrame {
                        LoadingDisc(video: feature.video, site: feature.site)
                    } else {
                        ProgressView().tint(.white)
                    }
                    Text(message).font(.subheadline.monospacedDigit())
                }.foregroundStyle(.white).padding(16)
                    .background(.black.opacity(0.56), in: RoundedRectangle(cornerRadius: 14))
            }
        }
    }
}
