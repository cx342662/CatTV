import XCTest
@testable import CatTVCore

final class DirectoryRecoveryTests: XCTestCase {
    private func site(_ module: String) throws -> SourceSite {
        let json = #"{"sites":[{"key":"\#(module)","name":"Directory","type":3,"api":"catpaw:\#(module)","ext":{"catpawHomes":["https://catalog.invalid/"]}}]}"#
        return try XCTUnwrap(SourceConfiguration.decode(Data(json.utf8)).sites.first)
    }

    private func video(_ id: String, _ play: String, year: String = "2026", title: String = "Movie") throws -> Video {
        let fields = ["vod_id": id, "vod_name": title, "vod_year": year, "vod_play_url": play]
        return try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: fields))
    }

    func testResolvedShareKeepsOtherDrivesFromThisEditionWithoutRepeats() throws {
        let item = try video("a","百度$https://pan.baidu.com/s/abc$$$夸克1$https://pan.quark.cn/s/xyz$$$夸克2$https://pan.quark.cn/s/abc")
        let primary = try XCTUnwrap(CloudShare("https://pan.quark.cn/s/abc"))
        let baidu = try XCTUnwrap(CloudShare("https://pan.baidu.com/s/abc"))
        let request = DrivePlaybackRequest(share: primary, alternatives: [baidu, primary])
        let first = try XCTUnwrap(CloudShare("https://pan.quark.cn/s/xyz"))
        XCTAssertEqual(request.share, primary)
        XCTAssertEqual(request.choices(in: item), [baidu, first, primary])
        XCTAssertEqual(DrivePlaybackRequest(share: primary).choices(in: item), [baidu, first, primary])
    }

    func testMixedDirectoryDoesNotOutrankEpisodeSource() throws {
        let mixed = try video("a","第1集$https://catalog.invalid/vodplay/42-1-1.html$$$分享$https://pan.quark.cn/s/folder")
        let single = try video("b","HD$https://catalog.invalid/vodplay/43-1-1.html")
        let share = try video("c","分享$https://pan.quark.cn/s/folder")
        let first = SearchSourceResult(site: try site("huban"), videos: [mixed], failure: nil)
        let second = SearchSourceResult(site: try site("pianku"), videos: [single], failure: nil)
        let third = SearchSourceResult(site: try site("huajuan"), videos: [share], failure: nil)
        XCTAssertNotNil(mixed.firstFeature)
        XCTAssertEqual(mixed.cloudShares.count, 1)
        XCTAssertLessThan(second.playbackPriority, first.playbackPriority)
        XCTAssertLessThan(first.playbackPriority, third.playbackPriority)
    }

    func testChartMovieCanRecoverBetweenSingleGenericEpisodeAndFilmLabel() throws {
        let chart = try video("movie:12", "")
        let entry = try video("a","第1集$web$$$分享$https://pan.quark.cn/s/folder",title:"Movie（臻彩）")
        let film = try video("b","HD$correct")
        let result = SearchSourceResult(site: try site("pianku"), videos: [film], failure: nil)
        let episode = try XCTUnwrap(entry.firstFeature?.episode)
        XCTAssertNil(result.recoveryMatch(for: entry, episode: episode, season: nil, excluding: []))
        let match = result.recoveryMatch(for: entry, episode: episode, season: nil, excluding: [], chartMovie: chart)
        XCTAssertEqual(match?.episode.address, "correct")
        let key = LibraryIdentity.video(source: result.site, videoID: film.id)
        XCTAssertNil(result.recoveryMatch(for: entry, episode: episode, season: nil, excluding: [key], chartMovie: chart))
        let reverse = SearchSourceResult(site: try site("huban"), videos: [entry], failure: nil)
        let hd = try XCTUnwrap(film.firstFeature?.episode)
        XCTAssertEqual(reverse.recoveryMatch(for: film, episode: hd, season: nil, excluding: [], chartMovie: chart)?.episode.address, "web")
    }

    func testFilmFallbackRejectsWrongYearSeriesUnknownLabelsAndAmbiguity() throws {
        let chart = try video("movie:12", "")
        let entry = try video("a","第01集$one",year:"")
        let episode = try XCTUnwrap(entry.firstFeature?.episode)
        let film = try video("b","正片$film")
        let directory = try site("pianku")
        func match(_ videos: [Video], using context: Video, season: Int? = nil) -> Episode? {
            SearchSourceResult(site: directory, videos: videos, failure: nil).recoveryMatch(
                for: entry, episode: episode, season: season, excluding: [], chartMovie: context)?.episode
        }
        XCTAssertNil(match([film], using: try video("tv:12", "")))
        XCTAssertNil(match([film], using: chart, season: 2))
        XCTAssertNil(match([film,try video("c","正片$other")], using: chart))
        XCTAssertNil(match([try video("c","正片$other",year:"2025")], using: chart))
        for bad in ["第2集$two", "第1集$first#第2集$second", "预告片$trailer", "正片$first#下集$second", "花絮$extra", "播放$unknown"] {
            XCTAssertNil(match([try video("b",bad)], using:chart),bad)
        }
    }

    func testExplicitOffFlagsAreAcceptedWhileMissingOrRestrictedFlagsAreTraced() throws {
        let page = try XCTUnwrap(URL(string:"https://catalog.invalid/vodplay/42-1-1.html"))
        let values = #"{"flag":"play","id":42,"sid":1,"nid":1,"encrypt":false,"points":"0","trysee":"false","url":"/movie.mp4?key=hidden"}"#
        func resolve(_ json: String, trace: PlaybackTrace) throws -> ResolvedPlayback {
            try CatPawPlayer.decode(Data("<script>var player_data=\(json);</script>".utf8),page:page,trace:trace)
        }
        let item = try resolve(values,trace:PlaybackTrace())
        XCTAssertEqual(item.url.path,"/movie.mp4")
        for (old,new,reason) in [(#""points":"0""#,#""other":0"#,"points 缺失"),
                                 (#""trysee":"false""#,#""trysee":true"#,"trysee 未明确关闭"),
                                 (#""encrypt":false"#,#""encrypt":1"#,"encrypt 未明确关闭"),
                                 (#""points":"0""#,#""points":null"#,"points 缺失"),
                                 (#""points":"0""#,#""points":0,"parse":1"#,"额外解析"),
                                 (#""points":"0""#,#""points":0,"drm":1"#,"未通过访问")] {
            let trace = PlaybackTrace()
            XCTAssertThrowsError(try resolve(values.replacingOccurrences(of:old,with:new),trace:trace))
            XCTAssertTrue(trace.report.contains(reason))
            XCTAssertFalse(trace.report.contains("hidden"))
            XCTAssertFalse(trace.report.contains("catalog.invalid"))
        }
    }

    func testDirectoryUsesArtworkProviderOnlyOnItsOwnDomain() throws {
        let directory = try site("huban")
        let own = try PosterRepository.makeRequest(address:"https://img1.doubanio.com/view/a.jpg",site:directory)
        XCTAssertEqual(own.value(forHTTPHeaderField:"Referer"),"https://m.douban.com/movie/")
        let unrelated = try PosterRepository.makeRequest(address:"https://offsite.invalid/a.jpg",site:directory)
        XCTAssertNil(unrelated.value(forHTTPHeaderField:"Referer"))
        XCTAssertNil(unrelated.value(forHTTPHeaderField:"Cookie"))
    }

    func testUnambiguousServerPlayerRanksAheadOfDirectoryPlaceholder() throws {
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(
            #"{"sites":[{"key":"direct","type":4,"api":"https://site.invalid/api"}]}"#.utf8
        )).sites.first)
        let share = try video("id", "正片$https://drive.uc.cn/s/example")
        let siteResult = SearchSourceResult(site: source, videos: [share], failure: nil)
        let directory = SearchSourceResult(site: try site("huban"), videos: [
            try video("item", "第1集$https://catalog.invalid/vodplay/42-1-1.html")
        ], failure: nil)
        let many = SearchSourceResult(site: source, videos: [share, share], failure: nil)
        XCTAssertLessThan(siteResult.playbackPriority, directory.playbackPriority)
        XCTAssertLessThan(directory.playbackPriority, many.playbackPriority)
    }
}
