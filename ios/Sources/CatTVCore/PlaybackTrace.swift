import Foundation

public final class PlaybackTrace: @unchecked Sendable {
    public enum HTTPStage: String, Sendable {
        case media = "媒体", master = "HLS 主列表", child = "HLS 子列表", segment = "首个分片", key = "密钥请求", initialization = "初始化分片", parser = "播放接口"
    }
    public let id = UUID()
    private let started = ProcessInfo.processInfo.systemUptime
    private let lock = NSLock()
    private var events: [String] = []
    private var properties: [String:String] = [:]
    private var disabled = false
    private var firstSegment = false
    private var addressID = UUID()
    var currentAddressID: UUID {
        lock.lock(); defer { lock.unlock() }
        return addressID
    }
    private var httpError: (stage: HTTPStage, route: String?, code: Int)?
    public init() {}
    public var elapsed: Int { Int((ProcessInfo.processInfo.systemUptime - started) * 1000) }
    public func mark(_ event: String) {
        lock.lock(); defer { lock.unlock() }
        guard !disabled else { return }
        appendLocked(event)
    }
    private func appendLocked(_ event: String) {
        if events.count >= 120 { events.remove(at: 12) }
        events.append("+\(elapsed) ms  " + event)
    }
    public func set(_ key: String, _ value: String) {
        lock.lock(); defer { lock.unlock() }
        if !disabled { properties[key] = value }
    }
    public static func mime(_ value: String?) -> String {
        let name = value?.split(separator: ";").first?.lowercased().trimmingCharacters(in: .whitespaces) ?? ""
        let allowed = ["video/mp4","audio/mp4","video/mp2t","audio/mpeg","video/x-matroska","application/octet-stream",
                       "application/vnd.apple.mpegurl","application/x-mpegurl","audio/mpegurl","audio/x-mpegurl",
                       "application/json","text/plain","text/html","video/quicktime","video/webm","audio/aac"]
        return allowed.contains(name) ? name : "其他或未知"
    }
    public func describe(headers: [String:String]) {
        let allowed = MediaPolicy.transferable.union(["cookie","authorization","x-api-key","x-emby-token","content-type","range"])
        let names = Set(headers.keys.map { allowed.contains($0.lowercased()) ? $0.lowercased() : "其他" })
        set("请求头名称", names.sorted().joined(separator: ", "))
    }
    public func http(_ stage: HTTPStage, code: Int, type: String?) {
        http(stage, code: code, type: type, route: nil)
    }
    func http(_ stage: HTTPStage, code: Int, type: String?, route: String?,
              address: UUID? = nil, headOnly: Bool = false) {
        lock.lock(); defer { lock.unlock() }
        if let address, address != addressID { return }
        if code >= 400 && !headOnly {
            httpError = (stage, route, code)
        } else if !headOnly, (200..<300).contains(code), let route,
                  httpError?.stage == stage, httpError?.route == route {
            // A failed range probe may be followed by a successful GET.
            // Keep the diagnostic event, but don't misclassify a later decoder failure.
            httpError = nil
        }
        if disabled { return }
        if headOnly {
            if code >= 400 { appendLocked(stage.rawValue + " HEAD HTTP \(code)") }
            return
        }
        if stage == .segment && firstSegment && code < 400 { return }
        if stage == .segment { firstSegment = true }
        let result = "\(code) " + Self.mime(type)
        properties[stage.rawValue] = result
        if code >= 400 || stage != .media { appendLocked(stage.rawValue + " HTTP " + result) }
    }
    public var failedHTTP: Int? {
        lock.lock(); defer { lock.unlock() }
        return httpError?.code
    }
    public func newAddress() {
        lock.lock(); defer { lock.unlock() }
        httpError = nil
        firstSegment = false
        addressID = UUID()
    }
    public func clear() {
        lock.lock(); defer { lock.unlock() }
        disabled = true
        properties.removeAll()
        events.removeAll()
    }
    public var report: String {
        lock.lock(); defer { lock.unlock() }
        guard !disabled, !events.isEmpty else { return "" }
        let fields = properties.keys.sorted().map { $0 + "  " + (properties[$0] ?? "") }
        return (["CatTV iOS · Session " + id.uuidString] + fields + [""] + events).joined(separator: "\n")
    }
}

public final class CatalogTimings: @unchecked Sendable {
    public static let shared = CatalogTimings()
    private let lock = NSLock()
    private var values: [String:Int] = [:]
    private func key(_ site: SourceSite, _ videoID: String?) -> String {
        site.key + "\n" + site.api + "\n" + (videoID ?? "")
    }
    func record(_ site: SourceSite, videoID: String? = nil, since: TimeInterval) {
        lock.lock(); defer { lock.unlock() }
        if values.count >= 512 { values.removeAll() }
        values[key(site, videoID)] = Int((ProcessInfo.processInfo.systemUptime - since) * 1000)
    }
    public func attach(_ trace: PlaybackTrace, site: SourceSite, videoID: String) {
        lock.lock(); defer { lock.unlock() }
        if let ms = values[key(site, nil)] { trace.set("最近初始化", "\(ms) ms") }
        if let ms = values[key(site, videoID)] { trace.set("最近详情耗时", "\(ms) ms") }
    }
}
