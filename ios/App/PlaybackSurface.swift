import SwiftUI
import CatTVCore

struct KernelPicker: View {
    @EnvironmentObject private var playback: PlaybackModel
    var body: some View {
        Picker("播放内核", selection: Binding(get: { playback.kernel }, set: playback.selectKernel)) {
            ForEach(PlaybackModel.Kernel.allCases, id: \.self) { item in
                Text(item.rawValue).tag(item)
            }
        }
        .accessibilityIdentifier("playback-kernel")
        .disabled(playback.resolving)
    }
}

private final class EngineContainer: UIView {
    weak var engine: CTVEngine?
    var surface: UIView? { engine?.surface }
    weak var previous: EngineContainer?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard let surface else { return }
        if window != nil {
            if surface.superview !== self {
                previous = surface.superview as? EngineContainer
                attach(surface)
            }
        } else if surface.superview === self {
            engine?.detachRenderView(self)
            if let previous, previous.window != nil, previous.surface === surface {
                previous.attach(surface)
            }
        }
    }

    func attach(_ surface: UIView) {
        engine?.attachRenderView(self)
    }
}

private struct EngineSurface: UIViewRepresentable {
    let engine: CTVEngine
    var surface: UIView { engine.surface }
    func makeUIView(context: Context) -> EngineContainer {
        let container = EngineContainer()
        container.backgroundColor = .black
        container.engine = engine
        return container
    }
    func updateUIView(_ view: EngineContainer, context: Context) {
        if view.window != nil && surface.superview == nil { view.attach(surface) }
    }
}

struct PlaybackSurface: View {
    @EnvironmentObject private var playback: PlaybackModel
    var inlineControls = true
    @State private var seekPreview: Double?
    var body: some View {
        if let engine = playback.engine {
            ZStack {
                EngineSurface(engine: engine)
                    .id(ObjectIdentifier(engine)).allowsHitTesting(false)
                let subtitle = SubtitleDocument.text(at: playback.elapsedSeconds, offset: playback.subtitleOffset, cues: playback.subtitleCues)
                if !subtitle.isEmpty {
                    Text(subtitle).font(.headline).multilineTextAlignment(.center)
                        .foregroundStyle(.white).shadow(color: .black, radius: 2)
                        .padding(6).background(.black.opacity(0.5), in: RoundedRectangle(cornerRadius: 6))
                        .frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 55)
                        .allowsHitTesting(false)
                }
                if inlineControls {
                    HStack(spacing: 12) {
                        Button(action: playback.toggle) {
                            Image(systemName: playback.isPlaying ? "pause.fill" : "play.fill")
                                .frame(width: 44, height: 44)
                        }.accessibilityLabel(playback.isPlaying ? "暂停" : "播放")
                        if !playback.isLive {
                            Slider(value: Binding(get: { min(seekPreview ?? playback.elapsedSeconds, playback.durationSeconds) },
                                                  set: { seekPreview = $0 }),
                                   in: 0...max(1, playback.durationSeconds)) { editing in
                                guard !editing, let target = seekPreview else { return }
                                seekPreview = nil
                                playback.seek(seconds: target)
                            }
                                .onChange(of: playback.seekSession) { _ in seekPreview = nil }
                                .onDisappear { seekPreview = nil }
                                .disabled(playback.durationSeconds <= 0).accessibilityLabel("播放进度")
                        } else { Spacer() }
                        Text(playback.kernel.rawValue).font(.caption.bold())
                    }
                    .padding(.trailing, 12).foregroundStyle(.white).background(.black.opacity(0.5))
                    .frame(maxHeight: .infinity, alignment: .bottom)
                }
            }
        } else {
            PlayerHost(player: playback.player, playback: playback, subtitles: playback.subtitleCues,
                       subtitleOffset: playback.subtitleOffset, videoGravity: playback.screenScale.gravity,
                       systemControls: inlineControls)
        }
    }
}

struct PlaybackRetry: View {
    @EnvironmentObject private var playback: PlaybackModel
    let message: String
    var body: some View {
        VStack(spacing: 10) {
            Text(message).font(.callout).multilineTextAlignment(.center).lineLimit(3)
            HStack(spacing: 12) {
                Button { playback.retry() } label: { Label("重试", systemImage: "arrow.clockwise") }
                    .buttonStyle(.borderedProminent).accessibilityIdentifier("retry-playback")
                Button("关闭") { playback.stop() }.buttonStyle(.bordered)
            }
        }.foregroundStyle(.white).padding(12)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
            .environment(\.colorScheme, .dark).padding(.horizontal, 20)
    }
}
