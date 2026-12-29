import XCTest
@testable import CatTVCore

final class LocalPythonTests: XCTestCase {
    private let reference = LocalPythonReference(id: UUID(), digest: String(repeating: "a1", count: 32))

    private actor Executor: LocalPythonExecuting {
        struct Call: Sendable {
            let reference: LocalPythonReference
            let method: String
            let parameters: [String: String]
        }
        private(set) var calls = [Call]()
        private(set) var disposed = false
        var recommendationFailure: Int?
        func failRecommendations(_ status: Int) { recommendationFailure = status }
        func dispose() async { disposed = true }

        func invoke(_ reference: LocalPythonReference, method: String, parameters: [String: String]) async throws -> Data {
            calls.append(Call(reference: reference, method: method, parameters: parameters))
            switch method {
            case "homeContent":
                return Data(#"{"class":[{"type_id":"tv","type_name":"剧集"}]}"#.utf8)
            case "homeVideoContent", "categoryContent", "searchContent":
                if method == "homeVideoContent", let recommendationFailure {
                    throw SourceError.httpStatus(recommendationFailure)
                }
                return Data(#"{"list":[{"vod_id":"A+4","vod_name":"Series"}]}"#.utf8)
            case "detailContent":
                return Data(#"{"list":[{"vod_name":"Series","vod_play_from":"HD","vod_play_url":"EP1$opaque+1#EP2$opaque+2"}]}"#.utf8)
            case "playerContent":
                return Data(#"{"url":"https://media.invalid/one.m3u8?sig=x%2By","parse":0,"header":{}}"#.utf8)
            default:
                throw SourceError.invalidURL
            }
        }
    }

    private func document() throws -> ConfigurationDocument {
        try ConfigurationDocument.localPythonDocument(name: "本地测试", reference: reference)
    }

    func testOnlyTheSavedDocumentRestoresTheReference() throws {
        let doc = try document()
        let site = try XCTUnwrap(doc.configuration().sites.first)
        XCTAssertNil(doc.origin)
        XCTAssertEqual(doc.id, reference.id)
        XCTAssertEqual(site.localPython, reference)
        XCTAssertTrue(site.isPythonCatalog)
        XCTAssertTrue(site.canFindEpisodes)
        XCTAssertTrue(site.usesPlayerEndpoint)
        XCTAssertFalse(site.supportsDriveEpisodes)
        XCTAssertFalse(site.isCSPEndpoint)
        XCTAssertNil(site.ext)
        XCTAssertFalse(String(decoding: doc.data, as: UTF8.self).contains(reference.digest))

        var library = ConfigurationCollection()
        try library.upsert(doc)
        try library.selectSource(site.key)
        let saved = try JSONEncoder().encode(library)
        let reopened = try JSONDecoder().decode(ConfigurationCollection.self, from: saved)
        let restored = try XCTUnwrap(reopened.active)
        XCTAssertEqual(restored.localPython, reference)
        XCTAssertEqual(try restored.configuration().sites.first, site)

        // A user-selected JSON file, remote manifest or a copied site only
        // contains the display record. None may opt into code execution.
        let clone = try JSONDecoder().decode(SourceSite.self, from: JSONEncoder().encode(site))
        XCTAssertNil(clone.localPython)
        XCTAssertFalse(clone.canLoadCatalog)
        let encoded = try JSONEncoder().encode(reference)
        let object = try JSONSerialization.jsonObject(with: encoded)
        var entry = try XCTUnwrap(JSONSerialization.jsonObject(with: JSONEncoder().encode(site)) as? [String: Any])
        entry["localPython"] = object
        let forged = try JSONSerialization.data(withJSONObject: ["sites": [entry], "localPython": object] as [String: Any])
        for origin in [nil, URL(string: "https://example.invalid/index.json")] {
            var copy = try ConfigurationDocument(id: doc.id, name: doc.name, origin: origin, data: forged)
            try copy.retainHomeBindings(from: doc)
            XCTAssertNil(copy.localPython)
            let candidate = try XCTUnwrap(copy.configuration().sites.first)
            XCTAssertNil(candidate.localPython)
            XCTAssertFalse(candidate.canLoadCatalog)
        }
        var changed = doc
        changed.data = forged
        XCTAssertThrowsError(try changed.configuration())
        changed = doc
        changed.origin = URL(string: "https://example.invalid/index.json")
        XCTAssertThrowsError(try changed.configuration())
        let bad = LocalPythonReference(id: UUID(), digest: "invalid")
        XCTAssertThrowsError(try ConfigurationDocument.localPythonDocument(name: "Bad", reference: bad))
    }

    func testLocalInvocationRoutesAllSixOperationsAndKeepsPlayIDsOpaque() async throws {
        let site = try XCTUnwrap(document().configuration().sites.first)
        let runtime = Executor()
        let repository = CatalogRepository(localPython: runtime, directoryReader: { _ in
            XCTFail("No HTTP directory request was expected")
            throw SourceError.invalidURL
        })
        let home = try await repository.request(site: site)
        XCTAssertEqual(home.categories.first?.id, "tv")
        XCTAssertEqual(home.videos.first?.id, "A+4")
        _ = try await repository.request(site: site, query: CatalogQuery(category: "tv", page: 3, filters: ["area": "中国"]))
        let search = try await repository.request(site: site, query: CatalogQuery(search: "A + B", page: 2))
        let summary = try XCTUnwrap(search.videos.first)
        let detail = try await repository.detail(summary, site: site)
        XCTAssertEqual(detail.id, summary.id)
        let line = try XCTUnwrap(detail.lines.first)
        XCTAssertEqual(line.episodes.map(\.address), ["opaque+1", "opaque+2"])
        let episode = try XCTUnwrap(line.episodes.last)
        let resolver = PlaybackResolver(repository: repository)
        let result = try await resolver.resolveResource(site: site, episode: episode, line: line.name)
        XCTAssertEqual(result.url.absoluteString, "https://media.invalid/one.m3u8?sig=x%2By")
        XCTAssertFalse(result.requiresWebParsing)
        XCTAssertFalse(result.needsProxy)
        XCTAssertTrue(result.cookies.isEmpty)
        let calls = await runtime.calls
        XCTAssertEqual(calls.map(\.method), ["homeContent", "homeVideoContent", "categoryContent", "searchContent", "detailContent", "playerContent"])
        XCTAssertTrue(calls.allSatisfy { $0.reference == reference })
        guard calls.count == 6 else { return }
        XCTAssertEqual(calls[2].parameters["t"], "tv")
        XCTAssertEqual(calls[2].parameters["pg"], "3")
        let filters = try XCTUnwrap(Data(base64Encoded: calls[2].parameters["ext"] ?? ""))
        XCTAssertEqual(try JSONDecoder().decode([String: String].self, from: filters), ["area": "中国"])
        XCTAssertEqual(calls[3].parameters, ["wd": "A + B", "pg": "2"])
        XCTAssertEqual(calls[4].parameters, ["ids": "A+4"])
        XCTAssertEqual(calls[5].parameters, ["play": "opaque+2", "flag": "HD"])
        await repository.dispose()
        let disposed = await runtime.disposed
        XCTAssertTrue(disposed)
    }

    func testLocalRuntimeRequiredAndOnlyOptionalRecommendationsMayFail() async throws {
        let site = try XCTUnwrap(document().configuration().sites.first)
        do {
            _ = try await CatalogRepository().request(site: site)
            XCTFail("No local runtime installed")
        } catch SourceError.invalidConfiguration(_) {}
        let runtime = Executor()
        let repository = CatalogRepository(localPython: runtime)
        await runtime.failRecommendations(503)
        let home = try await repository.request(site: site)
        XCTAssertEqual(home.categories.first?.id, "tv")
        await runtime.failRecommendations(403)
        do {
            _ = try await repository.request(site: site)
            XCTFail("Do not suppress authorization failures")
        } catch SourceError.httpStatus(403) {}
    }

    func testShareInputsAndExternalParsersDoNotReachTheExecutor() async throws {
        let site = try XCTUnwrap(document().configuration().sites.first)
        let runtime = Executor()
        let repository = CatalogRepository(localPython: runtime)
        let resolver = PlaybackResolver(repository: repository)
        for address in ["https://pan.baidu.com/s/abcd?pwd=1234", "opaque|Cookie=hidden", "proxy://local", "https://127.0.0.1/a.mp4"] {
            let episode = Episode(id: 0, name: "EP1", address: address)
            do {
                _ = try await resolver.resolve(site: site, episode: episode, line: "HD")
                XCTFail("Unsafe episode input")
            } catch is SourceError {}
        }
        let parser = try JSONDecoder().decode(ParserEndpoint.self, from: Data(#"{"name":"Test","url":"https://parser.invalid/"}"#.utf8))
        do {
            let episode = Episode(id: 0, name: "EP1", address: "opaque+1")
            _ = try await resolver.resolveResource(site: site, episode: episode, line: "HD", parser: parser)
            XCTFail("No external parsing")
        } catch SourceError.invalidURL {}
        let calls = await runtime.calls
        XCTAssertTrue(calls.isEmpty)
    }

    func testNoExecutorFallbackOrSiteMetadataLeakingIntoCalls() async throws {
        let site = try XCTUnwrap(document().configuration().sites.first)
        let cached = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"id","vod_name":"Series","vod_play_url":"EP1$opaque"}"#.utf8))
        do {
            _ = try await CatalogRepository().detail(cached, site: site)
            XCTFail("A stale episode cannot mask an unavailable executor")
        } catch SourceError.invalidConfiguration(_) {}
        let runtime = Executor()
        let repository = CatalogRepository(localPython: runtime)
        _ = try await repository.request(site: site, parameters: ["wd": "Series", "Cookie": "private", "extend": "hidden"])
        var tampered = site
        tampered.header = ["Cookie": .string("private")]
        XCTAssertFalse(tampered.canLoadCatalog)
        do {
            _ = try await repository.request(site: tampered)
            XCTFail("Mutated local site must be rejected")
        } catch SourceError.invalidURL {}
        let calls = await runtime.calls
        XCTAssertEqual(calls.map(\.parameters), [["wd": "Series"]])
    }

    func testPlayerRejectsWebProxyAndCredentialResults() throws {
        for url in ["http://media.invalid/test.mp4", "https://localhost/test.mp4", "file:///app/test.mp4",
                    "proxy://media.invalid/test.mp4", "https://media.invalid/index.html",
                    "https://media.invalid/test.mp4|Cookie=a", "https://media.invalid/test.mp4@Headers=abc@",
                    "https://pan.quark.cn/s/share.mp4", "https://user:password@media.invalid/test.mp4"] {
            let data = try JSONSerialization.data(withJSONObject: ["url": url])
            XCTAssertThrowsError(try PlaybackDescriptor.localPythonMedia(data))
        }
        for field in ["parse", "jx", "proxy", "trial", "needLogin", "drm", "playUrl", "header", "headers"] {
            let payload: [String: Any] = ["url": "https://media.invalid/test.mp4", field: 1]
            XCTAssertThrowsError(try PlaybackDescriptor.localPythonMedia(JSONSerialization.data(withJSONObject: payload)), field)
        }
    }
}
