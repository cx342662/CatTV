import Foundation

public enum CatPawSettingsAvailability: Equatable, Sendable {
    case web(URL)
    /// CatPawDirectory read a static manifest. That does not start the Node
    /// process that serves the Android configuration UI on a dynamic port.
    case scriptIndex
    case serviceWithoutPage
    case unavailable
}

public extension ConfigurationDocument {
    var catPawSettingsURL: URL? {
        if case .web(let page) = catPawSettingsAvailability { return page }
        return nil
    }

    /// Only the original service can advertise its web UI. A directory overlay,
    /// a manually bound endpoint or a local drive action cannot supply it.
    var catPawSettingsAvailability: CatPawSettingsAvailability {
        guard origin?.pathExtension.lowercased() != "py",
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let entries = root["sites"] as? [Any] else { return .unavailable }
        // Older saved indexes may predate catpawSchema. A JS URL alone (or
        // an ordinary JSON list using a familiar display name) isn't evidence.
        let versioned = (root["catpawSchema"] as? Int ?? 0) > 0
        let legacyIndex = origin.map(CatPawDirectory.recognizes) == true
        if (versioned || legacyIndex), entries.contains(where: { item in
            guard let row = item as? [String: Any], let api = row["api"] as? String else { return false }
            let localKey = (row["key"] as? String)?.hasPrefix("catpaw.") == true
            if versioned { return api.hasPrefix("catpaw:") || localKey }
            return localKey && api.hasPrefix("catpaw:") && api.count > 7
        }) {
            return .scriptIndex
        }
        guard let origin, entries.contains(where: { item in
                  let ext = (item as? [String: Any])?["ext"] as? [String: Any]
                  return ext?["format"] as? String == "catpaw-http"
              }), let raw = try? SourceConfiguration.validated(data),
              raw.sites.contains(where: { site in
                  guard site.isCatPawServer, site.isCatPawCatalog || site.drivePanel == .configuration,
                        let api = URL(string: site.api) else { return false }
                  return SourceConfiguration.sameServer(api, as: origin)
              }) else { return .unavailable }
        guard let page = CatPawWebSettings.declaredURL(in: root, origin: origin) else {
            return .serviceWithoutPage
        }
        return .web(page)
    }
}

public enum CatPawWebSettings {
    private static func accepts(_ url: URL) -> Bool {
        guard let host = url.host?.lowercased(), !host.isEmpty, host.utf8.count <= 253,
              host.range(of: #"^[a-z0-9.-]+$"#, options: .regularExpression) != nil,
              host.split(separator: ".", omittingEmptySubsequences: false).allSatisfy({
                  (1...63).contains($0.utf8.count) && !$0.hasPrefix("-") && !$0.hasSuffix("-")
              }),
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              (1...65535).contains(url.port ?? 443), url.absoluteString.utf8.count <= 2048,
              let path = URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedPath,
              path.isEmpty || path.range(of: #"^/[A-Za-z0-9._/-]*$"#, options: .regularExpression) != nil,
              !path.contains("//"), !path.contains(".."), !path.contains("/./"), !path.hasSuffix("/."),
              ["", "html", "htm"].contains(url.pathExtension.lowercased()) else { return false }
        return url.scheme?.lowercased() == "https" ||
            (url.scheme?.lowercased() == "http" && ["127.0.0.1", "localhost"].contains(host))
    }

    // ConfigurationImport passes only the envelopes selected for this manifest.
    // Do not search unrelated data branches or probe ports.
    static let pageKeys = ["website", "webui", "configUrl"]

    static func hasPageField(_ object: [String: Any]) -> Bool {
        pageKeys.contains { object[$0] != nil }
    }

    // The Android host uses /website for a running CatPaw service even when
    // /config omits the page field. Bind that route only to an explicit
    // baseset control on the same service, never to a JS/CDN address. This
    // creates no request. The WebView checks the response on user navigation.
    static func standardPage(_ root: [String: Any], origin: URL?) -> URL? {
        guard let origin, origin.path == "/config", accepts(origin),
              let rows = root["sites"] as? [[String: Any]], rows.contains(where: { row in
                  guard row["catpawDeclared"] as? Bool == true,
                        let ext = row["ext"] as? [String: Any], ext["format"] as? String == "catpaw-http",
                        let raw = row["api"] as? String, let api = URL(string: raw),
                        api.path == "/spider/baseset/3", CatPawAPI.settingsModule(api) else { return false }
                  return SourceConfiguration.sameServer(api, as: origin)
              }) else { return nil }
        return declaredURL(in: ["website":"/website"], origin: origin)
    }

    static func declaredURL(in root: [String: Any], origin: URL?) -> URL? {
        guard let origin, accepts(origin), origin.lastPathComponent == "config" else { return nil }
        do { try CatPawAPI.checkEnvelope(root) } catch { return nil }
        for key in pageKeys {
            guard let raw = root[key] as? String, !raw.isEmpty, raw.utf8.count <= 2048,
                  raw.hasPrefix("/") || raw.lowercased().hasPrefix("https://") ||
                    raw.lowercased().hasPrefix("http://") ||
                    raw.range(of: #"^(?:[.]/)?[A-Za-z0-9_-][A-Za-z0-9._/-]*$"#, options: .regularExpression) != nil,
                  !raw.hasPrefix("//"), !raw.contains(".."), !raw.contains("/./"),
                  !raw.hasSuffix("/."), !raw.contains("\\"),
                  !raw.contains("%"), !raw.contains("@"), !raw.contains("?"), !raw.contains("#"),
                  raw.rangeOfCharacter(from: .whitespacesAndNewlines.union(.controlCharacters)) == nil,
                  let page = URL(string: raw, relativeTo: origin)?.absoluteURL,
                  allows(page, from: origin), page.path.split(separator: "/") != origin.path.split(separator: "/") else { continue }
            return page
        }
        return nil
    }

    public static func allows(_ target: URL, from origin: URL) -> Bool {
        accepts(origin) && accepts(target) && SourceConfiguration.sameServer(target, as: origin)
    }

    // Some settings pages change tab by navigating to #/drives. Fragments
    // are local navigation only, never accepted in the imported service URL.
    public static func allowsNavigation(_ target: URL, from page: URL) -> Bool {
        guard var parts = URLComponents(url: target, resolvingAgainstBaseURL: true) else { return false }
        if let fragment = parts.percentEncodedFragment {
            guard !fragment.contains("//"),
                  fragment.range(of: #"^/?[A-Za-z0-9_/-]{0,128}$"#, options: .regularExpression) != nil else { return false }
            parts.fragment = nil
        }
        guard let resolved = parts.url else { return false }
        return allows(resolved, from: page)
    }

    // WKNavigationDelegate does not see subresources. Also restrict scripts,
    // images and API requests by scheme, exact host and port in the web process.
    public static func contentRules(for page: URL) -> String? {
        guard accepts(page), let scheme = page.scheme?.lowercased(), let host = page.host?.lowercased() else { return nil }
        let exact = host.replacingOccurrences(of: ".", with: "[.]")
        let port = page.port.map { ":\($0)" } ?? ""
        let origin = "^\(scheme)://\(exact)\(port)/"
        let rules = [
            ["trigger": ["url-filter": ".*"], "action": ["type": "block"]],
            ["trigger": ["url-filter": origin], "action": ["type": "ignore-previous-rules"]]
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: rules) else { return nil }
        return String(data: data, encoding: .utf8)
    }
}
