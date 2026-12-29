import Foundation
import XCTest
@testable import CatTVCore

final class CatPawPlayOptionsTests: XCTestCase {
    func testModulePlayResolvesGroupedOptionsWithoutChangingSignedQueries() async throws {
        let base = try XCTUnwrap(URL(string: "https://catalog.invalid/spider/films/3"))
        let site = try CSPRouting.direct(base, type: 4, name: "Films")
        XCTAssertTrue(site.isCatPawServer)
        let repo = CatalogRepository(directoryReader: { request in
            switch request.url?.path {
            case "/spider/films/3/init": return Data("{}".utf8)
            case "/spider/films/3/play":
                XCTAssertEqual(request.httpMethod, "POST")
                let body = try JSONDecoder().decode([String: String].self, from: XCTUnwrap(request.httpBody))
                XCTAssertEqual(body, ["id": "opaque=42", "flag": "main"])
                return Data(#"""
                {"header":{"User-Agent":"outer"},"data":{"parse":0,"url":"opaque=42","urls":[
                  {"name":"预告","urls":["HD","promo.mp4"]},
                  {"url":"","urls":["HD","media/a.m3u8?sig=A%2FB+Z|Referer=https://catalog.invalid/watch",
                                    "SD","media/stream?ref=https://catalog.invalid/&sig=A%252FB",
                                    "mirror","https://other.invalid/video.m3u8"],
                   "format":"hls","headers":"{\"user-agent\":\"group\",\"Cookie\":\"session=fixture\",\"Authorization\":\"fixture\"}"}
                ]}}
                """#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let episode = Episode(id: 0, name: "01", address: "opaque=42")
        let item = try await PlaybackResolver(repository: repo).resolveResource(site: site, episode: episode, line: "main")
        XCTAssertEqual(item.url.absoluteString, "https://catalog.invalid/spider/films/3/media/a.m3u8?sig=A%2FB+Z")
        XCTAssertEqual(item.title, "HD")
        XCTAssertEqual(item.referer, "https://catalog.invalid/watch")
        XCTAssertEqual(item.cookie, "session=fixture")
        XCTAssertEqual(item.userAgent, "group")
        XCTAssertEqual(item.backups.map(\.title), ["SD", "mirror"])
        let same = try XCTUnwrap(item.backups.first)
        XCTAssertEqual(same.url.absoluteString, "https://catalog.invalid/spider/films/3/media/stream?ref=https://catalog.invalid/&sig=A%252FB")
        XCTAssertEqual(same.format, "m3u8")
        XCTAssertEqual(same.headerValue("Authorization"), "fixture")
        let other = try XCTUnwrap(item.backups.last)
        XCTAssertEqual(other.userAgent, "group")
        XCTAssertNil(other.cookie)
        XCTAssertNil(other.headerValue("Authorization"))
        XCTAssertNil(other.referer)
    }

    func testRedirectedBaseAndGroupHeadersAreScopedPerResolvedDestination() throws {
        let data = Data(#"""
        {"url":[{"url":"/one.mp4"},{"header":{"User-Agent":"parent","Cookie":"group=test","Host":"blocked"},
         "playUrls":[{"url":"https://mirror.invalid/two.mp4","header":"{\"User-Agent\":\"child\"}"},
                     {"url":"https://catalog.invalid/three.mp4"}]}]}
        """#.utf8)
        let descriptor = try PlaybackDescriptor(playerData: data, episode: "01", line: "main", catPawHTTP: true)
        let original = try XCTUnwrap(URL(string: "https://catalog.invalid/spider/films/3"))
        let final = try XCTUnwrap(URL(string: "https://media.invalid/final/play"))
        let item = try PlaybackResolver.direct(descriptor.choices, base: final, headers: ["Cookie":"site=test"],
                                              declared: [:], headerOrigin: original,
                                              inputHeaders: ["Authorization":"episode"], inputOrigin: original)
        XCTAssertEqual(item.url.absoluteString, "https://media.invalid/one.mp4")
        XCTAssertNil(item.headerValue("Authorization"))
        XCTAssertNil(item.cookie)
        XCTAssertEqual(item.backups.map(\.userAgent), ["child", "parent"])
        let mirror = try XCTUnwrap(item.backups.first)
        XCTAssertNil(mirror.headerValue("Host"))
        XCTAssertNil(mirror.headerValue("Authorization"))
        XCTAssertEqual(mirror.cookie, "group=test")
        XCTAssertEqual(item.backups.last?.cookie, "site=test")
        XCTAssertEqual(item.backups.last?.headerValue("Authorization"), "episode")
    }

    func testNestedOptionsDoNotOverrideDenialsOrInterpretParserIDsAsPaths() throws {
        func descriptor(_ json: String) throws -> PlaybackDescriptor {
            try PlaybackDescriptor(playerData: Data(json.utf8), episode: "01", line: "main", catPawHTTP: true)
        }
        for raw in [
            #"{"url":{"needLogin":true,"urls":["HD","media/private.mp4"]}}"#,
            #"{"drm":true,"data":{"drm":false,"urls":["HD","media/private.mp4"]}}"#,
            #"{"url":[{"playable":false,"urls":["HD","media/private.mp4"]}]}"#,
            #"{"url":{"playUrl":"https://parser.invalid/resolve?url="}}"#,
            #"{"url":{"urls":["HD","proxy://local/42","SD","blob:https://site.invalid/id"]}}"#
        ] { XCTAssertThrowsError(try descriptor(raw), raw) }
        let parser = try descriptor(#"{"parse":1,"url":"opaque=42","urls":["HD","media/alternative.mp4"]}"#)
        XCTAssertEqual(parser.url, "opaque=42")
        XCTAssertTrue(parser.requiresParser)
        XCTAssertFalse(MediaAddress.relativeMedia("opaque=42", playerOption: true))
        XCTAssertFalse(MediaAddress.relativeMedia("proxy://local/video.mp4", playerOption: true))
    }

    func testRepeatedFolderNeverSuppliesHeadersToSiblingRenditions() throws {
        let data = Data(#"""
        {"url":["https://pan.quark.cn/s/example",{
          "url":"https://pan.quark.cn/s/example","headers":{"Cookie":"private=test","Authorization":"fixture"},
          "urls":[{"url":"https://media.invalid/current.mp4","userAgent":"own"}]
        }]}
        """#.utf8)
        let descriptor = try PlaybackDescriptor(playerData: data, episode: "01", line: "main", catPawHTTP: true)
        XCTAssertEqual(descriptor.shares.count, 1)
        let item = try PlaybackResolver.direct(descriptor.choices, base: nil, headers: [:], declared: [:])
        XCTAssertEqual(item.url.path, "/current.mp4")
        XCTAssertEqual(item.userAgent, "own")
        XCTAssertNil(item.cookie)
        XCTAssertNil(item.headerValue("Authorization"))
    }
}
