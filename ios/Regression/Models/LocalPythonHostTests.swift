import XCTest
import CatTVCore
@testable import CatTV

final class LocalPythonHostTests: XCTestCase {
    private var example: String {
        "# " + String(repeating: "测", count: 35_000) + "\n" + """
        from base.spider import Spider
        class Spider(Spider):
            host = 'https://api.example.invalid/v1'
            def homeContent(self, filter):
                return {'list':[{'vod_id':'one', 'vod_name':'样例'}]}
            def detailContent(self, ids):
                return {'list':[{'vod_id':ids[0], 'vod_name':'样例',
                                 'vod_play_from':'HD', 'vod_play_url':'E1$opaque'}]}
            def playerContent(self, flag, id, vipFlags):
                assert flag == 'HD' and id == 'opaque'
                return {'url':'https://media.invalid/episode.mp4', 'parse':0}
        """
    }

    @MainActor
    func testLargeLocalFileAndPasteRequireConsentAndLeaveCurrentSelectionAlone() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("本地测试 (1).PY")
        let storage = folder.appendingPathComponent("settings.json")
        let src = example
        XCTAssertGreaterThan(src.utf8.count, 96 * 1024)
        try Data(src.utf8).write(to: file)
        let model = LibraryModel(storage: storage)
        let before = model.collection
        await model.importFile(file, reviewLocal: true)
        let item = try XCTUnwrap(model.pythonReview)
        XCTAssertEqual(item.title, "本地测试 (1)")
        XCTAssertEqual(item.source, src)
        XCTAssertEqual(item.domains, ["api.example.invalid", "media.invalid"])
        model.pythonReview = nil
        model.configurationURL = src
        await model.importConfiguration(reviewLocal: true)
        XCTAssertEqual(model.pythonReview?.source, src)
        model.pythonReview = nil
        do {
            try await model.saveEditor(id: nil, name: "手动", origin: "", text: src, reviewLocal: true)
            XCTFail("Expected a local review")
        } catch let review as PythonReview {
            XCTAssertEqual(review.source, src)
        }
        for (url, local) in [("", false), ("https://source.invalid/demo.py", true)] {
            do {
                try await model.saveEditor(id: nil, name: "例", origin: url, text: src, reviewLocal: local)
                XCTFail("Not a static rule")
            } catch is PythonReview {
                XCTFail("Cannot authorize a remote or non-interactive import")
            } catch {}
        }
        XCTAssertEqual(model.collection, before)
        XCTAssertFalse(FileManager.default.fileExists(atPath: storage.path))
    }

    func testOnlySelectedHTTPSDomainsWithoutCookiesOrAuthorization() throws {
        let allowed: Set<String> = ["api.example.invalid"]
        func make(_ address: String) -> LocalPythonRequest {
            LocalPythonRequest(method: "POST", url: address, headers: [
                "Cookie":"private", "Authorization":"private", "Accept":"application/json",
                "User-Agent":"test\r\nInjected: test"
            ], body: Data("{}".utf8).base64EncodedString())
        }
        let request = make("https://api.example.invalid/inspect")
        XCTAssertThrowsError(try request.request(permitted: []))
        let result = try request.request(permitted: allowed)
        XCTAssertFalse(result.httpShouldHandleCookies)
        XCTAssertEqual(result.allHTTPHeaderFields, ["Accept":"application/json"])
        XCTAssertEqual(result.httpBody, Data("{}".utf8))
        for address in ["http://api.example.invalid/", "https://127.0.0.1/", "https://api.example.invalid.other.com/",
                        "https://account@api.example.invalid/", "https://api.example.invalid:9000/"] {
            XCTAssertThrowsError(try make(address).request(permitted: allowed))
        }
        XCTAssertFalse(LocalPythonStorage.valid("localhost"))
        XCTAssertFalse(LocalPythonStorage.valid("127.0.0.1"))
        XCTAssertFalse(LocalPythonStorage.valid("gateway.local"))
    }

    @MainActor
    func testBundledSpiderReturnsEpisodeAndPlayerURLWithoutNetworkAccess() async throws {
        let review = PythonReview(name: "样例", source: example, generation: UUID())
        XCTAssertThrowsError(try LocalPythonStorage.store(review, approved: ["other.invalid"]))
        let ref = try LocalPythonStorage.store(review, approved: [])
        defer {
            LocalPythonRuntime.shared.discard(ref)
            LocalPythonStorage.remove(ref)
        }
        XCTAssertEqual(try LocalPythonStorage.load(ref).domains, [])
        let doc = try ConfigurationDocument.localPythonDocument(name: review.title, reference: ref)
        let site = try XCTUnwrap(doc.configuration().sites.first)
        let repo = CatalogRepository(localPython: LocalPythonRuntime.shared)
        let page = try await repo.request(site: site)
        let detail = try await repo.detail(XCTUnwrap(page.videos.first), site: site)
        let line = try XCTUnwrap(detail.lines.first)
        let episode = try XCTUnwrap(line.episodes.first)
        let media = try await PlaybackResolver(repository: repo).resolveResource(site: site, episode: episode, line: line.name)
        XCTAssertEqual(media.url.absoluteString, "https://media.invalid/episode.mp4")
        XCTAssertTrue(media.cookies.isEmpty)
        await repo.dispose()
        LocalPythonStorage.remove(ref)
        XCTAssertThrowsError(try LocalPythonStorage.load(ref))
    }
}
