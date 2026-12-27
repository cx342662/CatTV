import Foundation
import XCTest
@testable import CatTVCore

final class SingleFilePlaybackTests: XCTestCase {
    private func decode(_ json: String) throws -> PlaybackDescriptor {
        try JSONDecoder().decode(PlaybackDescriptor.self, from: Data(json.utf8))
    }

    func testAuthorizedSingleFileDropsParentFolderCredentials() throws {
        let result = try decode(#"""
        {"url":"https://pan.quark.cn/s/singleFile123","headers":{"Cookie":"folder","Authorization":"private"},
         "data":{"files":[{"name":"第1集","url":"https://media.invalid/play?sig=keep%2Fme","format":"mp4","header":{"Referer":"https://media.invalid/"}}]}}
        """#)
        XCTAssertEqual(result.shares.count, 1)
        XCTAssertEqual(result.url, "https://media.invalid/play?sig=keep%2Fme")
        XCTAssertEqual(result.choices.count, 1)
        XCTAssertNil(result.headers?["Cookie"])
        XCTAssertNil(result.headers?["Authorization"])
        XCTAssertEqual(result.choices.first?.fields["header"], .object(["Referer":.string("https://media.invalid/")]))
        XCTAssertFalse(result.requiresParser)
    }

    func testSingleFilenameMustNotSelectAnotherEpisodeOrProtectedContent() throws {
        for content in [
            #"{"url":"./B.mp4"},{"url":"./A.mp4"}"#,
            #"{"url":"./A.mp4","playable":false}"#,
            #"{"url":"./A.mp4","needLogin":true}"#,
            #"{"url":"./A.mp4","name":"预告片"}"#,
            #"{"url":"./A.mp4","drm":true}"#,
            #"{"url":"./A.mp4","trial":1}"#,
            #"{"url":"./A.mp4","parse":1}"#,
            #"{"url":"./A.mp4","code":403}"#,
            #"{"url":"./A.mp4","isDir":true}"#,
            #"{"url":"./A.mp4","play_url":"./B.mp4"}"#,
            #"{"url":"./poster.jpg"}"#,
            #"{"url":"https://media.invalid/page.html","type":"mp4"}"#,
            #"{"url":"blob:https://media.invalid/id.mp4"}"#
        ] {
            let reply = try decode(#"{"url":"https://pan.quark.cn/s/singleFile123","fileList":[\#(content)]}"#)
            XCTAssertTrue(reply.choices.isEmpty, content)
            XCTAssertEqual(reply.shares.count, 1)
        }
    }

    func testSingleFileCannotOverrideChosenEpisodeOrProtectedShare() throws {
        func request(_ file: String, share: String = "https://pan.quark.cn/s/singleFile123") throws -> PlaybackDescriptor {
            let json = #"{"shareUrl":"\#(share)","files":[\#(file)]}"#
            return try PlaybackDescriptor(playerData: Data(json.utf8), episode: "S02E01", line: "main")
        }
        for file in [
            #"{"name":"第02集","url":"./2.mp4"}"#,
            #"{"name":"第01集","file_name":"show.S02E02.mkv","url":"./stream.mp4"}"#,
            #"{"name":"第01集","url":"./S01E01.mp4"}"#,
            #"{"name":"第01-02集","url":"./stream.mp4"}"#,
            #"{"name":"清晰","url":"./stream.mp4"}"#
        ] {
            let rejected = try request(file)
            XCTAssertTrue(rejected.choices.isEmpty)
            XCTAssertEqual(rejected.shares.count, 1)
        }
        let valid = #"{"file_name":"series.S02E01.mkv","url":"./media.mp4?x=aa%2Fbb"}"#
        XCTAssertEqual(try request(valid).choices.first?.address, "./media.mp4?x=aa%2Fbb")
        XCTAssertTrue(try request(valid, share: "https://pan.quark.cn/s/singleFile123?pwd=abcd").choices.isEmpty)
    }

    func testSeparateAccessCodeNeverFlowsIntoMediaOrPlayerRequest() throws {
        for payload in [
            #"{"shareUrl":"https://pan.quark.cn/s/singleFile123","PWD":"private","files":[{"url":"./one.mp4"}]}"#,
            #"{"url":"https://pan.quark.cn/s/singleFile123","passcode":"private","data":{"url":"./two.mp4"}}"#
        ] {
            let result = try decode(payload)
            XCTAssertTrue(result.choices.isEmpty)
            XCTAssertEqual(result.shares.first?.url.query, "pwd")
            XCTAssertFalse(result.url.contains("private"))
        }
    }

    func testExplicitShareWithSingleFileDoesNotInheritFolderCookies() throws {
        let descriptor = try decode(#"{"shareUrl":"https://pan.quark.cn/s/singleFile123","header":{"Cookie":"folder","Authorization":"private"},"files":[{"url":"https://media.invalid/movie.mp4"}]}"#)
        XCTAssertEqual(descriptor.choices.count, 1)
        XCTAssertNil(descriptor.headers?["Cookie"])
        XCTAssertNil(descriptor.headers?["Authorization"])
    }

    func testFileListStringAndOriginalPlayAddressTakePrecedence() throws {
        let descriptor = try decode(#"{"file_list":"[{\"play_url\":\"../part.m3u8?sig=aa%2Fbb\"}]"}"#)
        XCTAssertEqual(descriptor.url, "../part.m3u8?sig=aa%2Fbb")
        let direct = try decode(#"{"url":"./main.mp4","files":[{"url":"./next.mp4"}]}"#)
        XCTAssertEqual(direct.choices.map(\.address), ["./main.mp4"])
    }
}
