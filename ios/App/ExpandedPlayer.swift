import SwiftUI
import AVKit
import CatTVCore

struct ExpandedPlayer: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @State private var controls = true
    @AppStorage("CatTV.keepPlayerControls") private var keepControls = false
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @GestureState private var holding = false
    @State private var locked = false
    @State private var settings: MediaTracksView.Panel?
    @State private var episodes = false
    @State private var timerPanel = false
    @State private var preview: Double?
    @State private var dragOrigin: Double?
    @State private var direction: PlayerDrag?
    @State private var level: Double?
    @State private var originalBrightness: CGFloat?
    @Environment(\.scenePhase) private var scenePhase
    @State private var interaction = UUID()

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            PlaybackSurface(inlineControls: false)
                .ignoresSafeArea().allowsHitTesting(false)
            CommentDisplay()
            GeometryReader { geometry in
                Color.clear.contentShape(Rectangle())
                    .onTapGesture(count: 2) {
                        if !locked { playback.toggle(); reveal() }
                    }
                    .onTapGesture { if controls { controls = false } else { reveal() } }
                    .gesture(playerGesture(size: geometry.size))
                    .simultaneousGesture(LongPressGesture(minimumDuration: 0.45, maximumDistance: 12)
                        .sequenced(before: DragGesture(minimumDistance: 0))
                        .updating($holding) { phase, state, _ in
                            if case .second(true, _) = phase { state = true }
                        })
            }
            if holding && !locked && playback.isPlaying {
                Text(String(format: "%g×", Double(max(2, playback.selectedSpeed))))
                    .padding().background(.black.opacity(0.65), in: Capsule())
            }
            if playback.resolving { ProgressView().tint(.white) }
            if let failure = playback.failure {
                Text(failure).lineLimit(3).padding().background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
                    .environment(\.colorScheme, .dark).allowsHitTesting(false)
            }
            if let level, let direction {
                Label((direction == .brightness ? "亮度 " : "播放音量 ") + "\(Int((level * 100).rounded()))%",
                      systemImage: direction == .brightness ? "sun.max.fill" : (level == 0 ? "speaker.slash.fill" : "speaker.wave.2.fill"))
                    .monospacedDigit().padding().background(.ultraThinMaterial, in: Capsule())
                    .environment(\.colorScheme, .dark).allowsHitTesting(false)
            }
            if let preview {
                Text(clock(preview)).monospacedDigit().padding().background(.black.opacity(0.65), in: Capsule())
            }
            if controls {
                if locked {
                    Button { locked = false; reveal() } label: { Image(systemName: "lock.fill").padding() }
                        .accessibilityLabel("解锁").frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    bars
                }
            }
        }
        .foregroundStyle(.white).buttonStyle(.plain)
        .statusBarHidden(!controls)
        .sheet(item: $settings) { panel in MediaTracksView(panel: panel).foregroundStyle(.primary) }
        .sheet(isPresented: $episodes) { EpisodeChooser().foregroundStyle(.primary) }
        .sheet(isPresented: $timerPanel) {
            TimerPanel().foregroundStyle(.primary).buttonStyle(.automatic)
                .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
        }
        .onChange(of: holding) { active in
            playback.setTemporarySpeed(active && !locked)
        }
        .onDisappear { playback.setTemporarySpeed(false); resetDisplay() }
        .onChange(of: scenePhase) { if $0 != .active { resetDisplay() } }
        .onChange(of: playback.activeLineID) { if $0 == nil { dismiss() } }
        .onChange(of: playback.isPlaying) { _ in reveal() }
        .onChange(of: episodes) { _ in reveal() }
        .onChange(of: timerPanel) { _ in reveal() }
        .onChange(of: settings) { _ in reveal() }
        .onChange(of: keepControls) { _ in reveal() }
        .onChange(of: voiceOver) { _ in reveal() }
        .task(id: interaction) {
            guard !keepControls, !voiceOver, playback.isPlaying, !episodes, !timerPanel, settings == nil else { return }
            do { try await Task.sleep(nanoseconds: 4_000_000_000) } catch { return }
            if preview == nil { controls = false }
        }
    }

    private func reveal() { controls = true; interaction = UUID() }

    private func resetDisplay() {
        if let originalBrightness { UIScreen.main.brightness = originalBrightness }
        originalBrightness = nil
        clearDrag()
    }

    private func clearDrag() {
        direction = nil
        level = nil
        dragOrigin = nil
        preview = nil
    }

    private func playerGesture(size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 16)
            .onChanged { gesture in
                guard !locked, !holding, scenePhase == .active else { return }
                let mode = direction ?? PlayerDrag(startX: gesture.startLocation.x, width: size.width,
                                                    dx: gesture.translation.width, dy: gesture.translation.height)
                direction = mode
                if mode != .seek {
                    let origin = dragOrigin ?? (mode == .brightness ? Double(UIScreen.main.brightness) : Double(playback.volume))
                    dragOrigin = origin
                    let value = mode.level(initial: origin, dy: gesture.translation.height, height: size.height)
                    level = value
                    if mode == .brightness {
                        if originalBrightness == nil { originalBrightness = UIScreen.main.brightness }
                        UIScreen.main.brightness = CGFloat(value)
                    } else { playback.volume = Float(value) }
                    return
                }
                guard playback.durationSeconds > 0 else { return }
                let origin = dragOrigin ?? playback.elapsedSeconds
                dragOrigin = origin
                let delta = Double(gesture.translation.width / max(1, size.width)) * min(180, playback.durationSeconds)
                preview = min(playback.durationSeconds, max(0, origin + delta))
            }
            .onEnded { _ in
                if let preview { playback.seek(seconds: preview); reveal() }
                clearDrag()
            }
    }

    private var bars: some View {
        VStack(spacing: 0) {
            HStack {
                icon("chevron.left", "退出全屏") { dismiss() }
                icon("xmark.circle", "关闭播放") { playback.stop(); dismiss() }
                Text(playback.title + "  " + playback.episodeName).lineLimit(1)
                    .accessibilityIdentifier("expanded-title")
                Spacer()
                icon(playback.stopDeadline == nil ? "timer" : "timer.circle.fill",
                     playback.stopDeadline == nil ? "定时退出" : "定时已开启") { timerPanel = true }
                    .accessibilityIdentifier("expanded-timer")
                icon("player_ic_menu_subtitle", "字幕") { settings = .subtitles }
                icon("player_ic_menu_audio", "音轨") { settings = .audio }
                icon("lock.open", "锁定") { locked = true }
            }.padding(.horizontal, 8).background(.black.opacity(0.45))
            Spacer()
            VStack(spacing: 2) {
                HStack {
                    Text(clock(preview ?? playback.elapsedSeconds))
                    Slider(value: Binding(get: { preview ?? min(playback.elapsedSeconds, playback.durationSeconds) },
                                          set: { preview = $0 }),
                           in: 0...max(1, playback.durationSeconds)) { editing in
                        if !editing, let preview {
                            playback.seek(seconds: preview)
                            self.preview = nil
                            reveal()
                        }
                    }.disabled(playback.durationSeconds <= 0).accessibilityLabel("播放进度")
                    Text(clock(playback.durationSeconds))
                }.font(.caption.monospacedDigit()).padding(.horizontal, 12)
                HStack(spacing: 0) {
                    icon("player_ic_replay_10", "快退十秒") { playback.seek(seconds: playback.elapsedSeconds - 10) }
                    icon(playback.isPlaying ? "player_ic_pause" : "player_ic_play", playback.isPlaying ? "暂停" : "播放") { playback.toggle() }
                    icon("player_ic_forward_10", "快进十秒") { playback.seek(seconds: playback.elapsedSeconds + 10) }
                    icon("player_ic_prev", "上一集") { playback.advance(-1) }
                        .accessibilityIdentifier("expanded-previous")
                        .disabled(!playback.hasAdjacent(-1))
                    icon("player_ic_next", "下一集") { playback.advance(1) }
                        .accessibilityIdentifier("expanded-next")
                        .disabled(!playback.hasAdjacent(1))
                    Spacer(minLength: 0)
                    icon("player_ic_menu_episodes", "全屏选集") { episodes = true }
                    Menu {
                        ForEach(PlaybackModel.speeds, id: \.self) { rate in
                            Button(String(format: "%g×", Double(rate))) { playback.selectSpeed(rate); reveal() }
                        }
                    } label: {
                        Image("player_ic_speed").resizable().scaledToFit().frame(width: 24, height: 24)
                            .frame(maxWidth: 44, minHeight: 44)
                            .accessibilityLabel("播放倍速")
                            .accessibilityValue(String(format: "%g×", Double(playback.selectedSpeed)))
                    }
                    icon("player_ic_params", "播放参数") { settings = .all }
                }
            }.padding(.vertical, 6).background(.black.opacity(0.55))
        }
    }

    private func icon(_ symbol: String, _ label: String, action: @escaping () -> Void) -> some View {
        Button { reveal(); action() } label: {
            if symbol.hasPrefix("player_ic_") {
                Image(symbol).resizable().scaledToFit().frame(width: 26, height: 26)
                    .frame(minWidth: 32, maxWidth: 44, minHeight: 44).contentShape(Rectangle())
            } else {
                Image(systemName: symbol).frame(width: 44, height: 44).contentShape(Rectangle())
            }
        }.accessibilityLabel(label)
    }

    private func clock(_ value: Double) -> String {
        let seconds = Int(max(0, value))
        return String(format: "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
    }
}

private struct EpisodeChooser: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @State private var selected: Int?
    var body: some View {
        NavigationStack {
            let lines = playback.playbackLines
            let current = selected ?? playback.activeLineID
            ScrollView {
                if !playback.parserChoices.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack {
                            Button("自动解析") { playback.switchParser(nil); dismiss() }
                                .buttonStyle(CatalogChipStyle(selected: playback.selectedParser == nil))
                            ForEach(playback.parserChoices) { parser in
                                Button(parser.name) { playback.switchParser(parser); dismiss() }
                                    .buttonStyle(CatalogChipStyle(selected: playback.selectedParser == parser))
                            }
                        }
                    }.disabled(playback.resolving)
                }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(lines) { line in
                            Button(line.name) { selected = line.id }
                                .buttonStyle(CatalogChipStyle(selected: current == line.id))
                                .accessibilityIdentifier("expanded-line-\(line.id)")
                        }
                    }
                }
                if let line = lines.first(where: { $0.id == current }) {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 85))]) {
                        ForEach(line.episodes) { episode in
                            Button(episode.name) {
                                playback.choose(line: line, episode: episode)
                                dismiss()
                            }.buttonStyle(CatalogChipStyle(selected: playback.activeLineID == line.id && playback.activeEpisodeID == episode.id))
                                .accessibilityIdentifier("expanded-episode-\(episode.id)")
                        }
                    }
                }
            }.padding().navigationTitle("选集").navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("关闭") { dismiss() } }
        }
    }
}
