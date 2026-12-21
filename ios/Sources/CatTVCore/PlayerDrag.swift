public enum PlayerDrag: Equatable {
    case seek, brightness, volume, episode

    public init(startX: Double, width: Double, dx: Double, dy: Double, mirrored: Bool = false, switchEpisodes: Bool = false) {
        if abs(dx) > abs(dy) { self = .seek }
        else if switchEpisodes && width > 0 && (0.35...0.65).contains(startX / width) { self = .episode }
        else { self = (startX < width / 2) != mirrored ? .brightness : .volume }
    }

    public func step(dy: Double, height: Double) -> Int {
        guard self == .episode, height > 0, abs(dy) >= min(110, max(50, height * 0.15)) else { return 0 }
        return dy < 0 ? 1 : -1
    }

    public func level(initial: Double, dy: Double, height: Double) -> Double {
        guard self == .brightness || self == .volume, height > 0 else { return initial }
        return min(1, max(self == .brightness ? 0.01 : 0, initial - dy / height))
    }
}
