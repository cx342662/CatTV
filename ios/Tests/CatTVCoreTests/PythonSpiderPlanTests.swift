import Foundation
import XCTest
@testable import CatTVCore

#if canImport(JavaScriptCore)
final class PythonSpiderPlanTests: XCTestCase {
    private let origin = URL(string: "https://py.invalid/library.py")!
    private let sample = """
    from base.spider import Spider
    import requests
    class Spider(Spider):
        host = 'https://py.invalid'
        def init(self, extend=''):
            pass
        def getName(self):
            return 'Library'
        def homeContent(self, filter):
            return self.fetch(self.host + '/home').json()
        def homeVideoContent(self):
            return requests.get(self.host + '/latest').json()
        def categoryContent(self, tid, pg, filter, extend):
            return self.fetch(self.host + '/category', params={'cid':tid, 'page':pg}).json()
        def searchContent(self, key, quick, pg=1):
            return self.fetch(self.host + '/search', params={'query':key, 'page':pg}).json()
        def detailContent(self, ids):
            return requests.post(self.host + '/detail', json={'ids':ids[0]}).json()
        def playerContent(self, flag, id, vipFlags):
            return self.fetch(self.host + '/play', params={'episode':id, 'line':flag}).json()
    """

    private func imported(_ script: String, origin: URL?) throws -> SourceSite {
        let config = try ConfigurationImport.prepare(Data(script.utf8), origin: origin)
        XCTAssertFalse(String(decoding: config.data, as: UTF8.self).contains("self.fetch"))
        let document = try ConfigurationDocument(name: "Library", origin: origin, data: config.data)
        return try XCTUnwrap(document.configuration().sites.first)
    }

    func testPythonRoutingThroughHomeSearchDetailAndPlayer() async throws {
        let site = try imported(sample, origin: origin)
        XCTAssertTrue(site.isPythonCatalog)
        XCTAssertTrue(site.permitsSearch)
        XCTAssertTrue(site.supportsDriveEpisodes)
        XCTAssertEqual(site.name, "Library")
        let repo = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertEqual(url.host, "py.invalid")
            XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
            XCTAssertFalse(url.pathExtension == "py")
            let args = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            func arg(_ key: String) -> String? { args.first { $0.name == key }?.value }
            let list = Data(#"{"list":[{"vod_id":"A+4","vod_name":"Series"}]}"#.utf8)
            switch url.path {
            case "/home":
                return Data(#"{"class":[{"type_id":"tv","type_name":"Shows"}]}"#.utf8)
            case "/latest": return list
            case "/category":
                XCTAssertEqual(arg("cid"), "series+tv")
                XCTAssertEqual(arg("page"), "3")
                return list
            case "/search":
                XCTAssertEqual(arg("query"), "中文 + &")
                XCTAssertEqual(arg("page"), "2")
                XCTAssertTrue(url.absoluteString.contains("%2B"))
                return list
            case "/detail":
                XCTAssertEqual(request.httpMethod, "POST")
                let body = try JSONDecoder().decode([String:String].self, from: XCTUnwrap(request.httpBody))
                XCTAssertEqual(body, ["ids":"A+4"])
                return Data(#"{"list":[{"vod_id":"A+4","vod_name":"Series","vod_play_from":"HD","vod_play_url":"S02E03$ep+42"}]}"#.utf8)
            case "/play":
                XCTAssertEqual(arg("episode"), "ep+42")
                XCTAssertEqual(arg("line"), "HD")
                return Data(#"{"data":{"url":"./v.m3u8?sig=one%2Btwo","header":{"Referer":"https://py.invalid/"}}}"#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let home = try await repo.request(site: site)
        XCTAssertEqual(home.categories.first?.name, "Shows")
        XCTAssertEqual(home.videos.first?.name, "Series")
        let category = try await repo.request(site: site, parameters: ["t":"series+tv", "pg":"3"])
        XCTAssertEqual(category.videos.count, 1)
        let search = try await repo.request(site: site, parameters: ["wd":"中文 + &", "pg":"2"])
        let id = try XCTUnwrap(search.videos.first?.id)
        let detail = try await repo.request(site: site, parameters: ["ids":id])
        let pick = try XCTUnwrap(detail.videos.first?.firstFeature)
        let media = try await PlaybackResolver(repository: repo)
            .resolveResource(site: site, episode: pick.episode, line: pick.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://py.invalid/v.m3u8?sig=one%2Btwo")
        XCTAssertEqual(media.referer, "https://py.invalid/")
        await repo.dispose()
    }

    func testExplicitLocalDirectRuleRejectsOpaqueIDsAndWebPages() throws {
        let script = sample.replacingOccurrences(
            of: "return self.fetch(self.host + '/play', params={'episode':id, 'line':flag}).json()",
            with: "return {'parse':0, 'url':id}")
        let site = try imported(script, origin: nil)
        let plan = try PythonSpiderPlan(site: site)
        let url = "https://cdn.invalid/episode.mp4?signature=x%2By"
        guard case .direct(let target) = try plan.action(.playerContent, parameters: ["play":url]) else {
            return XCTFail("Expected an explicit direct URL")
        }
        XCTAssertEqual(target.absoluteString, url)
        for value in ["opaque", "https://cdn.invalid/show.html", "https://localhost/a.mp4", "file:///a.mp4"] {
            XCTAssertThrowsError(try plan.action(.playerContent, parameters: ["play":value]))
        }
    }

    func testRemoteHostRestrictionsAndNoExecutablePython() throws {
        for script in [
            "import os\n" + sample,
            sample.replacingOccurrences(of: "self.host + '/play'", with: "'https://other.invalid/play'"),
            sample.replacingOccurrences(of: "py.invalid", with: "other.invalid"),
            sample.replacingOccurrences(of: "py.invalid", with: "127.0.0.1"),
            sample.replacingOccurrences(of: "pass", with: "self.login(extend)"),
            sample.replacingOccurrences(of: "self.host + '/play'", with: "id")
        ] {
            XCTAssertThrowsError(try imported(script, origin: origin))
        }
        let data = try PythonSpiderPlan.configuration(sample, origin: origin)
        let changed = String(decoding: data, as: UTF8.self).replacingOccurrences(
            of: "https://py.invalid/play", with: "https://other.invalid/play")
        XCTAssertThrowsError(try SourceConfiguration.decode(Data(changed.utf8), baseURL: origin))
    }

    func testBindingSurvivesOfflineAndKeepsUnrelatedSites() throws {
        let raw = #"{"sites":[{"key":"films","type":3,"api":"./library.py","searchable":0},{"key":"cat","type":4,"api":"/spider/series/3"}]}"#
        let base = try XCTUnwrap(URL(string: "https://py.invalid/config.json"))
        var doc = try ConfigurationDocument(name: "Mixed", origin: base, data: Data(raw.utf8))
        let original = try doc.configuration().sites
        let source = try XCTUnwrap(original.first)
        XCTAssertFalse(source.canLoadCatalog)
        XCTAssertEqual(source.pythonScriptURL(origin: base), origin)
        var foreign = source
        foreign.api = "https://other.invalid/library.py"
        XCTAssertNil(foreign.pythonScriptURL(origin: base))
        let plan = try PythonSpiderPlan.configuration(sample, origin: origin)
        try doc.bindPython(source, configuration: plan)
        let stored = try JSONEncoder().encode(doc)
        let reopened = try JSONDecoder().decode(ConfigurationDocument.self, from: stored)
        let sites = try reopened.configuration().sites
        XCTAssertEqual(doc.data, Data(raw.utf8))
        XCTAssertEqual(sites.map(\.key), ["films", "cat"])
        XCTAssertTrue(sites[0].isPythonCatalog)
        XCTAssertFalse(sites[0].permitsSearch)
        XCTAssertEqual(sites[1], original[1])
        var renamed = try ConfigurationDocument(id: doc.id, name: "Renamed", origin: base, data: doc.data)
        try renamed.retainHomeBindings(from: doc)
        XCTAssertTrue(try renamed.configuration().sites[0].isPythonCatalog)
        var replaced = reopened
        replaced.data = Data(raw.replacingOccurrences(of: "library.py", with: "changed.py").utf8)
        XCTAssertFalse(try replaced.configuration().sites[0].isPythonCatalog)
    }
}
#endif
