import Foundation

public enum LocalSourceAction: String, Sendable {
    case alist = "AList"
    case emby = "Emby"
    case webdav = "WebDAV"
    case personal = "本机播放"
    case shares = "网盘分享"
    case catalog = "添加采集接口"
}

public enum DrivePanel: Sendable, Equatable {
    case configuration, files
}

public extension SourceSite {
    // Resolve the original subscription row, never a display name, key or
    // arbitrary ext URL. A local panel does not execute the Android spider.
    var drivePanel: DrivePanel? {
        if isCatPawDeclared, isCatPawServer, let url = URL(string: api),
           CatPawAPI.settingsModule(url) { return .configuration }
        guard type == 3 else { return nil }
        switch api.lowercased() {
        case "csp_panconfigguard", "csp_panconfig": return .configuration
        case "csp_mypanguard", "csp_mypan", "csp_fakeai115shareguard": return .files
        default: return nil
        }
    }

    var localAction: LocalSourceAction? {
        if drivePanel != nil { return .shares }
        guard type == 3 else { return nil }
        switch api.lowercased() {
        case "csp_alistguard", "csp_alist": return .alist
        case "csp_embyguard", "csp_embydiyguard", "csp_emby", "csp_embydiy": return .emby
        case "csp_webdavguard", "csp_webdav": return .webdav
        case "csp_pushguard", "csp_push": return .personal
        case "csp_diyvodguard", "csp_diyvod": return .catalog
        default: return nil
        }
    }

    var libraryAddress: String? {
        guard localAction == .alist || localAction == .webdav || localAction == .emby else { return nil }
        var candidate: String?
        if case .object(let values) = ext {
            candidate = values["url"]?.text ?? values["server"]?.text ?? values["host"]?.text
        } else { candidate = ext?.text }
        guard let candidate, let url = URL(string: candidate), FileLibrary.validEndpoint(url) else { return nil }
        return candidate
    }
}

public struct LibraryFile: Identifiable, Hashable, Sendable {
    public let name: String
    public let path: String
    public let directory: Bool
    public var id: String { path }
}

public struct FileLibrary: Sendable {
    public let root: URL
    private let action: LocalSourceAction
    private let authorization: String
    private let account: EmbyAccount?

    static func validEndpoint(_ url: URL) -> Bool {
        ["http", "https"].contains(url.scheme?.lowercased() ?? "") && url.host?.isEmpty == false &&
        url.user == nil && url.password == nil && url.fragment == nil && url.query == nil
    }

    static func directoryURL(_ address: String) throws -> URL {
        guard let base = URL(string: ConfigurationImport.clean(address)), Self.validEndpoint(base) else { throw SourceError.invalidURL }
        guard var parts = URLComponents(url: base, resolvingAgainstBaseURL: false) else { throw SourceError.invalidURL }
        var path = parts.percentEncodedPath
        while path.hasSuffix("/") { path.removeLast() }
        parts.percentEncodedPath = path + "/"
        guard let directory = parts.url else { throw SourceError.invalidURL }
        return directory
    }

    public init(action: LocalSourceAction, address: String, user: String = "", secret: String = "") throws {
        guard action == .alist || action == .webdav else { throw SourceError.invalidURL }
        self.action = action
        account = nil
        root = try Self.directoryURL(address)
        guard (user.isEmpty && secret.isEmpty) || root.scheme?.lowercased() == "https" else {
            throw SourceError.invalidConfiguration("输入凭据时请使用 HTTPS 地址。")
        }
        if action == .webdav && (!user.isEmpty || !secret.isEmpty) {
            guard !user.isEmpty, !user.contains(":") else { throw SourceError.invalidConfiguration("请输入有效的 WebDAV 用户名。") }
            authorization = "Basic " + Data((user + ":" + secret).utf8).base64EncodedString()
        } else { authorization = secret }
        guard HeaderPolicy.isSendable(name: "Authorization", value: authorization) else { throw SourceError.invalidURL }
    }

    init(account: EmbyAccount) {
        self.account = account
        action = .emby
        root = account.root
        authorization = ""
    }

    public static func connectEmby(address: String, user: String, password: String) async throws -> FileLibrary {
        let server = try EmbyServer(address: address)
        let data = try await fetch(server.login(user: user, password: password))
        return FileLibrary(account: try server.authenticated(data))
    }

    public func disconnect() async {
        if let account { _ = try? await Self.fetch(account.logout()) }
    }

    private static func safe(_ name: String) -> Bool {
        !name.isEmpty && name != "." && name != ".." && !name.contains("/") && !name.contains("\\") &&
        !name.unicodeScalars.contains(where: { CharacterSet.controlCharacters.contains($0) })
    }

    private static func entry(_ name: String, directory: Bool, parent: String) -> LibraryFile? {
        guard safe(name) else { return nil }
        if !directory {
            let ext = (name as NSString).pathExtension.lowercased()
            guard ["mp4","mov","m4v","m3u8","mp3","m4a","aac","wav","flac","aiff","caf"].contains(ext) else { return nil }
        }
        return LibraryFile(name: name, path: (parent == "/" ? "/" : parent + "/") + name, directory: directory)
    }

    private func resource(_ path: String, folder: Bool) throws -> URL {
        guard path.hasPrefix("/") else { throw SourceError.invalidURL }
        let parts = path.split(separator: "/").map(String.init)
        guard parts.allSatisfy(Self.safe) else { throw SourceError.invalidURL }
        var result = root
        for (index, part) in parts.enumerated() {
            result.appendPathComponent(part, isDirectory: folder || index < parts.count - 1)
        }
        guard SourceConfiguration.sameServer(result, as: root) else { throw SourceError.invalidURL }
        return result
    }

    func request(_ path: String, page: Int = 1, get: Bool = false) throws -> URLRequest {
        if let account { return try account.list(path, page: page) }
        let target = try resource(path, folder: !get)
        var result = URLRequest(url: target, timeoutInterval: 18)
        result.httpShouldHandleCookies = false
        if !authorization.isEmpty { result.setValue(authorization, forHTTPHeaderField: "Authorization") }
        if action == .alist {
            result.url = root.appendingPathComponent(get ? "api/fs/get" : "api/fs/list")
            result.httpMethod = "POST"
            result.setValue("application/json", forHTTPHeaderField: "Content-Type")
            var body: [String: Any] = ["path": path, "password": ""]
            if !get { body["page"] = max(1, page); body["per_page"] = 100; body["refresh"] = false }
            result.httpBody = try JSONSerialization.data(withJSONObject: body)
        } else {
            result.httpMethod = "PROPFIND"
            result.setValue("1", forHTTPHeaderField: "Depth")
            result.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
            result.httpBody = Data(#"<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"#.utf8)
        }
        return result
    }

    public static func fetch(_ request: URLRequest, limit: Int = 8_000_000) async throws -> Data {
        let session = Self.session()
        defer { session.invalidateAndCancel() }
        return try await fetch(request, limit: limit, session: session)
    }

    static func fetch(_ request: URLRequest, limit: Int, session: URLSession, trace: PlaybackTrace? = nil) async throws -> Data {
        let (stream, response) = try await session.bytes(for: request)
        if let http = response as? HTTPURLResponse {
            trace?.http(.parser, code: http.statusCode, type: http.mimeType)
        }
        return try await collect(stream, response: response, limit: limit)
    }

    // Only site requests use this delegate. Private library access still
    // rejects redirects. Keep the final response URL alongside each body.
    static func catalogReply(_ request: URLRequest, limit: Int, session: URLSession, trace: PlaybackTrace?) async throws -> RuntimeReply {
        let policy = MediaRedirectPolicy(restricted: true, trace: trace)
        let (stream, response) = try await session.bytes(for: request, delegate: policy)
        if let http = response as? HTTPURLResponse {
            trace?.http(.parser, code: http.statusCode, type: http.mimeType)
        }
        let body = try await collect(stream, response: response, limit: limit)
        return RuntimeReply(data: body, responseURL: response.url ?? request.url)
    }

    private static func collect(_ stream: URLSession.AsyncBytes, response: URLResponse, limit: Int) async throws -> Data {
        defer { stream.task.cancel() }
        guard let http = response as? HTTPURLResponse else { throw SourceError.invalidURL }
        guard (200..<300).contains(http.statusCode) else { throw SourceError.httpStatus(http.statusCode) }
        guard response.expectedContentLength <= Int64(limit) else { throw SourceError.invalidConfiguration("响应内容过大。") }
        var data = Data()
        if response.expectedContentLength > 0 { data.reserveCapacity(Int(response.expectedContentLength)) }
        for try await byte in stream {
            guard data.count < limit else { throw SourceError.invalidConfiguration("响应内容过大。") }
            data.append(byte)
        }
        return data
    }

    public static func session() -> URLSession { scopedSession(cookies: false) }

    // A single Range request can span an entire movie. Keep the normal
    // resource lifetime for media, with a separate inactivity timeout.
    public static func mediaSession() -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 30
        config.urlCache = nil
        config.urlCredentialStorage = nil
        return URLSession(configuration: config, delegate: MediaBlockDelegate(privateLibrary: true), delegateQueue: nil)
    }

    static func scopedSession(cookies: Bool) -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        if !cookies { config.httpCookieStorage = nil }
        config.urlCache = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForResource = 120
        return URLSession(configuration: config, delegate: LibraryRedirectPolicy(), delegateQueue: nil)
    }

    private func payload(_ data: Data) throws -> [String: Any] {
        guard let json = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              json["code"] as? Int == 200, let body = json["data"] as? [String: Any] else {
            throw SourceError.invalidConfiguration("AList 未返回可读取的数据，请检查服务地址和访问权限。")
        }
        return body
    }

    func parse(_ data: Data, path: String, page: Int) throws -> (files: [LibraryFile], more: Bool) {
        if let account { return try account.parse(data, path: path, page: page) }
        var files = [LibraryFile]()
        var more = false
        if action == .alist {
            let body = try payload(data)
            guard let rows = body["content"] as? [[String: Any]] else {
                if body["total"] as? Int == 0 { return ([], false) }
                throw SourceError.invalidConfiguration("AList 没有返回文件列表。")
            }
            for row in rows {
                guard let name = row["name"] as? String, let directory = row["is_dir"] as? Bool else { continue }
                if let file = Self.entry(name, directory: directory, parent: path) { files.append(file) }
            }
            more = !rows.isEmpty && (body["total"] as? Int ?? 0) > page * 100
        } else {
            let directory = try resource(path, folder: true)
            let reader = DAVReader()
            let parser = XMLParser(data: data)
            parser.shouldProcessNamespaces = true
            parser.shouldResolveExternalEntities = false
            parser.externalEntityResolvingPolicy = .never
            parser.delegate = reader
            guard parser.parse(), reader.multistatus else { throw SourceError.invalidConfiguration("服务器没有返回 WebDAV 目录。") }
            for row in reader.entries {
                guard !row.href.isEmpty, let child = URL(string: row.href, relativeTo: directory)?.absoluteURL,
                      Self.validEndpoint(child), SourceConfiguration.sameServer(child, as: directory),
                      !child.absoluteString.lowercased().contains("%2f"),
                      child.standardized.path != directory.standardized.path,
                      child.deletingLastPathComponent().standardized.path == directory.standardized.path,
                      let file = Self.entry(child.lastPathComponent, directory: row.folder || child.hasDirectoryPath, parent: path)
                else { continue }
                files.append(file)
            }
        }
        var seen = Set<String>()
        return (files.filter { seen.insert($0.id).inserted }.sorted {
            if $0.directory != $1.directory { return $0.directory }
            return $0.name.localizedStandardCompare($1.name) == .orderedAscending
        }, more)
    }

    public func list(_ path: String = "/", page: Int = 1) async throws -> (files: [LibraryFile], more: Bool) {
        let data = try await Self.fetch(request(path, page: page))
        return try parse(data, path: path, page: page)
    }

    public func play(_ file: LibraryFile) async throws -> ResolvedPlayback {
        guard !file.directory else { throw SourceError.invalidURL }
        if let account { return try account.play(file) }
        if action == .webdav {
            let url = try resource(file.path, folder: false)
            return ResolvedPlayback(url: url, headers: authorization.isEmpty ? [:] : ["Authorization": authorization])
        }
        let response = try await Self.fetch(request(file.path, get: true))
        return try stream(response)
    }

    func stream(_ data: Data) throws -> ResolvedPlayback {
        let body = try payload(data)
        guard let text = body["raw_url"] as? String, let url = URL(string: text, relativeTo: root)?.absoluteURL,
              ["https", "http"].contains(url.scheme?.lowercased() ?? ""), url.host != nil,
              url.user == nil, url.password == nil else { throw SourceError.invalidURL }
        return ResolvedPlayback(url: url, headers: [:])
    }
}

private final class LibraryRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private final class DAVReader: NSObject, XMLParserDelegate {
    var entries = [(href: String, folder: Bool)]()
    var multistatus = false
    private var href = ""
    private var folder = false
    private var reading = false
    private var inResponse = false
    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?,
                qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        guard namespaceURI == "DAV:" else { return }
        switch elementName {
        case "multistatus": multistatus = true
        case "response": inResponse = true; href = ""; folder = false
        case "href": reading = inResponse
        case "collection": folder = true
        default: break
        }
    }
    func parser(_ parser: XMLParser, foundCharacters string: String) { if reading { href += string } }
    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        if elementName == "href" { reading = false }
        if elementName == "response", inResponse {
            inResponse = false
            entries.append((href.trimmingCharacters(in: .whitespacesAndNewlines), folder))
        }
    }
}
