import XCTest
import WebKit
import CatTVCore
@testable import CatTV

final class DriveConfigurationTests: XCTestCase {
    @MainActor
    func testCatPawHomeAndSearchStayInActiveSubscriptionAndRespectSelection() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let path = folder.appendingPathComponent("cat.json")
        let old = #"{"sites":[{"key":"old","type":1,"api":"https://old.invalid/api"}]}"#
        let raw = #"""
        {"sites":[
          {"key":"chart","type":3,"api":"csp_Douban","searchable":0},
          {"key":"other","type":1,"api":"https://old.invalid/api"},
          {"key":"drive","type":3,"api":"catpaw:huban","ext":{"catpawHomes":["https://catalog.invalid/"]}},
          {"key":"episodes","type":3,"api":"catpaw:pianku","ext":{"catpawHomes":["https://films.invalid/"]}},
          {"key":"server","type":4,"api":"https://cat.invalid/spider/films/3"},
          {"key":"disabled","type":4,"api":"https://cat.invalid/spider/shows/3","searchable":0}
        ]}
        """#
        let origin = try XCTUnwrap(URL(string: "https://cat.invalid/config"))
        var collection = ConfigurationCollection()
        try collection.upsert(ConfigurationDocument(name: "Previous", origin: nil, data: Data(old.utf8)))
        try collection.upsert(ConfigurationDocument(name: "Active", origin: origin, data: Data(raw.utf8)))
        try JSONEncoder().encode(collection).write(to: path)
        let model = LibraryModel(storage: path)
        XCTAssertTrue(model.usesCatPaw)
        XCTAssertEqual(model.site?.key, "server")
        XCTAssertEqual(model.searchSites.map(\.key), ["drive", "episodes", "server"])
        XCTAssertEqual(model.featureSources().map(\.key), model.searchSites.map(\.key))
        let sites = try XCTUnwrap(model.configuration?.sites)
        XCTAssertEqual(LibraryModel.catPawHome(in: sites.filter { !$0.isCatPawServer })?.key, "episodes")
        try collection.selectSource("chart")
        try JSONEncoder().encode(collection).write(to: path)
        let reopened = LibraryModel(storage: path)
        XCTAssertEqual(reopened.site?.key, "chart")
        XCTAssertEqual(reopened.collection, collection)
    }

    @MainActor
    func testMixedCatPawAndPythonSearchUsesOnlyRunnableActiveSites() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let path = folder.appendingPathComponent("mixed.json")
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/config"))
        let previous = #"{"sites":[{"key":"previous","type":3,"api":"./old.py","ext":{"api":"/old","type":4}}]}"#
        let raw = #"""
        {"sites":[
          {"key":"legacy","type":1,"api":"https://legacy.invalid/catalog"},
          {"key":"cat","type":3,"api":"catpaw:pianku","ext":{"catpawHomes":["https://films.invalid/"]}},
          {"key":"video","type":3,"api":"./video.py","ext":{"api":"/catalog/video","type":4}},
          {"key":"script","type":3,"api":"./standalone.py"},
          {"key":"disabled","type":3,"api":"./disabled.py","ext":{"api":"/catalog/off","type":4},"searchable":0}
        ]}
        """#
        var collection = ConfigurationCollection()
        try collection.upsert(ConfigurationDocument(name: "Previous", origin: origin, data: Data(previous.utf8)))
        try collection.upsert(ConfigurationDocument(name: "Active", origin: origin, data: Data(raw.utf8)))
        try JSONEncoder().encode(collection).write(to: path)

        let library = LibraryModel(storage: path)
        XCTAssertTrue(library.usesCatPaw)
        XCTAssertTrue(library.usesPython)
        XCTAssertEqual(library.site?.key, "cat")
        let sites = try XCTUnwrap(library.configuration?.sites)
        XCTAssertEqual(sites.filter(\.isPythonSource).map(\.key), ["video", "script", "disabled"])
        let video = try XCTUnwrap(sites.first { $0.key == "video" })
        XCTAssertTrue(video.isPythonCatalog)
        XCTAssertTrue(video.canLoadCatalog)
        XCTAssertEqual(video.type, 4)
        XCTAssertEqual(video.api, "https://source.invalid/catalog/video")
        let script = try XCTUnwrap(sites.first { $0.key == "script" })
        XCTAssertFalse(script.isPythonCatalog)
        XCTAssertFalse(script.canLoadCatalog)
        XCTAssertEqual(library.searchSites.map(\.key).sorted(), ["cat", "video"])
        XCTAssertEqual(library.featureSources().map(\.key).sorted(), ["cat", "video"])
        XCTAssertEqual(library.collection, collection)
    }

    @MainActor
    func testPythonOnlySubscriptionSkipsUnresolvedScriptWhenRestoringHome() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let path = folder.appendingPathComponent("python.json")
        let origin = try XCTUnwrap(URL(string: "https://source.invalid/config"))
        let raw = #"""
        {"sites":[
          {"key":"script","type":3,"api":"./standalone.py"},
          {"key":"video","type":3,"api":"./video.py","ext":{"api":"/catalog/video","type":4}}
        ]}
        """#
        var collection = ConfigurationCollection()
        try collection.upsert(ConfigurationDocument(name: "Python", origin: origin, data: Data(raw.utf8)))
        try JSONEncoder().encode(collection).write(to: path)

        let library = LibraryModel(storage: path)
        XCTAssertFalse(library.usesCatPaw)
        XCTAssertTrue(library.usesPython)
        let home = try XCTUnwrap(library.site)
        XCTAssertEqual(home.key, "video")
        XCTAssertTrue(home.isPythonSource)
        XCTAssertTrue(home.isPythonCatalog)
        XCTAssertEqual(library.searchSites.map(\.key), ["video"])
        XCTAssertEqual(library.featureSources().map(\.key), ["video"])
        XCTAssertEqual(library.collection.active?.data, Data(raw.utf8))
    }

    @MainActor
    func testOpeningSubscriptionActionsDoesNotReplaceTheCurrentCatalog() async throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: folder) }
        let library = LibraryModel(storage: folder.appendingPathComponent("sources.json"))
        let server = try FixtureServer()
        defer { server.stop() }
        let raw = #"{"sites":[{"key":"home","type":1,"api":"\#(server.baseURL)/api"},{"key":"a","name":"设置","api":"csp_PanConfigGuard","type":3},{"key":"b","name":"文件","api":"csp_MyPanGuard","type":3}]}"#
        let document = try ConfigurationDocument(name: "Panels", origin: nil, data: Data(raw.utf8))
        try library.save(document)
        let sites = try XCTUnwrap(library.configuration?.sites)
        XCTAssertEqual(sites.count, 3)
        let previousKey = library.site?.key
        XCTAssertEqual(previousKey, "home")
        for site in sites.dropFirst() {
            library.select(site)
            XCTAssertEqual(library.pluginToInspect?.key, site.key)
            XCTAssertEqual(library.site?.key, previousKey)
            XCTAssertEqual(library.collection.active?.data, document.data)
            library.pluginToInspect = nil
        }
    }

    @MainActor
    func testShareLoginAndOtherSiteUseOneProfileOnlyWhenEnabled() throws {
        let name = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let accounts = DriveAccounts(preferences: defaults)
        let temporary = WKWebsiteDataStore.nonPersistent()
        let other = WKWebsiteDataStore.nonPersistent()
        XCTAssertTrue(accounts.store(for: .quark, temporary: temporary) === temporary)
        XCTAssertTrue(accounts.store(for: .quark, temporary: other) === other)
        accounts.set(true, for: .quark)
        let login = accounts.store(for: .quark)
        let first = accounts.store(for: .quark, temporary: temporary)
        let second = accounts.store(for: .quark, temporary: other)
        XCTAssertTrue(first === login && second === login)
        XCTAssertFalse(temporary === login)
        accounts.set(true, for: .quark)
        XCTAssertTrue(login === accounts.store(for: .quark))
        accounts.set(true, for: .baidu)
        let baidu = accounts.store(for: .baidu)
        XCTAssertFalse(baidu === login)
        if #available(iOS 17.0, *) { XCTAssertTrue(login.isPersistent) }
        else { XCTAssertFalse(login.isPersistent) }
        accounts.set(false, for: .quark)
        XCTAssertTrue(accounts.store(for: .quark, temporary: other) === other)
        XCTAssertTrue(baidu === accounts.store(for: .baidu))
        accounts.set(false, for: .baidu)
    }

    @MainActor
    func testWebsitePreferenceAcrossLoginFilesShareAndLogout() async throws {
        // Only a display preference in a reserved test domain. No navigation,
        // account credentials, subscription requests or real provider cookies.
        let name = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let profiles = DriveAccounts(preferences: defaults)
        profiles.set(true, for: .quark)
        profiles.set(true, for: .baidu)
        defer {
            profiles.set(false, for: .quark)
            profiles.set(false, for: .baidu)
        }
        let login = DriveVisit(provider: .quark, desktop: true).webConfiguration(using: profiles)
        let files = DriveVisit(provider: .quark, desktop: false).webConfiguration(using: profiles)
        XCTAssertEqual(files.defaultWebpagePreferences.preferredContentMode, .desktop)
        let preference = try XCTUnwrap(HTTPCookie(properties: [
            .domain: "ui.invalid", .path: "/", .name: "exampleTheme", .value: "blue"
        ]))
        func hasTheme(_ store: WKWebsiteDataStore) async -> Bool {
            await withCheckedContinuation { continuation in
                store.httpCookieStore.getAllCookies { cookies in
                    continuation.resume(returning: cookies.contains {
                        $0.domain.trimmingCharacters(in: CharacterSet(charactersIn: ".")) == "ui.invalid" && $0.name == "exampleTheme" && $0.value == "blue"
                    })
                }
            }
        }
        await login.websiteDataStore.httpCookieStore.setCookie(preference)
        let temporary = WKWebsiteDataStore.nonPersistent()
        let share = ShareBrowser(store: profiles.store(for: .quark, temporary: temporary), desktop: true)
        let inFiles = await hasTheme(files.websiteDataStore)
        let inShare = await hasTheme(share.web.configuration.websiteDataStore)
        let inOtherProvider = await hasTheme(profiles.store(for: .baidu))
        let inTemporary = await hasTheme(temporary)
        XCTAssertTrue(inFiles)
        XCTAssertTrue(inShare)
        XCTAssertFalse(inOtherProvider)
        XCTAssertFalse(inTemporary)
        profiles.set(false, for: .quark)
        profiles.set(true, for: .quark)
        let inFreshProfile = await hasTheme(profiles.store(for: .quark))
        XCTAssertFalse(inFreshProfile)
    }

    @MainActor
    func testDrivePriorityPersistsKeepsOriginalNumbersAndRespectsExplicitChoice() throws {
        let name = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: name))
        defer { defaults.removePersistentDomain(forName: name) }
        let accounts = DriveAccounts(preferences: defaults)
        let q1 = try XCTUnwrap(CloudShare("https://pan.quark.cn/s/first"))
        let q2 = try XCTUnwrap(CloudShare("https://pan.quark.cn/s/second"))
        let b = try XCTUnwrap(CloudShare("https://pan.baidu.com/s/folder"))
        let links = [b, q1, q2]
        XCTAssertEqual(accounts.ordered(links), links)
        accounts.set(true, for: .quark)
        defer { accounts.set(false, for: .quark) }
        XCTAssertEqual(accounts.ordered(links), [q1, q2, b])
        XCTAssertEqual(q2.lineLabel(in: accounts.ordered(links)), "夸克网盘 2")
        let raw = #"{"vod_id":"v","vod_name":"item","vod_play_url":"01$media-id#02$https://pan.baidu.com/s/folder"}"#
        let video = try JSONDecoder().decode(Video.self, from: Data(raw.utf8))
        let line = try XCTUnwrap(video.lines.first)
        let request = DrivePlaybackRequest(share: b, alternatives: links)
        let automatic = try XCTUnwrap(line.episodes.first)
        let chosen = try XCTUnwrap(line.episodes.last)
        XCTAssertEqual(accounts.preferredShare(for: request, episode: automatic), q1)
        XCTAssertEqual(accounts.preferredShare(for: request, episode: chosen), b)
        accounts.setOrder([.baidu, .quark, .baidu])
        XCTAssertEqual(Set(accounts.displayOrder), Set(CloudShare.Provider.allCases))
        XCTAssertEqual(accounts.displayOrder.count, CloudShare.Provider.allCases.count)
        let restored = DriveAccounts(preferences: defaults)
        XCTAssertEqual(restored.ordered(links), links)
        restored.setOrder([])
        XCTAssertEqual(restored.ordered(links), [q1, q2, b])
    }

    func testDriveCellPrefersOnlyOneUnambiguousServerRoute() throws {
        let source = try XCTUnwrap(SourceConfiguration.decode(Data(
            #"{"sites":[{"key":"test","name":"test","type":4,"api":"https://api.invalid/play"}]}"#.utf8
        )).sites.first)
        func video(_ flags: String, _ links: String) throws -> Video {
            let data = try JSONSerialization.data(withJSONObject: [
                "vod_id":"m", "vod_name":"Movie", "vod_play_from":flags, "vod_play_url":links
            ])
            return try JSONDecoder().decode(Video.self, from: data)
        }
        let address = "https://drive.uc.cn/s/testShare"
        let share = try XCTUnwrap(CloudShare(address))
        let film = try video("uc-hd", "正片$" + address)
        let routes = film.siteShareRoutes(for: source, links: film.cloudShares)
        XCTAssertEqual(routes.uniqueRoute(for: share)?.line.name, "uc-hd")
        XCTAssertEqual(routes.uniqueRoute(for: share)?.episode.address, address)
        let another = try XCTUnwrap(CloudShare("https://drive.uc.cn/s/anotherShare"))
        XCTAssertNil(routes.uniqueRoute(for: another))
        let mixed = try video("hd$$$sd", "正片$" + address + "$$$正片$" + address)
        let ambiguous = mixed.siteShareRoutes(for: source, links: mixed.cloudShares)
        XCTAssertEqual(ambiguous.count, 2)
        XCTAssertNil(ambiguous.uniqueRoute(for: share))
        let protected = try video("hd", "正片$" + address + "?pwd=example")
        XCTAssertTrue(protected.siteShareRoutes(for: source, links: protected.cloudShares).isEmpty)
    }

    @MainActor
    func testQuickPlaySelectsOnlyAnUnambiguousSharedProviderOnTheSameCatPawFeature() throws {
        let suite = UUID().uuidString
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let accounts = DriveAccounts(preferences: defaults)
        let site = try XCTUnwrap(SourceConfiguration.decode(Data(
            #"{"sites":[{"key":"cat","type":4,"api":"https://server.invalid/spider/films/3"}]}"#.utf8
        ), baseURL: URL(string: "https://server.invalid/config")).sites.first)
        XCTAssertTrue(site.isCatPawServer)
        let b = "https://pan.baidu.com/s/baidu01"
        let q = "https://pan.quark.cn/s/quark01"
        func film(_ left: String, _ right: String, url: String? = nil) throws -> Video {
            let data = try JSONSerialization.data(withJSONObject: [
                "vod_id":"v", "vod_name":"Movie", "vod_play_from":"baidu$$$quark",
                "vod_play_url":"\(left)$\(b)$$$\(right)$\(url ?? q)"
            ])
            return try JSONDecoder().decode(Video.self, from: data)
        }
        let movie = try film("正片", "正片")
        XCTAssertNil(accounts.preferredSiteShare(for: movie, site: site))
        accounts.set(true, for: .quark)
        XCTAssertEqual(accounts.preferredSiteShare(for: movie, site: site)?.episode.address, q)
        XCTAssertNil(accounts.preferredSiteShare(for: try film("正片", "正片", url: q + "?pwd=example"), site: site))
        XCTAssertNil(accounts.preferredSiteShare(for: try film("S01E02", "S02E02"), site: site))
        XCTAssertNil(accounts.preferredSiteShare(for: try film("预告", "正片"), site: site))
        accounts.set(true, for: .baidu)
        XCTAssertNil(accounts.preferredSiteShare(for: movie, site: site))
        accounts.setOrder([.baidu, .quark])
        XCTAssertEqual(accounts.preferredSiteShare(for: movie, site: site)?.line.name, "baidu")
    }

    func testFirstSignInKeepsExplicitPlayButNeverPromotesBrowseOrAmbiguousLinks() throws {
        let original = "https://pan.quark.cn/s/selected"
        let duplicate = "https://pan.baidu.com/s/repeated"
        let preview = "https://drive.uc.cn/s/trailer"
        let fields = [
            "vod_id":"v", "vod_name":"Title", "type_name":"电视剧", "vod_play_from":"a$$$b$$$c",
            "vod_play_url":"S02E03$\(original)$$$S02E03$\(duplicate)#S02E04$\(duplicate)$$$预告$\(preview)"
        ]
        let item = try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: fields))
        let selected = try XCTUnwrap(CloudShare(original))
        XCTAssertTrue(DrivePresentation.canPlay(selected, in: item))
        let target = try XCTUnwrap(item.target(for: selected))
        let request = DrivePresentation(share: selected, shares: item.cloudShares, target: target, play: true, video: item)
        let browse = DrivePresentation(share: selected, shares: item.cloudShares, target: target, video: item)
        XCTAssertTrue(request.hasPlayRequest(for: selected))
        XCTAssertFalse(browse.hasPlayRequest(for: selected))
        for url in [duplicate, preview, "https://pan.quark.cn/s/unlisted"] {
            let link = try XCTUnwrap(CloudShare(url))
            XCTAssertFalse(DrivePresentation.canPlay(link, in: item))
            XCTAssertFalse(request.hasPlayRequest(for: link))
        }
    }

    func testSwitchKeepsOnlyVerifiedSameSeasonAndEpisode() throws {
        let base = "https://pan.baidu.com/s/original"
        let same = "https://pan.quark.cn/s/matching"
        let other = "https://drive.uc.cn/s/other"
        let duplicate = "https://pan.quark.cn/s/duplicate"
        let fields = [
            "vod_id":"v", "vod_name":"Title", "type_name":"电视剧",
            "vod_play_from":"a$$$b$$$c$$$d",
            "vod_play_url":"S02E03$\(base)$$$S02E03$\(same)$$$S01E03$\(other)$$$S02E03$\(duplicate)#S02E04$\(duplicate)"
        ]
        let item = try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: fields))
        let selected = try XCTUnwrap(CloudShare(base))
        let target = try XCTUnwrap(item.target(for: selected))
        let route = DrivePresentation(share: selected, shares: item.cloudShares, target: target, play: true, video: item)
        XCTAssertEqual(route.sameEpisode, [try XCTUnwrap(CloudShare(same))])
        XCTAssertTrue(route.hasPlayRequest(for: try XCTUnwrap(CloudShare(same))))
        let unknown = DrivePresentation(share: selected, shares: item.cloudShares, target: nil, play: true, video: item)
        XCTAssertTrue(unknown.sameEpisode.isEmpty)
        XCTAssertEqual(unknown.shares.count, 4)
        var recovery = PlaybackRecovery()
        recovery.originalDriveVideo = item
        recovery.originalTarget = target
        let retry = try XCTUnwrap(recovery.retryPresentation(for: XCTUnwrap(CloudShare(same))))
        XCTAssertTrue(retry.play)
        XCTAssertEqual(retry.target, target)
        for url in [other, duplicate] {
            let browse = try XCTUnwrap(recovery.retryPresentation(for: XCTUnwrap(CloudShare(url))))
            XCTAssertFalse(browse.play)
            XCTAssertNil(browse.target)
        }
        XCTAssertNil(recovery.retryPresentation(for: try XCTUnwrap(CloudShare("https://pan.quark.cn/s/unlisted"))))
    }

    func testShareGestureSelectsFolderOnceAndOneFileOnce() {
        let folder = ShareFileRow(id: 0, name: "Feature", isFolder: true)
        let movie = ShareFileRow(id: 0, name: "Feature.2160p.H265.mp4", isFolder: false)
        var request = SharePlayAttempt(target: nil, now: 10)
        XCTAssertFalse(request.expired(at: 29))
        XCTAssertTrue(request.expired(at: 30))
        XCTAssertEqual(request.choose([folder]), folder)
        XCTAssertNil(request.choose([folder]))
        XCTAssertFalse(request.awaitingVideo)
        XCTAssertEqual(request.choose([movie]), movie)
        XCTAssertTrue(request.awaitingVideo)
        XCTAssertNil(request.choose([movie]))
        XCTAssertNil(request.choose([folder]))
    }

    func testMatchingRequiresOneEpisodeOfTheRequestedSeason() throws {
        func row(_ id: Int, _ name: String) -> ShareFileRow {
            ShareFileRow(id: id, name: name, isFolder: false)
        }
        let target = try XCTUnwrap(CloudEpisodeTarget(episode: "S02E01", season: 2))
        let correct = row(1, "Series.S02E01.1080p.mkv")
        let other = row(0, "Series.S01E01.2160p.mkv")
        let duplicate = row(2, "Series.S02E01.2160p.mp4")
        var request = SharePlayAttempt(target: target)
        XCTAssertNil(request.choose([other]))
        XCTAssertNil(request.choose([correct, duplicate]))
        XCTAssertEqual(request.choose([other, correct]), correct)
        XCTAssertNil(request.choose([correct]))
    }

    func testDriveAutoPlayRejectsUnknownEpisodesPreviewsAndCompetingVersions() {
        func row(_ id: Int, _ name: String) -> ShareFileRow {
            ShareFileRow(id: id, name: name, isFolder: false)
        }
        var request = SharePlayAttempt(target: nil)
        for title in ["预告.mp4", "Trailer.mkv", "Sample.mp4", "Extras.mp4", "剧名.第3集.mp4",
                      "Series.S01E01.mp4", "Show.E05.mp4", "01.mp4", "Show.12.mkv"] {
            XCTAssertNil(request.choose([row(0, title)]), title)
        }
        let movie = row(0, "Movie.4K.mkv")
        XCTAssertNil(request.choose([movie, row(1, "Movie.1080p.mp4")]))
        XCTAssertNil(request.choose([movie, ShareFileRow(id: 1, name: "Part II", isFolder: true)]))
        XCTAssertFalse(request.awaitingVideo)
    }

    func testOnlyExplicitFeatureOrEpisodeCanRequestAutomaticPlayback() throws {
        func permits(_ label: String, _ genre: String = "") throws -> Bool {
            let fields = ["vod_id":"v", "vod_name":"Title", "type_name":genre,
                          "vod_play_from":"uc", "vod_play_url":label + "$https://drive.uc.cn/s/example"]
            let item = try JSONDecoder().decode(Video.self, from: JSONSerialization.data(withJSONObject: fields))
            let line = try XCTUnwrap(item.lines.first)
            let episode = try XCTUnwrap(line.episodes.first)
            return SharePlayAttempt.permits(video: item, line: line, episode: episode, target: nil)
        }
        XCTAssertTrue(try permits("分享 1"))
        XCTAssertTrue(try permits("正片"))
        XCTAssertFalse(try permits("预告"))
        XCTAssertFalse(try permits("第3集"))
        XCTAssertFalse(try permits("分享 1", "电视剧"))
        XCTAssertFalse(try permits("合集"))
    }

    @MainActor
    func testWebsiteLinkIsNotAnAutomaticPlaybackGesture() throws {
        let session = CSPWebSession()
        defer { session.stop() }
        let unrelated = try XCTUnwrap(CloudShare("https://pan.quark.cn/s/example"))
        session.choose(unrelated, play: true)
        XCTAssertFalse(session.playSelected)
        session.choose(unrelated)
        XCTAssertEqual(session.selected, unrelated)
        XCTAssertFalse(session.playSelected)
        XCTAssertFalse(session.web.configuration.websiteDataStore.isPersistent)
    }
}
