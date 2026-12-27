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
                                 serial: Int?, audioOnly: Bool, suspended: Bool, didSeek: Bool = false) -> Signal {
        if didSeek {
            // The seek target and the previous sample belong to different
            // timelines. A jump is neither playback progress nor a new frame.
            waiting = 0
            frozen = 0
            position = nil
            self.serial = nil
            return .waiting
        }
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

// A short advance of the media clock clears the continuous-stall watchdog.
// Count separate, sustained buffering spells after first output as well.
public struct RebufferWindow: Sendable {
    private var elapsed: TimeInterval = 0
    private var current: TimeInterval = 0
    private var intervals: [(end: TimeInterval, seconds: TimeInterval)] = []

    public init() {}

    public mutating func observe(interval: TimeInterval, buffering: Bool, reset: Bool = false) -> Bool {
        guard !reset, interval.isFinite, interval > 0, interval <= 1 else {
            self = RebufferWindow()
            return false
        }
        elapsed += interval
        let cutoff = elapsed - 45
        intervals.removeAll { $0.end <= cutoff }
        if buffering {
            current += interval
        } else {
            if current >= 2 { intervals.append((elapsed - interval, current)) }
            current = 0
            return false
        }
        guard current >= 2 else { return false }
        let previous = intervals.map { min($0.seconds, $0.end - cutoff) }.filter { $0 >= 2 }
        guard previous.count >= 2, previous.reduce(current, +) >= 12 else { return false }
        self = RebufferWindow()
        return true
    }
}
