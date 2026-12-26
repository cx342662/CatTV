import SwiftUI
import AVKit
import CatTVCore

struct ExpandedPlayer: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @AppStorage("CatTV.cornerTitle") private var cornerTitle = false
    @AppStorage("CatTV.showStreamInfo") private var showStreamInfo = true
    @State private var controls = true
    @StateObject private var picture = FullScreenPicture()
    @State private var pullingToWindow = false
    @State private var windowReady = false
    @AppStorage("CatTV.keepPlayerControls") private var keepControls = false
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    @AppStorage("CatTV.swipeEpisodes") private var swipe = true
    @AppStorage("CatTV.mirrorControls") private var mirror = false
    @AppStorage("CatTV.rememberBrightness") private var rememberBrightness = true
    @AppStorage("CatTV.miniProgress") private var showMini = true
    @AppStorage("CatTV.doubleTapSeek") private var quickSeek = false
    @State private var episodeStep = 0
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
            if playback.kernel == .system {
                FullScreenVideo(playback: playback, picture: picture)
                    .ignoresSafeArea().allowsHitTesting(false)
                if !playback.subtitleCues.isEmpty { FullScreenCaption() }
            } else {
                PlaybackSurface(inlineControls: false).ignoresSafeArea().allowsHitTesting(false)
            }
            CommentDisplay()
            GeometryReader { geometry in
                Color.clear.contentShape(Rectangle())
                    .onTapGesture(count: 2) { point in
                        guard !locked else { return }
                        let fraction = point.x / max(1, geometry.size.width)
                        if quickSeek && !playback.isLive && (fraction < 0.33 || fraction > 0.67) {
                            playback.seek(seconds: playback.elapsedSeconds + (fraction < 0.33 ? -10 : 10))
                        } else { playback.toggle() }
                        reveal()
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
                Text(String(format: "%g×", Double(playback.temporarySpeed)))
                    .padding().background(.black.opacity(0.65), in: Capsule())
            }
            if let notice = playback.recoveryNotice {
                HStack {
                    ProgressView().tint(.white)
                    Text(notice).lineLimit(2)
                }.padding().background(.ultraThinMaterial, in: Capsule())
                    .environment(\.colorScheme, .dark).allowsHitTesting(false)
            } else if playback.retryMessage == nil && playback.failure == nil {
                StreamStatus().allowsHitTesting(false)
            }
            if pullingToWindow {
                Label(windowReady ? "松手进入小窗播放" : "继续下拉进入小窗", systemImage: "pip.enter")
                    .padding().background(.ultraThinMaterial, in: Capsule())
                    .environment(\.colorScheme, .dark).allowsHitTesting(false)
            }
            if episodeStep != 0 {
                let available = playback.hasAdjacent(episodeStep)
                Label(available ? (episodeStep > 0 ? "松开切换下一集" : "松开切换上一集") :
                      (episodeStep > 0 ? "已是最后一集" : "已是第一集"),
                      systemImage: episodeStep > 0 ? "forward.end.fill" : "backward.end.fill")
                    .padding().background(.ultraThinMaterial, in: Capsule())
                    .environment(\.colorScheme, .dark).allowsHitTesting(false)
            }
            if !controls && cornerTitle && !playback.title.isEmpty {
                VStack {
                    Spacer()
                    Text(playback.title + "  " + playback.episodeName)
                        .lineLimit(1).font(.caption.weight(.medium)).foregroundStyle(.white)
                        .padding(.vertical, 5).padding(.horizontal, 12).background(.black.opacity(0.4), in: Capsule())
                        .frame(maxWidth: .infinity, alignment: .leading)
                }.padding(14).allowsHitTesting(false)
            }
            if !controls && showMini && playback.durationSeconds > 0 && !playback.isLive {
                VStack(spacing: 0) {
                    Spacer()
                    MiniProgress().frame(height: 3)
                }.ignoresSafeArea(edges: .bottom).allowsHitTesting(false)
            }
            if let message = playback.retryMessage { PlaybackRetry(message: message) }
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
                VStack(spacing: 4) {
                    Text(clock(preview) + " / " + clock(playback.durationSeconds)).monospacedDigit()
                    if let dragOrigin {
                        Text(String(format: "%+.0f 秒", preview - dragOrigin)).font(.caption.monospacedDigit())
                    }
                }.padding().background(.ultraThinMaterial, in: Capsule()).environment(\.colorScheme, .dark).allowsHitTesting(false)
            }
            if controls {
                if locked {
                    Button { locked = false; reveal() } label: { Image(systemName: "lock.fill").padding() }
                        .accessibilityLabel("解锁").frame(maxWidth: .infinity, alignment: .leading)
                } else {
                    bars
                    if playback.kernel == .system {
                        VStack(spacing: 0) {
                            if picture.possible || picture.active {
                                icon(picture.active ? "pip.exit" : "pip.enter", picture.active ? "返回全屏" : "画中画") {
                                    picture.toggle()
                                }
                            }
                            if playback.player.allowsExternalPlayback {
                                AirPlayControl().frame(width: 44, height: 44).accessibilityLabel("AirPlay 投屏")
                            }
                        }.background(.ultraThinMaterial, in: Capsule())
                            .environment(\.colorScheme, .dark).padding(.trailing, 10)
                            .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
            }
        }
        .foregroundStyle(.white).buttonStyle(.plain)
        .statusBarHidden(!controls)
        .alert("画中画", isPresented: Binding(get: { picture.problem != nil }, set: { if !$0 { picture.problem = nil } })) {
            Button("确定") { picture.problem = nil }
        } message: { Text(picture.problem ?? "") }
        .onChange(of: picture.active) { _ in reveal() }
        .sheet(item: $settings) { panel in MediaTracksView(panel: panel).foregroundStyle(.primary) }
        .sheet(isPresented: $episodes) { EpisodeChooser().foregroundStyle(.primary) }
        .sheet(isPresented: $timerPanel) {
            TimerPanel().foregroundStyle(.primary).buttonStyle(.automatic)
                .presentationDetents([.medium, .large]).presentationDragIndicator(.visible)
        }
        .onChange(of: holding) { active in
            playback.setTemporarySpeed(active && !locked)
        }
        .onAppear { applyBrightness() }
        .onDisappear { playback.setTemporarySpeed(false); resetDisplay() }
        .onChange(of: scenePhase) { phase in
            if phase == .active { applyBrightness() }
            else { playback.setTemporarySpeed(false); resetDisplay() }
        }
        .onChange(of: playback.brightnessKey) { _ in resetDisplay(); applyBrightness() }
        .onChange(of: rememberBrightness) { _ in resetDisplay(); applyBrightness() }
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

    private func applyBrightness() {
        guard scenePhase == .active, rememberBrightness, let key = playback.brightnessKey,
              let value = UserDefaults.standard.object(forKey: key) as? Double, (0.01...1).contains(value) else { return }
        if originalBrightness == nil { originalBrightness = UIScreen.main.brightness }
        UIScreen.main.brightness = CGFloat(value)
    }

    private func resetDisplay() {
        if let originalBrightness { UIScreen.main.brightness = originalBrightness }
        originalBrightness = nil
        clearDrag()
    }

    private func clearDrag() {
        direction = nil
        episodeStep = 0
        pullingToWindow = false
        windowReady = false
        level = nil
        dragOrigin = nil
        preview = nil
    }

    private func playerGesture(size: CGSize) -> some Gesture {
        DragGesture(minimumDistance: 16)
            .onChanged { gesture in
                guard !locked, !holding, scenePhase == .active else { return }
                if direction == nil, picture.possible, !picture.active, gesture.startLocation.y < size.height * 0.27,
                   gesture.translation.height > abs(gesture.translation.width),
                   (0.35...0.65).contains(gesture.startLocation.x / max(1, size.width)) {
                    pullingToWindow = true
                }
                if pullingToWindow {
                    windowReady = gesture.translation.height >= min(120, max(65, size.height * 0.18))
                    return
                }
                let mode = direction ?? PlayerDrag(startX: gesture.startLocation.x, width: size.width,
                                                    dx: gesture.translation.width, dy: gesture.translation.height,
                                                    mirrored: mirror, switchEpisodes: swipe && (playback.hasAdjacent(1) || playback.hasAdjacent(-1)))
                direction = mode
                if mode == .episode {
                    episodeStep = mode.step(dy: gesture.translation.height, height: size.height)
                    return
                }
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
                guard !playback.isLive, playback.durationSeconds > 0 else { return }
                let origin = dragOrigin ?? playback.elapsedSeconds
                dragOrigin = origin
                let delta = Double(gesture.translation.width / max(1, size.width)) * min(180, playback.durationSeconds)
                preview = min(playback.durationSeconds, max(0, origin + delta))
            }
            .onEnded { _ in
                defer { clearDrag() }
                guard !locked, !holding, scenePhase == .active else { return }
                if pullingToWindow {
                    if windowReady, picture.possible, !picture.active { picture.toggle() }
                } else if episodeStep != 0, playback.hasAdjacent(episodeStep) {
                    playback.advance(episodeStep)
                    reveal()
                } else if let preview {
                    playback.seek(seconds: preview)
                    reveal()
                } else if direction == .brightness, rememberBrightness, let level, let key = playback.brightnessKey {
                    UserDefaults.standard.set(level, forKey: key)
                }
            }
    }

    private var bars: some View {
        VStack(spacing: 0) {
            HStack {
                icon("chevron.left", "退出全屏") { dismiss() }
                icon("xmark.circle", "关闭播放") { playback.stop(); dismiss() }
                VStack(alignment: .leading, spacing: 2) {
                    Text(playback.title + "  " + playback.episodeName).lineLimit(1)
                        .accessibilityIdentifier("expanded-title")
                    if showStreamInfo {
                        StreamInfo().font(.caption2).foregroundStyle(.white.opacity(0.85)).lineLimit(1)
                    }
                }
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
                FullScreenRoutes(episodes: $episodes, reveal: reveal)
                HStack {
                    Text(clock(preview ?? playback.elapsedSeconds))
                        .accessibilityIdentifier("expanded-time")
                        .accessibilityLabel("播放进度：\(Int(playback.elapsedSeconds))秒")
                    Slider(value: Binding(get: { preview ?? min(playback.elapsedSeconds, playback.durationSeconds) },
                                          set: { preview = $0 }),
                           in: 0...max(1, playback.durationSeconds)) { editing in
                        if !editing, let preview {
                            playback.seek(seconds: preview)
                            self.preview = nil
                            reveal()
                        }
                    }.disabled(playback.durationSeconds <= 0).accessibilityLabel("播放进度")
                        .onChange(of: playback.seekSession) { _ in preview = nil }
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
                    if playback.qualityNames.count > 1 {
                        StreamSelector(compact: true).frame(maxWidth: 74)
                    }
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
    @AppStorage("CatTV.episodeDescending") private var descending = false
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
                StreamSelector()
                if playback.canFindSameEpisode { SameEpisodePicker() }
                if let line = lines.first(where: { $0.id == current }) {
                    HStack {
                        Text("共 \(line.episodes.count) 集").font(.subheadline).foregroundStyle(.secondary)
                        Spacer()
                        EpisodeOrderButton(descending: $descending)
                            .accessibilityIdentifier("expanded-episode-order")
                    }.padding(.vertical, 8)
                    if line.id != playback.activeLineID, let same = playback.sameEpisode(on: line) {
                        Button {
                            playback.choose(line: line, episode: same)
                            dismiss()
                        } label: {
                            Label("切换线路并续播 " + same.name, systemImage: "play.fill")
                                .frame(maxWidth: .infinity)
                        }.buttonStyle(.borderedProminent).accessibilityIdentifier("continue-same-episode")
                    }
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 85))]) {
                        ForEach(line.displayedEpisodes(descending: descending)) { episode in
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

private struct MiniProgress: View {
    @EnvironmentObject private var playback: PlaybackModel

    var body: some View {
        GeometryReader { proxy in
            let total = max(1, playback.durationSeconds)
            let played = max(0, min(1, playback.elapsedSeconds / total))
            let buffered = max(0, min(1, playback.bufferedSeconds / total))
            ZStack(alignment: .leading) {
                Color.white.opacity(0.17)
                Color.white.opacity(0.45).frame(width: proxy.size.width * CGFloat(buffered))
                Color.accentColor.frame(width: proxy.size.width * CGFloat(played))
            }
        }
    }
}

private struct SameEpisodePicker: View {
    @EnvironmentObject private var playback: PlaybackModel
    @Environment(\.dismiss) private var dismiss
    @State private var searching = false
    @State private var found: [MatchingEpisode]?
    @State private var expired = false

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Button {
                found = nil
                expired = false
                searching = true
            } label: {
                HStack {
                    Label("其他站点续播同一集", systemImage: "arrow.triangle.2.circlepath")
                    Spacer()
                    if searching { ProgressView() }
                }
            }.disabled(searching).accessibilityIdentifier("find-same-episode")
            if expired {
                Text("播放内容已变化，请重新查找。").font(.footnote).foregroundStyle(.secondary)
            } else if let found, found.isEmpty {
                Text("没有找到其他同集线路。").font(.footnote).foregroundStyle(.secondary)
            } else if let found {
                ForEach(found) { match in
                    Button {
                        if playback.switchSource(match) { dismiss() } else { expired = true }
                    } label: {
                        HStack {
                            Text(match.site.name).lineLimit(1)
                            Spacer()
                            Text(match.episode.name).lineLimit(1)
                            Image(systemName: "play.fill")
                        }.font(.subheadline).padding(.vertical, 6)
                    }
                }
            }
        }.padding(.vertical, 6)
            .task(id: searching) {
                guard searching else { return }
                let result = await playback.matchingEpisodes()
                if !Task.isCancelled { found = result; searching = false }
            }
    }
}
