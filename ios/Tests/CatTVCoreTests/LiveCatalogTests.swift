import XCTest
import CoreFoundation
@testable import CatTVCore

final class LiveCatalogTests: XCTestCase {
    private func source() throws -> LiveSource {
        let configuration = try SourceConfiguration.decode(Data(#"{"lives":[{"name":"Test Live","url":"https://example.invalid/list.m3u","header":{"User-Agent":"Source UA"}}]}"#.utf8))
        return try XCTUnwrap(LiveCatalog.sources(configuration.lives ?? []).first)
    }
    func testLiveOnlyConfigurationAndRelativeListURL() throws {
        let data = Data(#"{"lives":[{"name":"Live","url":"../list.m3u"}]}"#.utf8)
        let config = try SourceConfiguration.decode(data)
        XCTAssertTrue(config.sites.isEmpty)
        XCTAssertEqual(LiveCatalog.sources(config.lives ?? [], baseURL: URL(string: "https://example.invalid/config/a.json")).first?.address, "https://example.invalid/list.m3u")
    }
    func testMixedSubscriptionPreservesBothDeclaredPlaylistsWhenSwitchingVOD() throws {
        let origin = try XCTUnwrap(URL(string: "https://example.invalid/path/settings.json"))
        let raw = #"{"sites":[{"key":"one","name":"One","type":3,"api":"csp_One"},{"key":"two","name":"Two","type":3,"api":"csp_Two"}],"lives":[{"type":0,"name":"A","url":"https://playlist.invalid/list.m3u","playerType":1},{"type":0,"name":"B","url":"../list.txt","playerType":2,"ua":"Fixture Agent"}]}"#
        let imported = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let document = try ConfigurationDocument(name: "Mixed", origin: origin, data: imported.data)
        var saved = ConfigurationCollection()
        try saved.upsert(document)
        try saved.selectSource("two")
        let restored = try JSONDecoder().decode(ConfigurationCollection.self, from: JSONEncoder().encode(saved))
        let active = try XCTUnwrap(restored.active)
        let config = try active.configuration()
        let lists = LiveCatalog.sources(config.lives ?? [], baseURL: active.origin)
        XCTAssertEqual(lists.map(\.name), ["A", "B"])
        XCTAssertEqual(lists.compactMap(\.address), ["https://playlist.invalid/list.m3u", "https://example.invalid/list.txt"])
        XCTAssertEqual(lists.last?.headers["User-Agent"], "Fixture Agent")
    }

    func testLiveIndexSkipsEmptyDefinitionsAndAcceptsBareListURL() throws {
        let raw = #"{"lives":[{"name":"Empty","url":" "}," ../feed.m3u ",{"name":"Inline","channels":[{"name":"Channel","url":"https://media.invalid/a"}]}]}"#
        let config = try SourceConfiguration.decode(Data(raw.utf8))
        let sources = LiveCatalog.sources(config.lives ?? [], baseURL: URL(string: "https://example.invalid/index/vod/catalog.json"))
        XCTAssertEqual(sources.count, 2)
        XCTAssertEqual(sources.first?.address, "https://example.invalid/index/feed.m3u")
        XCTAssertEqual(sources.last?.channels.first?.name, "Channel")
    }

    func testRedirectedPlaylistResolvesRelativeStreamsWithoutForwardingCredentials() throws {
        let data = Data(#"{"lives":[{"name":"List","url":"https://example.invalid/a","headers":{"Authorization":"fixture","Cookie":"test=1","user-agent":"initial"},"ua":"Fixture Agent"}]}"#.utf8)
        let config = try SourceConfiguration.decode(data)
        let list = try XCTUnwrap(LiveCatalog.sources(config.lives ?? []).first)
        let body = "#EXTM3U\n#EXTINF:-1,One\n../channel.m3u8?sig=one%2Btwo\n#EXTINF:-1,Two\nhttps://cdn.invalid/movie.m3u8\n"
        let local = try LiveCatalog.parse(body, source: list, responseURL: URL(string: "https://example.invalid/b/c/list"))
        XCTAssertEqual(local.first?.streams.first?.address, "https://example.invalid/b/channel.m3u8?sig=one%2Btwo")
        XCTAssertEqual(local.first?.streams.first?.headers["Cookie"], "test=1")
        XCTAssertEqual(local.last?.streams.first?.headers, ["User-Agent":"Fixture Agent"])
        let remote = try LiveCatalog.parse(body, source: list, responseURL: URL(string: "https://cdn.invalid/b/c/list"))
        XCTAssertEqual(remote.first?.streams.first?.headers, ["User-Agent":"Fixture Agent"])
        XCTAssertEqual(remote.first?.streams.first?.address, "https://cdn.invalid/b/channel.m3u8?sig=one%2Btwo")
    }

    func testHLSManifestIsOneChannelRatherThanSegments() throws {
        let list = try source()
        let body = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:6,\npart1.ts\n#EXTINF:6,\npart2.ts\n"
        let channels = try LiveCatalog.parse(body, source: list)
        XCTAssertEqual(channels.count, 1)
        XCTAssertEqual(channels.first?.name, list.name)
        XCTAssertEqual(channels.first?.streams.first?.address, list.address)
    }

    func testM3UMetadataHeadersAndDuplicateBackups() throws {
        let playlist = "#EXTM3U\n#EXTINF:-1 tvg-id=\"id1\" tvg-logo=\"https://example.invalid/logo.png\" group-title=\"Group\",Channel\n#EXTVLCOPT:http-user-agent=VLC UA\nhttps://example.invalid/a.m3u8\n#EXTINF:-1 tvg-id=\"id1\" group-title=\"Group\",Channel\nhttps://example.invalid/b.m3u8|Referer=https%3A%2F%2Fsite.invalid%2F\n"
        let channels = try LiveCatalog.parse(playlist, source: source())
        XCTAssertEqual(channels.count, 1)
        XCTAssertEqual(channels.first?.streams.count, 2)
        XCTAssertEqual(channels.first?.epgID, "id1")
        XCTAssertEqual(channels.first?.streams.first?.headers["User-Agent"], "VLC UA")
        XCTAssertEqual(channels.first?.streams.last?.headers["Referer"], "https://site.invalid/")
    }
    func testTXTGroupsAndMultipleLines() throws {
        let channels = try LiveCatalog.parse("央视,#genre#\n频道,http://example.invalid/a.m3u8#https://example.invalid/b.m3u8\n", source: source())
        XCTAssertEqual(channels.first?.group, "央视")
        XCTAssertEqual(channels.first?.name, "频道")
        XCTAssertEqual(channels.first?.streams.count, 2)
    }
    func testInlineGroupsBecomePlayableWithoutCatalogAPICall() throws {
        let config = try SourceConfiguration.decode(Data(#"{"lives":[{"group":"Group","channels":[{"name":"Channel","urls":["https://example.invalid/a.m3u8"]}]}]}"#.utf8))
        let source = try XCTUnwrap(LiveCatalog.sources(config.lives ?? []).first)
        let channel = try XCTUnwrap(source.channels.first)
        let (video, site) = try channel.playback(stream: 0)
        XCTAssertEqual(site.type, 1)
        XCTAssertEqual(video.lines.first?.episodes.first?.address, "https://example.invalid/a.m3u8")
    }
    func testRejectsUnrecognizedPlaylistAndUnsupportedNativeProtocol() throws {
        XCTAssertThrowsError(try LiveCatalog.parse("not a playlist", source: source()))
        let channels = try LiveCatalog.parse("Group,#genre#\nRTSP,rtsp://example.invalid/live\n", source: source())
        let channel = try XCTUnwrap(channels.first)
        XCTAssertThrowsError(try channel.playback(stream: 0))
    }
    func testGB18030AndUTF16PlaylistDecoding() throws {
        let text = "央视,#genre#\n频道,http://example.invalid/live.m3u8\n"
        let encoding = String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(CFStringEncoding(CFStringEncodings.GB_18030_2000.rawValue)))
        XCTAssertEqual(try LiveCatalog.decodeText(XCTUnwrap(text.data(using: encoding))), text)
        XCTAssertEqual(try LiveCatalog.decodeText(XCTUnwrap(text.data(using: .utf16))), text)
    }
}
