import XCTest
import Foundation
@testable import CatTVCore

private final class ParserFixtureProtocol: URLProtocol, @unchecked Sendable {
    override class func canInit(with request: URLRequest) -> Bool { request.url?.host == "parser-fixture.invalid" }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url, let response = HTTPURLResponse(url: url, statusCode: url.path == "/bad" ? 500 : 200, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"]) else { return }
        if url.path == "/play" {
            let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            XCTAssertEqual(query.first { $0.name == "play" }?.value, "https://pan.quark.cn/s/example")
            XCTAssertEqual(query.first { $0.name == "flag" }?.value, "quark")
            XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
        }
        XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(#"{"data":{"url":"https://media.invalid/video.m3u8"},"referer":"https://page.invalid/"}"#.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}
final class ParserTests: XCTestCase {
    private func endpoint(_ json: String) throws -> ParserEndpoint { try JSONDecoder().decode(ParserEndpoint.self, from: Data(json.utf8)) }
    func testCatExtIsRemovedAndHeadersBecomeRequestHeaders() throws {
        let metadata = Data(#"{"header":{"User-Agent":"Parser Agent","Referer":"https://parser.invalid/"}}"#.utf8).base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
        let parser = try endpoint("{\"name\":\"Test\",\"type\":1,\"url\":\"https://parser.invalid/?cat_ext=\(metadata)&url=\"}")
        let request = try ParserRepository.makeRequest(endpoint: parser, input: "https://page.invalid/watch")
        XCTAssertEqual(request.url?.absoluteString, "https://parser.invalid/?url=https://page.invalid/watch")
        XCTAssertEqual(request.value(forHTTPHeaderField: "User-Agent"), "Parser Agent")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Referer"), "https://parser.invalid/")
    }
    func testSiteCanResolveItsOwnShareWithoutWebAccount() async throws {
        let config = try SourceConfiguration.decode(Data(#"{"sites":[{"key":"s","name":"S","type":4,"api":"https://parser-fixture.invalid/play"}]}"#.utf8))
        let site = try XCTUnwrap(config.sites.first)
        let setup = URLSessionConfiguration.ephemeral
        setup.protocolClasses = [ParserFixtureProtocol.self]
        let session = URLSession(configuration: setup)
        defer { session.invalidateAndCancel() }
        let resolver = PlaybackResolver(repository: CatalogRepository(session: session))
        let episode = Episode(id: 1, name: "1", address: "https://pan.quark.cn/s/example")
        let result = try await resolver.resolveResource(site: site, episode: episode, line: "quark")
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/video.m3u8")
        XCTAssertFalse(site.canResolveShare(try XCTUnwrap(CloudShare(episode.address + "?pwd=1234"))))
        var unsupported = site
        unsupported.type = 3
        XCTAssertFalse(unsupported.canResolveShare(try XCTUnwrap(CloudShare(episode.address))))
    }

    func testNestedPlaybackMetadataOverridesOuterDefaults() throws {
        let data = Data(#"{"parse":0,"referer":"old","data":{"url":"https://media.invalid/watch","parse":1,"headers":{"referer":"new","X-Invalid":"bad\r\nvalue"},"User-Agent":"Player"}}"#.utf8)
        let result = try ParserRepository.decode(data, input: "source", headers: ["REFERER": "site"])
        XCTAssertTrue(result.requiresWebParsing)
        XCTAssertEqual(result.headers, ["referer": "new", "User-Agent": "Player"])
    }
    func testNestedParserOutputAndProtocolRelativeURL() throws {
        let data = Data(#"{"data":{"url":"//media.invalid/a.m3u8"},"user-agent":"Media Agent","referer":"https://page.invalid/"}"#.utf8)
        let result = try ParserRepository.decode(data, input: "https://page.invalid/watch", headers: ["X-Site": "kept"])
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/a.m3u8")
        XCTAssertEqual(result.headers["User-Agent"], "Media Agent")
        XCTAssertNil(result.headers["X-Site"])
    }
    func testRejectsUnchangedWebPageResult() {
        XCTAssertThrowsError(try ParserRepository.decode(Data(#"{"url":"https://page.invalid/watch"}"#.utf8), input: "https://page.invalid/watch", headers: [:]))
    }
    func testRootParsersResolveRelativePrefixesAndTravelWithSourceSnapshot() throws {
        let data = Data(#"{"sites":[{"key":"a","name":"A","type":1,"api":"../api"}],"parses":[{"name":"P","type":"1","url":"../parse?url="}]}"#.utf8)
        let config = try SourceConfiguration.decode(data, baseURL: URL(string: "https://example.invalid/config/list.json"))
        XCTAssertEqual(config.sites.first?.parsers?.first?.url, "https://example.invalid/parse?url=")
        let source = try XCTUnwrap(config.sites.first)
        let restored = try JSONDecoder().decode(SourceSite.self, from: JSONEncoder().encode(source))
        XCTAssertEqual(restored.parsers, source.parsers)
    }
    func testParallelParsersReturnValidResultAndKeepSiteCredentialsOffParserRequests() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ParserFixtureProtocol.self]
        let repository = ParserRepository(session: URLSession(configuration: configuration))
        let bad = try endpoint(#"{"name":"Bad","type":1,"url":"https://parser-fixture.invalid/bad?url="}"#)
        let good = try endpoint(#"{"name":"Good","type":1,"url":"https://parser-fixture.invalid/good?url="}"#)
        let result = try await repository.resolve(endpoints: [bad, good], input: "https://page.invalid/watch", headers: ["Authorization": "site-only"])
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/video.m3u8")
        XCTAssertNil(result.headers["Authorization"])
    }
}
