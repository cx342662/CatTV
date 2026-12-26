import Foundation
import XCTest
@testable import CatTVCore

final class CatPawFeedTests: XCTestCase {
    private let response = Data(#"{"list":[{"vod_id":"42","vod_name":"Series","vod_play_from":"HD","vod_play_url":"第1集$https://media.invalid/master.m3u8#第2集$https://media.invalid/movie.mp4"}]}"#.utf8)

    func testImportFiltersAndValidatesFeedsThenSearchAndPrepare() async throws {
        let script = """
            ['/spider/','/config','https://test.invalid/api.php/provide/vod/',
             'http://unsafe.invalid/api.php/provide/vod/',
             'https://test.invalid/api.php/provide/vod',
             'https://127.0.0.1/api.php/provide/vod/',
             'https://a.local/api.php/provide/vod',
             'https://hidden.invalid/api.php/provide/vod/?token=x',
             'https://empty.invalid/api.php/provide/vod',
             'https://unreachable.invalid/api.php/provide/vod/']
            """
        let result = response
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/cat/index.js"))
        let directory = try await CatPawDirectory.resolve(origin, input: Data(script.utf8)) { url, limit in
            XCTAssertEqual(limit, 2_000_000)
            XCTAssertEqual(url.query, "ac=detail&pg=1")
            switch url.host {
            case "test.invalid": return result
            case "empty.invalid": return Data(#"{"list":[]}"#.utf8)
            case "unreachable.invalid": throw URLError(.timedOut)
            default: XCTFail("Unexpected candidate"); throw SourceError.invalidURL
            }
        }
        XCTAssertEqual(directory.schema, CatPawDirectory.currentSchema)
        var config = try SourceConfiguration.decode(directory.configurationData())
        directory.apply(to: &config)
        XCTAssertEqual(config.sites.count, 1)
        let site = try XCTUnwrap(config.sites.first)
        XCTAssertTrue(site.isDirectoryFeed)
        XCTAssertTrue(site.permitsSearch)
        XCTAssertTrue(site.canLoadCatalog)
        var copy = site
        copy.key = UUID().uuidString + "/" + site.key
        XCTAssertTrue(copy.isDirectoryFeed)
        let repository = CatalogRepository(directoryReader: { request in
            let url = try XCTUnwrap(request.url)
            XCTAssertNil(request.value(forHTTPHeaderField: "Cookie"))
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            XCTAssertFalse(request.httpShouldHandleCookies)
            if url.host == "test.invalid" {
                let parts = try XCTUnwrap(URLComponents(url: url, resolvingAgainstBaseURL: false))
                XCTAssertEqual(parts.percentEncodedPath, "/api.php/provide/vod/")
                XCTAssertEqual(parts.queryItems?.first(where: { $0.name == "ac" })?.value, "detail")
                return result
            }
            XCTAssertEqual(url.host, "media.invalid")
            switch url.path {
            case "/master.m3u8": return Data("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlist.m3u8".utf8)
            case "/list.m3u8": return Data("#EXTM3U\n#EXTINF:5,\npart.ts\n#EXT-X-ENDLIST".utf8)
            default: throw SourceError.invalidURL
            }
        })
        let search = try await repository.request(site: site, parameters: ["ac":"detail", "wd":"Series"])
        let video = try XCTUnwrap(search.videos.first)
        let detail = try await repository.request(site: site, parameters: ["ac":"detail", "ids":video.id])
        let choice = try XCTUnwrap(detail.videos.first?.firstFeature)
        XCTAssertEqual(choice.line.featureEpisodes.count, 2)
        let resolver = PlaybackResolver(repository: repository)
        let (resource, lists) = try await resolver.prepare(site: site, episode: choice.episode, line: choice.line.name)
        XCTAssertEqual(resource.url.lastPathComponent, "master.m3u8")
        XCTAssertEqual(lists.count, 2)
        let last = try XCTUnwrap(choice.line.featureEpisodes.last)
        let (file, cached) = try await resolver.prepare(site: site, episode: last, line: choice.line.name)
        XCTAssertEqual(file.url.pathExtension, "mp4")
        XCTAssertTrue(cached.isEmpty)
    }

    func testEmptyFeedOrNonVideoDoesNotBecomePlayable() async throws {
        let found = try await CatPawDirectory.discoverFeeds(["https://unlisted.invalid/api.php/provide/vod/"]) { _, _ in
            Data(#"{"list":[{"vod_id":"3","vod_name":"Series","vod_play_url":"1$https://media.invalid/watch.html"}]}"#.utf8)
        }
        XCTAssertTrue(found.isEmpty)
        let raw = #"{"sites":[{"key":"catpaw.feed.test.invalid","name":"Test","type":1,"api":"https://test.invalid/api.php/provide/vod/"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let repo = CatalogRepository(directoryReader: { _ in Data("<html>unavailable</html>".utf8) })
        let resolver = PlaybackResolver(repository: repo)
        let choice = try XCTUnwrap(JSONDecoder().decode(CatalogResponse.self, from: response).videos.first?.firstFeature)
        do {
            _ = try await resolver.prepare(site: site, episode: choice.episode, line: choice.line.name)
            XCTFail("Invalid playlist")
        } catch is SourceError {}
    }

    func testSecondLineAllowsFeedWithOpaqueFirstManifest() async throws {
        let source = "https://feeds.invalid/api.php/provide/vod/"
        let feeds = try await CatPawDirectory.discoverFeeds([source]) { _, _ in
            Data(#"{"list":[{"vod_id":"42","vod_name":"Series","vod_play_from":"A$$$B","vod_play_url":"01$https://media.invalid/stream?id=1$$$01$https://media.invalid/backup.mp4"}]}"#.utf8)
        }
        XCTAssertEqual(feeds.map(\.absoluteString), [source])
        let raw = #"{"sites":[{"key":"catpaw.feed.feeds.invalid","type":1,"api":"https://feeds.invalid/api.php/provide/vod/"}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let repo = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.query, "id=1")
            return Data("#EXTM3U\n#EXTINF:4,\npart.ts\n#EXT-X-ENDLIST\n".utf8)
        })
        let part = Episode(id: 0, name: "01", address: "https://media.invalid/stream?id=1")
        let (media, lists) = try await PlaybackResolver(repository: repo).prepare(site: site, episode: part, line: "A")
        XCTAssertNotNil(lists[media.url])
    }
}
