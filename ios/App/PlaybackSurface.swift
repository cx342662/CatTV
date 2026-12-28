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

// A single decoder owns one render view. The detail page may be rebuilt
// underneath the full-screen cover, so "last didMoveToWindow wins" can leave
// the visible cover black. Keep weak candidates for each engine independently.
private final class EngineContainer: UIView {
    private final class Host {
        weak var view: EngineContainer?
        init(_ view: EngineContainer) { self.view = view }
    }
    private final class Hosts: NSObject {
        var ordered: [Host] = []
    }
    private static let groups = NSMapTable<CTVEngine, Hosts>(keyOptions: .weakMemory, valueOptions: .strongMemory)
    private weak var engine: CTVEngine?
    private var fullscreen = false
    private var usable = false

    func bind(_ engine: CTVEngine, fullscreen: Bool) {
        if self.engine !== engine || self.fullscreen != fullscreen {
            unbind()
            self.engine = engine
            self.fullscreen = fullscreen
        }
        reconcile()
    }

    func unbind() {
        guard let engine else { return }
        self.engine = nil
        handOff(engine)
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        reconcile()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        if usable != (!bounds.isEmpty) { reconcile() }
    }

    private func reconcile() {
        guard let engine else { return }
        usable = !bounds.isEmpty
        handOff(engine)
    }

    private func handOff(_ owner: CTVEngine) {
        let group = Self.groups.object(forKey: owner) ?? Hosts()
        group.ordered.removeAll { host in
            guard let view = host.view else { return true }
            return view.window == nil || view.engine !== owner || !view.usable
        }
        if engine === owner, window != nil, usable, !group.ordered.contains(where: { $0.view === self }) {
            group.ordered.append(Host(self))
        }
        let visible = group.ordered.compactMap(\.view)
        guard let next = visible.last(where: { $0.fullscreen }) ?? visible.last else {
            Self.groups.removeObject(forKey: owner)
            owner.detachRenderView(self)
            return
        }
        Self.groups.setObject(group, forKey: owner)
        if owner.surface.superview !== next { owner.attachRenderView(next) }
    }
}

private struct EngineSurface: UIViewRepresentable {
    let engine: CTVEngine
    let fullscreen: Bool
    func makeUIView(context: Context) -> EngineContainer {
        let container = EngineContainer()
        container.backgroundColor = .black
        container.bind(engine, fullscreen: fullscreen)
        return container
    }
    func updateUIView(_ view: EngineContainer, context: Context) {
        view.bind(engine, fullscreen: fullscreen)
    }
    static func dismantleUIView(_ view: EngineContainer, coordinator: ()) {
        view.unbind()
    }
}

struct PlaybackSurface: View {
    @EnvironmentObject private var playback: PlaybackModel
    var inlineControls = true
    @State private var seekPreview: Double?
    var body: some View {
        if let engine = playback.engine {
            ZStack {
                EngineSurface(engine: engine, fullscreen: !inlineControls)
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
                let shares = DriveAccounts.shared.ordered(playback.retryShares)
                if !shares.isEmpty {
                    Menu("网盘线路") {
                        ForEach(shares) { share in
                            Button(share.lineLabel(in: shares)) { playback.selectRetryShare(share) }
                        }
                    }.buttonStyle(.bordered).accessibilityIdentifier("retry-drive-options")
                }
                Button("关闭") { playback.stop() }.buttonStyle(.bordered)
            }
        }.foregroundStyle(.white).padding(12)
            .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 16))
            .environment(\.colorScheme, .dark).padding(.horizontal, 20)
    }
}
