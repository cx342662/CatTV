import Foundation
import Network

final class FixtureServer: @unchecked Sendable {
    private let queue = DispatchQueue(label: "com.cattv.uitests.fixture", qos: .userInitiated)
    private let ready = DispatchSemaphore(value: 0)
    private let lock = NSLock()
    private var listener: NWListener?
    private var initializationError: Error?
    private var port: UInt16 = 0
    private let video: Data
    private let poster: Data
    var baseURL: String { "http://127.0.0.1:\(port)" }
    init() throws {
        guard let root = Bundle(for: FixtureServer.self).resourceURL?.appendingPathComponent("fixtures") else { throw FixtureFailure.missingMedia }
        video = try Data(contentsOf: root.appendingPathComponent("test.mp4"))
        poster = try Data(contentsOf: root.appendingPathComponent("poster.png"))
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let server = try NWListener(using: parameters, on: .any)
        listener = server
        server.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready:
                self.lock.lock(); self.port = server.port?.rawValue ?? 0; self.lock.unlock()
                self.ready.signal()
            case .failed(let error):
                self.lock.lock(); self.initializationError = error; self.lock.unlock()
                self.ready.signal()
            default: break
            }
        }
        server.newConnectionHandler = { [weak self] connection in
            guard let self else { connection.cancel(); return }
            connection.start(queue: self.queue)
            self.receive(connection, accumulated: Data())
        }
        server.start(queue: queue)
        guard ready.wait(timeout: .now() + 10) == .success else { stop(); throw FixtureFailure.startupTimeout }
        lock.lock(); let error = initializationError; let assigned = port; lock.unlock()
        if let error { stop(); throw error }
        guard assigned != 0 else { stop(); throw FixtureFailure.startupTimeout }
    }
    func stop() {
        listener?.stateUpdateHandler = nil
        listener?.newConnectionHandler = nil
        listener?.cancel()
        listener = nil
    }
    private func receive(_ connection: NWConnection, accumulated: Data) {
        guard accumulated.count < 32_768 else { connection.cancel(); return }
        connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] data, _, complete, error in
            guard let self, error == nil, let data, !data.isEmpty else { connection.cancel(); return }
            let request = accumulated + data
            if request.range(of: Data("\r\n\r\n".utf8)) != nil { self.respond(connection, request: String(decoding: request, as: UTF8.self)) }
            else if !complete { self.receive(connection, accumulated: request) }
            else { connection.cancel() }
        }
    }
    private func respond(_ connection: NWConnection, request: String) {
        let lines = request.components(separatedBy: "\r\n")
        let parts = (lines.first ?? "").split(separator: " ")
        guard parts.count >= 2 else { connection.cancel(); return }
        let method = String(parts[0])
        let path = String(parts[1]).components(separatedBy: "?").first ?? ""
        var headers: [String: String] = [:]
        for line in lines.dropFirst() {
            let pair = line.split(separator: ":", maxSplits: 1)
            if pair.count == 2 { headers[String(pair[0]).lowercased()] = pair[1].trimmingCharacters(in: .whitespaces) }
        }
        do {
            switch path {
            case "/", "/index.php/vod/search/page/1/wd/Series.html":
                let body = """
                <title>虎斑</title>
                <div class="module-search-item"><a title="Series" href="/index.php/vod/detail/id/52.html"><img data-src="/poster.png"></a></div>
                """
                send(connection, data: Data(body.utf8), mime: "text/html", headOnly: false)
            case "/index.php/vod/detail/id/52.html":
                let body = """
                <h1>Series</h1>
                <div class="module-row-info"><p>https://pan.quark.cn/s/fixtureX</p></div>
                <span data-clipboard-text="https://115.com/s/fixtureY"></span>
                <a href="https://www.alipan.com/s/fixtureZ">folder</a>
                """
                send(connection, data: Data(body.utf8), mime: "text/html", headOnly: false)
            case "/spider/session/3/init" where method == "POST":
                send(connection, data: Data("{}".utf8), mime: "application/json",
                     extra: ["Set-Cookie":"stage=init; Path=/; HttpOnly"], headOnly: false)
            case "/spider/session/3/detail" where method == "POST":
                guard headers["cookie"]?.contains("stage=init") == true else {
                    send(connection, data: Data(), mime: "text/plain", status: 403, headOnly: false)
                    return
                }
                let json = #"{"data":{"vodName":"Series","vodPlayUrl":"EP1$ep1","vodPlayFrom":"HD"}}"#
                send(connection, data: Data(json.utf8), mime: "application/json",
                     extra: ["Set-Cookie":"stage=detail; Path=/; HttpOnly"], headOnly: false)
            case "/spider/session/3/play" where method == "POST":
                guard headers["cookie"]?.contains("stage=detail") == true else {
                    send(connection, data: Data(), mime: "text/plain", status: 403, headOnly: false)
                    return
                }
                let json = #"{"parse":0,"url":"/session/test.mp4"}"#
                send(connection, data: Data(json.utf8), mime: "application/json",
                     extra: ["Set-Cookie":"stage=play; Path=/; HttpOnly"], headOnly: false)
            case "/cat/config":
                let json = #"{"video":{"website":"./website","sites":[{"key":"movies","name":"Test","type":3,"api":"/spider/movies/3"}]}}"#
                send(connection, data: Data(json.utf8), mime: "application/json", headOnly: false)
            case "/picker/config":
                let json = #"""
                {"video":{"website":"./website","sites":[
                    {"key":"movies","name":"韩剧|秒播","type":3,"api":"/spider/movies/3"},
                    {"key":"settings","name":"配置|中心","type":3,"api":"/spider/baseset/3","searchable":0},
                    {"key":"mypan","name":"我的|网盘","type":3,"api":"/spider/mypan/3","indexs":1,"searchable":0}
                ]}}
                """#
                send(connection, data: Data(json.utf8), mime: "application/json", headOnly: false)
            case "/cat/website", "/picker/website":
                let page = "<!doctype html><html><body><h1>Fixture service settings</h1></body></html>"
                send(connection, data: Data(page.utf8), mime: "text/html", headOnly: false)
            case let path where path.hasPrefix("/spider/movies/3/") && method == "POST":
                let json: String
                switch String(path.split(separator: "/").last ?? "") {
                case "init": json = "{}"
                case "home", "search": json = #"{"list":[{"vod_id":"entry","vod_name":"Series"}]}"#
                case "detail": json = #"{"list":[{"vod_name":"Series","vod_play_from":"Episodes","vod_play_url":"EP1$one#EP2$two"}]}"#
                case "play": json = #"{"url":["HD","\#(baseURL)/test.mp4"]}"#
                default: json = "{}"
                }
                send(connection, data: Data(json.utf8), mime: "application/json", headOnly: false)
            case "/chart-test.json":
                var sites: [[String: Any]] = [
                    ["key": "list", "name": "CI Chart", "api": baseURL + "/chart-list", "type": 1, "ext": ["format": "widget-items"]],
                    ["key": "douban", "name": "豆瓣榜单", "type": 3, "api": "csp_NewDouBanGuard"],
                    ["key": "plugin", "name": "CI Plugin", "type": 3, "api": "csp_PluginGuard", "searchable": 1],
                    ["key": "disabled", "name": "Disabled", "type": 1, "api": baseURL + "/route/9", "searchable": 0]
                ]
                for n in 1...8 { sites.append(["key": "route\(n)", "name": "CI \(n)", "type": 1, "api": baseURL + "/route/\(n)"]) }
                send(connection, data: try JSONSerialization.data(withJSONObject: ["sites": sites]), mime: "application/json", headOnly: false)
            case "/chart-list":
                let data = #"{"items":[{"id":"41","mediaType":"movie","title":"CI Route","year":2026,"posterUrl":"/poster.png","rating":8.1}]}"#
                send(connection, data: Data(data.utf8), mime: "application/json", headOnly: false)
            case let route where route.hasPrefix("/route/"):
                let values = URLComponents(string: String(parts[1]))?.queryItems ?? []
                let search = values.first(where: { $0.name == "wd" })?.value
                let detail = values.first(where: { $0.name == "ids" })?.value
                let n = String(route.suffix(1))
                var record: [String: Any] = ["vod_id": "item-\(n)", "vod_name": "CI Route", "vod_year": 2026, "vod_pic": baseURL + "/poster.png"]
                if detail != nil {
                    if n == "1" { record["vod_year"] = 2020 }
                    if n == "2" { record["vod_name"] = "Other" }
                    if n == "3" { record["vod_play_from"] = "预告片" }
                    if n != "4" { record["vod_play_url"] = (n == "5" ? "预告" : "Episode 1") + "$" + baseURL + "/test.mp4" }
                    if n == "6" { record["vod_play_url"] = "Episode 1$" }
                    if n == "7" { record["vod_play_url"] = "预告$unused$$$Episode 1$" + baseURL + "/test.mp4"; record["vod_play_from"] = "预告$$$Main" }
                }
                let found = (search == "CI Route" || detail == "item-\(n)")
                var list = found ? [record] : []
                if n == "7" && (search == "CI Route" || detail == "item-7b") {
                    let file = baseURL + "/test.mp4"
                    let primary = [["fileName": "S01E01.1080p.mp4", "playUrl": file], ["fileName": "S01E02.1080p.mp4", "playUrl": file + "?part=2"], ["fileName": "S02E01.1080p.mp4", "playUrl": file + "?part=3"], ["title": "第1集", "fileName": "[589MB] Test.2026.S04E01.2160p.mkv", "playUrl": file + "?part=4"]]
                    let other = [["fileName": "S01E01.720p.mp4", "playUrl": file + "?alternate=1"]]
                    let groups: [[String: Any]] = [["name": "原画", "episodes": primary], ["name": "流畅", "episodes": other]]
                    var edition: [String: Any] = ["vodId": "item-7b", "vodName": "CI Route（臻彩）", "vodYear": 2026,
                                                  "vodPic": baseURL + "/poster.png", "vodContent": "CI generated media",
                                                  "vodRemarks": "臻彩", "vodActor": "CatTV"]
                    if detail != nil { edition["vodPlayList"] = groups }
                    list.append(edition)
                }
                let data = try JSONSerialization.data(withJSONObject: ["list": list])
                send(connection, data: data, mime: "application/json", headOnly: false)
            case "/category-only":
                let data = parts[1].contains("t=101")
                    ? #"{"pagecount":1,"list":[{"vod_id":"1","vod_name":"Category entry","vod_play_url":"Movie$\#(baseURL)/test.mp4"}]}"#
                    : #"{"class":[{"type_id":101,"type_name":"Films"}],"list":[]}"#
                send(connection, data: Data(data.utf8), mime: "application/json", headOnly: false)
            case "/rules-subscription":
                let source = #"{"sites":[{"key":"html","type":3,"api":"csp_XBPQ","ext":"./html-source.json"},{"key":"t4","type":3,"api":"csp_T4","ext":{"api":"./t4"}}]}"#
                send(connection, data: Data(source.utf8), mime: "application/json", headOnly: false)
            case "/html-source.json":
                let rules = #"{"主页url":"\#(baseURL)/films","数组":"<card>&&</card>","标题":"title='&&'","链接":"href='&&'","图片":"src='&&'","搜索url":"/films?q={wd}","分类":"Films$1","分类url":"/films?category={cateId}&pg={catePg}","播放数组":"<row>&&</row>","播放列表":"<a&&</a>","播放标题":">&&<","播放链接":"href='&&'"}"#
                send(connection, data: Data(rules.utf8), mime: "application/json", headOnly: false)
            case "/films":
                let page = "<card><a title='Test' href='/film/12'><img src='/poster.png'></a></card>"
                send(connection, data: Data(page.utf8), mime: "text/html", headOnly: false)
            case "/film/12":
                let page = "<row><a href='/test.mp4'>Part A</a><a href='/test.mp4'>Part B</a></row><row><a href='/test.mp4'>Backup</a></row>"
                send(connection, data: Data(page.utf8), mime: "text/html", headOnly: false)
            case "/qualities":
                let body = #"{"url":["高清","\#(baseURL)/absent.mp4","原画","\#(baseURL)/test.mp4","备用","\#(baseURL)/test.mp4?backup=1"]}"#
                send(connection, data: Data(body.utf8), mime: "application/json", headOnly: false)
            case "/share-play":
                let body = #"{"data":{"parse":1,"url":"https://pan.quark.cn/s/testShare?from=test","header":{"Authorization":"fixture"}}}"#
                send(connection, data: Data(body.utf8), mime: "application/json", headOnly: false)
            case "/redirect-vod":
                let query = URLComponents(string: String(parts[1]))?.queryItems ?? []
                let episode = query.first { $0.name == "play" }?.value
                let flag = query.first { $0.name == "flag" }?.value
                guard episode == "opaque+id%2F" && flag == "Main" else {
                    send(connection, data: Data(), mime: "text/plain", status: 400, headOnly: false)
                    return
                }
                send(connection, data: Data(), mime: "text/plain", status: 302,
                     extra: ["Location": baseURL + "/session/resolve"], headOnly: false)
            case "/session/resolve":
                let data = Data(#"{"data":{"parse":false,"url":"./test.mp4?sig=A%2FB","userAgent":"CatTVFixture"}}"#.utf8)
                send(connection, data: data, mime: "application/json",
                     extra: ["Set-Cookie":"stage=play; Path=/session; HttpOnly"], headOnly: false)
            case "/t4":
                let query = URLComponents(string: String(parts[1]))?.queryItems ?? []
                let playback = query.contains { $0.name == "play" && $0.value == "video-12" }
                let body = playback ? #"{"data":{"parse":0,"url":"/test.mp4","header":"{\"Referer\":\"https://example.invalid/\"}"}}"# :
                    #"{"data":{"vod_list":[{"vod_id":"12","vod_name":"Test","vod_play_list":{"Native":[{"name":"Episode","play_url":"video-12"}]}}]}}"#
                send(connection, data: Data(body.utf8), mime: "application/json", headOnly: false)
            case "/widget-feed":
                let feed = #"{"items":[{"id":"a","mediaType":"movie","title":"Info","posterUrl":"/poster.png"},{"id":"b","mediaType":"movie","title":"Clip","videoUrl":"/test.mp4"}]}"#
                send(connection, data: Data(feed.utf8), mime: "application/json", headOnly: false)
            case "/files/api/fs/list" where method == "POST":
                let listing = #"{"code":200,"data":{"total":1,"content":[{"name":"test.mp4","is_dir":false}]}}"#
                send(connection, data: Data(listing.utf8), mime: "application/json", headOnly: false)
            case "/files/api/fs/get" where method == "POST":
                let item = #"{"code":200,"data":{"raw_url":"/test.mp4"}}"#
                send(connection, data: Data(item.utf8), mime: "application/json", headOnly: false)
            case "/dav/" where method == "PROPFIND" && headers["depth"] == "1":
                let dav = #"<D:multistatus xmlns:D="DAV:"><D:response><D:href>/dav/test.mp4</D:href></D:response></D:multistatus>"#
                send(connection, data: Data(dav.utf8), mime: "application/xml", headOnly: false)
            case "/warehouse.json":
                print("Serving local subscription index")
                let warehouse = #"{"urls":[{"name":"CI Subscription","url":"./mixed.json"}]}"#
                send(connection, data: Data(warehouse.utf8), mime: "application/json", headOnly: method == "HEAD")
            case "/embedded-index.json":
                let config = #"{"sites":[{"key":"second","type":4,"api":"./t4"},{"key":"first","type":1,"api":"./api"}]}"#
                send(connection, data: Data(config.utf8), mime: "application/json", headOnly: false)
            case "/plugin-only.json":
                let config = #"{"sites":[{"key":"plugin","name":"CI Plugin","api":"csp_Test","type":3,"ext":"./config.json"}]}"#
                print("Local plugin index request received")
                send(connection, data: Data(config.utf8), mime: "application/json", headOnly: method == "HEAD", measureImport: true)
            case "/config.json", "/mixed.json":
                let config: [String: Any] = ["sites": [["key": "fixture", "name": "CI Fixture Source", "type": 1, "timeout": 90, "api": baseURL + "/api", "playUrl": baseURL + "/parser?url="]], "lives": [["name": "CI Live", "epg": baseURL + "/epg?name={name}&date={date}", "channels": [["name": "CI Live Channel", "urls": [baseURL + "/test.mp4"]]]]]]
                var output = config
                if path == "/mixed.json", let sites = config["sites"] as? [[String: Any]] {
                    let other: [[String: Any]] = [["name": "Incomplete"], ["key": "plugin", "type": 3, "api": "csp_Test"]]
                    var embedded = sites[0]
                    embedded["type"] = 3
                    embedded["api"] = "csp_TestCatalog"
                    embedded["ext"] = ["api": "./api.php/provide/vod/"]
                    let plugins: [[String: Any]] = (1...95).map { ["key": "extra\($0)", "name": "Plugin \($0)", "type": 3, "api": "csp_Test"] }
                    output["sites"] = other + plugins + [embedded]
                }
                send(connection, data: try JSONSerialization.data(withJSONObject: output), mime: "application/json", headOnly: method == "HEAD")
            case "/api", "/api.php/provide/vod/", "/api.php/provide/vod":
                let item: [String: Any] = ["vod_id": "fixture-1", "vod_name": "CI Fixture Video", "season_number": 4, "media_type": "tv", "vod_pic": baseURL + "/poster.png", "vod_remarks": "CI generated test media", "vod_year": 2026, "vod_content": "<p>CI-only generated media. Not bundled in the app.</p>", "vod_play_from": "Fixture Line$$$Backup", "vod_play_url": "Episode 1$fixture-video$$$Episode 1$fixture-alt#Episode 2$fixture-next"]
                let isDetail = URLComponents(string: String(parts[1]))?.queryItems?.contains(where: { $0.name == "ids" }) == true
                let items = isDetail ? [item] : (1...36).map { index in
                    var entry = item
                    entry["vod_id"] = "fixture-\(index)"
                    entry["vod_pic"] = baseURL + "/poster.png?slide=\(index)"
                    entry["vod_name"] = "CI Fixture Video \(index)"
                    entry["vod_remarks"] = index.isMultiple(of: 2) ? "评分：8.6" : "更新至第 12 集"
                    return entry
                }
                let response: [String: Any] = ["class": [["type_id": 1, "type_name": "Fixture"]], "list": items, "page": 1, "pagecount": 1]
                send(connection, data: try JSONSerialization.data(withJSONObject: response), mime: "application/json", headOnly: method == "HEAD")
            case "/pages":
                let query = URLComponents(string: String(parts[1]))?.queryItems ?? []
                let next = query.contains { $0.name == "pg" && $0.value == "2" }
                let filtered = query.contains { $0.name == "t" && $0.value == "film" }
                let ids = filtered ? ["movie"] : (next ? ["second", "third"] : ["first", "second"])
                let items = ids.map { ["vod_id": $0, "vod_name": $0, "vod_play_url": "Main$" + baseURL + "/test.mp4"] }
                var page: [String: Any] = ["pagecount": filtered ? 1 : 2, "page": next ? 2 : 1, "list": items]
                if !next && !filtered {
                    page["class"] = [["type_id": "film", "type_name": "Films"]]
                    page["filters"] = ["film": [["key": "year", "name": "年份", "value": [["n": "2025", "v": "2025"]]]]]
                }
                send(connection, data: try JSONSerialization.data(withJSONObject: page), mime: "application/json", headOnly: method == "HEAD")
            case "/comments.json":
                let comments = #"{"comments":[{"p":"0,5,16777215","m":"CI comment"},{"progress":1000,"text":"CI scroll"}]}"#
                send(connection, data: Data(comments.utf8), mime: "application/json", headOnly: method == "HEAD")
            case "/ci.vtt":
                let captions = "WEBVTT\n\n00:00:00.000 --> 00:00:06.000\nCI caption\n"
                send(connection, data: Data(captions.utf8), mime: "text/vtt", headOnly: method == "HEAD")
            case "/parser":
                let html = "<html><body><video muted autoplay playsinline src=\"\(baseURL)/test.mp4\"></video></body></html>"
                send(connection, data: Data(html.utf8), mime: "text/html", headOnly: method == "HEAD")
            case "/poster.png": send(connection, data: poster, mime: "image/png", headOnly: method == "HEAD")
            case "/epg":
                let guide: [String: Any] = ["epg_data": [["title": "CI Programme", "start": "00:00", "end": "23:59"]]]
                send(connection, data: try JSONSerialization.data(withJSONObject: guide), mime: "application/json", headOnly: method == "HEAD")
            case "/gate.mp4":
                guard headers["referer"] == baseURL + "/entry", headers["origin"] == baseURL,
                      headers["user-agent"] == "CatTVFixture", headers["cookie"]?.contains("initial=one") == true else {
                    send(connection, data: Data(), mime: "text/plain", status: 403, headOnly: method == "HEAD")
                    return
                }
                send(connection, data: Data(), mime: "text/plain", status: 302,
                     extra: ["Location": baseURL + "/secure/test.mp4", "Set-Cookie":"grant=two; Path=/secure; HttpOnly"],
                     headOnly: method == "HEAD")
            case "/secure/test.mp4", "/session/test.mp4":
                let allowed = path == "/session/test.mp4"
                    ? headers["cookie"]?.contains("stage=play") == true
                    : headers["cookie"]?.contains("grant=two") == true && headers["referer"] == baseURL + "/entry"
                guard allowed else {
                    send(connection, data: Data(), mime: "text/plain", status: 403, headOnly: method == "HEAD")
                    return
                }
                fallthrough
            case "/test.mp4":
                if let range = headers["range"], range.hasPrefix("bytes=") {
                    let bounds = range.dropFirst(6).split(separator: "-", omittingEmptySubsequences: false)
                    let start = Int(bounds.first ?? "") ?? 0
                    let end = min(bounds.count > 1 ? (Int(bounds[1]) ?? video.count - 1) : video.count - 1, video.count - 1)
                    guard start >= 0 && start <= end else { send(connection, data: Data(), mime: "text/plain", status: 416, headOnly: method == "HEAD"); return }
                    send(connection, data: video.subdata(in: start..<end + 1), mime: "video/mp4", status: 206, extra: ["Content-Range": "bytes \(start)-\(end)/\(video.count)", "Accept-Ranges": "bytes"], headOnly: method == "HEAD")
                } else { send(connection, data: video, mime: "video/mp4", extra: ["Accept-Ranges": "bytes"], headOnly: method == "HEAD") }
            default: send(connection, data: Data(), mime: "text/plain", status: 404, headOnly: method == "HEAD")
            }
        } catch { send(connection, data: Data(), mime: "text/plain", status: 500, headOnly: false) }
    }
    private func send(_ connection: NWConnection, data: Data, mime: String, status: Int = 200, extra: [String: String] = [:], headOnly: Bool, measureImport: Bool = false) {
        var header = "HTTP/1.1 \(status) Status\r\nContent-Type: \(mime)\r\nContent-Length: \(data.count)\r\nConnection: close\r\n"
        for (name, value) in extra { header += "\(name): \(value)\r\n" }
        let payload = Data((header + "\r\n").utf8) + (headOnly ? Data() : data)
        let sentAt = ProcessInfo.processInfo.systemUptime
        connection.send(content: payload, completion: .contentProcessed { error in
            if measureImport {
                let elapsed = Int((ProcessInfo.processInfo.systemUptime - sentAt) * 1000)
                print("Local plugin index response completed=\(error == nil) elapsedMs=\(elapsed)")
            }
            connection.cancel()
        })
    }
    private enum FixtureFailure: Error { case missingMedia, startupTimeout }
}
