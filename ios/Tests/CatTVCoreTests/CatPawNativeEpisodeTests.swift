import Foundation
import XCTest
@testable import CatTVCore

final class CatPawNativeEpisodeTests: XCTestCase {
    private let home = URL(string: "https://library.invalid/")!

    private let module = #"""
    const origin = "https://library.invalid";
    const routes = ["/config", "/spider/"];
    function films(options) {
        const site = local(options.config?.wexDuBoKu?.url || origin);
        return {meta:{key:"wexDuBoKu",name:"Films",type:3},
                home(){return request(site, "/home")},
                search(q){return request(site, "/vodsearch", {wd:q})}}
    }
    function list(){return [films()]}
    """#

    func testDeclaredHTMLAdapterRequiresUniqueLiteralAndRegisteredRoutes() {
        XCTAssertEqual(CatPawManifest.inspect(module).catalogHome, home)
        for (old, new) in [
            ("config?.wexDuBoKu", "config?.another"),
            ("|| origin", "|| load(origin)"),
            ("/vodsearch", "/unrelated"),
            ("https://library.invalid", "https://127.0.0.1"),
            ("https://library.invalid", "https://library.invalid/?token=private"),
            ("name:\"Films\"", "name:\"Films\",hide:1")
        ] {
            XCTAssertNil(CatPawManifest.inspect(module.replacingOccurrences(of: old, with: new)).catalogHome)
        }
        XCTAssertNil(CatPawManifest.inspect(module + "\norigin = another;").catalogHome)
    }

    func testDeclaredModuleRequiresReadableHomeAndRetainsItsOwnSearchRoute() async throws {
        let origin = try XCTUnwrap(URL(string: "https://index.invalid/index.js"))
        let page = Data(#"<a href="/voddetail/42.html" title="Example">Example</a>"#.utf8)
        for usable in [false, true] {
            let response = usable ? page : Data("<html>Sign in</html>".utf8)
            let directory = try await CatPawDirectory.resolve(origin, input: Data(module.utf8)) { url, _ in
                XCTAssertEqual(url.absoluteString, "https://library.invalid/home")
                return response
            }
            let rows = try SourceConfiguration.decode(directory.configurationData()).sites
            let site = try XCTUnwrap(rows.first)
            XCTAssertEqual(rows.count, 1)
            XCTAssertEqual(site.isCatPawDirectory, usable)
            if !usable { continue }
            let repo = CatalogRepository(directoryReader: { request in
                XCTAssertEqual(request.url?.absoluteString, "https://library.invalid/vodsearch?wd=Example")
                return page
            })
            let result = try await repo.request(site: site, parameters: ["wd":"Example"])
            XCTAssertEqual(result.videos.first?.id, "https://library.invalid/voddetail/42.html")
        }
    }

    func testAlternateCardTemplatesKeepSameOriginMovieIdentity() throws {
        let catalog = HuBanCatalog(home: home, kind: .pianku)
        let html = """
        <article class="vod-card"><a href="/voddetail/42.html#playlist"><img src="/poster.jpg"></a>
            <h2 class="vod-title">Series</h2></article>
        <div class="search-result-item"><a href="/voddetail/42.html">Duplicate</a></div>
        <div class="video-card"><a href="/detail/43.html"></a><div class="video-title">Second</div></div>
        <a class="module-poster-item" href="/detail/44.html"><span class="module-poster-item-title">Third</span></a>
        <a class="stui-vodlist__thumb" title="Fourth" href="/detail/45.html"></a>
        <a class="myui-vodlist__thumb" title="Foreign" href="//other.invalid/detail/46.html#playlist"></a>
        <a class="myui-vodlist__thumb" title="Query" href="/detail/47.html?target=bad#playlist"></a>
        """
        let rows = try catalog.decode(Data(html.utf8), parameters: ["wd": "Series"]).videos
        XCTAssertEqual(rows.map(\.name), ["Series", "Second", "Third", "Fourth"])
        let first = try XCTUnwrap(rows.first)
        XCTAssertEqual(first.id, "https://library.invalid/voddetail/42.html")
        XCTAssertEqual(first.poster, "https://library.invalid/poster.jpg")
        XCTAssertEqual(try catalog.request(["ids": first.id]).url?.absoluteString, first.id)
    }

    func testNativeEpisodePagesReachPlayerWithOriginalIDsAndSignedMedia() async throws {
        let raw = #"{"sites":[{"key":"film","type":3,"api":"csp_AiNewPianKuGuard","ext":{"catpawHomes":["https://library.invalid/"]}}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let repo = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.host, "library.invalid")
            XCTAssertNil(request.url?.fragment)
            switch request.url?.path {
            case "/vodsearch/-------------.html":
                return Data(#"<div class="search-result-item"><a href="/index.php/voddetail/42.html#episodes">Film</a></div>"#.utf8)
            case "/index.php/voddetail/42.html":
                return Data("""
                <h1><span>Film</span></h1>
                <a href="../vodplay/42-3-01.html#player" aria-label="第08集"><i></i></a>
                <a href="../vodplay/42-3-01.html">Duplicate</a>
                <a href="/index.php/vod/play/id/42/sid/3/nid/2.html#video" title="第09集">播放</a>
                <a href="/play/42-9-1.html#player">08</a>
                """.utf8)
            case "/index.php/vodplay/42-3-01.html":
                return Data(#"<script>player_info={"flag":"play","id":42,"sid":3,"nid":1,"points":0,"trysee":0,"encrypt":0,"url":"https://media.invalid/episode.mp4?sig=a%2Fb%3D"}</script>"#.utf8)
            default:
                XCTFail("Unexpected native page")
                throw SourceError.invalidURL
            }
        })
        let results = try await repo.request(site: site, parameters: ["wd": "Film"])
        let film = try await repo.detail(XCTUnwrap(results.videos.first), site: site)
        XCTAssertEqual(film.name, "Film")
        XCTAssertEqual(film.lines.map { $0.episodes.map(\.name) }, [["第08集", "第09集"], ["08"]])
        let first = try XCTUnwrap(film.firstFeature)
        XCTAssertEqual(first.episode.address, "https://library.invalid/index.php/vodplay/42-3-01.html")
        XCTAssertEqual(film.lines.last?.equivalent(to: first.episode)?.address, "https://library.invalid/play/42-9-1.html")
        let media = try await PlaybackResolver(repository: repo).resolveResource(
            site: site, episode: first.episode, line: first.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://media.invalid/episode.mp4?sig=a%2Fb%3D")
        XCTAssertEqual(media.headers["Referer"], first.episode.address)
    }

    func testAnchorNormalizationDoesNotAdmitOtherFilmsQueriesOrOpaqueIDs() throws {
        let catalog = HuBanCatalog(home: home, kind: .wexfengye4k)
        let html = """
        <h2 class="slide-info-title">Film</h2>
        <a href="#/play/24-1-1.html">Fake</a>
        <a href="//other.invalid/play/24-1-1.html#player">Foreign</a>
        <a href="/play/24-2-1.html?redirect=1#player">Query</a>
        <a href="/play/25-3-1.html#player">Other</a>
        <a href="/play/24-4-0.html#player">Zero</a>
        <a href="javascript:void(0)">Unsupported</a>
        <a href=" /play/24-5-1.html#player " title="预告片" aria-label="第1集"></a>
        """
        let row = try catalog.decode(Data(html.utf8), parameters: ["ids": "/detail/24.html"])
        let film = try XCTUnwrap(row.videos.first)
        XCTAssertEqual(film.name, "Film")
        XCTAssertEqual(film.lines.flatMap(\.episodes).map(\.name), ["预告片"])
        XCTAssertNil(film.firstFeature)
    }

    func testMacCMSPaginationUsesExactNextCategoryOrSearchURL() throws {
        let catalog = HuBanCatalog(home: home, kind: .pianku)
        let card = #"<div class="module-item"><a href="/voddetail/42.html">Film</a></div>"#
        let next = """
        <a href="/vodshow/3--------2---.html#results">Next category</a>
        <a href="/vodsearch/Film----------2---.html">Next search</a>
        <a href="//other.invalid/vodshow/4--------2---.html">Foreign</a>
        """
        let data = Data((card + next).utf8)
        XCTAssertEqual(try catalog.decode(data, parameters: ["t": "3"]).pageCount, 2)
        XCTAssertEqual(try catalog.decode(data, parameters: ["t": "4"]).pageCount, 1)
        XCTAssertEqual(try catalog.decode(data, parameters: ["wd": "Film"]).pageCount, 2)
        XCTAssertEqual(try catalog.decode(data, parameters: ["wd": "Other"]).pageCount, 1)
    }
}
