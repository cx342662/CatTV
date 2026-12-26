import XCTest
@testable import CatTVCore

final class BroadcastMonthTests: XCTestCase {
    func testDatesAreStrictAndSeasonBound() throws {
        for bad in ["", "2024-2-01", "2023-02-29", "2024-02-30", "2026-12-00", "2026-13-10", "2026-12-01T00:00Z"] {
            XCTAssertNil(BroadcastMonth.day(bad), bad)
        }
        let row: [String: Any] = ["episode_number": 2, "season_number": 3, "air_date": "2024-02-29"]
        XCTAssertNil(TMDBEpisode(row, season: 2))
        let date = try XCTUnwrap(TMDBEpisode(row, season: 3)?.airDay)
        XCTAssertEqual(BroadcastMonth.calendar.component(.day, from: date), 29)
        let undated = try XCTUnwrap(TMDBEpisode(["episode_number": 1], season: 1))
        XCTAssertNil(undated.airDay)
    }

    func testMondayStartAndMonthLengths() throws {
        for (text, padding, length) in [("2024-02-29", 3, 29), ("2023-02-01", 2, 28),
                                        ("2024-01-31", 0, 31), ("2024-09-01", 6, 30)] {
            let selected = try XCTUnwrap(BroadcastMonth.day(text))
            let cells = BroadcastMonth.cells(containing: selected)
            XCTAssertEqual(cells.count, length + padding)
            XCTAssertTrue(cells.prefix(padding).allSatisfy { $0 == nil })
            let days = cells.compactMap { $0 }
            XCTAssertEqual(Set(days).count, length)
            XCTAssertTrue(days.contains(selected))
            XCTAssertEqual(days.map { BroadcastMonth.calendar.component(.day, from: $0) }, Array(1...length))
        }
    }

    func testDisplayWeeksAndNewYear() throws {
        let selected = try XCTUnwrap(BroadcastMonth.day("2026-12-20"))
        let grid = BroadcastMonth.displayDays(containing: selected)
        XCTAssertEqual(grid.count, 35)
        XCTAssertEqual(grid.first, BroadcastMonth.day("2026-11-30"))
        XCTAssertEqual(grid.last, BroadcastMonth.day("2027-01-03"))
        let end = try XCTUnwrap(grid.last)
        XCTAssertTrue(BroadcastMonth.sameWeek(try XCTUnwrap(BroadcastMonth.day("2026-12-28")), as: end))
        XCTAssertFalse(BroadcastMonth.sameWeek(try XCTUnwrap(BroadcastMonth.day("2027-01-04")), as: end))
    }
}
