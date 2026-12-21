import SwiftUI
import CatTVCore
import AVFoundation
import UniformTypeIdentifiers

struct CommentDisplay: View {
    @EnvironmentObject private var playback: PlaybackModel
    @AppStorage("CatTV.comments.visible") private var visible = true
    @AppStorage("CatTV.comments.opacity") private var opacity = 0.9
    @AppStorage("CatTV.comments.size") private var size = 18.0
    @AppStorage("CatTV.comments.duration") private var duration = 7.0
    @AppStorage("CatTV.comments.area") private var area = 0.5

    var body: some View {
        if visible && !playback.comments.isEmpty {
            TimelineView(.animation(minimumInterval: 1.0 / 30, paused: !playback.isPlaying)) { _ in
                let time = playback.currentSeconds - playback.commentOffset
                Canvas { context, bounds in
                    guard time.isFinite, duration > 0 else { return }
                    let events = playback.comments
                    let rows = max(1, Int(Double(bounds.height) * area / (size + 5)))
                    var used = Set<Int>()
                    for index in TimedComment.visible(events, at: time, duration: duration).reversed() {
                        let entry = events[index]
                        let lane = index % rows
                        guard used.insert(lane).inserted else { continue }
                        let color = Color(red: Double(entry.color >> 16) / 255, green: Double(entry.color >> 8 & 255) / 255, blue: Double(entry.color & 255) / 255)
                        let text = context.resolve(Text(entry.text).font(.system(size: size, weight: .semibold)).foregroundColor(color))
                        let width = Double(text.measure(in: CGSize(width: 10000, height: size + 5)).width)
                        let screenWidth = Double(bounds.width)
                        let fraction = (time - entry.time) / duration
                        let x: Double
                        switch entry.mode {
                        case 4, 5: x = (screenWidth - width) / 2
                        case 6: x = fraction * (screenWidth + width) - width
                        default: x = screenWidth - fraction * (screenWidth + width)
                        }
                        let offset = Double(lane) * (size + 5) + 3
                        let y = entry.mode == 4 ? Double(bounds.height) - offset - size - 4 : offset
                        var layer = context
                        layer.addFilter(.shadow(color: .black, radius: 1, x: 1, y: 1))
                        layer.draw(text, at: CGPoint(x: x, y: y), anchor: .topLeading)
                    }
                }
            }.opacity(opacity).clipped().allowsHitTesting(false).accessibilityHidden(true)
        }
    }
}

struct CommentSettings: View {
    @EnvironmentObject private var playback: PlaybackModel
    @AppStorage("CatTV.comments.visible") private var visible = true
    @AppStorage("CatTV.comments.opacity") private var opacity = 0.9
    @AppStorage("CatTV.comments.size") private var size = 18.0
    @AppStorage("CatTV.comments.duration") private var duration = 7.0
    @AppStorage("CatTV.comments.area") private var area = 0.5
    @State private var importing = false
    @State private var errorText: String?
    var body: some View {
        Form {
            Section("弹幕来源") {
                Button("导入 XML / JSON 文件") { importing = true }
                RemoteTextLoader(comments: true)
                if !playback.comments.isEmpty {
                    Text("已加载 \(playback.comments.count) 条弹幕").accessibilityIdentifier("comment-count")
                    Button("清空弹幕") { playback.resetComments() }
                }
            }
            Section("显示设置") {
                Toggle("显示弹幕", isOn: $visible)
                Text("不透明度 \(Int(opacity * 100))%")
                Slider(value: $opacity, in: 0.1...1, step: 0.05)
                Text("字号 \(Int(size))")
                Slider(value: $size, in: 12...32, step: 1)
                Text("显示区域 \(Int(area * 100))%")
                Slider(value: $area, in: 0.25...1, step: 0.25)
                Text("显示时长 \(Int(duration)) 秒")
                Slider(value: $duration, in: 3...15, step: 1)
                Text(String(format: "弹幕延后 %.1f 秒", playback.commentOffset))
                Slider(value: $playback.commentOffset, in: -30...30, step: 0.1)
                Button("重置时间偏移") { playback.commentOffset = 0 }
            }
        }.navigationTitle("弹幕").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $importing, allowedContentTypes: [.xml, .json, .data]) { result in
            Task {
                do { try await playback.loadText(try result.get(), comments: true, local: true) }
                catch { errorText = error.localizedDescription }
            }
        }.alert("导入弹幕失败", isPresented: Binding(get: { errorText != nil }, set: { if !$0 { errorText = nil } })) {
            Button("确定") { errorText = nil }
        } message: { Text(errorText ?? "") }
    }
}

struct RemoteTextLoader: View {
    @EnvironmentObject private var playback: PlaybackModel
    let comments: Bool
    @State private var address = ""
    @State private var loading = false
    @State private var message: String?
    var body: some View {
        TextField(comments ? "弹幕地址" : "网络字幕地址", text: $address)
            .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
        if comments { Text("支持 XML、JSON 直链。地址中的 {name} 和 {episode} 会替换为片名和集名并发送给该服务。").font(.caption).foregroundStyle(.secondary) }
        Button(comments ? "加载弹幕" : "加载网络字幕") {
            loading = true
            message = nil
            Task {
                defer { loading = false }
                do {
                    let url = try TimedComment.address(address, name: playback.title, episode: playback.episodeName)
                    try await playback.loadText(url, comments: comments, local: false)
                } catch { message = error.localizedDescription }
            }
        }.disabled(loading || address.isEmpty)
        if loading { ProgressView() }
        if let message { Text(message).foregroundStyle(.red) }
    }
}
