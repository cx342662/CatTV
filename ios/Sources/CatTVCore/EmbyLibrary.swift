import Foundation

struct EmbyServer: Sendable {
    let root: URL
    private let client: String

    init(address: String) throws {
        let directory = try FileLibrary.directoryURL(address)
        guard directory.scheme?.lowercased() == "https" else {
            throw SourceError.invalidConfiguration("登录 Emby 需要 HTTPS 服务地址。")
        }
        root = directory.path == "/" || directory.path.isEmpty ? directory.appendingPathComponent("emby", isDirectory: true) : directory
        client = #"Emby Client="CatTV", Device="iOS", DeviceId="\#(UUID().uuidString)", Version="0.1.0""#
    }

    func request(_ path: String, parameters: [URLQueryItem] = []) throws -> URLRequest {
        guard var parts = URLComponents(url: root.appendingPathComponent(path, isDirectory: false), resolvingAgainstBaseURL: false) else {
            throw SourceError.invalidURL
        }
        if !parameters.isEmpty { parts.queryItems = parameters }
        guard let url = parts.url, SourceConfiguration.sameServer(url, as: root) else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: 18)
        request.httpShouldHandleCookies = false
        request.setValue(client, forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        return request
    }

    func login(user: String, password: String) throws -> URLRequest {
        let name = user.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !name.isEmpty else { throw SourceError.invalidConfiguration("请输入 Emby 用户名。") }
        var result = try request("Users/AuthenticateByName")
        result.httpMethod = "POST"
        result.setValue("application/json", forHTTPHeaderField: "Content-Type")
        result.httpBody = try JSONSerialization.data(withJSONObject: ["Username": name, "Pw": password])
        return result
    }

    func authenticated(_ data: Data) throws -> EmbyAccount {
        guard let result = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let user = result["User"] as? [String: Any],
              let id = user["Id"] as? String, EmbyAccount.valid(id),
              let token = result["AccessToken"] as? String, !token.isEmpty, token.count <= 4096,
              HeaderPolicy.isSendable(name: "X-Emby-Token", value: token) else {
            throw SourceError.invalidConfiguration("Emby 登录失败，请检查服务地址和账号。")
        }
        return EmbyAccount(server: self, user: id, token: token)
    }
}

struct EmbyAccount: Sendable {
    private let server: EmbyServer
    private let user: String
    private let token: String
    private let limit = 100
    var root: URL { server.root }

    fileprivate init(server: EmbyServer, user: String, token: String) {
        self.server = server
        self.user = user
        self.token = token
    }

    fileprivate static func valid(_ id: String) -> Bool {
        (1...128).contains(id.utf8.count) && id.utf8.allSatisfy {
            (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) || $0 == 45 || $0 == 95
        }
    }

    private func authorized(_ path: String, parameters: [URLQueryItem] = []) throws -> URLRequest {
        var request = try server.request(path, parameters: parameters)
        request.setValue(token, forHTTPHeaderField: "X-Emby-Token")
        return request
    }

    func logout() throws -> URLRequest {
        var result = try authorized("Sessions/Logout")
        result.httpMethod = "POST"
        return result
    }

    func list(_ path: String, page: Int) throws -> URLRequest {
        if path == "/" { return try authorized("Users/\(user)/Views") }
        guard path.hasPrefix("/"), let last = path.split(separator: "/").last, Self.valid(String(last)),
              (1...100_000).contains(page) else { throw SourceError.invalidURL }
        return try authorized("Users/\(user)/Items", parameters: [
            URLQueryItem(name: "ParentId", value: String(last)),
            URLQueryItem(name: "StartIndex", value: String((page - 1) * limit)),
            URLQueryItem(name: "Limit", value: String(limit)),
            URLQueryItem(name: "SortBy", value: "SortName"),
            URLQueryItem(name: "SortOrder", value: "Ascending")
        ])
    }

    func parse(_ data: Data, path: String, page: Int) throws -> (files: [LibraryFile], more: Bool) {
        guard let body = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let rows = body["Items"] as? [[String: Any]], (1...100_000).contains(page) else {
            throw SourceError.invalidConfiguration("Emby 没有返回媒体库列表。")
        }
        var seen = Set<String>()
        var files: [LibraryFile] = []
        for row in rows {
            guard let id = row["Id"] as? String, Self.valid(id),
                  let name = row["Name"] as? String, !name.isEmpty else { continue }
            let type = row["Type"] as? String ?? ""
            let folder = row["IsFolder"] as? Bool == true || ["CollectionFolder","Folder","Series","Season","BoxSet","UserView"].contains(type)
            guard folder || row["MediaType"] as? String == "Video" || ["Movie","Episode","Video","MusicVideo"].contains(type),
                  seen.insert(id).inserted else { continue }
            let index = row["IndexNumber"] as? Int
            let prefix = type == "Episode" ? index.map { "第\($0)集 · " } ?? "" : ""
            files.append(LibraryFile(name: prefix + name, path: (path == "/" ? "" : path) + "/" + id, directory: folder))
        }
        let total = body["TotalRecordCount"] as? Int ?? 0
        return (files, path != "/" && !rows.isEmpty && page * limit < total)
    }

    func play(_ file: LibraryFile) throws -> ResolvedPlayback {
        guard !file.directory, let id = file.path.split(separator: "/").last, Self.valid(String(id)) else { throw SourceError.invalidURL }
        let request = try authorized("Videos/\(id)/stream", parameters: [URLQueryItem(name: "static", value: "true")])
        guard let url = request.url else { throw SourceError.invalidURL }
        return ResolvedPlayback(url: url, headers: ["X-Emby-Token": token])
    }
}

public extension FileLibrary {
    static func embyAddress(_ value: String) throws -> URL {
        try EmbyServer(address: value).root
    }
}
