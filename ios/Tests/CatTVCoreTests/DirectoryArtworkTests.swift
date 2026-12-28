import XCTest
@testable import CatTVCore

final class DirectoryArtworkTests: XCTestCase {
    private let home = URL(string: "https://catalog.invalid/")!
    private let address = "https://catalog.invalid/voddetail/42.html"

    private func detail(_ markup: String, kind: CatPawSite = .huban) throws -> Video {
        let html = """
        <a class="logo"><img src="/brand.png"></a>
        <h1>Film</h1>
        \(markup)
        <a href="https://pan.quark.cn/s/demo123">分享</a>
        <div class="module-item"><img data-src="/another-film.jpg"></div>
        """
        let result = try HuBanCatalog(home: home, kind: kind).decode(Data(html.utf8), parameters: ["ids": address])
        return try XCTUnwrap(result.videos.first)
    }

    func testDriveOnlyDetailUsesItsOwnLazyCoverWithoutInventingEpisodes() throws {
        for html in [
            #"<div class="box view-heading"><div class="video-cover"><img src="/loading.png" data-src="cover.jpg"></div></div>"#,
            #"<div class="module-info-poster"><img data-original=" /voddetail/cover.jpg " src="/blank.svg"></div>"#,
            #"<div class="view-heading"><div class="mobile-play"><img src="//catalog.invalid/voddetail/cover.jpg"></div></div>"#
        ] {
            let item = try detail(html)
            XCTAssertEqual(item.poster, "https://catalog.invalid/voddetail/cover.jpg")
            XCTAssertEqual(item.cloudShares.map(\.provider), [.quark])
            XCTAssertNil(item.firstFeature)
        }
    }

    func testMixedDirectoryPreservesPosterQueryAndEpisodePage() throws {
        let item = try detail("""
        <div class="detail-hero"><div class="detail-poster">
        <img src="https://art.invalid/movie.webp?width=480&amp;version=1">
        </div></div>
        <a href="/vodplay/42-1-1.html">正片</a>
        """, kind: .pianku)
        XCTAssertEqual(item.poster, "https://art.invalid/movie.webp?width=480&version=1")
        XCTAssertEqual(item.firstFeature?.episode.address, "https://catalog.invalid/vodplay/42-1-1.html")
        XCTAssertEqual(item.cloudShares.count, 1)
    }

    func testNoUsableDetailPosterKeepsOriginalCardAndIgnoresUnrelatedArt() throws {
        let card = try JSONDecoder().decode(Video.self, from: Data(#"{"vod_id":"https://catalog.invalid/voddetail/42.html","vod_name":"Film","vod_pic":"https://art.invalid/card.jpg"}"#.utf8))
        for value in ["", "file:///cover.jpg", "https://user@art.invalid/cover.jpg", "http://127.0.0.1/cover.jpg"] {
            let item = try detail("<div class='module-info-poster'><img src='\(value)'></div>")
            XCTAssertTrue(item.poster.isEmpty)
            XCTAssertEqual(try item.withMetadata(from: card).poster, card.poster)
        }
    }

    func testSplitTitleAndImageAnchorsOnlyFillTheSameMovie() throws {
        let html = """
        <a href="/mv/42.html">Film</a>
        <a href="/mv/41.html"><img src="/unrelated.jpg"></a>
        <a href="/mv/41.html">Other</a>
        <a href="/mv/42.html"><img data-src="/cover.jpg"></a>
        <a href="/mv/42.html"><img src="/unused.jpg"></a>
        """
        let catalog = HuBanCatalog(home: home, kind: .qwmkv)
        let result = try catalog.decode(Data(html.utf8), parameters: [:])
        XCTAssertEqual(result.videos.map(\.name), ["Film", "Other"])
        XCTAssertEqual(result.videos.map(\.poster), ["https://catalog.invalid/cover.jpg", "https://catalog.invalid/unrelated.jpg"])
    }

    func testIconOnlyPreviewBesideDriveDoesNotOfferEpisodeOne() throws {
        let item = try detail("""
        <a href="/vodplay/42-1-1.html" title="预告片"><i class="play"></i></a>
        <a href="/vodplay/42-2-1.html" aria-label="试看">立即播放</a>
        """)
        XCTAssertNil(item.firstFeature)
        XCTAssertEqual(item.lines.flatMap(\.featureEpisodes).count, 0)
        XCTAssertEqual(item.cloudShares.map(\.provider), [.quark])
    }
}
