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

    private func listReply(_ files: String, episode: String = "S02E03", line: String = "HD",
                           catPawHTTP: Bool = true) throws -> PlaybackDescriptor {
        let json = #"{"url":"https://pan.quark.cn/s/testFolder","files":[\#(files)]}"#
        return try PlaybackDescriptor(playerData: Data(json.utf8), episode: episode, line: line, catPawHTTP: catPawHTTP)
    }

    func testCatPawPlayChoosesOneFileForRequestedSeasonAndDropsFolderHeaders() async throws {
        let origin = try XCTUnwrap(URL(string: "https://library.invalid/config"))
        let raw = #"{"sites":[{"key":"films","type":3,"api":"/spider/films/3"}]}"#
        let prepared = try ConfigurationImport.prepare(Data(raw.utf8), origin: origin)
        let site = try XCTUnwrap(SourceConfiguration.decode(prepared.data, baseURL: origin).sites.first)
        XCTAssertTrue(site.isCatPawServer)
        let repo = CatalogRepository(directoryReader: { request in
            switch request.url?.path {
            case "/spider/films/3/init": return Data("{}".utf8)
            case "/spider/films/3/detail":
                return Data(#"{"data":{"vod_name":"Show","vod_play_from":"HD","vod_play_url":"S02E03$episode-key"}}"#.utf8)
            case "/spider/films/3/play":
                let parameters = try JSONDecoder().decode([String:JSONValue].self, from: XCTUnwrap(request.httpBody))
                XCTAssertEqual(parameters, ["id":.string("episode-key"), "flag":.string("HD"), "vipFlags":.array([])])
                return Data(#"""
                {"headers":{"Cookie":"folder=fixture","Authorization":"fixture","X-Other":"folder"},
                 "data":{"fileList":[
                    {"name":"Show.S01E03.mkv","url":"https://media.invalid/season1.mp4"},
                    {"fileName":"Show.S02E03.mkv","playUrl":"./target.mp4?sig=one%2Btwo","header":{"Referer":"https://library.invalid/"}},
                    {"name":"Show.S02E04.mkv","url":"./other.mp4","header":{"X-Other":"peer"}}
                ]}}
                """#.utf8)
            default: throw SourceError.invalidURL
            }
        })
        let page = try await repo.request(site: site, parameters: ["ids":"42"])
        let pick = try XCTUnwrap(page.videos.first?.firstFeature)
        let media = try await PlaybackResolver(repository: repo).resolveResource(site: site, episode: pick.episode, line: pick.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://library.invalid/spider/films/3/target.mp4?sig=one%2Btwo")
        XCTAssertTrue(media.backups.isEmpty)
        XCTAssertNil(media.cookie)
        XCTAssertNil(media.headerValue("Authorization"))
        XCTAssertNil(media.headerValue("X-Other"))
        XCTAssertEqual(media.referer, "https://library.invalid/")
    }

    func testFileListDoesNotUseArrayPositionOrEnableOtherSites() throws {
        let files = #"{"name":"S02E04","url":"./four.mp4"},{"name":"S02E03","url":"./three.mp4"}"#
        XCTAssertEqual(try listReply(files).choices.map(\.address), ["./three.mp4"])
        XCTAssertTrue(try listReply(files, catPawHTTP: false).choices.isEmpty)
        for invalid in ["", "正片", "预告片", "第3集", "S02E01", "S02E03-04"] {
            XCTAssertTrue(try listReply(files, episode: invalid).choices.isEmpty, invalid)
        }
        XCTAssertTrue(try listReply(files, line: "第1季").choices.isEmpty)
        XCTAssertEqual(try listReply(files, episode: "第3集", line: "第2季").choices.first?.address, "./three.mp4")
    }

    func testSingleCatPawFileRejectsConflictingFieldsAndKeepsTheShare() throws {
        for field in [#""season":1"#, #""seasonNumber":"1""#, #""season_number":1"#,
                      #""episode":4"#, #""episodeNumber":"4""#, #""episode_number":4"#] {
            let reply = try listReply(#"{"name":"S02E03",\#(field),"url":"./part.mp4"}"#)
            XCTAssertTrue(reply.choices.isEmpty, field)
            XCTAssertEqual(reply.shares.count, 1, field)
        }
        let entry = #"{"name":"S02E03","season":2,"episode_number":3,"url":"./part.mp4"}"#
        XCTAssertEqual(try listReply(entry).choices.map(\.address), ["./part.mp4"])
        XCTAssertTrue(try listReply(entry, line: "第1季").choices.isEmpty)
        let movie = #"{"name":"正片","url":"./movie.mp4"}"#
        XCTAssertEqual(try listReply(movie, episode: "正片").choices.map(\.address), ["./movie.mp4"])
    }

    func testDuplicateOrConflictingCatPawFilesRemainManual() throws {
        let first = #"{"name":"S02E04","url":"./other.mp4"},"#
        for invalid in [
            #"{"name":"S02E03","url":"./a.mp4"},{"name":"第2季 第3集","url":"./b.mp4"}"#,
            #"{"name":"S02E03","fileName":"Show.S02E01.mp4","url":"./a.mp4"}"#,
            #"{"name":"S02E03","url":"./Show.S02E04.mp4"}"#,
            #"{"name":"S02E03","season":1,"url":"./a.mp4"}"#,
            #"{"name":"S02E03","episode_number":4,"url":"./a.mp4"}"#,
            #"{"name":"S02E03","url":"./watch.html"}"#,
            #"{"name":"S02E03","url":"./watch.mp4","contentType":"text/html"}"#,
            #"{"name":"S02E03 预告","url":"./test.mp4"}"#,
            #"{"name":"第3集","url":"./third.mp4"}"#
        ] {
            let reply = try listReply(first + invalid)
            XCTAssertTrue(reply.choices.isEmpty, invalid)
            XCTAssertEqual(reply.shares.count, 1)
        }
    }

    func testCatPawFileListKeepsProtectedFolderAndExplicitMediaPrecedence() throws {
        let files = #"[{"name":"S02E03","url":"./episode.mp4"},{"name":"S02E04","url":"./other.mp4"}]"#
        let folder = #"{"url":"https://pan.quark.cn/s/testFolder?pwd=abcd","files":\#(files)}"#
        let protected = try PlaybackDescriptor(playerData: Data(folder.utf8), episode: "S02E03", line: "HD", catPawHTTP: true)
        XCTAssertTrue(protected.choices.isEmpty)
        XCTAssertEqual(protected.shares.count, 1)
        let explicit = #"{"url":"./direct.mp4","files":\#(files)}"#
        let direct = try PlaybackDescriptor(playerData: Data(explicit.utf8), episode: "S02E03", line: "HD", catPawHTTP: true)
        XCTAssertEqual(direct.choices.map(\.address), ["./direct.mp4"])
    }

    func testCatPawFileListCannotBypassAccessOrParserFlags() throws {
        let other = #"{"name":"S02E04","url":"./other.mp4"}"#
        let single = #"{"name":"S02E03","url":"./episode.mp4"}"#
        XCTAssertEqual(try listReply(single).choices.first?.address, "./episode.mp4")
        for key in ["pwd", "drm", "isDir", "encrypt", "need_login", "needPay", "points", "trysee", "preview", "parse", "jx", "paid", "is_locked", "isVip"] {
            let file = #"{"name":"S02E03","url":"./episode.mp4","\#(key)":1}"#
            XCTAssertTrue(try listReply(file).choices.isEmpty, key)
            XCTAssertTrue(try listReply(other + "," + file).choices.isEmpty, key)
            let json = #"{"\#(key)":1,"data":{"\#(key)":0,"shareUrl":"https://pan.quark.cn/s/testFolder","file_list":[\#(other),{"name":"S02E03","url":"./movie.mp4"}]}}"#
            if key == "preview" {
                XCTAssertThrowsError(try PlaybackDescriptor(playerData: Data(json.utf8), episode: "S02E03", line: "HD", catPawHTTP: true))
            } else {
                let reply = try PlaybackDescriptor(playerData: Data(json.utf8), episode: "S02E03", line: "HD", catPawHTTP: true)
                XCTAssertTrue(reply.choices.isEmpty, key)
            }
        }
    }
}
