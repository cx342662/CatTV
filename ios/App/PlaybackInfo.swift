import SwiftUI
import AVFoundation

struct PlaybackInfo: View {
    @EnvironmentObject private var playback: PlaybackModel
    @AppStorage("CatTV.forwardBuffer") private var forward = 0.0
    var body: some View {
        Form {
            if !playback.isLive && playback.kernel == .system {
                Picker("优先向前缓冲", selection: $forward) {
                    Text("系统自动").tag(0.0)
                    ForEach([5, 15, 30, 60, 120], id: \.self) { Text("\($0) 秒").tag(Double($0)) }
                }.onChange(of: forward) { playback.player.currentItem?.preferredForwardBufferDuration = $0 }
            }
            Section("当前播放") {
                KernelPicker()
                LabeledContent("倍速", value: String(format: "%g×", Double(playback.currentRate)))
                if let item = playback.player.currentItem {
                    let size = item.presentationSize
                    if size.width > 0 && size.height > 0 {
                        LabeledContent("分辨率", value: "\(Int(size.width)) × \(Int(size.height))")
                    }
                    let now = item.currentTime().seconds
                    if let range = item.loadedTimeRanges.map({ $0.timeRangeValue }).first(where: { $0.start.seconds <= now && $0.end.seconds > now }) {
                        LabeledContent("已缓冲", value: String(format: "%.1f 秒", range.end.seconds - now))
                    }
                    if let event = item.accessLog()?.events.last {
                        if event.observedBitrate > 0 { LabeledContent("实测传输速率", value: String(format: "%.2f Mbps", event.observedBitrate / 1000000)) }
                        if event.indicatedBitrate > 0 { LabeledContent("标称码率", value: String(format: "%.2f Mbps", event.indicatedBitrate / 1000000)) }
                        if event.numberOfDroppedVideoFrames >= 0 { LabeledContent("丢帧", value: String(event.numberOfDroppedVideoFrames)) }
                        if event.numberOfStalls >= 0 { LabeledContent("卡顿次数", value: String(event.numberOfStalls)) }
                    }
                }
            }
        }.navigationTitle("播放信息").navigationBarTitleDisplayMode(.inline)
    }
}
