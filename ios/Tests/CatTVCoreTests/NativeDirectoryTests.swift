import XCTest
@testable import CatTVCore

final class NativeDirectoryTests: XCTestCase {
    func testOnlyRecognizedSourcesOpenNativeActions() throws {
        let keys = ["BiliYsGuard", "LiveAiDouYuGuard", "LiveAiHuYaGuard", "AListGuard", "WebDAVGuard", "DiyVodGuard", "PushGuard", "SomethingElse"]
        let sites: [[String: Any]] = keys.map { ["key": $0, "type": 3, "api": "csp_" + $0] }
        let config = try SourceConfiguration.decode(JSONSerialization.data(withJSONObject: ["sites": sites]))
        XCTAssertEqual(config.sites.filter(\.nativePlugin).count, 3)
        XCTAssertEqual(config.sites.compactMap(\.localAction).count, 4)
        XCTAssertFalse(config.sites.contains(where: \.canLoadCatalog))
        XCTAssertEqual(config.sites.first?.platform, .series)
        XCTAssertNil(config.sites.last?.platform)
        XCTAssertNil(config.sites[3].libraryAddress)
    }

    func testPlatformRequestsAndLinksOnlyUsePlatformHosts() throws {
        let series = PlatformCatalog.series
        let url = try XCTUnwrap(series.request(["wd": "a+ &b"]).url)
        XCTAssertEqual(url.host, "api.bilibili.com")
        XCTAssertTrue(url.absoluteString.contains("a%2B%20%26b"))
        XCTAssertThrowsError(try series.request(["ids": "x&token=1"]))
        XCTAssertThrowsError(try series.request(["t": "2/../"]))
        XCTAssertNil(series.watch("5", episode: "42?extra"))
        XCTAssertNil(PlatformCatalog.huya.watch("a/b"))
        XCTAssertEqual(series.watch("5", episode: "42")?.path, "/bangumi/play/ep42")
        XCTAssertEqual(series.watch("5")?.path, "/bangumi/play/ss5")
        for channel in PlatformCatalog.channels {
            let request = try series.request(["t": channel.0, "pg": "2"])
            XCTAssertTrue(request.url!.absoluteString.contains("page=2"))
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
        }
    }

    func testPlatformCatalogPaginationPostersAndEpisodes() throws {
        let api = PlatformCatalog.series
        let response = Data(#"{"code":0,"data":{"has_next":1,"list":[{"season_id":12,"title":"A","cover":"//i0.hdslb.com/test.jpg"},{"season_id":"12","title":"repeat"},{"season_id":"13","title":"B","cover":"https://i0.hdslb.com.invalid/file"}]}}"#.utf8)
        let home = try api.decode(response, parameters: ["pg": "2"])
        XCTAssertEqual(home.videos.map(\.id), ["12", "13"])
        XCTAssertEqual(home.categories.count, 6)
        XCTAssertEqual(home.pageCount, 3)
        XCTAssertEqual(home.videos.first?.poster, "https://i0.hdslb.com/test.jpg")
        XCTAssertEqual(home.videos.last?.poster, "")
        let data = Data(#"{"code":0,"result":{"season_id":"12","title":"A","episodes":[{"id":44,"title":"1","pv":1},{"id":45,"show_title":"二","badge":"会员"},{"id":"//bad"}]}}"#.utf8)
        let detail = try api.decode(data, parameters: ["ids": "12"])
        let episodes = try XCTUnwrap(detail.videos.first?.lines.first?.episodes)
        XCTAssertEqual(episodes.map(\.address), ["44","45"])
        XCTAssertTrue(episodes[0].name.contains("预告"))
        XCTAssertTrue(episodes[1].name.contains("会员"))
        XCTAssertThrowsError(try api.decode(data, parameters: ["ids": "13"]))
        XCTAssertThrowsError(try api.decode(Data(#"{"code":-1}"#.utf8), parameters: [:]))
    }

    func testLiveDirectoriesMapToOfficialPages() throws {
        let a = Data(#"{"data":{"pgcnt":3,"rl":[{"rid":84,"rn":"A","nn":"B","c2name":"test"}]}}"#.utf8)
        let b = Data(#"{"data":{"totalPage":2,"datas":[{"profileRoom":"42","introduction":"C","nick":"D"}]}}"#.utf8)
        let one = try PlatformCatalog.douyu.decode(a, parameters: [:])
        let two = try PlatformCatalog.huya.decode(b, parameters: [:])
        XCTAssertEqual(one.pageCount, 3)
        XCTAssertEqual(two.pageCount, 2)
        XCTAssertEqual(PlatformCatalog.douyu.watch(one.videos[0].id)?.absoluteString, "https://m.douyu.com/84")
        XCTAssertEqual(PlatformCatalog.huya.watch(two.videos[0].id)?.absoluteString, "https://m.huya.com/42")
    }

    func testAListPaginationAndAuthorizationStayOnServer() throws {
        let server = try FileLibrary(action: .alist, address: "https://example.invalid/storage", secret: "token")
        let req = try server.request("/剧集")
        XCTAssertEqual(req.url?.path, "/storage/api/fs/list")
        XCTAssertEqual(req.value(forHTTPHeaderField: "Authorization"), "token")
        XCTAssertEqual(req.httpMethod, "POST")
        let body = Data(#"{"code":200,"data":{"total":150,"content":[{"name":"clip.mp4","is_dir":false},{"name":"text.txt","is_dir":false},{"name":"Folder","is_dir":true},{"name":"../x.mp4","is_dir":false}]}}"#.utf8)
        let page = try server.parse(body, path: "/", page: 1)
        XCTAssertTrue(page.more)
        XCTAssertEqual(page.files.map(\.path), ["/Folder","/clip.mp4"])
        let stream = try server.stream(Data(#"{"code":200,"data":{"raw_url":"https://cdn.invalid/video.mp4?sig=test"}}"#.utf8))
        XCTAssertTrue(stream.headers.isEmpty)
        XCTAssertEqual(stream.url.host, "cdn.invalid")
        XCTAssertThrowsError(try server.request("/../test"))
        XCTAssertThrowsError(try server.stream(Data(#"{"code":200,"data":{"raw_url":"file:///tmp/a"}}"#.utf8)))
    }

    func testLibraryDirectoryURLWithOrWithoutTrailingSlash() throws {
        for path in ["", "/", "//", "/storage", "/storage/", "/storage///", "/media%20box/"] {
            let base = "https://example.invalid" + path
            let folder = "https://example.invalid/" + path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            let expected = folder.hasSuffix("/") ? folder : folder + "/"
            let list = try FileLibrary(action: .alist, address: base)
            XCTAssertEqual(try list.request("/").url?.absoluteString, expected + "api/fs/list")
            XCTAssertEqual(try list.request("/file.mp4", get: true).url?.absoluteString, expected + "api/fs/get")
            let dav = try FileLibrary(action: .webdav, address: base)
            XCTAssertEqual(try dav.request("/Movies").url?.absoluteString, expected + "Movies/")
        }
    }

    func testWebDAVLimitsListingToDirectChildrenAndProtectedPlayback() async throws {
        let server = try FileLibrary(action: .webdav, address: "https://example.invalid/dav/", user: "me", secret: "test")
        let request = try server.request("/")
        XCTAssertEqual(request.httpMethod, "PROPFIND")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Depth"), "1")
        let xml = Data("""
        <D:multistatus xmlns:D="DAV:">
        <D:response><D:href>/dav/</D:href></D:response>
        <D:response><D:href>/dav/My%20Clip.mp4</D:href></D:response>
        <D:response><D:href>/dav/folder/</D:href><D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat></D:response>
        <D:response><D:href>https://external.invalid/dav/foreign.mp4</D:href></D:response>
        <D:response><D:href>/dav/nested/video.mp4</D:href></D:response>
        </D:multistatus>
        """.utf8)
        let page = try server.parse(xml, path: "/", page: 1)
        XCTAssertEqual(page.files.map(\.name), ["folder","My Clip.mp4"])
        let item = try XCTUnwrap(page.files.first(where: { !$0.directory }))
        let resource = try await server.play(item)
        XCTAssertEqual(resource.url.absoluteString, "https://example.invalid/dav/My%20Clip.mp4")
        XCTAssertEqual(resource.headers["Authorization"], request.value(forHTTPHeaderField: "Authorization"))
        XCTAssertThrowsError(try FileLibrary(action: .webdav, address: "http://example.invalid", user: "me", secret: "test"))
        XCTAssertThrowsError(try FileLibrary(action: .webdav, address: "https://user:pass@example.invalid"))
    }

    func testVODNestedLineAndEpisodeVariants() throws {
        let data = Data(#"{"data":{"pagecount":"2","vod_list":[null,{},{"vod_id":5,"vod_name":"A","vod_pic_thumb":"cover","vod_remarks":6,"vod_play_list":[{"player_info":{"from":"one"},"urls":[{"name":"A#B","url":"https://media.invalid/a?x=1&y=2"},{"name":"second","url":"https://media.invalid/b"}]},{"from":"two","url":"3$https://media.invalid/c"}]}]}}"#.utf8)
        let page = try JSONDecoder().decode(CatalogResponse.self, from: VODResponse.normalize(data))
        XCTAssertEqual(page.pageCount, 2)
        let video = try XCTUnwrap(page.videos.first)
        XCTAssertEqual(video.remarks, "6")
        XCTAssertEqual(video.poster, "cover")
        XCTAssertEqual(video.lines.map(\.name), ["one","two"])
        XCTAssertEqual(video.lines.first?.episodes.count, 2)
        XCTAssertEqual(video.lines.last?.episodes.first?.address, "https://media.invalid/c")
        XCTAssertThrowsError(try VODResponse.normalize(Data(#"{"list":[{"err":"unknown"}]}"#.utf8)))
    }

    func testDirectTypeFourKeepsOnlyNamedAPIRoute() throws {
        let data = Data(#"{"sites":[{"key":"x","type":3,"api":"csp_T4","ext":{"api":"./vod","secret":"dontsend"}},{"key":"y","type":3,"api":"csp_DiyVodGuard","ext":{"api":"https://example.invalid/list","type":0}}]}"#.utf8)
        let sites = try SourceConfiguration.decode(data, baseURL: URL(string: "https://example.invalid/v1/sub")).sites
        XCTAssertEqual(sites.map(\.type), [4,0])
        XCTAssertEqual(sites.first?.api, "https://example.invalid/v1/vod")
        XCTAssertNil(sites.first?.ext)
    }
}
