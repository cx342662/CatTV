import Foundation
import CryptoKit

public struct PairedCatalog: Sendable {
    public let document: ConfigurationDocument
    public let configuration: SourceConfiguration
    public let linkedKeys: Set<String>

    public enum Scope: Sendable {
        case exactDirectory
        case missing
        case all
    }

    public init?(document: ConfigurationDocument, directory: SourceConfiguration, profile: String,
                 scope: Scope = .exactDirectory) throws {
        guard PairingCode.isDigest(profile) else { return nil }
        var local = try document.configuration()
        let plugins = try document.originalCSP()
        let missing = Set(local.sites.filter(\.needsPlugin).map(\.key))
        guard !plugins.isEmpty, scope != .exactDirectory || plugins.count == directory.sites.count else { return nil }
        let byKey = Dictionary(directory.sites.map { ($0.key, $0) }, uniquingKeysWith: { first, _ in first })
        guard byKey.count == directory.sites.count else { return nil }
        var replacements: [String: SourceSite] = [:]
        for site in plugins {
            let id = SHA256.hash(data: Data(site.key.utf8)).map { String(format: "%02x", $0) }.joined()
            guard var remote = byKey["paired-" + id], remote.type == 4,
                  remote.api == "cattv-bridge://\(profile)/\(id)",
                  remote.name == site.name else {
                if scope == .exactDirectory { return nil }
                continue
            }
            guard scope == .all || missing.contains(site.key) else { continue }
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
    var isCSP: Bool { type == 3 && api.lowercased().hasPrefix("csp_") }
    var needsPlugin: Bool {
        supportsEndpointBinding && !nativePlugin && !canLoadCatalog && localAction == nil
    }
}
