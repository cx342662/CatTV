import Foundation

public extension ConfigurationDocument {
    /// A saved script index, a local action or a manually bound endpoint
    /// cannot advertise a website on behalf of another service.
    var catPawSettingsURL: URL? {
        guard let origin, origin.lastPathComponent == "config",
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let page = CatPawWebSettings.declaredURL(in: root, origin: origin),
              let raw = try? SourceConfiguration.decode(data, baseURL: origin),
              raw.sites.contains(where: { site in
                  guard site.isCatPawServer, site.isCatPawCatalog || site.drivePanel == .configuration,
                        let api = URL(string: site.api) else { return false }
                  return SourceConfiguration.sameServer(api, as: origin)
              }) else { return nil }
        return page
    }
}

public enum CatPawWebSettings {
    private static func accepts(_ url: URL) -> Bool {
        guard let host = url.host?.lowercased(), !host.isEmpty, !host.hasSuffix("."),
              host.range(of: #"^[a-z0-9.-]+$"#, options: .regularExpression) != nil,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
              (1...65535).contains(url.port ?? 443), url.absoluteString.utf8.count <= 2048,
              let path = URLComponents(url: url, resolvingAgainstBaseURL: true)?.percentEncodedPath,
              path.range(of: #"^/[A-Za-z0-9._/-]*$"#, options: .regularExpression) != nil,
              !path.contains("//"), !path.contains(".."), !path.contains("/./"),
              ["", "html", "htm"].contains(url.pathExtension.lowercased()) else { return false }
        return url.scheme?.lowercased() == "https" ||
            (url.scheme?.lowercased() == "http" && ["127.0.0.1", "localhost"].contains(host))
    }

    // Capture an explicitly declared page before ConfigurationImport flattens
    // video.sites. Never infer a port, probe a sibling, or inherit a query.
    static func declaredURL(in root: [String: Any], origin: URL?) -> URL? {
        guard let origin, accepts(origin), origin.lastPathComponent == "config" else { return nil }
        var containers = [root]
        if let data = root["data"] as? [String: Any] { containers.append(data) }
        containers += containers.compactMap { $0["video"] as? [String: Any] }
        for container in containers {
            do { try CatPawAPI.checkEnvelope(container) } catch { return nil }
            for key in ["website", "webui", "configUrl"] {
                guard let raw = container[key] as? String, raw.utf8.count <= 2048,
                      raw.hasPrefix("/") || raw.lowercased().hasPrefix("https://") ||
                        raw.lowercased().hasPrefix("http://"),
                      !raw.hasPrefix("//"), !raw.contains(".."), !raw.contains("\\"),
                      !raw.contains("%"), !raw.contains("@"),
                      raw.rangeOfCharacter(from: .whitespacesAndNewlines.union(.controlCharacters)) == nil,
                      let page = URL(string: raw, relativeTo: origin)?.absoluteURL,
                      allows(page, from: origin), page.path != origin.path else { continue }
                return page
            }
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
            guard fragment.range(of: #"^/?[A-Za-z0-9_/-]{0,128}$"#, options: .regularExpression) != nil else { return false }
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
