import Foundation
import Network

public actor MediaHTTPProxy {
    private let origin: URL
    private let trace: PlaybackTrace?
    private let traceAddress: UUID?
    // BYTERANGE playlists can use the same file for the initialization
    // section and multiple media segments. Keep their routes distinct.
    private struct Route: Hashable {
        let url: URL
        let stage: PlaybackTrace.HTTPStage
    }
    private var firstSegmentSent = false
    private var firstSegmentID: UUID?
    private var playlistBases: [URL: URL] = [:]
    private var closed = false
    private var redirects: MediaRedirectPolicy?
    private let externalOnly: Bool
    private let privateLibrary: Bool
    private let originFormat: String?
    private var initialPlaylists: [URL: Data]
    public nonisolated let exposure: MediaProxyExposure
    private var advertisedHost = "127.0.0.1"
    private let headers: [String: String]
    private let session: URLSession
    private let segmentSession: URLSession?
    private let queue = DispatchQueue(label: "com.cattv.ios.media-proxy", qos: .userInitiated)
    private var listener: NWListener?
    private var listenerGate: ListenerGate?
    private var port: UInt16?
    private var routes: [String: Route] = [:]
    private var reverseRoutes: [Route: String] = [:]
    private var connections: [UUID: NWConnection] = [:]
    private var tasks: [UUID: Task<Void, Never>] = [:]
    public init(origin: URL, headers: [String: String], session: URLSession? = nil, exposure: MediaProxyExposure = .loopback, cacheSegments: Bool = false, initialPlaylists: [URL: Data] = [:], trace: PlaybackTrace? = nil, cacheScope: String = "", cookies: [HTTPCookie] = [], externalOnly: Bool = false, detectedMP4: Bool = false, originFormat: String? = nil) {
        let format = originFormat?.lowercased() ?? ""
        self.originFormat = detectedMP4 ? "mp4" : (MediaAddress.extensions.contains(format) ? format : nil)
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
        let library = (session?.delegate as? MediaBlockDelegate)?.privateLibrary == true
        self.privateLibrary = library
        let jar = library ? session?.configuration.httpCookieStorage : configuration.httpCookieStorage
        for cookie in cookies where (!library && !initialPlaylists.isEmpty) || MediaPolicy.matches(cookie, url: origin) {
            jar?.setCookie(cookie)
        }
        self.session = session ?? URLSession(configuration: configuration, delegate: MediaBlockDelegate(), delegateQueue: nil)
        if cacheSegments && session == nil && !cacheScope.isEmpty && cookies.isEmpty && headers.keys.allSatisfy({ $0.lowercased() == "user-agent" }) {
            let media = URLSessionConfiguration.default
            media.urlCache = SegmentCache.partition(cacheScope)
            // A public segment itself may set a path-scoped cookie needed
            // by its successor. Share only this proxy's ephemeral cookie jar.
            media.httpCookieStorage = configuration.httpCookieStorage
            media.urlCredentialStorage = nil
            media.timeoutIntervalForRequest = 30
            segmentSession = URLSession(configuration: media, delegate: MediaBlockDelegate(), delegateQueue: nil)
        } else { segmentSession = nil }
    }
    public func start() async throws -> URL {
        try Task.checkCancellation()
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
        let assigned: UInt16 = try await withTaskCancellationHandler {
            try await bind(server)
        } onCancel: {
            Task { await self.stop() }
        }
        guard !closed, !Task.isCancelled else { stop(); throw CancellationError() }
        port = assigned
        redirects = MediaRedirectPolicy(restricted: externalOnly, localPort: Int(assigned), host: advertisedHost, trace: trace)
        if !privateLibrary, initialPlaylists[origin] == nil, originFormat == nil, Self.canInspect(origin, headers: headers),
           session.configuration.httpCookieStorage?.cookies(for: origin)?.isEmpty != false {
            await inspectOrigin()
        }
        guard !closed, !Task.isCancelled else { stop(); throw CancellationError() }
        return try address(for: origin)
    }
    private func bind(_ server: NWListener) async throws -> UInt16 {
        guard !closed, !Task.isCancelled else { throw CancellationError() }
        defer { listenerGate = nil }
        return try await withCheckedThrowingContinuation { continuation in
            let gate = ListenerGate(continuation)
            listenerGate = gate
            server.stateUpdateHandler = { [weak server] state in
                switch state {
                case .ready:
                    if let port = server?.port { gate.finish(.success(port.rawValue)) }
                    else { gate.finish(.failure(SourceError.invalidConfiguration("本地播放代理没有端口"))) }
                case .failed(let error): gate.finish(.failure(error))
                case .cancelled: gate.finish(.failure(CancellationError()))
                default: break
                }
            }
            server.start(queue: queue)
        }
    }
    public func stop() {
        closed = true
        listenerGate?.finish(.failure(CancellationError()))
        listenerGate = nil
        port = nil
        playlistBases.removeAll()
        listener?.cancel(); listener = nil
        for task in tasks.values { task.cancel() }
        for connection in connections.values { connection.cancel() }
        tasks.removeAll(); connections.removeAll(); routes.removeAll(); reverseRoutes.removeAll()
        initialPlaylists.removeAll()
        session.invalidateAndCancel()
        segmentSession?.invalidateAndCancel()
    }
    private func address(for url: URL, stage: PlaybackTrace.HTTPStage = .media) throws -> URL {
        let route = Route(url: url, stage: stage)
        let relay = origin.scheme == "cattv-media" && url.scheme == "cattv-media" && url.host == origin.host
        guard relay || ["http", "https"].contains(url.scheme?.lowercased() ?? ""), url.host != nil, let port else { throw SourceError.invalidURL }
        guard url.user == nil, url.password == nil, !MediaPolicy.isLoop(url, port: Int(port), host: advertisedHost) else { throw SourceError.invalidURL }
        let path: String
        if let existing = reverseRoutes[route] { path = existing }
        else {
            guard routes.count < 50_000 else { throw SourceError.invalidConfiguration("播放代理资源数达到上限，请重新播放") }
            let suffix: String
            if initialPlaylists[url] != nil || stage == .child { suffix = "m3u8" }
            else if url == origin, let originFormat { suffix = originFormat }
            else { suffix = url.pathExtension.lowercased() }
            let known = MediaAddress.extensions.union(["m4s", "vtt", "webvtt"])
            path = UUID().uuidString + (known.contains(suffix) ? "." + suffix : "")
            routes[path] = route
            reverseRoutes[route] = path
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
        // Cookie scope alone does not distinguish ports. Never expose a
        // private library session to an alternate origin in a playlist.
        if privateLibrary && !SourceConfiguration.sameServer(url, as: origin) {
            request.httpShouldHandleCookies = false
        }
        let jar = request.httpShouldHandleCookies ? session.configuration.httpCookieStorage : nil
        let updates = (jar?.cookies(for: url) ?? []).filter { MediaPolicy.matches($0, url: url) }
        let value = MediaPolicy.cookieHeader(request.value(forHTTPHeaderField: "Cookie"), updates: updates)
        request.setValue(value, forHTTPHeaderField: "Cookie")
        request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
        return request
    }

    // An extra GET can consume a single-use ticket before the decoder's
    // first request. Only pre-inspect simple unauthenticated public paths.
    // All other URLs still pass through the real GET's HLS prefix check.
    static func canInspect(_ url: URL, headers: [String:String]) -> Bool {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              url.user == nil, url.password == nil, url.query == nil,
              !MediaAddress.extensions.contains(url.pathExtension.lowercased()),
              !["m4s","avi","mpd","wav","vtt","webvtt"].contains(url.pathExtension.lowercased()),
              headers.keys.allSatisfy({ MediaPolicy.transferable.contains($0.lowercased()) }),
              let path = URLComponents(url: url, resolvingAgainstBaseURL: false)?.percentEncodedPath,
              path.utf8.count <= 128 else { return false }
        let ticketFields: Set<String> = ["token","ticket","sig","sign","signature","auth","signed","access","key","once"]
        for part in path.split(separator: "/") {
            guard part.utf8.count <= 24 else { return false }
            let words = part.lowercased().split(whereSeparator: { "-._".contains($0) })
            if words.contains(where: { ticketFields.contains(String($0)) }) { return false }
            for byte in part.utf8 {
                if (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) { continue }
                if ![45,46,95].contains(byte) { return false }
            }
        }
        return true
    }

    private func inspectOrigin() async {
        let request = upstream(origin)
        do {
            var body = try await MediaUpstream.open(request, session: session, policy: redirects)
            defer { body.task.cancel() }
            let http = body.response
            let entire = Self.completePartialLength(http)
            guard (http.statusCode == 200 || entire != nil), http.expectedContentLength <= 2_000_000 else { return }
            var probe = try await Self.prefix(&body)
            guard HLSPlaylistRewriter.isPlaylist(probe) else { return }
            try await Self.finishPlaylist(&probe, body: &body)
            if let entire, probe.count != entire { return }
            guard !closed else { return }
            playlistBases[origin] = http.url ?? origin
            initialPlaylists[origin] = probe
            trace?.http(.media, code: http.statusCode, type: http.mimeType, route: nil, address: traceAddress)
            note("内容探测识别 HLS")
        } catch {
            if !Task.isCancelled { note("媒体探测未完成，等待正式请求 · " + PlaybackTrace.failureCode(error)) }
        }
    }

    private static func reusablePlaylist(_ data: Data) -> Bool {
        data.range(of: Data("#EXT-X-ENDLIST".utf8)) != nil ||
            data.range(of: Data("#EXT-X-STREAM-INF:".utf8)) != nil
    }

    private func playlist(_ data: Data, base: URL, headOnly: Bool) throws -> Data {
        let master = data.range(of: Data("#EXT-X-STREAM-INF".utf8)) != nil
        trace?.http(master ? .master : .child, code: 200, type: "application/vnd.apple.mpegurl", route: nil, address: traceAddress, headOnly: headOnly)
        let rewritten = try HLSPlaylistRewriter.rewriteResources(data, baseURL: base) { target, kind in
            if externalOnly && !CatPawDirectory.external(target) { throw SourceError.invalidURL }
            return try address(for: target, stage: kind).absoluteString
        }
        let header = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: \(rewritten.count)\r\nConnection: close\r\n\r\n"
        var response = Data(header.utf8)
        if !headOnly { response.append(rewritten) }
        return response
    }
    private func serve(_ connection: NWConnection, id: UUID) async {
        defer { connection.cancel(); connections.removeValue(forKey: id); tasks.removeValue(forKey: id) }
        var responseStarted = false
        var headOnly = false
        var isSegment = false
        do {
            let raw = try await receiveHeaders(connection)
            let lines = raw.components(separatedBy: "\r\n")
            let first = (lines.first ?? "").split(separator: " ")
            guard first.count == 3, ["GET", "HEAD"].contains(String(first[0])) else { throw SourceError.invalidConfiguration("不支持的代理请求") }
            headOnly = first[0] == "HEAD"
            let target = first[1].split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false)
            let path = String(target[0]).trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            guard let route = routes[path] else {
                try await send(Data("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), connection)
                return
            }
            let stage = route.stage
            // Local suffix includes any explicit format override. A misleading
            // .m3u8 upstream path must not strip MP4 byte ranges.
            let manifest = path.hasSuffix(".m3u8") || playlistBases[route.url] != nil || stage == .child
            var url = route.url
            if target.count == 2 {
                guard manifest, let reload = Self.reloadURL(url, query: String(target[1])) else {
                    try await send(Data("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".utf8), connection)
                    return
                }
                url = reload
            }
            if let data = initialPlaylists[url] {
                let response = try playlist(data, base: playlistBases[url] ?? url, headOnly: first[0] == "HEAD")
                // Keep validated VOD and variant selections stable across a seek.
                // A live media playlist must instead advance on the next request.
                if first[0] == "GET", !Self.reusablePlaylist(data) {
                    initialPlaylists.removeValue(forKey: url)
                }
                responseStarted = true
                try await send(response, connection)
                return
            }
            let relay = url.scheme == "cattv-media" ? try PluginMediaRuntime.stream(url, trace: trace) : nil
            var request = relay?.1 ?? upstream(url)
            isSegment = stage == .segment && !headOnly
            if isSegment && firstSegmentID == nil {
                firstSegmentID = id
                recordSegment(id, status: "等待响应")
            }
            request.httpMethod = String(first[0])
            request.setValue("identity", forHTTPHeaderField: "Accept-Encoding")
            // The local playlist route survives consumption of the initial probe.
            // Byte offsets into rewritten manifests never match upstream offsets.
            if manifest {
                // HEAD must describe the rewritten bytes. The upstream HEAD
                // length and MIME type refer to a different representation.
                if headOnly && relay == nil { request.httpMethod = "GET" }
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
            let cacheable = stage == .segment && SegmentCache.eligible(request)
            let activeSession = relay?.0 ?? (cacheable ? (segmentSession ?? session) : session)
            var body = try await MediaUpstream.open(request, session: activeSession, policy: relay == nil ? redirects : nil)
            defer { body.task.cancel() }
            let response = body.response
            let mime = response.value(forHTTPHeaderField: "Content-Type") ?? "application/octet-stream"
            let finalURL = response.url ?? url
            trace?.http(stage, code: response.statusCode, type: mime, route: path, address: traceAddress, headOnly: headOnly)
            if privateLibrary && (300..<400).contains(response.statusCode) {
                note("已阻止私有媒体库重定向")
                throw URLError(.badServerResponse)
            }
            if !headOnly, response.statusCode == 206,
               let requested = request.value(forHTTPHeaderField: "Range"), !requested.contains(","),
               !Self.acceptsPartial(response, requested: requested) {
                note("上游返回的媒体字节区间与请求不符")
                throw URLError(.badServerResponse)
            }
            let hint = mime.lowercased().contains("mpegurl") || finalURL.pathExtension.lowercased() == "m3u8"
                || url.pathExtension.lowercased() == "m3u8" || stage == .child
            // A signed, extensionless playlist can first arrive on the player's
            // bytes=0- request. Only inspect a 206 that covers the entire file.
            let entire = Self.completePartialLength(response)
            let whole = response.statusCode == 200 || entire != nil
            var buffer = Data()
            if request.httpMethod != "HEAD" && whole && (stage == .media || stage == .child || hint) {
                buffer = try await Self.prefix(&body)
            }
            let segment = isSegment && [200,206].contains(response.statusCode)
            if isSegment && !segment { recordSegment(id, status: "HTTP " + String(response.statusCode)) }
            if segment && buffer.isEmpty {
                guard let chunk = try await body.next() else {
                    note("分片应答没有有效字节")
                    throw URLError(.badServerResponse)
                }
                buffer = chunk
            }
            if segment && whole {
                // A sign-in page can start with a single "<" callback. Do
                // not hold normal binary data waiting for another block.
                while buffer.count < 16, let firstByte = buffer.first,
                      [9,10,13,32,60,123,239].contains(firstByte),
                      let chunk = try await body.next(probing: true) { buffer.append(chunk) }
                if Self.isErrorPage(buffer) {
                    note("分片返回网页或接口错误，未交给解码器")
                    throw URLError(.badServerResponse)
                }
            }
            if whole, HLSPlaylistRewriter.isPlaylist(buffer) {
                try await Self.finishPlaylist(&buffer, body: &body)
                if let entire {
                    guard buffer.count == entire else {
                        note("206 播放列表长度与响应范围不符")
                        throw URLError(.badServerResponse)
                    }
                    note("上游 206 覆盖完整播放列表，已校验长度")
                }
                // Send a new 200 representation. Its offsets and byte count
                // differ from the original range, even for a full-file 206.
                let manifestBody = try playlist(buffer, base: finalURL, headOnly: headOnly)
                if target.count == 1 { playlistBases[url] = finalURL }
                // Retain the first verified root VOD or master just like the
                // startup probe. Reopening on seek must not replay a ticket.
                // Never pin an advancing media playlist after its first GET.
                if url == origin && (headOnly || Self.reusablePlaylist(buffer)) {
                    initialPlaylists[url] = buffer
                }
                responseStarted = true
                try await send(manifestBody, connection)
                return
            }
            if hint && request.httpMethod != "HEAD" && whole && (mime.contains("html") || buffer.first == 60) {
                note("播放列表返回网页")
                throw SourceError.invalidURL
            }
            // Range probes (including bytes=0-1) must work on large files as
            // well. Bound skipped bytes, not file size. The body stays streamed.
            let length = response.expectedContentLength
            var slice: Range<Int>?
            if response.statusCode == 200, length >= 0, length <= Int64(Int.max),
               request.value(forHTTPHeaderField: "If-Range") == nil,
               ["", "identity"].contains(response.value(forHTTPHeaderField: "Content-Encoding")?.lowercased() ?? ""),
               let value = request.value(forHTTPHeaderField: "Range"),
               let range = Self.boundedSlice(value, length: Int(length)) {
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
            let chunked = slice == nil && response.value(forHTTPHeaderField: "Content-Length") == nil && !headOnly
            if chunked { fields += "Transfer-Encoding: chunked\r\n" }
            responseStarted = true
            try await send(Data((fields + "\r\n").utf8), connection)
            if headOnly { return }
            let transfer = body.task
            let sent = try await withTaskCancellationHandler {
                try await pump(body, prefix: buffer, slice: slice, chunked: chunked, segment: segment, connection: connection)
            } onCancel: {
                transfer.cancel()
            }
            if segment {
                if slice == nil, let size = response.value(forHTTPHeaderField: "Content-Length").flatMap(Int.init),
                   size != sent { throw URLError(.badServerResponse) }
                recordSegment(id, status: "已送出 " + String(sent) + " 字节")
            }
        } catch {
            if isSegment {
                let status = Task.isCancelled ? "已取消" : (responseStarted ? "传输中断" : "未取得有效响应")
                recordSegment(id, status: status)
            }
            if !Task.isCancelled { note(responseStarted ? "媒体传输中断" : "代理未取得有效响应") }
            if !Task.isCancelled && !responseStarted {
                let body = Data("媒体代理请求失败".utf8)
                let head = "HTTP/1.1 502 Bad Gateway\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
                let reply = headOnly ? Data(head.utf8) : Data(head.utf8) + body
                do { try await send(reply, connection) } catch { connection.cancel() }
            }
        }
    }
    // Low-latency HLS clients append reload directives to an opaque local
    // route. Never let the client replace signed parameters or add arbitrary
    // fields. Keep the original percent encoding and order byte-for-byte.
    static func reloadURL(_ url: URL, query: String) -> URL? {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? ""),
              !query.isEmpty, query.utf8.count <= 128,
              var parts = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        var keys = Set((parts.queryItems ?? []).map(\.name))
        for item in query.split(separator: "&", omittingEmptySubsequences: false) {
            let pair = item.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard pair.count == 2, keys.insert(String(pair[0])).inserted else { return nil }
            switch pair[0] {
            case "_HLS_msn", "_HLS_part":
                guard pair[1].utf8.allSatisfy({ (48...57).contains($0) }), UInt64(pair[1]) != nil else { return nil }
            case "_HLS_skip":
                guard pair[1] == "YES" || pair[1] == "v2" else { return nil }
            default: return nil
            }
        }
        guard !keys.contains("_HLS_part") || keys.contains("_HLS_msn") else { return nil }
        let previous = parts.percentEncodedQuery ?? ""
        parts.percentEncodedQuery = previous.isEmpty ? query : previous + "&" + query
        return parts.url
    }

    private func note(_ event: String) {
        guard !closed, let trace, trace.currentAddressID == traceAddress else { return }
        trace.mark(event)
    }

    private func recordSegment(_ id: UUID, status: String) {
        guard !closed, let trace, trace.currentAddressID == traceAddress else { return }
        if firstSegmentID == id { trace.set("首个分片传输", status) }
        trace.set("分片传输", status)
    }

    private func segmentSent() {
        guard !firstSegmentSent, !closed, let trace, trace.currentAddressID == traceAddress else { return }
        firstSegmentSent = true
        trace.set("首段送达", String(trace.elapsed) + " ms")
        trace.mark("首批分片字节已送入本地连接")
    }

    // Some CDNs reply 200 even for a sign-in page or a JSON error.
    // Check bytes, not a frequently inaccurate MIME type. Binary media,
    // including encrypted blocks and ordinary WebVTT, remains untouched.
    static func isErrorPage(_ prefix: Data) -> Bool {
        let head = String(decoding: prefix.prefix(256), as: UTF8.self)
            .trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
            .lowercased()
        if ["<!doctype html", "<html", "<head>", "<body>", "<error>"].contains(where: { head.hasPrefix($0) }) { return true }
        guard head.hasPrefix("{") else { return false }
        let key = head.dropFirst().drop(while: { $0.isWhitespace })
        return ["\"error\"", "\"code\"", "\"message\"", "\"success\""].contains(where: { key.hasPrefix($0) })
    }

    private static func contentRange(_ response: HTTPURLResponse) -> (first: Int, last: Int, size: Int?)? {
        guard let raw = response.value(forHTTPHeaderField: "Content-Range") else { return nil }
        let header = raw.lowercased().trimmingCharacters(in: .whitespaces)
        guard header.hasPrefix("bytes ") else { return nil }
        let parts = header.dropFirst(6).split(separator: "/", omittingEmptySubsequences: false)
        guard parts.count == 2 else { return nil }
        let span = parts[0].split(separator: "-", omittingEmptySubsequences: false)
        guard span.count == 2, let first = Int(span[0]), let last = Int(span[1]),
              first >= 0, last >= first, last < Int.max else { return nil }
        if let length = response.value(forHTTPHeaderField: "Content-Length"),
           Int(length) != last - first + 1 { return nil }
        if parts[1] == "*" { return (first, last, nil) }
        guard let size = Int(parts[1]), last < size else { return nil }
        return (first, last, size)
    }

    private static func completePartialLength(_ response: HTTPURLResponse) -> Int? {
        guard response.statusCode == 206, let span = contentRange(response),
              let size = span.size, span.first == 0, span.last + 1 == size, size <= 2_000_000,
              ["", "identity"].contains(response.value(forHTTPHeaderField: "Content-Encoding")?.lowercased() ?? "")
        else { return nil }
        return size
    }

    // A CDN returning bytes from offset zero for a later seek corrupts the
    // stream. Accept a capped reply if it starts exactly where requested.
    static func acceptsPartial(_ response: HTTPURLResponse, requested: String) -> Bool {
        guard let span = contentRange(response) else { return false }
        let range = requested.lowercased().trimmingCharacters(in: .whitespaces)
        if span.size == nil, range.hasPrefix("bytes=-") {
            guard let suffix = Int(range.dropFirst(7)) else { return false }
            return span.last - span.first + 1 <= suffix
        }
        guard let expected = requestedRange(range, length: span.size ?? Int.max) else { return false }
        return expected.lowerBound == span.first && expected.contains(span.last)
    }

    static func boundedSlice(_ raw: String, length: Int) -> Range<Int>? {
        guard let range = requestedRange(raw, length: length),
              range.isEmpty || range.lowerBound <= 4_194_304 else { return nil }
        return range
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

    // Read only enough blocks to identify an HLS prefix. Keep all bytes in
    // the last block for the eventual binary stream, including a short Range.
    private static func prefix(_ body: inout MediaUpstream) async throws -> Data {
        var data = Data()
        while data.count < 512, let chunk = try await body.next(probing: true) {
            data.append(chunk)
            let head = data.prefix(512)
            if HLSPlaylistRewriter.isPlaylist(head) { break }
            let value = head.drop(while: { [9,10,13,32,239,187,191].contains($0) })
            if let first = value.first, first != 35 { break }
            if value.count >= 8 { break }
        }
        return data
    }

    private static func finishPlaylist(_ data: inout Data, body: inout MediaUpstream) async throws {
        guard data.count <= 2_000_000 else { throw SourceError.invalidConfiguration("播放列表过大") }
        while let chunk = try await body.next() {
            guard chunk.count <= 2_000_000 - data.count else { throw SourceError.invalidConfiguration("播放列表过大") }
            data.append(chunk)
        }
    }

    private nonisolated func pump(_ input: MediaUpstream, prefix: Data,
        slice: Range<Int>?, chunked: Bool, segment: Bool, connection: NWConnection) async throws -> Int {
        var first = segment
        var body = input
        var skip = slice?.lowerBound ?? 0
        var remaining = slice?.count ?? Int.max
        var chunk = prefix
        while remaining > 0 {
            try Task.checkCancellation()
            if chunk.isEmpty {
                guard let next = try await body.next() else { break }
                chunk = next
            }
            let offset = min(skip, chunk.count)
            skip -= offset
            let count = min(remaining, chunk.count - offset)
            if count > 0 {
                let data = offset == 0 && count == chunk.count ? chunk : Data(chunk.dropFirst(offset).prefix(count))
                try await sendBody(data, chunked: chunked, connection)
                if first {
                    first = false
                    await segmentSent()
                }
                remaining -= count
            }
            chunk = Data()
        }
        try Task.checkCancellation()
        if slice != nil && remaining > 0 { throw URLError(.badServerResponse) }
        if chunked { try await send(Data("0\r\n\r\n".utf8), connection) }
        return (slice?.count ?? Int.max) - remaining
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
