import Foundation
import XCTest
@testable import CatTVCore

final class PlaybackTrace37Tests: XCTestCase {
    func testParserKeepsOuterAndNestedSignedValuesSeparate() throws {
        let body = #"{"name":"parser","type":1,"url":"https://parser.invalid/p?sig=a%2Fb%3D&url="}"#
        let endpoint = try JSONDecoder().decode(ParserEndpoint.self, from: Data(body.utf8))
        let media = "https://video.invalid/play?a=b%2Fc&sig=A+B=#a"
        let request = try ParserRepository.makeRequest(endpoint: endpoint, input: media)
        let parts = try XCTUnwrap(URLComponents(url: XCTUnwrap(request.url), resolvingAgainstBaseURL: false))
        XCTAssertEqual(parts.queryItems?.count, 2)
        XCTAssertEqual(parts.queryItems?.last?.value, media)
        XCTAssertTrue(parts.percentEncodedQuery?.hasPrefix("sig=a%2Fb%3D&url=") == true)
        XCTAssertNil(parts.fragment)
    }

    func testResponseRelativeToFinalServerWithoutOriginalSecrets() throws {
        let body = #"{"data":{"url":"../media/index.m3u8?sig=A%2FB","userAgent":"demo","format":"hls","proxy":true}}"#
        let decoded = try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(body.utf8))
        let result = try PlaybackResolver.direct(decoded.choices, base: URL(string: "https://final.invalid/vod/player/1"),
                                                headers: ["Cookie":"private", "Authorization":"private"], declared: [:],
                                                headerOrigin: URL(string: "https://original.invalid/"))
        XCTAssertEqual(result.url.absoluteString, "https://final.invalid/vod/media/index.m3u8?sig=A%2FB")
        XCTAssertEqual(result.format, "m3u8")
        XCTAssertNil(result.cookie)
        XCTAssertNil(result.headerValue("Authorization"))
        XCTAssertTrue(result.proxyRequested)
    }

    func testHeaderAliasesHintsAndWebSeparation() throws {
        let body = #"{"url":[{"url":"https://a.invalid/file","userAgent":"player","contentType":"video/x-matroska"},{"url":"https://b.invalid/get","type":"text/html"}]}"#
        let result = try ParserRepository.decode(Data(body.utf8), input: "id", headers: [:])
        XCTAssertEqual(result.userAgent, "player")
        XCTAssertEqual(result.format, "mkv")
        XCTAssertTrue(result.needsProxy)
        XCTAssertTrue(result.backups.first?.requiresWebParsing == true)
        XCTAssertNil(result.backups.first?.userAgent)
        let indirect = #"{"url":"https://a.invalid/watch","jx":" TRUE "}"#
        XCTAssertTrue(try ParserRepository.decode(Data(indirect.utf8), input: "id", headers: [:]).requiresWebParsing)
    }

    func testStaticPageOptimizationDoesNotPrefetchSignedQueries() throws {
        let root = "https://site.invalid/"
        XCTAssertTrue(StaticMedia.canInspectPage(try XCTUnwrap(URL(string: root + "parse?url=movie-1"))))
        XCTAssertTrue(StaticMedia.canInspectPage(try XCTUnwrap(URL(string: root + "view.html"))))
        for path in ["play?sig=once", "play?url=id&sign=x", "page.html?token=t", "play?url=https%3A%2F%2Fa.invalid%2Fonce"] {
            XCTAssertFalse(StaticMedia.canInspectPage(try XCTUnwrap(URL(string: root + path))))
        }
    }

    func testWebSourceRequiresEvidenceAndRejectsPrivateHop() throws {
        let page = try XCTUnwrap(URL(string: "https://page.invalid/watch"))
        let media = try XCTUnwrap(URL(string: "https://cdn.invalid/play?sig=a%2Fb"))
        XCTAssertFalse(MediaPolicy.webMedia(media, page: page, confirmed: false))
        XCTAssertTrue(MediaPolicy.webMedia(media, page: page, confirmed: true))
        for raw in ["blob:https://page.invalid/0","http://localhost/movie.mp4","https://127.0.0.1/media","https://cdn.invalid/a.m4s","https://a:b@page.invalid/m.mp4"] {
            XCTAssertFalse(MediaPolicy.webMedia(try XCTUnwrap(URL(string: raw)), page: page, confirmed: true))
        }
    }

    func testFirstSegmentAndRedactedUnderlyingErrorStayDistinct() {
        let trace = PlaybackTrace()
        trace.newAddress()
        trace.http(.segment, code: 206, type: "video/mp2t")
        trace.http(.segment, code: 403, type: "text/html")
        trace.describeReply(Data(#"{"data":"hidden","private":"hidden","url":"hidden"}"#.utf8))
        trace.redirected(status: 307, sameOrigin: false)
        let error = NSError(domain: "private", code: 55, userInfo: [NSLocalizedDescriptionKey:"hidden",
            NSUnderlyingErrorKey: NSError(domain: NSURLErrorDomain, code: -1001)])
        trace.failure("连接", error: error)
        trace.finishFailure()
        let report = trace.report
        XCTAssertTrue(report.contains("[17] 首个分片  206"))
        XCTAssertTrue(report.contains("最近分片失败  403"))
        XCTAssertTrue(report.contains("[25] 最终失败  连接"))
        XCTAssertTrue(report.contains("底层 NSURLErrorDomain -1001"))
        XCTAssertFalse(report.contains("hidden"))
        XCTAssertFalse(report.contains("private"))
        trace.newAddress()
        XCTAssertNil(trace.failedHTTP)
        XCTAssertTrue(trace.report.contains("[17] 首个分片  未观测"))
    }
}
