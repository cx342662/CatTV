import XCTest
import Foundation
@testable import CatTVCore

private final class ProxyFixtureProtocol: URLProtocol, @unchecked Sendable {
    typealias Handler = (URLRequest) throws -> (Int, [String: String], Data)
    private static let lock = NSLock()
    private static var handler: Handler?
    static func install(_ value: @escaping Handler) { lock.lock(); handler = value; lock.unlock() }
    private static func current() -> Handler? { lock.lock(); defer { lock.unlock() }; return handler }
    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "proxy-fixture.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        do {
            guard let handler = Self.current(), let url = request.url else { throw SourceError.invalidURL }
            let (status, headers, data) = try handler(request)
            if url.lastPathComponent == "pending.mp4" { return }
            guard let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: headers) else { throw SourceError.invalidURL }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            if url.lastPathComponent == "blocks.m4s" {
                for offset in stride(from: 0, to: data.count, by: 16_381) {
                    client?.urlProtocol(self, didLoad: data.subdata(in: offset..<min(data.count, offset + 16_381)))
                }
            } else {
                client?.urlProtocol(self, didLoad: data)
            }
            client?.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
    override func stopLoading() {}
}
final class MediaProxyTests: XCTestCase {
    private func upstream(blocks: Bool = true, privateLibrary: Bool = false) -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ProxyFixtureProtocol.self]
        if !blocks { return URLSession(configuration: configuration) }
        return URLSession(configuration: configuration, delegate: MediaBlockDelegate(privateLibrary: privateLibrary), delegateQueue: nil)
    }

    func testLibraryMediaSessionHasIndependentLongLivedBlockTransport() throws {
        let listing = FileLibrary.session()
        let media = FileLibrary.mediaSession()
        let next = FileLibrary.mediaSession()
        defer { listing.invalidateAndCancel(); media.invalidateAndCancel(); next.invalidateAndCancel() }
        XCTAssertEqual(listing.configuration.timeoutIntervalForResource, 120)
        XCTAssertNil(listing.configuration.httpCookieStorage)
        XCTAssertGreaterThan(media.configuration.timeoutIntervalForResource, 6 * 60 * 60)
        XCTAssertEqual(media.configuration.timeoutIntervalForRequest, 30)
        XCTAssertNil(media.configuration.urlCache)
        XCTAssertNil(media.configuration.urlCredentialStorage)
        XCTAssertTrue(try XCTUnwrap(media.delegate as? MediaBlockDelegate).privateLibrary)
        let jar = try XCTUnwrap(media.configuration.httpCookieStorage)
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .domain:"proxy-fixture.invalid", .path:"/", .name:"private-session", .value:"first"
        ]))
        jar.setCookie(cookie)
        XCTAssertEqual(jar.cookies?.first?.name, cookie.name)
        XCTAssertTrue(next.configuration.httpCookieStorage?.cookies?.isEmpty != false)
    }

    func testLibraryPlaylistRestrictsCredentialsToOriginAndRejectsRedirects() async throws {
        let origin = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/auth/index.m3u8"))
        let cookie = try XCTUnwrap(HTTPCookie(properties: [
            .domain:"proxy-fixture.invalid", .path:"/auth", .name:"private-session", .value:"first"
        ]))
        let list = Data("""
        #EXTM3U
        #EXTINF:4,
        local.m4s
        #EXTINF:4,
        https://proxy-fixture.invalid:9443/auth/other.m4s
        #EXTINF:4,
        moved.m4s
        #EXT-X-ENDLIST
        """.utf8)
        ProxyFixtureProtocol.install { request in
            let url = try XCTUnwrap(request.url)
            if url.port == 9443 {
                XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
                XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
                XCTAssertFalse(request.httpShouldHandleCookies)
            } else {
                XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "private")
                XCTAssertTrue(request.value(forHTTPHeaderField: "Cookie")?.contains("private-session=first") == true)
            }
            if url.lastPathComponent == "moved.m4s" {
                return (302, ["Location":"/auth/forbidden.m4s"], Data())
            }
            XCTAssertNotEqual(url.lastPathComponent, "forbidden.m4s")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Range"), "bytes=4-7")
            return (206, ["Content-Type":"video/mp4", "Content-Length":"4", "Content-Range":"bytes 4-7/8"], Data("body".utf8))
        }
        let proxy = MediaHTTPProxy(origin: origin, headers: ["Authorization":"private"],
                                   session: upstream(privateLibrary: true), initialPlaylists: [origin:list], cookies: [cookie])
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (body, _) = try await URLSession.shared.data(from: local)
        let urls = String(decoding: body, as: UTF8.self).split(separator: "\n").filter { $0.hasPrefix("http://") }
        XCTAssertEqual(urls.count, 3)
        for (index, line) in urls.enumerated() {
            var request = URLRequest(url: try XCTUnwrap(URL(string: String(line))))
            request.setValue("bytes=4-7", forHTTPHeaderField: "Range")
            let (bytes, raw) = try await URLSession.shared.data(for: request)
            XCTAssertEqual((raw as? HTTPURLResponse)?.statusCode, index == 2 ? 502 : 206)
            if index < 2 { XCTAssertEqual(bytes, Data("body".utf8)) }
        }
    }

    func testRedirectCookiePathAndCrossOriginCredentialBoundaries() throws {
        let source = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/auth/media"))
        let target = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/play/list"))
        let cdn = try XCTUnwrap(URL(string: "https://cdn.invalid/stream"))
        let trace = PlaybackTrace()
        let policy = MediaRedirectPolicy(trace: trace)
        let jar = try XCTUnwrap(URLSessionConfiguration.ephemeral.httpCookieStorage)
        let cookie = try XCTUnwrap(HTTPCookie(properties: [.domain:"proxy-fixture.invalid", .path:"/auth", .name:"limited", .value:"old"]))
        jar.setCookie(cookie)
        var original = URLRequest(url: source)
        original.allHTTPHeaderFields = ["Authorization":"sensitive", "Cookie":"limited=old; site=on",
                                        "Range":"bytes=3-9", "X-Secret":"secret", "Referer":"https://proxy-fixture.invalid/path?code=private"]
        let fields = ["Set-Cookie":"fresh=next; Path=/play; Secure"]
        let redirect = try XCTUnwrap(HTTPURLResponse(url: source, statusCode: 302, httpVersion: nil, headerFields: fields))
        let same = try XCTUnwrap(policy.redirect(from: original, response: redirect, to: URLRequest(url: target), storage: jar))
        let header = try XCTUnwrap(same.value(forHTTPHeaderField: "Cookie"))
        XCTAssertFalse(header.contains("limited="))
        XCTAssertTrue(header.contains("site=on"))
        XCTAssertTrue(header.contains("fresh=next"))
        XCTAssertEqual(same.value(forHTTPHeaderField: "Authorization"), "sensitive")
        for code in [301,302,307,308] {
            let http = try XCTUnwrap(HTTPURLResponse(url: source, statusCode: code, httpVersion: nil, headerFields: nil))
            var proposed = original
            proposed.url = cdn
            let forwarded = try XCTUnwrap(policy.redirect(from: original, response: http, to: proposed, storage: jar))
            XCTAssertNil(forwarded.value(forHTTPHeaderField: "Cookie"))
            XCTAssertNil(forwarded.value(forHTTPHeaderField: "Authorization"))
            XCTAssertNil(forwarded.value(forHTTPHeaderField: "X-Secret"))
            XCTAssertEqual(forwarded.value(forHTTPHeaderField: "Range"), "bytes=3-9")
            XCTAssertEqual(forwarded.value(forHTTPHeaderField: "Referer"), "https://proxy-fixture.invalid/")
        }
        XCTAssertTrue(trace.report.contains("308 跨源"))
        for privateValue in ["proxy-fixture.invalid", "cdn.invalid", "sensitive", "limited=old", "code=private"] {
            XCTAssertFalse(trace.report.contains(privateValue))
        }
    }

    func testRedirectRejectsCrossOriginPOSTConfigAndTLSDowngrade() throws {
        let policy = MediaRedirectPolicy()
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/media"))
        let config = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/media?%65xt=private"))
        let other = try XCTUnwrap(URL(string: "https://cdn.invalid/route"))
        let insecure = try XCTUnwrap(URL(string: "http://proxy-fixture.invalid/media"))
        for code in [307,308] {
            let http = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: code, httpVersion: nil, headerFields: nil))
            var post = URLRequest(url: url)
            post.httpMethod = "POST"
            post.httpBody = Data("payload".utf8)
            XCTAssertNil(policy.redirect(from: post, response: http, to: URLRequest(url: other), storage: nil))
            XCTAssertNil(policy.redirect(from: URLRequest(url: url), response: http, to: URLRequest(url: insecure), storage: nil))
            let special = try XCTUnwrap(HTTPURLResponse(url: config, statusCode: code, httpVersion: nil, headerFields: nil))
            XCTAssertNil(policy.redirect(from: URLRequest(url: config), response: special, to: URLRequest(url: other), storage: nil))
        }
    }

    func testLowLatencyReloadPreservesSignedQueryOnlyOnManifest() async throws {
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/list.m3u8?sign=a%2Bb%3D"))
        let directives = "_HLS_msn=42&_HLS_part=3&_HLS_skip=v2"
        ProxyFixtureProtocol.install { request in
            XCTAssertEqual(request.url?.query, "sign=a%2Bb%3D&" + directives)
            XCTAssertNil(request.value(forHTTPHeaderField: "Range"))
            return (200, ["Content-Type":"application/vnd.apple.mpegurl"], Data("#EXTM3U\n#EXTINF:4,\ns.ts\n".utf8))
        }
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let reload = try XCTUnwrap(URL(string: local.absoluteString + "?" + directives))
        let (manifest, response) = try await URLSession.shared.data(from: reload)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 200)
        XCTAssertFalse(String(decoding: manifest, as: UTF8.self).contains("sign="))
        for unsafe in ["sign=replace","_HLS_part=1","_HLS_msn=0&_HLS_msn=2", "_HLS_msn=-1", "_HLS_skip=no"] {
            XCTAssertNil(MediaHTTPProxy.reloadURL(url, query: unsafe))
        }
        let segment = try XCTUnwrap(String(decoding: manifest, as: UTF8.self).split(separator: "\n").last)
        let invalid = try XCTUnwrap(URL(string: String(segment) + "?" + directives))
        let (_, rejected) = try await URLSession.shared.data(from: invalid)
        XCTAssertEqual((rejected as? HTTPURLResponse)?.statusCode, 400)
    }

    func testInitializationAndSegmentUsingOneFileHaveDistinctDiagnostics() async throws {
        let list = Data("#EXTM3U\n#EXT-X-MAP:URI=\"x.mp4\",BYTERANGE=\"4@0\"\n#EXTINF:3,\n#EXT-X-BYTERANGE:4@4\nx.mp4\n#EXT-X-ENDLIST\n".utf8)
        ProxyFixtureProtocol.install { request in
            let first = request.value(forHTTPHeaderField: "Range") == "bytes=0-3"
            let fields = ["Content-Type":"video/mp4","Content-Length":"4","Content-Range": first ? "bytes 0-3/8" : "bytes 4-7/8"]
            return (206, fields, Data(first ? "init".utf8 : "data".utf8))
        }
        let trace = PlaybackTrace()
        let root = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/main.m3u8"))
        let proxy = MediaHTTPProxy(origin: root, headers: [:], session: upstream(), initialPlaylists: [root:list], trace: trace)
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (body, _) = try await URLSession.shared.data(from: local)
        let playlist = String(decoding: body, as: UTF8.self)
        let map = try XCTUnwrap(playlist.split(separator: "\"").dropFirst().first)
        let part = try XCTUnwrap(playlist.split(separator: "\n").first { $0.hasPrefix("http://") })
        XCTAssertNotEqual(map, part)
        var request = URLRequest(url: try XCTUnwrap(URL(string: String(map))))
        request.setValue("bytes=0-3", forHTTPHeaderField: "Range")
        let (initial, _) = try await URLSession.shared.data(for: request)
        XCTAssertEqual(initial, Data("init".utf8))
        XCTAssertTrue(trace.report.contains("初始化分片 HTTP 206"))
        XCTAssertFalse(trace.report.contains("首个分片 HTTP 206"))
        request.url = try XCTUnwrap(URL(string: String(part)))
        request.setValue("bytes=4-7", forHTTPHeaderField: "Range")
        let (media, _) = try await URLSession.shared.data(for: request)
        XCTAssertEqual(media, Data("data".utf8))
        XCTAssertTrue(trace.report.contains("首个分片 HTTP 206"))
    }

    func testSuccessfulHeaderWithErrorPageIsNotSuccessfulSegment() async throws {
        let list = Data("#EXTM3U\n#EXTINF:2,\nfail.ts\n#EXT-X-ENDLIST\n".utf8)
        ProxyFixtureProtocol.install { _ in
            (200, ["Content-Type":"video/mp2t"], Data("<html>login-required-private</html>".utf8))
        }
        let trace = PlaybackTrace()
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/main.m3u8"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream(), initialPlaylists: [url:list], trace: trace)
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (manifest, _) = try await URLSession.shared.data(from: local)
        let path = try XCTUnwrap(String(decoding: manifest, as: UTF8.self).split(separator: "\n").first { $0.hasPrefix("http://") })
        let part = try XCTUnwrap(URL(string: String(path)))
        let (body, response) = try await URLSession.shared.data(from: part)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 502)
        XCTAssertFalse(String(decoding: body, as: UTF8.self).contains("login-required-private"))
        XCTAssertTrue(trace.report.contains("首个分片 HTTP 200"))
        XCTAssertTrue(trace.report.contains("未取得有效响应"))
        XCTAssertFalse(trace.report.contains("首批分片字节"))
        XCTAssertFalse(trace.report.contains("login-required-private"))
    }

    func testHTMLAndJSONFailuresAreNotMediaPayloads() {
        XCTAssertTrue(MediaHTTPProxy.isErrorPage(Data("\u{FEFF}  <!DOCTYPE HTML>".utf8)))
        XCTAssertTrue(MediaHTTPProxy.isErrorPage(Data(#"{"error":"denied"}"#.utf8)))
        XCTAssertFalse(MediaHTTPProxy.isErrorPage(Data("WEBVTT\n".utf8)))
        XCTAssertFalse(MediaHTTPProxy.isErrorPage(Data([0x47,0x41,0x00,0x19])))
    }

    func testCancelBeforeUpstreamHeadersReturnsCancellation() async throws {
        let started = expectation(description: "upstream request started")
        ProxyFixtureProtocol.install { _ in
            started.fulfill()
            return (200, [:], Data())
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/pending.mp4"))
        let session = upstream()
        defer { session.invalidateAndCancel() }
        let operation = Task {
            let request = URLRequest(url: url, timeoutInterval: 5)
            _ = try await MediaUpstream.open(request, session: session, policy: MediaRedirectPolicy())
        }
        await fulfillment(of: [started], timeout: 3)
        operation.cancel()
        do {
            try await operation.value
            XCTFail("Cancelled task unexpectedly returned a response")
        } catch is CancellationError {}
    }

    func testPlaylistHeadDescribesRewrittenBytes() async throws {
        let playlist = Data("#EXTM3U\n#EXTINF:3,\ns.ts\n#EXT-X-ENDLIST\n".utf8)
        ProxyFixtureProtocol.install { request in
            XCTAssertEqual(request.httpMethod, "GET")
            XCTAssertNil(request.value(forHTTPHeaderField: "Range"))
            return (200, ["Content-Type":"text/plain", "Content-Length":String(playlist.count)], playlist)
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/list.m3u8"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        var head = URLRequest(url: local)
        head.httpMethod = "HEAD"
        head.setValue("bytes=0-1", forHTTPHeaderField: "Range")
        let (empty, raw) = try await URLSession.shared.data(for: head)
        let info = try XCTUnwrap(raw as? HTTPURLResponse)
        XCTAssertEqual(info.statusCode, 200)
        XCTAssertTrue(empty.isEmpty)
        XCTAssertEqual(info.mimeType, "application/vnd.apple.mpegurl")
        let (body, _) = try await URLSession.shared.data(from: local)
        XCTAssertNotEqual(body.count, playlist.count)
        XCTAssertEqual(info.value(forHTTPHeaderField: "Content-Length"), String(body.count))
    }

    func testMismatchedSeekRangeNeverReachesDecoder() async throws {
        ProxyFixtureProtocol.install { _ in
            (206, ["Content-Type":"video/mp4","Content-Range":"bytes 0-3/64","Content-Length":"4"], Data([1,2,3,4]))
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/seek.mp4"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        var request = URLRequest(url: local)
        request.setValue("bytes=16-19", forHTTPHeaderField: "Range")
        let (_, response) = try await URLSession.shared.data(for: request)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 502)
    }

    func testPartialMetadataAllowsCappedDeliveryAtTheRightOffset() throws {
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/movie.mp4"))
        func check(_ header: String, _ requested: String) throws -> Bool {
            let fields = ["Content-Range": header, "Content-Length":"4"]
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 206, httpVersion: "HTTP/1.1", headerFields: fields))
            return MediaHTTPProxy.acceptsPartial(response, requested: requested)
        }
        XCTAssertTrue(try check("bytes 2-5/64", "bytes=2-"))
        XCTAssertTrue(try check("bytes 60-63/64", "bytes=-4"))
        XCTAssertTrue(try check("bytes 2-5/*", "bytes=2-8"))
        XCTAssertFalse(try check("bytes 2-5/64", "bytes=2-4"))
        XCTAssertFalse(try check("bytes 2-4/64", "bytes=2-5"))
        XCTAssertFalse(try check("bytes 2-5/4", "bytes=2-5"))
        XCTAssertFalse(try check("bytes 2-5/64", "bytes=-4"))
        XCTAssertFalse(try check("bytes */64", "bytes=2-5"))
    }

    func testSegmentBlockBoundariesAndIgnoredRangeAfterSeek() async throws {
        let bytes = Data((0..<900_013).map { UInt8($0 % 251) })
        ProxyFixtureProtocol.install { request in
            if request.url?.lastPathComponent == "master.m3u8" {
                return (200, ["Content-Type":"application/vnd.apple.mpegurl"],
                        Data("#EXTM3U\n#EXTINF:7,\nblocks.m4s\n#EXT-X-ENDLIST\n".utf8))
            }
            XCTAssertEqual(request.url?.lastPathComponent, "blocks.m4s")
            return (200, ["Content-Type":"video/mp4","Content-Length":String(bytes.count)], bytes)
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/master.m3u8"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (playlist, _) = try await URLSession.shared.data(from: local)
        let row = try XCTUnwrap(String(decoding: playlist, as: UTF8.self).split(separator: "\n").first { $0.hasPrefix("http://") })
        let segment = try XCTUnwrap(URL(string: String(row)))
        for part in [0..<bytes.count, 16_380..<16_386, 540_003..<870_007] {
            var request = URLRequest(url: segment, cachePolicy: .reloadIgnoringLocalCacheData)
            request.timeoutInterval = 10
            request.setValue("bytes=\(part.lowerBound)-\(part.upperBound-1)", forHTTPHeaderField: "Range")
            let (received, reply) = try await URLSession.shared.data(for: request)
            XCTAssertEqual((reply as? HTTPURLResponse)?.statusCode, 206)
            XCTAssertEqual(received, bytes.subdata(in: part))
        }
    }

    func testInjectedSessionKeepsItsOwnByteStream() async throws {
        let payload = Data((0..<80_001).map { UInt8(truncatingIfNeeded: $0) })
        ProxyFixtureProtocol.install { _ in
            (200, ["Content-Type":"video/mp4","Content-Length":String(payload.count)], payload)
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/movie.mp4"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream(blocks: false))
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (received, _) = try await URLSession.shared.data(from: local)
        XCTAssertEqual(received, payload)
    }
    func testRangeAndHeadersSurviveActualLoopbackTransport() async throws {
        ProxyFixtureProtocol.install { request in
            XCTAssertEqual(request.value(forHTTPHeaderField: "Referer"), "https://site.invalid/")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Range"), "bytes=2-5")
            return (206, ["Content-Type": "video/mp4", "Content-Length": "4", "Content-Range": "bytes 2-5/10"], Data("2345".utf8))
        }
        let proxy = MediaHTTPProxy(origin: try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/media.mp4")), headers: ["Referer": "https://site.invalid/"], session: upstream())
        do {
            let local = try await proxy.start()
            XCTAssertEqual(local.host, "127.0.0.1")
            var request = URLRequest(url: local)
            request.setValue("bytes=2-5", forHTTPHeaderField: "Range")
            request.timeoutInterval = 10
            let (data, response) = try await URLSession.shared.data(for: request)
            XCTAssertEqual(data, Data("2345".utf8))
            XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 206)
            XCTAssertEqual((response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Range"), "bytes 2-5/10")
            await proxy.stop()
        } catch { await proxy.stop(); throw error }
    }
    func testHLSPlaylistAndSegmentUseOpaqueLocalRoutes() async throws {
        ProxyFixtureProtocol.install { request in
            XCTAssertEqual(request.value(forHTTPHeaderField: "X-Test"), "kept")
            if request.url?.path == "/master.m3u8" {
                let playlist = Data("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n#EXTINF:5,\nsegment.ts\n".utf8)
                return (200, ["Content-Type": "application/vnd.apple.mpegurl"], playlist)
            }
            return (200, ["Content-Type": "video/mp2t", "Content-Length": "3"], Data([1, 2, 3]))
        }
        let proxy = MediaHTTPProxy(origin: try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/master.m3u8")), headers: ["X-Test": "kept"], session: upstream())
        do {
            let local = try await proxy.start()
            let (data, _) = try await URLSession.shared.data(from: local)
            let playlist = String(decoding: data, as: UTF8.self)
            XCTAssertTrue(playlist.contains("URI=\"http://127.0.0.1:"))
            XCTAssertFalse(playlist.contains("proxy-fixture.invalid"))
            let address = try XCTUnwrap(playlist.components(separatedBy: "\n").first { $0.hasPrefix("http://") })
            let (segment, response) = try await URLSession.shared.data(from: XCTUnwrap(URL(string: address)))
            XCTAssertEqual(segment, Data([1, 2, 3]))
            XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 200)
            let unknown = local.deletingLastPathComponent().appendingPathComponent("unknown")
            let (_, missing) = try await URLSession.shared.data(from: unknown)
            XCTAssertEqual((missing as? HTTPURLResponse)?.statusCode, 404)
            await proxy.stop()
        } catch { await proxy.stop(); throw error }
    }

    func testSignedAndTypedMediaDoNotConsumeAnExtraGETBeforeSeek() async throws {
        let requests = expectation(description: "player range requests only")
        requests.expectedFulfillmentCount = 3
        requests.assertForOverFulfill = true
        ProxyFixtureProtocol.install { request in
            requests.fulfill()
            XCTAssertEqual(request.value(forHTTPHeaderField: "Range"), "bytes=8-11")
            if request.url?.path == "/stream" {
                XCTAssertEqual(request.url?.query, "ticket=a%2Bb%3D")
            }
            return (206, ["Content-Range":"bytes 8-11/256", "Content-Length":"4", "Content-Type":"video/mp4"], Data("seek".utf8))
        }
        let entries: [(String, String?)] = [("/stream?ticket=a%2Bb%3D", nil), ("/video", "mp4"), ("/wrong.m3u8", "mp4")]
        for (path, hint) in entries {
            let origin = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid" + path))
            let proxy = MediaHTTPProxy(origin: origin, headers: [:], session: upstream(), originFormat: hint)
            let local = try await proxy.start()
            defer { Task { await proxy.stop() } }
            XCTAssertEqual(local.pathExtension, hint ?? "")
            XCTAssertNil(local.query)
            var request = URLRequest(url: local)
            request.setValue("bytes=8-11", forHTTPHeaderField: "Range")
            let (data, response) = try await URLSession.shared.data(for: request)
            XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 206)
            XCTAssertEqual(data, Data("seek".utf8))
        }
        await fulfillment(of: [requests], timeout: 2)
    }

    func testSignedHLSUsesPlayerGETAndStillRewritesTheFirstPlaylist() async throws {
        let source = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/live?sign=a%2Bb"))
        let requests = expectation(description: "one real HLS request")
        requests.assertForOverFulfill = true
        ProxyFixtureProtocol.install { request in
            requests.fulfill()
            XCTAssertEqual(request.url, source)
            return (200, ["Content-Type":"text/plain"], Data("\u{FEFF}\n#EXTM3U\n#EXTINF:3,\nclip.ts?token=hidden\n#EXT-X-ENDLIST\n".utf8))
        }
        let proxy = MediaHTTPProxy(origin: source, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        XCTAssertEqual(local.pathExtension, "")
        let (data, response) = try await URLSession.shared.data(from: local)
        XCTAssertEqual(response.mimeType, "application/vnd.apple.mpegurl")
        XCTAssertTrue(String(decoding: data, as: UTF8.self).contains("127.0.0.1"))
        XCTAssertFalse(String(decoding: data, as: UTF8.self).contains("hidden"))
        let reopen = URLRequest(url: local, cachePolicy: .reloadIgnoringLocalCacheData)
        let (again, _) = try await URLSession.shared.data(for: reopen)
        XCTAssertEqual(data, again)
        await fulfillment(of: [requests], timeout: 2)
    }

    func testInspectionSkipsCredentialsAndOpaquePathTickets() throws {
        let root = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/"))
        XCTAssertTrue(MediaHTTPProxy.canInspect(root.appendingPathComponent("live"), headers: [:]))
        for name in ["Authorization", "Cookie", "X-Api-Key", "x-ticket"] {
            XCTAssertFalse(MediaHTTPProxy.canInspect(root, headers: [name:"private"]))
        }
        for path in ["ticket/abc", "auth/41/stream", "sig/short", "signed-abc", "1234567890123456789012345678/play"] {
            XCTAssertFalse(MediaHTTPProxy.canInspect(root.appendingPathComponent(path), headers: [:]))
        }
    }

    func testSignedFullRangePlaylistRewritesAndReusesTheNewRepresentation() async throws {
        let source = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/auth/list?ticket=one%2Buse"))
        let list = Data("\u{FEFF}\n#EXTM3U\n#EXTINF:4,\npart.m4s?signed=a%2Bb\n#EXT-X-ENDLIST\n".utf8)
        let original = expectation(description: "one real request for the signed playlist")
        original.assertForOverFulfill = true
        ProxyFixtureProtocol.install { request in
            if request.url == source {
                original.fulfill()
                XCTAssertEqual(request.value(forHTTPHeaderField: "Range"), "bytes=0-")
                return (206, ["Content-Type":"text/plain", "Content-Length":String(list.count),
                              "Content-Range":"bytes 0-\(list.count - 1)/\(list.count)"], list)
            }
            XCTAssertEqual(request.url?.path, "/auth/part.m4s")
            XCTAssertEqual(request.url?.query, "signed=a%2Bb")
            return (200, ["Content-Type":"video/mp4"], Data([1, 2, 3]))
        }
        let proxy = MediaHTTPProxy(origin: source, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        var request = URLRequest(url: local, cachePolicy: .reloadIgnoringLocalCacheData)
        request.setValue("bytes=0-", forHTTPHeaderField: "Range")
        let (data, raw) = try await URLSession.shared.data(for: request)
        let reply = try XCTUnwrap(raw as? HTTPURLResponse)
        XCTAssertEqual(reply.statusCode, 200)
        XCTAssertEqual(reply.mimeType, "application/vnd.apple.mpegurl")
        XCTAssertNil(reply.value(forHTTPHeaderField: "Content-Range"))
        XCTAssertEqual(reply.expectedContentLength, Int64(data.count))
        let text = String(decoding: data, as: UTF8.self)
        XCTAssertFalse(text.contains("signed="))
        let row = try XCTUnwrap(text.split(separator: "\n").first { $0.hasPrefix("http://127.0.0.1:") })
        let segment = try XCTUnwrap(URL(string: String(row)))
        let (bytes, _) = try await URLSession.shared.data(from: segment)
        XCTAssertEqual(bytes, Data([1, 2, 3]))
        request.setValue("bytes=0-1", forHTTPHeaderField: "Range")
        let (again, reread) = try await URLSession.shared.data(for: request)
        XCTAssertEqual((reread as? HTTPURLResponse)?.statusCode, 200)
        XCTAssertEqual(again, data)
        request.httpMethod = "HEAD"
        let (empty, head) = try await URLSession.shared.data(for: request)
        XCTAssertTrue(empty.isEmpty)
        XCTAssertEqual((head as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Length"), String(data.count))
        await fulfillment(of: [original], timeout: 2)
    }

    func testRangeProbePreservesPartialPlaylistBytesAndWholeBinary() async throws {
        let part = Data("#EXTM3U\n".utf8)
        let binary = Data([0, 0, 0, 8, 102, 116, 121, 112])
        for (span, expected) in [("0-7/50", part), ("0-7/*", part), ("0-7/8", binary)] {
            let header = "bytes " + span
            ProxyFixtureProtocol.install { request in
                XCTAssertEqual(request.value(forHTTPHeaderField: "Range"), "bytes=0-7")
                return (206, ["Content-Type":"application/octet-stream", "Content-Length":"8",
                              "Content-Range":header], expected)
            }
            let origin = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/media?ticket=opaque"))
            let proxy = MediaHTTPProxy(origin: origin, headers: [:], session: upstream())
            let local = try await proxy.start()
            defer { Task { await proxy.stop() } }
            var request = URLRequest(url: local, cachePolicy: .reloadIgnoringLocalCacheData)
            request.setValue("bytes=0-7", forHTTPHeaderField: "Range")
            let (data, raw) = try await URLSession.shared.data(for: request)
            let reply = try XCTUnwrap(raw as? HTTPURLResponse)
            XCTAssertEqual(reply.statusCode, 206)
            XCTAssertEqual(reply.value(forHTTPHeaderField: "Content-Range"), header)
            XCTAssertEqual(data, expected)
        }
    }

    func testExtensionlessWrongMimeAndOpaqueChild() async throws {
        ProxyFixtureProtocol.install { request in
            if request.url?.path == "/stream" {
                return (200, ["Content-Type":"text/plain"], Data("\u{FEFF} \n#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=90\nvideo?id=1\n".utf8))
            }
            XCTAssertEqual(request.url?.query, "id=1")
            return (200, ["Content-Type":"application/octet-stream"], Data("#EXTM3U\n#EXTINF:1,\nmedia.ts\n".utf8))
        }
        let trace = PlaybackTrace()
        let proxy = MediaHTTPProxy(origin: try XCTUnwrap(URL(string:"https://proxy-fixture.invalid/stream")), headers: [:], session: upstream(), trace: trace)
        let local = try await proxy.start()
        XCTAssertEqual(local.pathExtension, "m3u8")
        let (data, response) = try await URLSession.shared.data(from: local)
        XCTAssertEqual(response.mimeType, "application/vnd.apple.mpegurl")
        let last = try XCTUnwrap(String(decoding: data, as: UTF8.self).split(separator:"\n").last)
        let (child, _) = try await URLSession.shared.data(from: XCTUnwrap(URL(string: String(last))))
        XCTAssertTrue(String(decoding: child, as: UTF8.self).contains("127.0.0.1"))
        XCTAssertTrue(trace.report.contains("HLS 主列表"))
        XCTAssertTrue(trace.report.contains("HLS 子列表"))
        await proxy.stop()
    }

    func testExtensionlessLiveRefreshIgnoresRangeAfterProbe() async throws {
        let live = Data("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\npart.ts\n".utf8)
        ProxyFixtureProtocol.install { request in
            XCTAssertNil(request.value(forHTTPHeaderField: "Range"))
            XCTAssertNil(request.value(forHTTPHeaderField: "If-Range"))
            return (200, ["Content-Type":"text/plain"], live)
        }
        let origin = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/live"))
        let proxy = MediaHTTPProxy(origin: origin, headers: [:], session: upstream())
        do {
            let local = try await proxy.start()
            _ = try await URLSession.shared.data(from: local)
            var refresh = URLRequest(url: local, cachePolicy: .reloadIgnoringLocalCacheData)
            refresh.setValue("bytes=0-1", forHTTPHeaderField: "Range")
            refresh.setValue("\"v1\"", forHTTPHeaderField: "If-Range")
            let (data, response) = try await URLSession.shared.data(for: refresh)
            XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 200)
            XCTAssertTrue(String(decoding: data, as: UTF8.self).contains("http://127.0.0.1:"))
            await proxy.stop()
        } catch { await proxy.stop(); throw error }
    }

    func testPreservesBinaryPrefixAndLength() async throws {
        let bytes = Data((0..<131_073).map { UInt8(truncatingIfNeeded: $0) })
        ProxyFixtureProtocol.install { _ in
            (200, ["Content-Type":"video/mp4","Content-Length":String(bytes.count)], bytes)
        }
        let proxy = MediaHTTPProxy(origin: try XCTUnwrap(URL(string:"https://proxy-fixture.invalid/movie.mp4")), headers: [:], session: upstream())
        let local = try await proxy.start()
        let (data, _) = try await URLSession.shared.data(from: local)
        XCTAssertEqual(data, bytes)
        await proxy.stop()
    }

    func testIgnoredSmallRangesUseCorrectBytesAndHeaders() async throws {
        let payload = Data((0..<20000).map { UInt8($0 % 251) })
        ProxyFixtureProtocol.install { _ in
            (200, ["Content-Type":"video/mp4", "Content-Length":String(payload.count)], payload)
        }
        let url = try XCTUnwrap(URL(string:"https://proxy-fixture.invalid/movie.mp4"))
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream())
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        for (value, expected) in [("bytes=2-5", 2..<6), ("bytes=0-16", 0..<17),
                                  ("bytes=4096-99999", 4096..<20000), ("bytes=-13", 19987..<20000),
                                  ("bytes=19998-", 19998..<20000)] {
            var request = URLRequest(url: local)
            request.setValue(value, forHTTPHeaderField: "Range")
            let (data, response) = try await URLSession.shared.data(for: request)
            let http = try XCTUnwrap(response as? HTTPURLResponse)
            XCTAssertEqual(http.statusCode, 206)
            XCTAssertEqual(http.value(forHTTPHeaderField: "Content-Range"), "bytes \(expected.lowerBound)-\(expected.upperBound - 1)/20000")
            XCTAssertEqual(data, payload.subdata(in: expected))
        }
        var partial = URLRequest(url: local)
        partial.setValue("bytes=20000-", forHTTPHeaderField: "Range")
        let (empty, response) = try await URLSession.shared.data(for: partial)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 416)
        XCTAssertTrue(empty.isEmpty)
        partial.setValue("\"old\"", forHTTPHeaderField: "If-Range")
        let (whole, revalidated) = try await URLSession.shared.data(for: partial)
        XCTAssertEqual((revalidated as? HTTPURLResponse)?.statusCode, 200)
        XCTAssertEqual(whole, payload)
    }

    func testInvalidRangesAreNotFabricated() {
        for value in ["bytes=1-3,6-9", "values=1-2", "bytes=8-2", "bytes=-", "bytes=1--3", "bytes=0-999999999999999999999999"] {
            XCTAssertNil(MediaHTTPProxy.requestedRange(value, length: 5))
        }
        XCTAssertEqual(MediaHTTPProxy.requestedRange("bytes=-99", length: 4), 0..<4)
        XCTAssertEqual(MediaHTTPProxy.requestedRange("bytes=0-", length: 0), 0..<0)
    }

    func testValidatedVODRemainsAvailableWhenPlayerReopensAfterSeek() async throws {
        ProxyFixtureProtocol.install { _ in
            XCTFail("A validated VOD list should not be fetched again during this session")
            throw SourceError.invalidURL
        }
        let url = try XCTUnwrap(URL(string: "https://proxy-fixture.invalid/expired"))
        let data = Data("#EXTM3U\n#EXTINF:3,\nsegment.ts\n#EXT-X-ENDLIST\n".utf8)
        let proxy = MediaHTTPProxy(origin: url, headers: [:], session: upstream(), initialPlaylists: [url:data])
        let local = try await proxy.start()
        defer { Task { await proxy.stop() } }
        let (first, _) = try await URLSession.shared.data(from: local)
        let (again, _) = try await URLSession.shared.data(from: local)
        XCTAssertTrue(HLSPlaylistRewriter.isPlaylist(first))
        XCTAssertEqual(first, again)
    }
}
