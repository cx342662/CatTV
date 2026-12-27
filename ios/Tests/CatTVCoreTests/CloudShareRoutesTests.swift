import Foundation
import XCTest
@testable import CatTVCore

// Never pass an unexpected URL on to a real network handler.
private final class ShareRouteProtocol: URLProtocol, @unchecked Sendable {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let url = request.url, url.host == "route.invalid", url.path == "/api",
              let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              query.first(where: { $0.name == "play" })?.value == "https://pan.quark.cn/s/route",
              query.first(where: { $0.name == "flag" })?.value == "source-hd",
              request.value(forHTTPHeaderField: "Cookie") == nil,
              request.value(forHTTPHeaderField: "Authorization") == nil,
              let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil,
                                             headerFields: ["Content-Type": "application/json"]) else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(#"{"parse":0,"url":"https://media.invalid/chosen.mp4"}"#.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

final class CloudShareRoutesTests: XCTestCase {
    private let folder = "https://pan.quark.cn/s/route"

    private func site() throws -> SourceSite {
        let data = Data(#"{"sites":[{"key":"s","name":"Source","type":4,"api":"https://route.invalid/api"}]}"#.utf8)
        let configuration = try SourceConfiguration.decode(data)
        return try XCTUnwrap(configuration.sites.first)
    }

    private func video(_ fields: [String: Any]) throws -> Video {
        var row = fields
        row["vod_id"] = "id"
        row["vod_name"] = "Series"
        let data = try JSONSerialization.data(withJSONObject: ["list": [row]])
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data))
        return try XCTUnwrap(page.videos.first)
    }

    func testExplicitRoutePreservesSecondFlagAndEpisodeThroughPlayerContent() async throws {
        let item = try video(["vod_play_from": "preview$$$source-sd$$$source-hd",
                              "vod_play_url": "预告$\(folder)$$$01$\(folder)$$$预告$\(folder)#01$\(folder)"])
        let source = try site()
        XCTAssertEqual(item.cloudShares.count, 1)
        let routes = item.siteShareRoutes(for: source, links: item.cloudShares)
        XCTAssertEqual(routes.map(\.id), ["1-0", "2-1"])
        XCTAssertEqual(routes.map(\.line.name), ["source-sd", "source-hd"])
        XCTAssertNil(item.singleSiteShare(for: source))
        XCTAssertNil(item.resumedSiteShare(for: source, address: folder))
        XCTAssertNil(item.shareEpisode(try XCTUnwrap(CloudShare(folder))))
        let selected = try XCTUnwrap(routes.last)
        XCTAssertEqual(selected.episode.name, "01")
        XCTAssertEqual(selected.line.episodes.map(\.id), [1])
        let setup = URLSessionConfiguration.ephemeral
        setup.protocolClasses = [ShareRouteProtocol.self]
        let session = URLSession(configuration: setup)
        defer { session.invalidateAndCancel() }
        let resolver = PlaybackResolver(repository: CatalogRepository(session: session))
        let result = try await resolver.resolveResource(site: source, episode: selected.episode, line: selected.line.name)
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/chosen.mp4")
    }

    func testSingleShareGroupRetainsSiteFlagWithoutGuessingMultipleGroups() throws {
        let item = try video(["vod_play_from": "source-hd", "share_urls": ["quark": [folder]]])
        let source = try site()
        let match = try XCTUnwrap(item.singleSiteShare(for: source))
        XCTAssertEqual(match.line.name, "source-hd")
        XCTAssertEqual(match.episode.address, folder)
        let entry = ["flag": "source-hd", "name": "第01集", "shareUrl": folder]
        let wrapped = try video(["vod_play_list": [entry]])
        let nested = try XCTUnwrap(wrapped.singleSiteShare(for: source))
        XCTAssertEqual(nested.line.name, "source-hd")
        XCTAssertEqual(nested.episode.name, "第01集")
        let refused: [String: Any] = ["from": "source-hd", "shareUrl": folder, "success": false]
        let denied = try video(["vod_play_list": [refused]])
        XCTAssertTrue(denied.cloudShares.isEmpty)
        let ambiguous = try video(["vod_play_from": "source-hd", "panUrls": [folder, "https://115.com/s/route"]])
        XCTAssertEqual(ambiguous.lines.map(\.name), [CloudShare.Provider.quark.rawValue, CloudShare.Provider.drive115.rawValue])
        XCTAssertNil(ambiguous.singleSiteShare(for: source))
        let mixed = try video(["vod_play_from": "direct", "vod_play_url": "01$opaque", "panUrls": [folder]])
        XCTAssertEqual(mixed.lines.map(\.name), ["direct", CloudShare.Provider.quark.rawValue])
    }

    func testEncodedShareListDoesNotLoseProtectionOrPromoteUnrelatedFields() throws {
        let text = #"[{"share_urls":[{"url":"https://pan.quark.cn/s/route","pwd":"a004"}],"poster":"https://115.com/s/unrelated"}]"#
        let item = try video(["vod_play_from": "source-sd", "vod_play_url": "01$" + folder, "pan_urls": text])
        XCTAssertEqual(item.cloudShares.count, 1)
        XCTAssertEqual(item.cloudShares.first?.url.query, "pwd=a004")
        let source = try site()
        XCTAssertNil(item.singleSiteShare(for: source))
        let alias = try XCTUnwrap(CloudShare(folder))
        XCTAssertTrue(item.siteShareRoutes(for: source, links: [alias]).isEmpty)
        XCTAssertTrue(item.siteShareRoutes(for: source, links: item.cloudShares).isEmpty)
        XCTAssertNil(item.resumedSiteShare(for: source, address: folder))
    }

    func testSeparateRowsRetainOriginalFlagsAndShareProtection() throws {
        let entries: [[String: Any]] = [
            ["from":"quark-hd", "name":"第02集", "shareUrl":folder],
            ["flag":"quark-sd", "title":"第02集", "pan_url":folder],
            ["from":"private", "name":"第03集", "url":"https://115.com/s/other", "password":"A109"],
            ["from":"blocked", "name":"第04集", "share_url":"https://115.com/s/refused", "success":false]
        ]
        let item = try video(["vod_play_list":entries])
        XCTAssertEqual(item.lines.map(\.name), ["quark-hd", "quark-sd", "private"])
        XCTAssertEqual(item.lines.compactMap { $0.episodes.first?.name }, ["第02集", "第02集", "第03集"])
        XCTAssertEqual(item.cloudShares.count, 2)
        XCTAssertEqual(item.cloudShares.last?.url.query, "password=A109")
        let source = try site()
        XCTAssertEqual(item.siteShareRoutes(for: source, links: item.cloudShares).map(\.line.name), ["quark-hd", "quark-sd"])

        let rows = [["name":"01", "share_url":folder], ["name":"02", "panUrl":folder + "Second"]]
        let parallel = try video(["vod_play_from":"hd$$$sd", "vod_play_list":rows])
        XCTAssertEqual(parallel.lines.map(\.name), ["hd","sd"])
        let episodes = try video(["vod_play_from":"hd", "vod_play_list":rows])
        XCTAssertEqual(episodes.lines.map(\.name), ["hd"])
        XCTAssertEqual(episodes.lines.first?.episodes.map(\.name), ["01","02"])

        let mixed: [Any] = [NSNull(), ["name":"01", "play_url":"part-id"], rows[0]]
        let sparse = try video(["vod_play_from":"bad$$$local$$$drive", "vod_play_list":mixed])
        XCTAssertEqual(sparse.lines.map(\.name), ["local","drive"])
        XCTAssertEqual(sparse.firstFeature?.episode.address, "part-id")
        XCTAssertEqual(sparse.singleSiteShare(for: source)?.line.name, "drive")
    }

    func testSameFlagAndAddressCannotIdentifyDifferentEpisodes() throws {
        let item = try video(["vod_play_list":[
            ["flag":"quark", "name":"01", "shareUrl":folder],
            ["flag":"quark", "name":"02", "shareUrl":folder]
        ]])
        let source = try site()
        XCTAssertEqual(item.cloudShares.count, 1)
        XCTAssertTrue(item.siteShareRoutes(for: source, links: item.cloudShares).isEmpty)
        XCTAssertNil(item.singleSiteShare(for: source))
    }

    func testParentCodeDoesNotCrossProvidersOrFolders() throws {
        let source = try site()
        let other = "https://115.com/s/other"
        let nested: [String: Any] = ["pwd":"AB12", "quark":folder, "115":other]
        let peers: [String: Any] = ["pwd":"AB12", "urls":[folder, folder + "2"]]
        let line: [String: Any] = ["from":"drive", "password":"AB12", "urls":[folder, other]]
        for item in [try video(["pan_urls":[nested]]), try video(["shareUrls":[peers]]),
                     try video(["vod_play_list":[line]])] {
            XCTAssertEqual(item.cloudShares.count, 2)
            for link in item.cloudShares {
                XCTAssertNotNil(link.url.query)
                XCTAssertFalse(link.url.absoluteString.contains("AB12"))
                XCTAssertFalse(source.canResolveShare(link))
            }
            XCTAssertTrue(item.siteShareRoutes(for: source, links: item.cloudShares).isEmpty)
        }
        let child: [String: Any] = ["url":other, "password":"A109"]
        let row: [String: Any] = ["pwd":"AB12", "urls":[folder, child]]
        let explicit = try video(["pan_urls":[row]])
        XCTAssertEqual(explicit.cloudShares.last?.url.query, "password=A109")
        let group: [String: Any] = ["from":"drive", "pwd":"AB12", "urls":["01$" + folder]]
        let one = try video(["vod_play_list":[group]])
        XCTAssertEqual(one.cloudShares.first?.url.query, "pwd=AB12")
        let root = try video(["password":"AB12", "shareUrl":folder])
        XCTAssertEqual(root.cloudShares.first?.url.query, "pwd")
        XCTAssertNil(root.singleSiteShare(for: source))
    }

    func testCredentialAndSourceBoundaries() throws {
        let source = try site()
        let entry = ["name":"01", "shareUrl":folder, "password":"abc9"]
        let item = try video(["vod_play_from":"source-hd", "vod_play_list":[entry]])
        XCTAssertEqual(item.cloudShares.first?.url.query, "pwd=abc9")
        XCTAssertTrue(item.siteShareRoutes(for: source, links: item.cloudShares).isEmpty)
        for suffix in ["?PWD=abc", "?pwd=invalid%20code", "?password=x&pwd=y"] {
            XCTAssertFalse(source.canResolveShare(try XCTUnwrap(CloudShare(folder + suffix))))
        }
        let other = try XCTUnwrap(CloudShare("https://115.com/s/other"))
        let plain = try video(["vod_play_from":"source-hd", "vod_play_url":"01$" + folder])
        XCTAssertTrue(plain.siteShareRoutes(for: source, links: [other]).isEmpty)
        var unavailable = source
        unavailable.type = 3
        XCTAssertTrue(plain.siteShareRoutes(for: unavailable, links: plain.cloudShares).isEmpty)
        unavailable.type = 4
        unavailable.api = "http://route.invalid/api"
        XCTAssertTrue(plain.siteShareRoutes(for: unavailable, links: plain.cloudShares).isEmpty)
    }
}
