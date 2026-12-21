import Foundation
import CryptoKit

public struct PairedCatalog: Sendable {
    public let document: ConfigurationDocument
    public let configuration: SourceConfiguration
    public let linkedKeys: Set<String>

    public init?(document: ConfigurationDocument, directory: SourceConfiguration, profile: String) throws {
        guard PairingCode.isDigest(profile) else { return nil }
        var local = try document.configuration()
        let plugins = local.sites.filter { $0.type == 3 && $0.api.hasPrefix("csp_") }
        guard !plugins.isEmpty, plugins.count == directory.sites.count else { return nil }
        let byKey = Dictionary(directory.sites.map { ($0.key, $0) }, uniquingKeysWith: { first, _ in first })
        guard byKey.count == plugins.count else { return nil }
        var replacements: [String: SourceSite] = [:]
        for site in plugins {
            let id = SHA256.hash(data: Data(site.key.utf8)).map { String(format: "%02x", $0) }.joined()
            guard var remote = byKey["paired-" + id], remote.type == 4,
                  remote.api == "cattv-bridge://\(profile)/\(id)",
                  remote.name == site.name else { return nil }
            guard site.needsPlugin else { continue }
            remote.key = site.key
            remote.header = nil
            remote.ext = nil
            remote.playUrl = nil
            remote.parsers = nil
            if let enabled = site.searchable?.text?.lowercased(), ["0", "false"].contains(enabled) {
                remote.searchable = .number(0)
            }
            replacements[site.key] = remote
        }
        guard !replacements.isEmpty else { return nil }
        local.sites = local.sites.map { replacements[$0.key] ?? $0 }
        self.document = document
        configuration = local
        linkedKeys = Set(replacements.keys)
    }
}

public extension SourceSite {
    var permitsSearch: Bool { !["0", "false"].contains(searchable?.text?.lowercased() ?? "") }
    var needsPlugin: Bool {
        type == 3 && api.hasPrefix("csp_") && !nativePlugin && !canLoadCatalog && localAction == nil
    }
}
