import AVKit

@MainActor
protocol PlaybackDriver: AnyObject {
    func openMedia(_ url: URL, prepared: AVPlayerItem?) -> Bool
    func startPlayback()
    func pausePlayback()
    func stopPlayback()
    func jump(to seconds: Double)
    func applySpeed(_ value: Float)
    func applyVolume(_ value: Float)
    func applyScale(_ mode: PlaybackModel.ScreenScale, host: AVPlayerViewController?, canvas: FullScreenCanvas?)
    func selectTrack(_ index: Int, subtitle: Bool, group: AVMediaSelectionGroup?) -> Bool
    func attachRenderView(_ container: UIView)
    func detachRenderView(_ container: UIView)
    func disposePlayback()
}

extension AVPlayer: PlaybackDriver {
    func openMedia(_ url: URL, prepared: AVPlayerItem?) -> Bool {
        replaceCurrentItem(with: prepared ?? AVPlayerItem(url: url))
        return currentItem != nil
    }
    func startPlayback() { play() }
    func pausePlayback() { pause() }
    func stopPlayback() { pause(); replaceCurrentItem(with: nil) }
    func jump(to seconds: Double) { seek(to: CMTime(seconds: seconds, preferredTimescale: 600)) }
    func applySpeed(_ value: Float) {
        let running = timeControlStatus != .paused
        defaultRate = value
        if running { rate = value }
    }
    func applyVolume(_ value: Float) { volume = value }
    func applyScale(_ mode: PlaybackModel.ScreenScale, host: AVPlayerViewController?, canvas: FullScreenCanvas?) {
        host?.videoGravity = mode.gravity
        canvas?.videoLayer.videoGravity = mode.gravity
    }
    func selectTrack(_ index: Int, subtitle: Bool, group: AVMediaSelectionGroup?) -> Bool {
        guard let group, let item = currentItem else { return false }
        if index < 0 && subtitle && group.allowsEmptySelection {
            item.select(nil, in: group)
        } else {
            guard group.options.indices.contains(index) else { return false }
            item.select(group.options[index], in: group)
        }
        return true
    }
    func attachRenderView(_ container: UIView) { (container.layer as? AVPlayerLayer)?.player = self }
    func detachRenderView(_ container: UIView) {
        if let layer = container.layer as? AVPlayerLayer, layer.player === self { layer.player = nil }
    }
    func disposePlayback() { stopPlayback() }
}

extension CTVEngine: PlaybackDriver {
    func openMedia(_ url: URL, prepared: AVPlayerItem?) -> Bool { open(url) }
    func startPlayback() { resume() }
    func pausePlayback() { pause() }
    func stopPlayback() { close() }
    func jump(to seconds: Double) { seek(seconds) }
    func applySpeed(_ value: Float) { speed = value }
    func applyVolume(_ value: Float) { volume = value }
    func applyScale(_ mode: PlaybackModel.ScreenScale, host: AVPlayerViewController?, canvas: FullScreenCanvas?) {
        sizing = mode == .fit ? 0 : mode == .stretch ? 1 : 2
    }
    func selectTrack(_ index: Int, subtitle: Bool, group: AVMediaSelectionGroup?) -> Bool {
        if index == -1 && subtitle { return chooseTrack(-1, subtitle: true) }
        let ids = trackIDs(subtitle: subtitle)
        guard ids.indices.contains(index) else { return false }
        return chooseTrack(ids[index].intValue, subtitle: subtitle)
    }
    func attachRenderView(_ container: UIView) {
        guard !surface.isHidden else { return }
        surface.frame = container.bounds
        surface.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        if surface.superview !== container { container.addSubview(surface) }
    }
    func detachRenderView(_ container: UIView) {
        if surface.superview === container { surface.removeFromSuperview() }
    }
    func disposePlayback() { close() }
}
