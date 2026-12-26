import Foundation
import XCTest
@testable import CatTVCore

final class PlaybackPipelineTests: XCTestCase {
    func testVideoClockAloneNeverSucceeds() {
        var probe = FrameWatchdog()
        for second in 0..<19 {
            XCTAssertEqual(probe.observe(interval: 1, running: true, time: Double(second), picture: false,
                                         serial: nil, audioOnly: false, suspended: false), .opening)
        }
        XCTAssertEqual(probe.observe(interval: 1, running: true, time: 19, picture: false,
                                     serial: nil, audioOnly: false, suspended: false), .noPicture)
    }

    func testAudioNeedsAdvancingClockAndExplicitClassification() {
        var probe = FrameWatchdog()
        XCTAssertEqual(probe.observe(interval: 1, running: true, time: 0, picture: false, serial: nil, audioOnly: true, suspended: false), .opening)
        XCTAssertEqual(probe.observe(interval: 1, running: true, time: 1, picture: false, serial: nil, audioOnly: true, suspended: false), .audioOnly)
    }

    func testFrozenVideoAndBackground() {
        var probe = FrameWatchdog()
        func tick(_ i: Int, _ suspended: Bool = false) -> FrameWatchdog.Signal {
            probe.observe(interval: 1, running: true, time: Double(i), picture: true, serial: 12, audioOnly: false, suspended: suspended)
        }
        XCTAssertEqual(tick(0), .firstVideo)
        for i in 1...30 { XCTAssertEqual(tick(i, true), .waiting) }
        for i in 31..<50 { XCTAssertEqual(tick(i), .playing) }
        XCTAssertEqual(tick(50), .noPicture)
    }

    func testHeaderBoundariesAndCookieReplacement() throws {
        let origin = try XCTUnwrap(URL(string: "https://site.invalid/x"))
        let other = try XCTUnwrap(URL(string: "https://cdn.invalid/x"))
        let fields = MediaPolicy.fields(["X-Private":"private","Cookie":"secret","Origin":"https://site.invalid",
                                         "Referer":"https://site.invalid/path?token=test","USER-agent":"ios"],
                                        from: origin, to: other)
        XCTAssertEqual(fields, ["Origin":"https://site.invalid", "Referer":"https://site.invalid/", "USER-agent":"ios"])
        let cookie = try XCTUnwrap(HTTPCookie(properties: [.domain:"site.invalid",.path:"/x",.name:"sid",.value:"b",.secure:"TRUE"]))
        XCTAssertTrue(MediaPolicy.matches(cookie, url: origin))
        XCTAssertFalse(MediaPolicy.matches(cookie, url: other))
        XCTAssertFalse(MediaPolicy.matches(cookie, url: try XCTUnwrap(URL(string: "https://site.invalid/xyz"))))
        XCTAssertFalse(MediaPolicy.matches(cookie, url: try XCTUnwrap(URL(string: "http://site.invalid/x"))))
        XCTAssertEqual(MediaPolicy.cookieHeader("sid=a; theme=blue", updates: [cookie]), "theme=blue; sid=b")
    }

    func testNestedDescriptorAndEncodedChoices() throws {
        let row = #"{"headers":{"Cookie":"sid=1"},"url":"https%3A%2F%2Fcdn.invalid%2Fmain.m3u8%3Fsig%3Da%252Bb","backup_urls":["https://other.invalid/mirror.mp4"]}"#
        let body = try JSONSerialization.data(withJSONObject: ["data":["data":row], "header":["User-Agent":"TV"]])
        let media = try ParserRepository.decode(body, input: "https://page.invalid", headers: ["Authorization":"private"])
        XCTAssertEqual(media.url.query, "sig=a%2Bb")
        XCTAssertEqual(media.headers["Cookie"], "sid=1")
        XCTAssertNil(media.headers["Authorization"])
        XCTAssertEqual(media.backups.count, 1)
        XCTAssertNil(media.backups.first?.headers["Cookie"])
        XCTAssertEqual(media.backups.first?.headers["User-Agent"], "TV")
    }

    func testHLSTags() throws {
        let value = "\u{FEFF}  \r\n#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,URI=\"audio\"\n#EXT-X-STREAM-INF:BANDWIDTH=50\nchild?a=1\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"\n#EXT-X-MAP:URI=\"init.mp4\"\n#EXT-X-BYTERANGE:12@0\nseg.m4s?x=2"
        let base = try XCTUnwrap(URL(string: "https://host.invalid/root/"))
        var entries = [PlaybackTrace.HTTPStage]()
        let result = try HLSPlaylistRewriter.rewriteResources(Data(value.utf8), baseURL: base) { url, stage in
            entries.append(stage)
            return url.absoluteString
        }
        XCTAssertEqual(entries, [.child,.child,.key,.initialization,.segment])
        let text = String(decoding: result, as: UTF8.self)
        XCTAssertTrue(text.contains("https://host.invalid/root/child?a=1"))
        XCTAssertTrue(text.contains("#EXT-X-BYTERANGE:12@0\nhttps://host.invalid/root/seg.m4s?x=2"))
        XCTAssertFalse(HLSPlaylistRewriter.isPlaylist(Data("#EXTM3U-not-a-manifest".utf8)))
    }

    func testLateProxyAndHeadProbesCannotOverrideRecovery() {
        let trace = PlaybackTrace()
        let old = trace.currentAddressID
        trace.newAddress()
        trace.http(.media, code: 403, type: nil, route: "old", address: old)
        trace.http(.media, code: 405, type: nil, route: "current", headOnly: true)
        XCTAssertNil(trace.failedHTTP)
        XCTAssertFalse(trace.report.contains("403"))
        XCTAssertTrue(trace.report.contains("HEAD HTTP 405"))
        trace.http(.media, code: 401, type: nil, route: "current")
        trace.http(.media, code: 200, type: nil, route: "current", headOnly: true)
        XCTAssertEqual(trace.failedHTTP, 401)
    }

    func testOnlySuccessfulRetryOfSameResourceClearsHTTPFailure() {
        let trace = PlaybackTrace()
        trace.http(.media, code: 405, type: nil, route: "local-probe")
        trace.http(.segment, code: 200, type: nil, route: "other")
        trace.http(.media, code: 302, type: nil, route: "local-probe")
        XCTAssertEqual(trace.failedHTTP, 405)
        trace.http(.media, code: 206, type: nil, route: "local-probe")
        XCTAssertNil(trace.failedHTTP)
        XCTAssertTrue(trace.report.contains("405"))
        XCTAssertFalse(trace.report.contains("local-probe"))
        trace.http(.segment, code: 403, type: nil, route: "one")
        trace.http(.segment, code: 200, type: nil, route: "two")
        XCTAssertEqual(trace.failedHTTP, 403)
        trace.newAddress()
        XCTAssertNil(trace.failedHTTP)
    }

    func testReportPrivacyAndClearing() {
        let session = PlaybackTrace()
        session.describe(headers: ["Cookie":"private","X-private-key":"private","authorization":"private"])
        session.http(.media, code: 403, type: "text/html; token=private")
        XCTAssertEqual(session.failedHTTP, 403)
        XCTAssertTrue(session.report.contains(session.id.uuidString))
        XCTAssertFalse(session.report.contains("private"))
        session.clear()
        session.mark("late")
        XCTAssertTrue(session.report.isEmpty)
        XCTAssertNotEqual(PlaybackTrace().id, session.id)
    }

    func testRuntimeClassifiesButDoesNotExecuteUntrustedScripts() async throws {
        let raw = #"{"sites":[{"key":"js","type":3,"api":"https://site.invalid/index.mjs"},{"key":"py","type":3,"api":"https://site.invalid/a.py"},{"key":"jar","type":3,"api":"csp_CustomGuard"}]}"#
        let catalog = CatalogRepository()
        let sites = try SourceConfiguration.decode(Data(raw.utf8)).sites
        XCTAssertEqual(sites.count, 3)
        for site in sites {
            XCTAssertFalse(site.canLoadCatalog)
            XCTAssertTrue(site.executionMode.contains("仅识别"))
            do {
                _ = try await catalog.invoke(.playerContent, site: site, parameters: ["play":"id"], trace: nil)
                XCTFail("Unbound script executed")
            } catch SourceError.unsupportedSource(3) {}
        }
        await catalog.dispose()
    }

    func testCacheIsScopedAndDoesNotCacheRangedOrPrivateMedia() throws {
        let url = try XCTUnwrap(URL(string: "https://cdn.invalid/path/\(UUID().uuidString).ts"))
        var request = URLRequest(url: url)
        let first = SegmentCache.partition("first")
        let second = SegmentCache.partition("second")
        let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type":"video/mp2t","Cache-Control":"public, max-age=60"]))
        let sample = Data([1,2,3])
        first.storeCachedResponse(CachedURLResponse(response: response, data: sample), for: request)
        XCTAssertNil(second.cachedResponse(for: request))
        XCTAssertEqual(first.cachedResponse(for: request)?.data, sample)
        first.removeCachedResponse(for: request)
        request.setValue("bytes=0-3", forHTTPHeaderField: "Range")
        XCTAssertFalse(SegmentCache.eligible(request))
        request.setValue(nil, forHTTPHeaderField: "Range")
        request.setValue("user=a", forHTTPHeaderField: "Cookie")
        XCTAssertFalse(SegmentCache.eligible(request))
    }
}
