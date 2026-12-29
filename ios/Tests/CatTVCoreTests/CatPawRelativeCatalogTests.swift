import Foundation
import XCTest
@testable import CatTVCore

final class CatPawRelativeCatalogTests: XCTestCase {
    private let home = URL(string: "https://catalog.invalid/")!

    func testFengYeLabelsStayScopedToTheirAdapterAndOrigin() throws {
        let catalog = HuBanCatalog(home: home, kind: .wexfengye4k)
        let html = """
        <a href="/type/3.html">电影</a><a href="/label/qq.html#top">甲</a>
        <a href="//other.invalid/label/bli.html">外站</a>
        <a href="/label/youku.html?redirect=1">带参数</a>
        <a href="/label/other.html">其他</a><a href="/label/duanju.html">短剧</a>
        <a href="/detail/42.html">Film</a>
        """
        let result = try catalog.decode(Data(html.utf8), parameters: [:])
        XCTAssertEqual(result.categories.map(\.id), ["3", "qq", "duanju"])
        for label in ["qq", "youku", "bli", "duanju"] {
            XCTAssertEqual(try catalog.request(["t":label]).url?.path, "/label/\(label).html")
            XCTAssertEqual(try catalog.request(["t":label, "pg":"2"]).url?.path, "/label/\(label)/page/2.html")
        }
        for label in ["other", "../qq", "bli?redirect", "qq.html", "3/4"] {
            XCTAssertThrowsError(try catalog.request(["t":label]))
        }
        XCTAssertThrowsError(try HuBanCatalog(home: home, kind: .pianku).request(["t":"qq"]))
    }

    func testRelativeFengYePageReachesTheSelectedEpisodeAndOriginalMediaURL() async throws {
        let raw = #"{"sites":[{"key":"film","type":3,"api":"catpaw:wexfengye4k","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(raw.utf8)).sites.first)
        let repository = CatalogRepository(directoryReader: { request in
            XCTAssertEqual(request.url?.host, "catalog.invalid")
            switch request.url?.path {
            case "/label/qq.html":
                return Data("""
                <a href="../detail/42.html#episodes"><img data-src="images/42.jpg"><span>Film</span>4K</a>
                <a href="qq/page/2.html#results">Next</a>
                """.utf8)
            case "/detail/42.html":
                return Data("""
                <h1>Directory</h1><h2 class="slide-info-title">Film</h2><p id="height_limit">简介：Example</p>
                <a href="../play/42-2-1.html#player">第一集</a>
                """.utf8)
            case "/play/42-2-1.html":
                return Data(#"<script>player_info={"flag":"play","id":42,"sid":2,"nid":1,"points":0,"trysee":0,"encrypt":0,"url":"https://media.invalid/42.mp4?key=x%2By"}</script>"#.utf8)
            default:
                XCTFail("Unexpected directory request")
                throw SourceError.invalidURL
            }
        })
        let list = try await repository.request(site: site, parameters: ["t":"qq"])
        XCTAssertEqual(list.pageCount, 2)
        let card = try XCTUnwrap(list.videos.first)
        XCTAssertEqual(card.name, "Film")
        XCTAssertEqual(card.poster, "https://catalog.invalid/label/images/42.jpg")
        let video = try await repository.detail(card, site: site)
        XCTAssertEqual(video.name, "Film")
        XCTAssertEqual(video.content, "Example")
        let first = try XCTUnwrap(video.firstFeature)
        XCTAssertEqual(first.episode.address, "https://catalog.invalid/play/42-2-1.html")
        let media = try await PlaybackResolver(repository: repository).resolveResource(
            site: site, episode: first.episode, line: first.line.name)
        XCTAssertEqual(media.url.absoluteString, "https://media.invalid/42.mp4?key=x%2By")
        XCTAssertEqual(media.headers["Referer"], first.episode.address)
    }

    func testQueryPagerMustExactlyMatchTheNextSearchRequest() throws {
        let fixtures: [(CatPawSite, String, String)] = [
            (.jutou, "/ju/42.html", "?keyword=Film&amp;page=2"),
            (.leijing, "thread?topicId=42", "?keyword=Film&amp;page=2"),
            (.pan123ziyuan, "?thread-42.htm", "?search-Film-1-2.htm")
        ]
        for (kind, detail, next) in fixtures {
            let catalog = HuBanCatalog(home: home, kind: kind)
            let card = "<a href=\"\(detail)\">Film</a>"
            func pageCount(_ link: String) throws -> Int {
                let html = card + "<a href=\"\(link)\">Next</a>"
                let result = try catalog.decode(Data(html.utf8), parameters: ["wd":"Film"])
                XCTAssertEqual(result.videos.count, 1)
                return try XCTUnwrap(result.pageCount)
            }
            XCTAssertEqual(try pageCount(next + "#results"), 2)
            XCTAssertEqual(try pageCount(next.replacingOccurrences(of: "Film", with: "Other")), 1)
            XCTAssertEqual(try pageCount(next + "&amp;other=1"), 1)
            XCTAssertEqual(try pageCount("//other.invalid/" + next), 1)
            XCTAssertEqual(try pageCount("/related/page/2.html"), 1)
        }
    }

    func testIndexPHPSubdirectoryIsRetainedOnNestedSearchResults() throws {
        let catalog = HuBanCatalog(home: home, kind: .duoduo)
        let html = """
        <div class="module-item"><a href="../../../../detail/id/42.html">Film</a></div>
        <a href="../../../../type/id/2.html#items">TV</a>
        """
        let result = try catalog.decode(Data(html.utf8), parameters: ["wd":"Film"])
        XCTAssertEqual(result.videos.first?.id, "https://catalog.invalid/index.php/vod/detail/id/42.html")
        XCTAssertEqual(result.categories.first?.id, "2")
    }
}
