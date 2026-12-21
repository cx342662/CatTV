import Foundation
import CryptoKit
import Security

public extension SourceSite {
    var isCompanion: Bool { type == 4 && api.hasPrefix("cattv-bridge://") }
    var companionProfile: String? { isCompanion ? URL(string: api)?.host : nil }
}

struct PairingCode {
    let host: String
    let port: Int
    let fingerprint: String
    private let token: String

    static func isDigest(_ value: String) -> Bool {
        value.utf8.count == 64 && value.utf8.allSatisfy { (48...57).contains($0) || (97...102).contains($0) }
    }

    init(_ text: String) throws {
        let invalid = SourceError.invalidConfiguration("配对码无效，请扫描同一 Wi-Fi 下连接助手的新二维码。")
        guard text.count < 260, let u = URLComponents(string: text), u.scheme == "cattv-pair",
              let host = u.host, let port = u.port, (1024...65535).contains(port),
              u.user == nil, u.password == nil, u.query == nil, u.fragment == nil else { throw invalid }
        let octets = host.split(separator: ".", omittingEmptySubsequences: false).compactMap { UInt8($0) }
        var loopbackTest = false
        #if os(macOS) && DEBUG
        loopbackTest = host == "127.0.0.1"
        #endif
        guard octets.count == 4, octets.map({ String($0) }).joined(separator: ".") == host,
              loopbackTest || octets[0] == 10 || (octets[0] == 192 && octets[1] == 168) ||
              (octets[0] == 172 && (16...31).contains(octets[1])) else { throw invalid }
        let parts = u.percentEncodedPath.components(separatedBy: "/")
        guard parts.count == 3, Self.isDigest(parts[1]), Self.isDigest(parts[2]),
              text == "cattv-pair://\(host):\(port)/\(parts[1])/\(parts[2])" else { throw invalid }
        self.host = host
        self.port = port
        fingerprint = parts[1]
        token = parts[2]
    }

    func request(_ path: String, parameters: [String: String]? = nil) throws -> URLRequest {
        guard let url = URL(string: "https://\(host):\(port)/v1/" + path) else { throw SourceError.invalidURL }
        var request = URLRequest(url: url, timeoutInterval: path == "sites" ? 15 : 60)
        request.setValue("Bearer " + token, forHTTPHeaderField: "Authorization")
        if let parameters {
            request.httpMethod = "POST"
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONEncoder().encode(parameters)
        }
        return request
    }
}

private final class CompanionTrust: NSObject, URLSessionTaskDelegate {
    let code: PairingCode
    init(code: PairingCode) { self.code = code }

    func urlSession(_ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        authenticate(challenge, completionHandler)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didReceive challenge: URLAuthenticationChallenge,
                    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        authenticate(challenge, completionHandler)
    }

    private func authenticate(_ challenge: URLAuthenticationChallenge,
                              _ completionHandler: (URLSession.AuthChallengeDisposition, URLCredential?) -> Void) {
        let space = challenge.protectionSpace
        guard space.host == code.host,
              space.authenticationMethod == NSURLAuthenticationMethodServerTrust, let trust = space.serverTrust,
              let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate], let leaf = chain.first else {
            #if DEBUG && os(macOS)
            print("Companion challenge rejected: hostMatch=\(space.host == code.host) trust=\(space.serverTrust != nil)")
            #endif
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        let fingerprint = SHA256.hash(data: SecCertificateCopyData(leaf) as Data).map { String(format: "%02x", $0) }.joined()
        #if DEBUG && os(macOS)
        print("Companion certificate match: \(fingerprint == code.fingerprint)")
        #endif
        guard fingerprint == code.fingerprint else {
            completionHandler(.cancelAuthenticationChallenge, nil)
            return
        }
        completionHandler(.useCredential, URLCredential(trust: trust))
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

struct CompanionDirectory: Decodable {
    struct Site: Decodable {
        let id: String
        let name: String
        let searchable: Int
        let timeout: Int
    }
    let version: Int
    let profile: String
    let sites: [Site]

    func configuration() throws -> Data {
        guard version == 1, PairingCode.isDigest(profile), (1...2000).contains(sites.count),
              Set(sites.map(\.id)).count == sites.count,
              sites.allSatisfy({ PairingCode.isDigest($0.id) && !$0.name.isEmpty && $0.name.count <= 256 }) else {
            throw SourceError.invalidConfiguration("连接助手返回的站点列表无效。")
        }
        let entries: [[String: Any]] = sites.map { site in
            ["key": "paired-" + site.id, "name": site.name, "type": 4,
             "api": "cattv-bridge://\(profile)/\(site.id)", "searchable": site.searchable == 0 ? 0 : 1,
             "timeout": max(15, min(90, site.timeout))]
        }
        return try JSONSerialization.data(withJSONObject: ["sites": entries])
    }
}

public final class CompanionLink: @unchecked Sendable {
    public static let shared = CompanionLink()
    public struct Offer: Sendable {
        public let profile: String
        public let configuration: Data
        public let count: Int
        fileprivate let channel: Channel
    }

    fileprivate final class Channel: @unchecked Sendable {
        let session: URLSession
        let code: PairingCode
        let delegate: CompanionTrust
        init(_ code: PairingCode, session: URLSession? = nil) {
            self.code = code
            delegate = CompanionTrust(code: code)
            let settings = URLSessionConfiguration.ephemeral
            settings.httpShouldSetCookies = false
            settings.urlCredentialStorage = nil
            settings.urlCache = nil
            settings.timeoutIntervalForResource = 120
            self.session = session ?? URLSession(configuration: settings, delegate: delegate, delegateQueue: nil)
        }

        func read(_ request: URLRequest, limit: Int) async throws -> Data {
            let (stream, response) = try await session.bytes(for: request, delegate: delegate)
            guard let http = response as? HTTPURLResponse else { throw SourceError.invalidURL }
            switch http.statusCode {
            case 200: break
            case 401, 403: throw SourceError.invalidConfiguration("配对已失效，请重新扫码。")
            case 404: throw SourceError.invalidConfiguration("助手未找到该站点或资源，请重新扫码更新。")
            case 422: throw SourceError.invalidConfiguration("安卓插件没有返回兼容数据。请检查助手上的配置、登录或站点状态。")
            case 503: throw SourceError.invalidConfiguration("助手正在处理其他请求，请稍后重试。")
            default: throw SourceError.httpStatus(http.statusCode)
            }
            var data = Data()
            for try await byte in stream {
                guard data.count < limit else { throw SourceError.invalidConfiguration("助手响应超过大小限制。") }
                data.append(byte)
            }
            return data
        }

        deinit { session.invalidateAndCancel() }
    }

    private let lock = NSLock()
    private var active: Offer?
    private var snapshot: Offer? {
        lock.lock()
        defer { lock.unlock() }
        return active
    }
    public var profile: String? { snapshot?.profile }

    public func prepare(_ code: String) async throws -> Offer {
        try await prepare(code, session: nil)
    }
    func prepare(_ code: String, session: URLSession?) async throws -> Offer {
        let channel = try Channel(PairingCode(code), session: session)
        let data = try await channel.read(channel.code.request("sites"), limit: 2_000_000)
        let directory = try JSONDecoder().decode(CompanionDirectory.self, from: data)
        return try Offer(profile: directory.profile, configuration: directory.configuration(), count: directory.sites.count, channel: channel)
    }

    public func install(_ offer: Offer?) {
        lock.lock()
        let previous = active
        active = offer
        lock.unlock()
        if previous?.channel !== offer?.channel { previous?.channel.session.invalidateAndCancel() }
    }

    private func route(_ address: String, scheme: String) throws -> (Channel, String) {
        guard let offer = snapshot else { throw SourceError.invalidConfiguration("请在配置中心重新扫描安卓连接助手的二维码。") }
        let prefix = scheme + "://" + offer.profile + "/"
        let id = String(address.dropFirst(prefix.count))
        guard address.hasPrefix(prefix), PairingCode.isDigest(id) else {
            throw SourceError.invalidConfiguration("此站点与当前连接助手不匹配，请重新配对。")
        }
        return (offer.channel, id)
    }

    func query(_ site: SourceSite, parameters: [String: String]) async throws -> Data {
        let (channel, id) = try route(site.api, scheme: "cattv-bridge")
        var request = try channel.code.request("vod/" + id, parameters: parameters)
        if let seconds = site.timeout, seconds > 0 {
            request.timeoutInterval = min(request.timeoutInterval, TimeInterval(seconds))
        }
        return try await channel.read(request, limit: 8_000_000)
    }

    func poster(_ address: String) async throws -> Data {
        let (channel, id) = try route(address, scheme: "cattv-media")
        return try await channel.read(channel.code.request("media/" + id), limit: 8_388_608)
    }

    func media(_ url: URL) throws -> (URLSession, URLRequest) {
        let (channel, id) = try route(url.absoluteString, scheme: "cattv-media")
        return try (channel.session, channel.code.request("media/" + id))
    }
}
