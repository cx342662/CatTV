import SwiftUI
import AVKit
import CatTVCore

@MainActor
final class FullScreenPicture: NSObject, ObservableObject, @preconcurrency AVPictureInPictureControllerDelegate {
    @Published private(set) var possible = false
    @Published private(set) var active = false
    @Published var problem: String?
    private weak var playback: PlaybackModel?
    private weak var layer: AVPlayerLayer?
    private var controller: AVPictureInPictureController?
    private var observation: NSKeyValueObservation?
    private var returning = false

    func attach(_ layer: AVPlayerLayer, playback: PlaybackModel) {
        if self.layer === layer, self.playback === playback, controller != nil { return }
        if let old = self.layer {
            detach(old)
        } else {
            releaseController()
        }
        self.layer = layer
        self.playback = playback
        guard AVPictureInPictureController.isPictureInPictureSupported(),
              let controller = AVPictureInPictureController(playerLayer: layer) else { return }
        self.controller = controller
        controller.delegate = self
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        observation = controller.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] value, _ in
            Task { @MainActor [weak self] in
                guard let self, self.controller === value else { return }
                self.possible = value.isPictureInPicturePossible
                self.active = value.isPictureInPictureActive
            }
        }
    }

    private func releaseController() {
        observation = nil
        controller?.delegate = nil
        controller?.stopPictureInPicture()
        controller = nil
        returning = false
    }

    func detach(_ old: AVPlayerLayer) {
        guard layer === old else { return }
        releaseController()
        playback = nil
        layer = nil
        Task { @MainActor [weak self] in
            guard let self, self.controller == nil else { return }
            self.active = false
            self.possible = false
        }
    }

    func toggle() {
        guard let controller else { return }
        if controller.isPictureInPictureActive {
            returning = true
            controller.stopPictureInPicture()
        } else if controller.isPictureInPicturePossible {
            returning = false
            controller.startPictureInPicture()
        }
    }

    func pictureInPictureControllerWillStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        returning = false
        active = true
    }

    func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                    failedToStartPictureInPictureWithError error: Error) {
        guard controller === pictureInPictureController else { return }
        active = false
        problem = "无法进入画中画，请检查系统设置或稍后再试。"
    }

    func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                    restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void) {
        guard controller === pictureInPictureController else { completionHandler(false); return }
        returning = true
        completionHandler(layer != nil && playback?.activeLineID != nil)
    }

    func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        guard controller === pictureInPictureController else { return }
        active = false
        if !returning && playback?.player.timeControlStatus == .paused { playback?.stop() }
        returning = false
    }
}

final class FullScreenCanvas: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var videoLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

struct FullScreenVideo: UIViewRepresentable {
    let playback: PlaybackModel
    let picture: FullScreenPicture

    func makeCoordinator() -> FullScreenPicture { picture }

    func makeUIView(context: Context) -> FullScreenCanvas {
        let view = FullScreenCanvas()
        playback.fullCanvas = view
        playback.player.attachRenderView(view)
        view.videoLayer.videoGravity = playback.screenScale.gravity
        picture.attach(view.videoLayer, playback: playback)
        return view
    }

    func updateUIView(_ view: FullScreenCanvas, context: Context) {
        if view.videoLayer.player !== playback.player {
            playback.fullCanvas = view
            playback.player.attachRenderView(view)
            picture.attach(view.videoLayer, playback: playback)
        }
        if view.videoLayer.videoGravity != playback.screenScale.gravity {
            view.videoLayer.videoGravity = playback.screenScale.gravity
        }
    }

    static func dismantleUIView(_ view: FullScreenCanvas, coordinator: FullScreenPicture) {
        coordinator.detach(view.videoLayer)
        view.videoLayer.player?.detachRenderView(view)
    }
}

struct AirPlayControl: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let view = AVRoutePickerView()
        view.tintColor = .white
        view.activeTintColor = .systemBlue
        view.prioritizesVideoDevices = true
        return view
    }
    func updateUIView(_ view: AVRoutePickerView, context: Context) {}
}

struct FullScreenCaption: View {
    @EnvironmentObject private var playback: PlaybackModel

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.2)) { _ in
            let text = SubtitleDocument.text(at: playback.currentSeconds, offset: playback.subtitleOffset, cues: playback.subtitleCues)
            if !text.isEmpty {
                Text(text).font(.headline).multilineTextAlignment(.center)
                    .padding(6).background(.black.opacity(0.5), in: RoundedRectangle(cornerRadius: 6))
                    .padding(.horizontal, 20).frame(maxHeight: .infinity, alignment: .bottom).padding(.bottom, 56)
                    .accessibilityIdentifier("external-subtitle")
            }
        }.allowsHitTesting(false)
    }
}
