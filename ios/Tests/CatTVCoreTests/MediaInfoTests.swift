import XCTest
@testable import CatTVCore

final class MediaInfoTests: XCTestCase {
    private func video(_ input: String) throws -> Video {
        try JSONDecoder().decode(Video.self, from: Data(input.utf8))
    }

    func testEpisodeNamesAndLinesKeepDistinctSeasons() throws {
        let item = try video(#"{"vod_id":"v","vod_name":"测试","vod_play_from":"高清$$$第二季","vod_play_url":"S01E01.mp4$a#S02E01.mkv$b#S00E03$c$$$第2集$d"}"#)
        XCTAssertEqual(item.availableSeasons, [0, 1, 2])
        XCTAssertEqual(item.playbackLines(season: 2).flatMap(\.episodes).map(\.address), ["b","d"])
        XCTAssertEqual(item.playbackLines(season: 2).first?.episodes.first?.id, 1)
        XCTAssertTrue(item.playbackLines(season: 8).isEmpty)
        XCTAssertEqual(MediaSeason.number("剧名 第十二季 特辑"), 12)
        XCTAssertEqual(MediaSeason.number("Season 03"), 3)
        XCTAssertEqual(MediaSeason.number("特别篇"), 0)
        XCTAssertEqual(MediaSeason.part("[6GB] S02E07.2160p.mkv"), 7)
        XCTAssertEqual(MediaSeason.title("星海 第三季（臻彩）"), "星海")
        XCTAssertNil(MediaSeason.number("星海 2160p"))
    }

    func testSameEpisodeNumberDoesNotCrossSeasonsWhenSwitchingLines() throws {
        let show = try video(#"{"vod_id":"v","vod_name":"测试","vod_play_from":"第一季$$$第二季$$$第2季 备用$$$未知","vod_play_url":"第1集$a$$$第1集$b$$$01$c$$$01$d"}"#)
        let lines = show.lines
        let episode = try XCTUnwrap(lines.dropFirst().first?.episodes.first)
        let season = show.seasonNumber(of: episode, in: lines[1])
        XCTAssertEqual(season, 2)
        XCTAssertNil(show.equivalentEpisode(to: episode, season: season, on: lines[0]))
        XCTAssertEqual(show.equivalentEpisode(to: episode, season: season, on: lines[2])?.address, "c")
        XCTAssertNil(show.equivalentEpisode(to: episode, season: season, on: lines[3]))
        XCTAssertNil(show.equivalentEpisode(to: episode, season: nil, on: lines[1]))
    }

    func testEmbeddedSeasonAndTMDBIDSurviveNormalization() throws {
        let input = #"{"list":[{"vodId":"x","vodName":"星海","tmdbId":"92","mediaType":"tv","vodPlayList":[{"seasonNumber":3,"episodes":[{"title":"第3集","url":"a"}]}]}]}"#
        let normalized = try VODResponse.normalize(Data(input.utf8))
        let item = try XCTUnwrap(JSONDecoder().decode(CatalogResponse.self, from: normalized).videos.first)
        XCTAssertEqual(item.availableSeasons, [3])
        XCTAssertEqual(item.automaticTMDB([]), TMDBRef(kind: .tv, number: 92))
        XCTAssertEqual(try item.withMetadata(from: item).tmdbID, 92)
    }

    func testTMDBPrefersExactTitleTypeAndYearAndDoesNotGuessTies() throws {
        let item = try video(#"{"vod_id":"v","vod_name":"星海 第2季","vod_year":"2024"}"#)
        func candidate(_ id: Int, _ kind: String, _ year: String) throws -> TMDBItem {
            try XCTUnwrap(TMDBItem(["id":id, "media_type":kind, "title":"星海", "name":"星海",
                                   "first_air_date":year, "release_date":year]))
        }
        let correct = try candidate(1, "tv", "2024")
        let wrong = [try candidate(2, "movie", "2024"), try candidate(3, "tv", "2004")]
        XCTAssertNil(item.automaticTMDB(wrong))
        XCTAssertEqual(item.automaticTMDB(wrong + [correct]), correct.id)
        XCTAssertNil(item.automaticTMDB([correct, try candidate(4, "tv", "2024")]))
        let info = try XCTUnwrap(TMDBItem(["id": 4, "name":"星海", "seasons":[["season_number":2],["season_number":1],["season_number":0]]], kind: .tv))
        XCTAssertEqual(info.seasons.map(\.id), [0,1,2])
    }

    func testSeasonFromFileOverridesGenericTitleAndGroupHint() throws {
        let data = #"{"list":[{"vod_id":"a","vod_name":"星海（分季版）","vod_season":"1","vodPlayList":[{"seasonNumber":1,"episodes":[{"title":"第1集","fileName":"[589.3MB]A.Will.Eternal.2026.S04E01.2160p.mkv","url":"a"},{"title":"第2集","filename":"Title.2026.S04.E02.mkv","url":"b"},{"title":"01","season":"第2季","url":"c"}]}]}]}"#
        let clean = try VODResponse.normalize(Data(data.utf8))
        let item = try XCTUnwrap(JSONDecoder().decode(CatalogResponse.self, from: clean).videos.first)
        XCTAssertEqual(item.seasonHint, 1)
        XCTAssertEqual(MediaSeason.title(item.name), "星海")
        XCTAssertEqual(item.availableSeasons, [2,4])
        XCTAssertEqual(item.preferredSeason(available: item.availableSeasons, recent: "a"), 4)
        XCTAssertNil(item.preferredSeason(available: item.availableSeasons, recent: nil))
        XCTAssertEqual(item.playbackLines(season: 4).flatMap(\.episodes).map(\.address), ["a","b"])
        XCTAssertEqual(item.playbackLines(season: 4).flatMap(\.episodes).compactMap { MediaSeason.part($0.name) }, [1,2])
        XCTAssertEqual(MediaSeason.part("第2季 · 01"), 1)
        XCTAssertEqual(MediaSeason.part("Title.2026.S04.E02.mkv"), 2)
        XCTAssertEqual(MediaSeason.fileSeason("https://example.invalid/Title.S04E23.mkv?key=S02E03"), 4)
        XCTAssertNil(MediaSeason.fileSeason("https://example.invalid/S02E03/media.mp4?key=S02E03"))
        XCTAssertNil(MediaSeason.fileSeason("https://example.invalid/index.S02E03.html"))
    }

    func testTMDBSeparatedSeriesNeedsUnambiguousCandidate() throws {
        let split = try video(#"{"vod_id":"v","vod_name":"星海（分季版）","vod_year":"2020"}"#)
        let series = try video(#"{"vod_id":"v","vod_name":"星海","media_type":"tv","vod_year":"2020"}"#)
        func hit(_ id: Int, _ title: String) throws -> TMDBItem {
            try XCTUnwrap(TMDBItem(["id":id, "name":title, "first_air_date":"2020-08-12", "poster_path":"/art.jpg"], kind: .tv))
        }
        let a = try hit(1,"星海")
        let b = try hit(2,"星海（分季版）")
        XCTAssertEqual(split.automaticTMDB([a,b]), b.id)
        XCTAssertNil(series.automaticTMDB([a,b]))
        XCTAssertNil(split.automaticTMDB([a]))
        XCTAssertNil(split.automaticTMDB([a,b,try hit(3,"星海(分季版)")]))
        XCTAssertEqual(b.poster?.absoluteString, "https://image.tmdb.org/t/p/w185/art.jpg")
        XCTAssertNil(TMDBEpisode(["season_number":2, "episode_number":1], season: 4))
        XCTAssertNil(TMDBEpisode(["episode_number":1, "still_path":"//example.invalid/art.jpg"], season: 4)?.still)
        XCTAssertEqual(TMDBEpisode(["episode_number":1, "still_path":"/still.jpg"], season: 4)?.still?.path, "/t/p/w300/still.jpg")
    }

    func testTMDBUsesFixedHostAndHeaderOnly() throws {
        let client = TMDBClient(token: "unit-fixture")
        let request = try client.request("search/multi", search: "星海 & 1")
        XCTAssertEqual(request.url?.host, "api.themoviedb.org")
        XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer unit-fixture")
        XCTAssertFalse(try XCTUnwrap(request.url).absoluteString.contains("unit-fixture"))
        XCTAssertThrowsError(try TMDBClient(token: "").request("test"))
    }

    func testEmbyProfilesNormalizeAndRejectCredentialsInAddress() throws {
        let server = try FileLibrary.embyAddress("https://media.example.invalid:8920")
        XCTAssertEqual(server.absoluteString, "https://media.example.invalid:8920/emby/")
        XCTAssertEqual(try FileLibrary.embyAddress(server.absoluteString), server)
        XCTAssertThrowsError(try FileLibrary.embyAddress("http://media.example.invalid:8096"))
        XCTAssertThrowsError(try FileLibrary.embyAddress("https://a:pass@media.example.invalid"))
        XCTAssertThrowsError(try FileLibrary.embyAddress("https://media.example.invalid/?apikey=test"))
    }
}
