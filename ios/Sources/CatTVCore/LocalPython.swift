import Foundation

/// References an app-managed file. The executor checks the file against the
/// digest before execution. Neither the path nor the script is a site field.
public struct LocalPythonReference: Codable, Sendable, Equatable, Hashable {
    public let id: UUID
    public let digest: String

    public init(id: UUID, digest: String) {
        self.id = id
        self.digest = digest
    }

    fileprivate var valid: Bool {
        digest.utf8.count == 64 && digest.allSatisfy { $0.isASCII && $0.isHexDigit }
    }
    fileprivate var key: String { "python.local." + id.uuidString.lowercased() }
    fileprivate var api: String { "cattv-local-python://" + id.uuidString.lowercased() }
}

public protocol LocalPythonExecuting: Sendable {
    func invoke(_ reference: LocalPythonReference, method: String, parameters: [String: String]) async throws -> Data
    func dispose() async
}

extension ConfigurationDocument {
    public static func localPythonDocument(name: String, reference: LocalPythonReference) throws -> ConfigurationDocument {
        let title = ConfigurationImport.clean(name)
        let data = try localPythonData(name: title, reference: reference)
        var document = try ConfigurationDocument(id: reference.id, name: title, origin: nil, data: data)
        document.localPython = reference
        return document
    }

    static func localPythonData(name: String, reference: LocalPythonReference) throws -> Data {
        guard reference.valid, !name.isEmpty else {
            throw SourceError.invalidConfiguration("本地 PY 文件引用无效。")
        }
        let site: [String: Any] = [
            "name": name, "key": reference.key, "api": reference.api, "type": 4
        ]
        return try JSONSerialization.data(withJSONObject: ["sites": [site]], options: [.sortedKeys, .withoutEscapingSlashes])
    }
}

extension SourceSite {
    var validLocalPython: Bool {
        guard let reference = localPython, reference.valid, catPawScope == reference.id,
              key == reference.key || key == reference.id.uuidString + "/" + reference.key else { return false }
        return type == 4 && api == reference.api && ext == nil && header == nil && playUrl == nil && parsers == nil
    }
}

extension SourceOperation {
    /// Only send the fields used by the selected Spider method. No site
    /// configuration, browser session, media headers or share credentials.
    func localParameters(_ input: [String: String]) throws -> [String: String] {
        let keys: Set<String>
        switch self {
        case .homeContent: keys = ["filter"]
        case .homeVideoContent: keys = []
        case .categoryContent: keys = ["t", "pg", "filter", "ext"]
        case .detailContent: keys = ["ids"]
        case .searchContent: keys = ["wd", "pg", "quick"]
        case .playerContent: keys = ["play", "flag"]
        case .initialize, .proxyLocal: throw SourceError.invalidURL
        }
        let values = input.filter { keys.contains($0.key) }
        for value in values.values {
            guard value.utf8.count <= 16_384,
                  !value.lowercased().contains("@headers="),
                  !value.contains("://") || CloudShare.extract(value).isEmpty else {
                throw SourceError.invalidConfiguration("本地 PY 不接受网盘分享或附带请求头的参数。")
            }
        }
        if let play = values["play"] {
            guard !play.isEmpty, !play.lowercased().hasPrefix("proxy://"), !play.contains("\\"), !play.contains("|") else {
                throw SourceError.invalidURL
            }
            if let address = URL(string: play), address.scheme != nil, play.contains("://") {
                guard address.scheme?.lowercased() == "https", CatPawDirectory.external(address),
                      !CloudShare.Provider.allCases.contains(where: { CloudShare.allowsPage(address, provider: $0) })
                else { throw SourceError.invalidURL }
            }
        }
        return values
    }
}
