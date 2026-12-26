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
            guard let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: "HTTP/1.1", headerFields: headers) else { throw SourceError.invalidURL }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
    override func stopLoading() {}
}
final class MediaProxyTests: XCTestCase {
    private func upstream() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ProxyFixtureProtocol.self]
        return URLSession(configuration: configuration)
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
