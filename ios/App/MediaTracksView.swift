import SwiftUI
import AVFoundation

@MainActor
final class MediaTracksModel: ObservableObject {
    @Published private(set) var audio: [AVMediaSelectionOption] = []
    @Published private(set) var subtitles: [AVMediaSelectionOption] = []
    @Published private(set) var loading = false
    @Published private(set) var failure: String?
    @Published private(set) var revision = 0
    private var item: AVPlayerItem?
    private var audioGroup: AVMediaSelectionGroup?
    private var subtitleGroup: AVMediaSelectionGroup?
    func load(_ item: AVPlayerItem?) async {
        self.item = item
        audio = []; subtitles = []; audioGroup = nil; subtitleGroup = nil; failure = nil
        guard let item else { failure = "请先开始播放"; return }
        loading = true
        defer { loading = false }
        do {
            let audible = try await item.asset.loadMediaSelectionGroup(for: .audible)
            let legible = try await item.asset.loadMediaSelectionGroup(for: .legible)
            try Task.checkCancellation()
            guard self.item === item else { return }
            audioGroup = audible; subtitleGroup = legible
            audio = audible?.options ?? []; subtitles = legible?.options ?? []
        } catch is CancellationError {} catch { failure = error.localizedDescription }
    }
    func selected(_ option: AVMediaSelectionOption, subtitle: Bool) -> Bool {
        guard let group = subtitle ? subtitleGroup : audioGroup else { return false }
        return item?.currentMediaSelection.selectedMediaOption(in: group) === option
    }
    func select(_ option: AVMediaSelectionOption, subtitle: Bool) {
        guard let group = subtitle ? subtitleGroup : audioGroup, group.options.contains(where: { $0 === option }) else { return }
        item?.select(option, in: group); revision += 1
    }
    func automatic(subtitle: Bool) {
        guard let group = subtitle ? subtitleGroup : audioGroup else { return }
        item?.selectMediaOptionAutomatically(in: group); revision += 1
    }
    var canDisableSubtitles: Bool { subtitleGroup?.allowsEmptySelection == true }
    func disableSubtitles() {
        guard let group = subtitleGroup, group.allowsEmptySelection else { return }
        item?.select(nil, in: group); revision += 1
    }
}
struct MediaTracksView: View {
    enum Panel: String, Identifiable {
        case all = "播放设置"
        case subtitles = "字幕"
        case audio = "音轨"
        var id: String { rawValue }
    }
    var panel: Panel = .all
    @AppStorage("CatTV.keepPlayerControls") private var keepControls = false
    @EnvironmentObject var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = MediaTracksModel()
    var body: some View {
        NavigationStack {
            List {
                if model.loading { ProgressView("正在读取媒体轨道") }
                if let failure = model.failure { Text(failure).foregroundStyle(.secondary) }
                if panel == .all {
                    KernelPicker()
                    if !playback.isLive {
                        Picker("画面比例", selection: Binding(get: { playback.screenScale }, set: playback.selectScale)) {
                            ForEach(PlaybackModel.ScreenScale.allCases, id: \.self) { mode in
                                Text(mode.rawValue).tag(mode)
                            }
                        }
                        Picker("播放倍速", selection: Binding(get: { playback.selectedSpeed }, set: playback.selectSpeed)) {
                            ForEach(PlaybackModel.speeds, id: \.self) { speed in
                                Text(String(format: "%g×", Double(speed))).tag(speed)
                            }
                        }
                    }
                    PlaybackSkipView()
                    Toggle("保持显示全屏播放控件", isOn: $keepControls)
                    NavigationLink("弹幕") { CommentSettings() }.accessibilityIdentifier("comment-settings")
                    NavigationLink("播放信息与缓冲") { PlaybackInfo() }
                    NavigationLink("播放与手势") { PlayerPreferences() }
                    NavigationLink("播放诊断") { PlaybackDiagnostics() }
                }
                if panel != .audio {
                    ExternalSubtitleSettings()
                }
                if playback.kernel != .system {
                    Text("系统画中画、AirPlay 视频和手动选择内嵌音轨或字幕请使用 AVPlayer。").foregroundStyle(.secondary)
                    if panel != .all { KernelPicker() }
                }
                if panel != .subtitles && playback.kernel == .system {
                    Section("音轨") {
                        if model.audio.isEmpty && !model.loading { Text("当前媒体没有可选音轨").foregroundStyle(.secondary) }
                        if !model.audio.isEmpty { Button("自动选择音轨") { model.automatic(subtitle: false) } }
                        ForEach(model.audio.indices, id: \.self) { index in
                            option(model.audio[index], subtitle: false)
                        }
                    }
                }
                if panel != .audio && playback.kernel == .system {
                    Section("内嵌字幕") {
                        if model.subtitles.isEmpty && !model.loading { Text("当前媒体没有可选内嵌字幕").foregroundStyle(.secondary) }
                        if !model.subtitles.isEmpty { Button("自动选择字幕") { model.automatic(subtitle: true) } }
                        if model.canDisableSubtitles { Button("关闭字幕") { model.disableSubtitles() } }
                        ForEach(model.subtitles.indices, id: \.self) { index in
                            option(model.subtitles[index], subtitle: true)
                        }
                    }
                }
            }.navigationTitle(panel.rawValue).navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("关闭") { dismiss() } } }
                .task(id: playback.player.currentItem.map(ObjectIdentifier.init)) { await model.load(playback.player.currentItem) }
        }
    }
    private func option(_ option: AVMediaSelectionOption, subtitle: Bool) -> some View {
        Button { model.select(option, subtitle: subtitle) } label: {
            HStack {
                Text(option.displayName)
                Spacer()
                if model.selected(option, subtitle: subtitle) { Image(systemName: "checkmark") }
            }
        }
    }
}
