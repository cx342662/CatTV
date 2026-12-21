import XCTest
@testable import CatTVCore

final class EpisodeMatchingTests: XCTestCase {
    private func line(_ name: String, _ episodes: [String]) -> PlaybackLine {
        PlaybackLine(id: 0, name: name, episodes: episodes.enumerated().map {
            Episode(id: $0.offset, name: $0.element, address: "media-\($0.offset)")
        })
    }

    func testEquivalentDoesNotDependOnPositionOrSort() {
        let item = Episode(id: 1, name: "第０２集", address: "old")
        let other = line("backup", ["EP2", "第01集", "第03集"])
        XCTAssertEqual(other.equivalent(to: item)?.id, 0)
        XCTAssertEqual(other.displayedEpisodes(descending: true).map(\.id), [2,1,0])
        XCTAssertEqual(other.displayedEpisodes(descending: false).map(\.id), [0,1,2])
        XCTAssertEqual(other.episodes[0].name, "EP2")
        XCTAssertEqual(line("other", ["Episode 2"]).equivalent(to: item)?.name, "Episode 2")
    }

    func testNoAmbiguousOrPromotionalFallback() {
        let item = Episode(id: 1, name: "第2集", address: "old")
        for values in [["02", "第2集"], ["S02E02"], ["第2集预告"], ["第2期"], ["第2集上"], ["第1集","第3集"]] {
            XCTAssertNil(line("backup", values).equivalent(to: item))
        }
        XCTAssertNil(line("预告片", ["02"]).equivalent(to: item))
        for address in ["null","", "https://pan.quark.cn/s/fixture","https://115.com/s/fixture","https://www.alipan.com/s/fixture"] {
            let other = PlaybackLine(id: 3, name: "b", episodes: [Episode(id: 0, name: "EP02", address: address)])
            XCTAssertNil(other.equivalent(to: item))
        }
        XCTAssertEqual(line("movie", ["1080P"]).equivalent(to: Episode(id: 0, name: "正片", address: "a"))?.id, 0)
    }

    func testCenterSwipeThresholdSideSwapAndHorizontalPriority() {
        let drag = PlayerDrag(startX: 50, width: 100, dx: 5, dy: -100, switchEpisodes: true)
        XCTAssertEqual(drag, .episode)
        XCTAssertEqual(drag.step(dy: -100, height: 400), 1)
        XCTAssertEqual(drag.step(dy: 100, height: 400), -1)
        XCTAssertEqual(drag.step(dy: -40, height: 400), 0)
        XCTAssertEqual(PlayerDrag(startX: 50, width: 100, dx: 150, dy: 90, switchEpisodes: true), .seek)
        XCTAssertEqual(PlayerDrag(startX: 10, width: 100, dx: 3, dy: 50, mirrored: true, switchEpisodes: true), .volume)
        XCTAssertEqual(PlayerDrag(startX: 95, width: 100, dx: 3, dy: 50, mirrored: true, switchEpisodes: true), .brightness)
    }
}
