import Foundation

public struct FrameWatchdog: Sendable {
    public enum Signal: Equatable, Sendable {
        case opening, firstVideo, audioOnly, playing, waiting, stalled, noPicture
    }
    private var waiting: TimeInterval = 0
    private var frozen: TimeInterval = 0
    private var position: Double?
    private var serial: Int?
    private var confirmed = false
    public init() {}

    public mutating func observe(interval: TimeInterval, running: Bool, time: Double, picture: Bool,
                                 serial: Int?, audioOnly: Bool, suspended: Bool) -> Signal {
        let step = min(1, max(0, interval))
        let moved = time.isFinite && position.map { time > $0 + 0.001 } == true
        defer {
            position = time.isFinite ? time : nil
            self.serial = serial
        }
        if suspended {
            waiting = 0
            frozen = 0
            return .waiting
        }
        if !confirmed {
            if picture || (audioOnly && running && moved) {
                confirmed = true
                waiting = 0
                return picture ? .firstVideo : .audioOnly
            }
            waiting += step
            if waiting >= 20 { return running && moved ? .noPicture : .stalled }
            return .opening
        }
        if !running || !moved {
            waiting += step
            return waiting >= 20 ? .stalled : .waiting
        }
        waiting = 0
        if !audioOnly && (!picture || (serial != nil && serial == self.serial)) {
            frozen += step
            if frozen >= 20 { return .noPicture }
        } else { frozen = 0 }
        return .playing
    }
}
