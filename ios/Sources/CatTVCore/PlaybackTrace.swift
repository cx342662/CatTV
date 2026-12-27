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
    private var redirects = 0
    private var attempts = 0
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
    public func redirected(status: Int, sameOrigin: Bool) {
        lock.lock(); defer { lock.unlock() }
        guard !disabled else { return }
        redirects += 1
        let result = "\(status) " + (sameOrigin ? "同源" : "跨源")
        properties["重定向"] = "\(redirects) 次，最近 " + result
        appendLocked("重定向 " + result)
    }

    // Never export localizedDescription, arbitrary error domains, URL paths,
    // site identifiers, query values, or the contents of a parser response.
    public static func failureCode(_ error: Error) -> String {
        if let source = error as? SourceError {
            switch source {
            case .httpStatus(let code): return "HTTP \(code)"
            case .unsupportedSource(let kind): return "不支持站点类型 \(kind)"
            case .invalidURL: return "地址无效"
            case .invalidConfiguration: return "接口格式或能力不匹配"
            }
        }
        if error is CancellationError { return "任务已取消" }
        if let decoding = error as? DecodingError {
            switch decoding {
            case .dataCorrupted: return "响应数据损坏"
            case .typeMismatch: return "响应字段类型不匹配"
            case .keyNotFound: return "缺少必要字段"
            case .valueNotFound: return "必要字段为空"
            @unknown default: return "响应解码失败"
            }
        }
        func safe(_ e: NSError) -> String {
            let names = [NSURLErrorDomain, NSCocoaErrorDomain, NSPOSIXErrorDomain, NSOSStatusErrorDomain,
                         "AVFoundationErrorDomain", "CoreMediaErrorDomain", "WebKitErrorDomain", "WKErrorDomain"]
            let name = names.contains(e.domain) ? e.domain : "其他错误"
            return name + " \(e.code)"
        }
        let e = error as NSError
        if let underlying = e.userInfo[NSUnderlyingErrorKey] as? NSError {
            return safe(e) + "，底层 " + safe(underlying)
        }
        return safe(e)
    }

    func describeReply(_ data: Data) {
        var shape = "非 JSON"
        if data.isEmpty { shape = "空响应" }
        else if data.count <= 2_000_000,
                let root = try? JSONSerialization.jsonObject(with: data, options: .fragmentsAllowed) {
            if let row = root as? [String:Any] {
                let keys = ["data","url","urls","play_url","playUrl","videoUrl","header","headers","code","parse","jx","flag","proxy","subtitle","format","contentType","files","fileList","file_list"]
                shape = "对象 [" + keys.filter { row[$0] != nil }.joined(separator: ",") + "]"
            } else if let list = root as? [Any] { shape = "数组 \(list.count) 项" }
            else { shape = root is String ? "字符串" : "标量" }
        } else if data.count > 2_000_000 { shape = "大响应" }
        set("返回结构", shape + " \(data.count) B")
    }

    public func failure(_ category: String, error: Error? = nil) {
        let value = category + (error.map { " · " + Self.failureCode($0) } ?? "")
        set("最近失败", value)
        mark(value)
    }

    public func finishFailure() {
        lock.lock(); defer { lock.unlock() }
        guard !disabled else { return }
        properties["播放状态"] = "失败"
        properties["最终失败"] = properties["最近失败"] ?? "可用线路已用尽"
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
        if code >= 400 && !headOnly && stage != .parser {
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
        if stage == .segment && firstSegment {
            if code >= 400 {
                properties["最近分片失败"] = String(code)
                appendLocked("后续分片 HTTP " + String(code))
            }
            return
        }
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
        guard !disabled else { return }
        attempts += 1
        redirects = 0
        for key in ["播放接口","媒体","首个分片","HLS 主列表","HLS 子列表","最近分片失败","初始化分片",
                    "密钥请求","最近失败","最终失败","返回结构","重定向","播放地址格式","媒体 Cookie","请求头名称",
                    "playerContent","playerContent 耗时","代理","内核","内核初始化","网页解析","解析耗时","本次内核首帧",
                    "视频编码","音频编码","实际硬解","起播进度","首帧总耗时","分片传输","首段送达","首个分片传输"] {
            properties[key] = nil
        }
        properties["地址尝试"] = String(attempts)
        properties["播放状态"] = "正在解析"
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
        let stages = ["运行方式","配置识别","插件初始化","详情结果","当前线路","当前选集","playerContent","返回结构",
                      "取得地址","请求头名称","媒体","重定向","播放地址格式","代理","HLS 主列表","HLS 子列表",
                      "首个分片","内核","内核初始化","视频编码","音频编码","实际硬解","本次内核首帧","播放状态","最终失败","内核回退"]
        let fields = stages.enumerated().map { index, key in
            String(format: "[%02d] ", index + 1) + key + "  " + (properties[key] ?? "未观测")
        }
        let extra = properties.keys.filter { !stages.contains($0) }.sorted().map { $0 + "  " + (properties[$0] ?? "") }
        var lines = ["CatTV iOS · Trace ID " + id.uuidString]
        lines += fields
        lines += extra
        lines += [""] + events
        return lines.joined(separator: "\n")
    }
}

public final class CatalogTimings: @unchecked Sendable {
    public static let shared = CatalogTimings()
    private let lock = NSLock()
    private var values: [String:(ms: Int, result: String)] = [:]
    private func key(_ site: SourceSite, _ videoID: String?) -> String {
        (site.catPawScope?.uuidString ?? "") + "\n" + site.key + "\n" + site.api + "\n" + (videoID ?? "")
    }
    func record(_ site: SourceSite, videoID: String? = nil, since: TimeInterval, result: String) {
        lock.lock(); defer { lock.unlock() }
        if values.count >= 512 { values.removeAll() }
        values[key(site, videoID)] = (Int((ProcessInfo.processInfo.systemUptime - since) * 1000), result)
    }
    public func attach(_ trace: PlaybackTrace, site: SourceSite, videoID: String) {
        lock.lock(); defer { lock.unlock() }
        if let initInfo = values[key(site, nil)] {
            trace.set("插件初始化", "\(initInfo.result) · \(initInfo.ms) ms")
        }
        if let detail = values[key(site, videoID)] {
            trace.set("详情结果", "\(detail.result) · \(detail.ms) ms")
        }
    }
}
