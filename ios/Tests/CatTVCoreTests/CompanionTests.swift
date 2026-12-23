import XCTest
@testable import CatTVCore

final class CompanionTests: XCTestCase {
    private let digest = String(repeating: "b", count: 64)

    func testPairingCodeRejectsPublicHostsPathsAndMalformedSecrets() throws {
        let suffix = "/\(digest)/\(digest)"
        for host in ["10.1.1.9", "192.168.1.10", "172.19.0.12"] {
            let code = try PairingCode("cattv-pair://\(host):8888" + suffix)
            let request = try code.request("sites")
            XCTAssertEqual(request.url?.absoluteString, "https://\(host):8888/v1/sites")
            XCTAssertFalse(request.url?.absoluteString.contains(digest) == true)
        }
        for host in ["example.invalid", "169.254.0.1", "172.15.1.1", "172.32.1.1", "10.1.1.256", "user@10.1.1.1", "10.0.01.2"] {
            XCTAssertThrowsError(try PairingCode("cattv-pair://\(host):8888" + suffix))
        }
        XCTAssertThrowsError(try PairingCode("cattv-pair://192.168.1.2:8888" + suffix + "?test=1"))
        XCTAssertThrowsError(try PairingCode("cattv-pair://192.168.1.2:8888/notvalid"))
    }

    func testInvalidIndexesCannotCreateSites() throws {
        let site = CompanionDirectory.Site(id: digest, name: "alpha", searchable: 0, timeout: 90)
        XCTAssertThrowsError(try CompanionDirectory(version: 1, profile: digest, sites: [site, site]).configuration())
        XCTAssertThrowsError(try CompanionDirectory(version: 1, profile: "wrong", sites: [site]).configuration())
        XCTAssertThrowsError(try CompanionDirectory(version: 2, profile: digest, sites: [site]).configuration())
        let bytes = try CompanionDirectory(version: 1, profile: digest, sites: [site]).configuration()
        let entry = try XCTUnwrap(SourceConfiguration.decode(bytes).sites.first)
        XCTAssertTrue(entry.isCompanion)
        XCTAssertFalse(entry.canLoadCatalog)
        XCTAssertEqual(entry.searchable?.text, "0")
    }

    #if os(macOS) && DEBUG
    func testTLSDiscoveryBrowseSearchDetailAndMediaRelay() async throws {
        let process = Process()
        let pipe = Pipe()
        let script = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().appendingPathComponent("scripts/companion-test.py")
        process.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        process.arguments = ["python3", script.path]
        process.standardOutput = pipe
        try process.run()
        defer { if process.isRunning { process.terminate() } }
        let code = String(decoding: pipe.fileHandleForReading.availableData, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        let parsed = try PairingCode(code)
        let link = CompanionLink.shared
        defer { link.install(nil) }
        let offer = try await link.prepare(code)
        do {
            _ = try await link.prepare(code.replacingOccurrences(of: parsed.fingerprint, with: digest))
            XCTFail("Mismatched certificate was accepted")
        } catch {}
        do {
            _ = try await link.prepare(String(code.dropLast(64)) + digest)
            XCTFail("Incorrect pairing token was accepted")
        } catch SourceError.invalidConfiguration(let message) {
            XCTAssertTrue(message.contains("配对已失效"))
        }
        let serialized = String(decoding: offer.configuration, as: UTF8.self)
        XCTAssertFalse(serialized.contains(parsed.host))
        XCTAssertFalse(serialized.contains(parsed.fingerprint))
        XCTAssertFalse(serialized.contains(String(code.suffix(64))))
        let config = try SourceConfiguration.decode(offer.configuration)
        XCTAssertEqual(config.sites.count, 98)
        let providers = Array(repeating: "csp_SampleGuard", count: 80)
            + Array(repeating: "csp_NewDouBanGuard", count: 2)
            + Array(repeating: "csp_BiliGuard", count: 7)
            + ["csp_BiliYsGuard", "csp_LiveAiDouYuGuard", "csp_LiveAiHuYaGuard",
               "csp_AListGuard", "csp_EmbyGuard", "csp_EmbyDiyGuard", "csp_PushGuard", "csp_DiyVodGuard", "csp_WebDAVGuard"]
        let sources: [[String: Any]] = providers.enumerated().map { index, api in
            ["key": "source-\(index)", "name": "test-\(index)", "type": 3, "api": api,
             "ext": ["json": "https://example.invalid/categories"], "searchable": index > 0 ? 0 : 1]
        }
        let bytes = try JSONSerialization.data(withJSONObject: ["sites": sources, "lives": [["name":"Local"]]])
        let document = try ConfigurationDocument(name: "Original", origin: nil, data: bytes)
        let bound = try XCTUnwrap(PairedCatalog(document: document, directory: config, profile: offer.profile))
        XCTAssertEqual(bound.linkedKeys.count, 80)
        let complete = try XCTUnwrap(PairedCatalog(document: document, directory: config, profile: offer.profile, scope: .all))
        XCTAssertEqual(complete.linkedKeys.count, 98)
        XCTAssertTrue(complete.configuration.sites.allSatisfy(\.isCompanion))
        XCTAssertEqual(complete.document.data, bytes)
        XCTAssertFalse(complete.configuration.sites[1].permitsSearch)
        XCTAssertEqual(bound.configuration.sites.filter(\.nativePlugin).count, 12)
        XCTAssertEqual(bound.configuration.sites.filter { $0.localAction != nil }.count, 6)
        XCTAssertEqual(bound.configuration.lives?.count, 1)
        XCTAssertEqual(bound.configuration.sites.map(\.key), try document.configuration().sites.map(\.key))
        XCTAssertEqual(bound.document.data, bytes)
        XCTAssertFalse(bound.configuration.sites[1].permitsSearch)
        XCTAssertNil(try PairedCatalog(document: document, directory: config, profile: digest))
        var other = config
        other.sites[15].name = "Different"
        let partial = try XCTUnwrap(PairedCatalog(document: document, directory: other, profile: offer.profile, scope: .all))
        XCTAssertEqual(partial.linkedKeys.count, 97)
        XCTAssertTrue(partial.configuration.sites[15].needsPlugin)
        let supplement = try XCTUnwrap(PairedCatalog(document: document, directory: other, profile: offer.profile, scope: .missing))
        XCTAssertEqual(supplement.linkedKeys.count, 79)
        XCTAssertEqual(supplement.configuration.sites.filter { $0.localAction != nil }.count, 6)
        XCTAssertNil(try PairedCatalog(document: document, directory: other, profile: offer.profile))
        other = config
        other.sites.removeLast()
        XCTAssertEqual(try PairedCatalog(document: document, directory: other, profile: offer.profile, scope: .all)?.linkedKeys.count, 97)
        XCTAssertNil(try PairedCatalog(document: document, directory: other, profile: offer.profile))
        let site = try XCTUnwrap(bound.configuration.sites.first)
        XCTAssertTrue(site.isCompanion)
        XCTAssertFalse(site.canLoadCatalog)
        XCTAssertNil(site.ext)
        link.install(offer)
        XCTAssertTrue(site.canLoadCatalog)
        let catalog = CatalogRepository()
        for (query, expected) in [(CatalogQuery(), "home"), (CatalogQuery(category: "123"), "123"),
                                  (CatalogQuery(search: "电影 + &"), "电影 + &"), (CatalogQuery(ids: "abc"), "abc")] {
            let page = try await catalog.request(site: site, query: query)
            XCTAssertEqual(page.videos.first?.name, expected)
        }
        let bytesFromChart = Data(#"{"subject_collection_items":[{"type":"movie","id":"5","title":"abc","year":2026}]}"#.utf8)
        let item = try XCTUnwrap(DoubanCatalog.decode(bytesFromChart, detail: nil).videos.first)
        let providersToSearch = bound.configuration.sites.filter { $0.isCompanion && $0.permitsSearch }
        let matches = try await CatalogSearch(repository: catalog).search(sites: providersToSearch, keyword: item.name, verifying: item)
        XCTAssertEqual(matches.map(\.site.key), ["source-0"])
        let detail = try XCTUnwrap(matches.first?.featureMatch(for: item))
        let choice = try XCTUnwrap(detail.firstFeature)
        let resource = try await PlaybackResolver().resolveResource(site: site, episode: choice.episode, line: choice.line.name)
        XCTAssertEqual(resource.url.scheme, "cattv-media")
        let proxy = MediaHTTPProxy(origin: resource.url, headers: [:])
        let local = try await proxy.start()
        let (data, _) = try await URLSession.shared.data(from: local)
        let playlist = String(decoding: data, as: UTF8.self)
        XCTAssertTrue(playlist.hasPrefix("#EXTM3U"))
        XCTAssertFalse(playlist.contains("cattv-media"))
        let url = try XCTUnwrap(playlist.components(separatedBy: "\n").first(where: { $0.hasPrefix("http://127.0.0.1") }).flatMap(URL.init(string:)))
        let (segment, _) = try await URLSession.shared.data(from: url)
        XCTAssertEqual(segment, Data("segment".utf8))
        await proxy.stop()
        link.install(nil)
        XCTAssertFalse(site.canLoadCatalog)
        XCTAssertThrowsError(try link.media(resource.url))
    }
    #endif
}
