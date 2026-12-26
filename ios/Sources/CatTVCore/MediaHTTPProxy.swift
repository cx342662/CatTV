import Foundation
import Network

public actor MediaHTTPProxy {
    private let origin: URL
    private let trace: PlaybackTrace?
    private let traceAddress: UUID?
    private var stages: [URL: PlaybackTrace.HTTPStage] = [:]
    private var playlistBases: [URL: URL] = [:]
    private var closed = false
    private var redirects: MediaRedirectPolicy?
    private let externalOnly: Bool
    private var initialPlaylists: [URL: Data]
    public nonisolated let exposure: MediaProxyExposure
    private var advertisedHost = "127.0.0.1"
    private let headers: [String: String]
    private let session: URLSession
    private let segmentSession: URLSession?
    private let queue = DispatchQueue(label: "com.cattv.ios.media-proxy", qos: .userInitiated)
    private var listener: NWListener?
    private var port: UInt16?
    private var routes: [String: URL] = [:]
    private var reverseRoutes: [URL: String] = [:]
    private var connections: [UUID: NWConnection] = [:]
    private var tasks: [UUID: Task<Void, Never>] = [:]
    public init(origin: URL, headers: [String: String], session: URLSession? = nil, exposure: MediaProxyExposure = .loopback, cacheSegments: Bool = false, initialPlaylists: [URL: Data] = [:], trace: PlaybackTrace? = nil, cacheScope: String = "", cookies: [HTTPCookie] = [], externalOnly: Bool = false) {
        self.trace = trace
        self.traceAddress = trace?.currentAddressID
        self.externalOnly = externalOnly || !initialPlaylists.isEmpty
        self.initialPlaylists = initialPlaylists
        self.origin = origin
        self.exposure = exposure
        self.headers = headers
        let configuration = URLSessionConfiguration.ephemeral
        configuration.timeoutIntervalForRequest = 30
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        // Playlist redirects may set cookies scoped to a child CDN or
        // a segment path. The private jar enforces scope on every request.
        for cookie in cookies where !initialPlaylists.isEmpty || MediaPolicy.matches(cookie, url: origin) {
            configuration.httpCookieStorage?.setCookie(cookie)
        }
        self.session = session ?? URLSession(configuration: configuration)
        if cacheSegments && session == nil && !cacheScope.isEmpty && cookies.isEmpty && headers.keys.allSatisfy({ $0.lowercased() == "user-agent" }) {
            let media = URLSessionConfiguration.default
            media.urlCache = SegmentCache.partition(cacheScope)
            media.httpCookieStorage = nil
            media.urlCredentialStorage = nil
            media.timeoutIntervalForRequest = 30
            segmentSession = URLSession(configuration: media, delegate: SegmentCachePolicy(), delegateQueue: nil)
        } else { segmentSession = nil }
    }
    public func start() async throws -> URL {
        guard !closed, listener == nil else { throw CancellationError() }
        guard !externalOnly || CatPawDirectory.external(origin) else { throw SourceError.invalidURL }
        if exposure == .loopback { advertisedHost = "127.0.0.1" }
        else { advertisedHost = try LocalNetworkAddress.ipv4() }
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: NWEndpoint.Host(exposure == .loopback ? "127.0.0.1" : "0.0.0.0"), port: .any)
        let server = try NWListener(using: parameters, on: .any)
        listener = server
        server.newConnectionHandler = { [weak self] connection in
            Task { await self?.accept(connection) }
        }
        let assigned: UInt16 = try await withCheckedThrowingContinuation { continuation in
            let gate = ListenerGate(continuation)
            server.stateUpdateHandler = { state in
                switch state {
                case .ready:
                    if let port = server.port { gate.finish(.success(port.rawValue)) }
                    else { gate.finish(.failure(SourceError.invalidConfiguration("本地播放代理没有端口"))) }
                case .failed(let error): gate.finish(.failure(error))
                case .cancelled: gate.finish(.failure(CancellationError()))
                default: break
                }
            }
            server.start(queue: queue)
        }
        guard !closed else { throw CancellationError() }
        port = assigned
        redirects = MediaRedirectPolicy(restricted: externalOnly, localPort: Int(assigned), host: advertisedHost)
        if origin.scheme != "cattv-media", initialPlaylists[origin] == nil,
           !["mp4","mkv","m3u8","mov","flv","ts","mp3","m4a","aac","m4v","webm","avi","mpd","flac","wav"].contains(origin.pathExtension.lowercased()) {
            await inspectOrigin()
        }
        try Task.checkCancellation()
        return try address(for: origin)
    }
    public func stop() {
        closed = true
        port = nil
        stages.removeAll()
        playlistBases.removeAll()
        listener?.cancel(); listener = nil
        for task in tasks.values { task.cancel() }
        for connection in connections.values { connection.cancel() }
        tasks.removeAll(); connections.removeAll(); routes.removeAll(); reverseRoutes.removeAll()
        initialPlaylists.removeAll()
        session.invalidateAndCancel()
        segmentSession?.invalidateAndCancel()
    }
    private func address(for url: URL) throws -> URL {
        let relay = origin.scheme == "cattv-media" && url.scheme == "cattv-media" && url.host == origin.host
        guard relay || ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil, let port else { throw SourceError.invalidURL }
        guard url.user == nil, url.password == nil, !MediaPolicy.isLoop(url, port: Int(port), host: advertisedHost) else { throw SourceError.invalidURL }
        let path: String
        if let existing = reverseRoutes[url] { path = existing }
        else {
            guard routes.count < 50_000 else { throw SourceError.invalidConfiguration("播放代理资源数达到上限，请重新播放") }
            let suffix = initialPlaylists[url] != nil || stages[url] == .child ? "m3u8" : url.pathExtension.lowercased()
            let known = ["m3u8", "mp4", "mov", "m4v", "mkv", "ts", "m4s", "aac", "mp3", "vtt", "webvtt", "m4a"]
            path = UUID().uuidString + (known.contains(suffix) ? "." + suffix : "")
            routes[path] = url
            reverseRoutes[url] = path
        }
        guard let local = URL(string: "http://\(advertisedHost):\(port)/\(path)") else { throw SourceError.invalidURL }
        return local
    }
    private func accept(_ connection: NWConnection) {
        guard !closed, connections.count < 32 else { connection.cancel(); return }
        let id = UUID()
        connection.stateUpdateHandler = { [weak self] state in
            switch state {
            case .failed, .cancelled:
                Task { await self?.cancelRequest(id) }
            default: break
            }
        }
        connection.start(queue: queue)
        connections[id] = connection
        tasks[id] = Task { [weak self] in
            guard let self else { return }
            await self.serve(connection, id: id)
        }
    }
    private func cancelRequest(_ id: UUID) {
        tasks[id]?.cancel()
        connections[id]?.cancel()
    }

    private func upstream(_ url: URL, method: String = "GET") -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = method
        let fields = MediaPolicy.fields(headers, from: origin, to: url)
        for (name, value) in fields { request.setValue(value, forHTTPHeaderField: name) }
        let jar = session.configuration.httpCookieStorage
        let updates = (jar?.cookies(for: url) ?? []).filter { MediaPolicy.matches($0, url: url) }
        let value = MediaPolicy.cookieHeader(request.value(forHTTPHeaderField: "Cookie"), updates: updates)
        request.setValue(value, forHTTPHeaderField: "Cookie")
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        return request
    }

    private func inspectOrigin() async {
        let request = upstream(origin)
        do {
            let (bytes, response) = try await session.bytes(for: request, delegate: redirects)
            defer { bytes.task.cancel() }
            guard let http = response as? HTTPURLResponse, http.statusCode == 200 else { return }
            var probe = Data()
            var iterator = bytes.makeAsyncIterator()
            while probe.count < 512, let byte = try await iterator.next() {
                probe.append(byte)
                if probe.count >= 12 && HLSPlaylistRewriter.isPlaylist(probe) { break }
                if probe.count >= 16 && !probe.allSatisfy({ [9,10,13,32,239,187,191].contains($0) }) && !probe.contains(35) { return }
            }
            guard HLSPlaylistRewriter.isPlaylist(probe) else { return }
            while let byte = try await iterator.next() {
                guard probe.count < 2_000_000 else { return }
                probe.append(byte)
            }
            guard !closed else { return }
            playlistBases[origin] = response.url ?? origin
            initialPlaylists[origin] = probe
            trace?.http(.media, code: http.statusCode, type: http.mimeType, route: nil, address: traceAddress)
            trace?.mark("内容探测识别 HLS")
        } catch {}
    }

    private func playlist(_ data: Data, base: URL, headOnly: Bool) throws -> Data {
        let master = data.range(of: Data("#EXT-X-STREAM-INF".utf8)) != nil
        trace?.http(master ? .master : .child, code: 200, type: "application/vnd.apple.mpegurl", route: nil, address: traceAddress, headOnly: headOnly)
        let rewritten = try HLSPlaylistRewriter.rewriteResources(data, baseURL: base) { target, kind in
            stages[target] = kind
            if externalOnly && !CatPawDirectory.external(target) { throw SourceError.invalidURL }
            return try address(for: target).absoluteString
        }
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: \(rewritten.count)\r\nConnection: close\r\n\r\n"
        var response = Data(header.utf8)
        if !headOnly { response.append(rewritten) }
        return response
    }
    private func serve(_ connection: NWConnection, id: UUID) async {
        defer { connection.cancel(); connections.removeValue(forKey: id); tasks.removeValue(forKey: id) }
        var responseStarted = false
        do {
            let raw = try await receiveHeaders(connection)
            let lines = raw.components(separatedBy: "\r\n")
            let first = (lines.first ?? "").split(separator: " ")
            guard first.count == 3, ["GET", "HEAD"].contains(String(first[0])) else { throw SourceError.invalidConfiguration("不支持的代理请求") }
            let path = String(first[1]).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            guard let url = routes[path] else {
                try await send(Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), connection)
                return
            }
            if let data = initialPlaylists[url] {
                let response = try playlist(data, base: playlistBases[url] ?? url, headOnly: first[0] == "HEAD")
                // Keep validated VOD and variant selections stable across a seek.
                // A live media playlist must instead advance on the next request.
                if first[0] == "GET", data.range(of: Data("#EXT-X-ENDLIST".utf8)) == nil,
                   data.range(of: Data("#EXT-X-STREAM-INF:".utf8)) == nil {
                    initialPlaylists.removeValue(forKey: url)
                }
                responseStarted = true
                try await send(response, connection)
                return
            }
            let relay = url.scheme == "cattv-media" ? try CompanionLink.shared.media(url) : nil
            var request = relay?.1 ?? upstream(url)
            request.httpMethod = String(first[0])
            request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            // The local playlist route survives consumption of the initial probe.
            // Byte offsets into rewritten manifests never match upstream offsets.
            let manifest = path.hasSuffix(".m3u8") || playlistBases[url] != nil ||
                url.pathExtension.lowercased() == "m3u8" || stages[url] == .child
            if manifest {
                request.setValue(nil, forHTTPHeaderField: "Range")
                request.setValue(nil, forHTTPHeaderField: "If-Range")
            } else {
                for line in lines.dropFirst() {
                    let pair = line.split(separator: ":", maxSplits: 1)
                    if pair.count == 2, ["range", "if-range"].contains(pair[0].lowercased()) {
                        request.setValue(pair[1].trimmingCharacters(in: .whitespaces), forHTTPHeaderField: String(pair[0]))
                    }
                }
            }
            let stage = stages[url] ?? .media
            let cacheable = stage == .segment && SegmentCache.eligible(request)
            let activeSession = relay?.0 ?? (cacheable ? (segmentSession ?? session) : session)
            let (bytes, response) = try await activeSession.bytes(for: request, delegate: relay == nil ? redirects : nil)
            defer { bytes.task.cancel() }
            guard let response = response as? HTTPURLResponse else { throw SourceError.invalidURL }
            let mime = response.value(forHTTPHeaderField: "Content-Type") ?? "application/octet-stream"
            let finalURL = response.url ?? url
            trace?.http(stage, code: response.statusCode, type: mime, route: path, address: traceAddress, headOnly: request.httpMethod == "HEAD")
            let hint = mime.lowercased().contains("mpegurl") || finalURL.pathExtension.lowercased() == "m3u8"
                || url.pathExtension.lowercased() == "m3u8" || stage == .child
            var iterator = bytes.makeAsyncIterator()
            var buffer = Data(capacity: 65_536)
            if request.httpMethod != "HEAD" && response.statusCode == 200 && (stage == .media || stage == .child || hint) {
                while buffer.count < 512, let byte = try await iterator.next() {
                    buffer.append(byte)
                    if buffer.count >= 12 && HLSPlaylistRewriter.isPlaylist(buffer) { break }
                    if buffer.count >= 16 && !hint && !buffer.contains(35) && buffer.contains(where: { ![9,10,13,32,239,187,191].contains($0) }) { break }
                }
            }
            if HLSPlaylistRewriter.isPlaylist(buffer) {
                while let byte = try await iterator.next() {
                    guard buffer.count < 2_000_000 else { throw SourceError.invalidConfiguration("播放列表过大") }
                    buffer.append(byte)
                }
                let body = try playlist(buffer, base: finalURL, headOnly: false)
                playlistBases[url] = finalURL
                responseStarted = true
                try await send(body, connection)
                return
            }
            if hint && request.httpMethod != "HEAD" && response.statusCode == 200 && (mime.contains("html") || buffer.first == 60) {
                trace?.mark("播放列表返回网页")
                throw SourceError.invalidURL
            }
            // Some CDNs ignore Range and send the whole object. Only slice
            // small, identity-encoded responses. Never scan a large file to seek.
            let length = response.expectedContentLength
            var slice: Range<Int>?
            if response.statusCode == 200, (0...4_194_304).contains(length),
               request.value(forHTTPHeaderField: "If-Range") == nil,
               ["", "identity"].contains(response.value(forHTTPHeaderField: "Content-Encoding")?.lowercased() ?? ""),
               let value = request.value(forHTTPHeaderField: "Range"),
               let range = Self.requestedRange(value, length: Int(length)) {
                if range.isEmpty {
                    responseStarted = true
                    try await send(Data("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */\(length)\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), connection)
                    return
                }
                slice = range
            }
            var fields = "HTTP/1.1 \(slice == nil ? response.statusCode : 206) Status\r\nConnection: close\r\n"
            for name in ["Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "ETag", "Last-Modified"] {
                if slice != nil && ["Content-Length", "Content-Range", "Accept-Ranges"].contains(name) { continue }
                if let value = response.value(forHTTPHeaderField: name), HeaderPolicy.isSendable(name: name, value: value) { fields += "\(name): \(value)\r\n" }
            }
            if let slice {
                fields += "Accept-Ranges: bytes\r\nContent-Range: bytes \(slice.lowerBound)-\(slice.upperBound - 1)/\(length)\r\nContent-Length: \(slice.count)\r\n"
            }
            let chunked = slice == nil && response.value(forHTTPHeaderField: "Content-Length") == nil && request.httpMethod != "HEAD"
            if chunked { fields += "Transfer-Encoding: chunked\r\n" }
            responseStarted = true
            try await send(Data((fields + "\r\n").utf8), connection)
            if request.httpMethod == "HEAD" { return }
            let transfer = bytes.task
            try await withTaskCancellationHandler {
                try await pump(iterator, prefix: buffer, slice: slice, chunked: chunked, connection: connection)
            } onCancel: {
                transfer.cancel()
            }
        } catch {
            if !Task.isCancelled { trace?.mark(responseStarted ? "媒体传输中断" : "代理未取得有效响应") }
            if !Task.isCancelled && !responseStarted {
                let body = Data("媒体代理请求失败".utf8)
                let head = "HTTP/1.1 502 Bad Gateway\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
                do { try await send(Data(head.utf8) + body, connection) } catch { connection.cancel() }
            }
        }
    }
    static func requestedRange(_ raw: String, length: Int) -> Range<Int>? {
        let value = raw.lowercased().trimmingCharacters(in: .whitespaces)
        guard length >= 0, value.hasPrefix("bytes=") else { return nil }
        let pair = value.dropFirst(6).split(separator: "-", omittingEmptySubsequences: false)
        guard pair.count == 2, pair.allSatisfy({ $0.allSatisfy({ $0.isNumber }) }) else { return nil }
        if pair[0].isEmpty {
            guard let suffix = Int(pair[1]) else { return nil }
            return max(0, length - suffix)..<length
        }
        guard let start = Int(pair[0]) else { return nil }
        let end = pair[1].isEmpty ? Int.max : Int(pair[1])
        guard let end, end >= start else { return nil }
        guard start < length else { return length..<length }
        return start..<(min(length - 1, end) + 1)
    }

    // Keep AsyncBytes iteration off the actor and specialize the hot path.
    private nonisolated func pump(_ input: URLSession.AsyncBytes.AsyncIterator, prefix: Data,
        slice: Range<Int>?, chunked: Bool, connection: NWConnection) async throws {
        var iterator = input
        var bytes = Array(prefix)
        var remaining = Int.max
        if let slice {
            bytes = Array(prefix.dropFirst(slice.lowerBound).prefix(slice.count))
            var skip = max(0, slice.lowerBound - prefix.count)
            while skip > 0 {
                if skip % 8192 == 0 { try Task.checkCancellation() }
                guard try await iterator.next() != nil else { throw URLError(.badServerResponse) }
                skip -= 1
            }
            remaining = slice.count - bytes.count
        }
        bytes.reserveCapacity(65_536)
        var threshold = 8_192
        while remaining > 0, let byte = try await iterator.next() {
            bytes.append(byte)
            remaining -= 1
            if bytes.count >= threshold {
                try Task.checkCancellation()
                try await sendBody(Data(bytes), chunked: chunked, connection)
                bytes.removeAll(keepingCapacity: true)
                threshold = 65_536
            }
        }
        try Task.checkCancellation()
        if slice != nil && remaining > 0 { throw URLError(.badServerResponse) }
        if !bytes.isEmpty { try await sendBody(Data(bytes), chunked: chunked, connection) }
        if chunked { try await send(Data("0\r\n\r\n".utf8), connection) }
    }

    private nonisolated func sendBody(_ data: Data, chunked: Bool, _ connection: NWConnection) async throws {
        if chunked { try await send(Data((String(data.count, radix: 16) + "\r\n").utf8) + data + Data("\r\n".utf8), connection) }
        else { try await send(data, connection) }
    }
    private nonisolated func send(_ data: Data, _ connection: NWConnection) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            connection.send(content: data, completion: .contentProcessed { error in
                if let error { continuation.resume(throwing: error) } else { continuation.resume() }
            })
        }
    }
    private func receiveHeaders(_ connection: NWConnection) async throws -> String {
        var result = Data()
        while result.count < 32_768 {
            let part: Data = try await withCheckedThrowingContinuation { continuation in
                connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { data, _, complete, error in
                    if let error { continuation.resume(throwing: error) }
                    else if let data, !data.isEmpty { continuation.resume(returning: data) }
                    else { continuation.resume(throwing: SourceError.invalidConfiguration(complete ? "请求已关闭" : "空请求")) }
                }
            }
            result += part
            if result.range(of: Data("\r\n\r\n".utf8)) != nil { return String(decoding: result, as: UTF8.self) }
        }
        throw SourceError.invalidConfiguration("代理请求头过大")
    }
}
private final class ListenerGate: @unchecked Sendable {
    private let lock = NSLock()
    private var continuation: CheckedContinuation<UInt16, Error>?
    init(_ continuation: CheckedContinuation<UInt16, Error>) { self.continuation = continuation }
    func finish(_ result: Result<UInt16, Error>) {
        lock.lock()
        let value = continuation
        continuation = nil
        lock.unlock()
        value?.resume(with: result)
    }
}
