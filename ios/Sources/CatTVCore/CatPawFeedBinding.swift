import Foundation

// Identify literal collector endpoints without evaluating the script. Only
// discoverFeeds can promote a candidate to a native catalog.
enum CatPawFeedBinding {
    // A category request can select between filtered and unfiltered pages.
    // Require the same page variable and an immediate call with the selected
    // query. A template somewhere else in the module is not evidence.
    private static let conditionalCategory = #"(?:\b(?:let|const|var)\s+|,)\s*([A-Za-z_$][\w$]{0,39})\s*=\s*([A-Za-z_$][\w$]{0,39})\s*\?\s*`\?ac=detail&t=\$\{encodeURIComponent\(\2\)\}&pg=\$\{([A-Za-z_$][\w$]{0,39})\}`\s*:\s*`\?ac=detail&pg=\$\{\3\}`\s*[,;]\s*(?:(?:let|const|var)\s+)?[\w$]{1,40}\s*=\s*await\s+([A-Za-z_$][\w$]{0,39})\s*\(\s*\1\s*\)"#

    private static let declaration = #"(?:^|[;}])\s*(?:var|let|const)\s+([A-Za-z_$][\w$]{0,39})\s*=\s*(["'])(https?://[A-Za-z0-9.-]{3,180}/api\.php/provide/vod/?)\2\s*(?:,\s*[\w$]{1,40}\s*=\s*["'][^"'\r\n]{1,384}["']\s*)?;\s*function\s+[\w$]{1,40}\s*\([^)]{0,64}\)\s*\{[^;]{0,180}?;?\s*return\s*\{\s*meta\s*:\s*\{\s*key\s*:\s*(["'])([a-zA-Z0-9_-]{1,64})\4\s*,\s*name\s*:\s*["'][^"'\r\n]{1,150}["']\s*,\s*type\s*:\s*3\s*[,}]"#
    private static let query = #"\bawait\s+([A-Za-z_$][\w$]{0,39})\s*\(\s*`\?ac=detail&([^`]{1,240})`\s*\)"#
    private static let get = #"\bfunction\s+([\w$]{1,40})\s*\(\s*([\w$]{1,40})\s*\)\s*\{\s*return\s*\(?\s*(?:await\s+)?(?:[\w$]{1,40}\.get|fetch)\s*\(\s*`\$\{([\w$]{1,40})\}\$\{\2\}`\s*[,)]"#

    static func matches(in script: String, verified: [URL]) -> [String: URL] {
        let allowed = Set(verified.filter(CatPawDirectory.acceptsFeed))
        guard !allowed.isEmpty else { return [:] }
        return candidates(in: script).filter { allowed.contains($0.value) }
    }

    static func candidates(in script: String) -> [String: URL] {
        guard script.utf8.count <= 16 * 1024 * 1024,
              let declarations = try? NSRegularExpression(pattern: declaration),
              let queries = try? NSRegularExpression(pattern: query),
              let category = try? NSRegularExpression(pattern: conditionalCategory),
              let getters = try? NSRegularExpression(pattern: get),
              let metadata = try? NSRegularExpression(pattern: #"\bmeta\s*:\s*\{\s*key\s*:\s*["']([a-zA-Z0-9_-]{1,64})["']"#)
        else { return [:] }

        let text = script as NSString
        let full = NSRange(location: 0, length: text.length)
        var counts = [String: Int]()
        var declarationsByURL = [URL: Int]()
        var rows = [(String, URL)]()
        var inspected = 0
        declarations.enumerateMatches(in: script, range: full) { match, _, stop in
            guard let match else { return }
            inspected += 1
            guard inspected <= 24 else { stop.pointee = true; return }
            let literal = text.substring(with: match.range(at: 3))
            // Legacy HTTP literals can only nominate the same host and path
            // over TLS. Never retry a failed verification in cleartext.
            guard var parts = URLComponents(string: literal) else { return }
            parts.scheme = "https"
            guard let endpoint = parts.url, CatPawDirectory.acceptsFeed(endpoint) else { return }
            // Count ownership before validating a module's method bodies. A
            // second declaration can shadow the first base variable, causing
            // the first module to fail validation while the second still passes.
            declarationsByURL[endpoint, default: 0] += 1
            let variable = text.substring(with: match.range(at: 1))
            let module = text.substring(with: match.range(at: 5)).lowercased()
            let start = NSMaxRange(match.range)
            var scope = NSRange(location: start, length: min(4096, text.length - start))
            if let next = metadata.firstMatch(in: script, range: scope) {
                scope.length = next.range.location - start
            }
            // A nearby API literal alone is not enough. All three requests
            // must call the same helper and that helper must use this base.
            let calls = queries.matches(in: script, range: scope)
            let names = Set(calls.map { text.substring(with: $0.range(at: 1)) })
            var fields = Set<String>()
            for call in calls {
                let parameters = text.substring(with: call.range(at: 2))
                let keys = parameters.split(separator: "&").compactMap { pair in
                    pair.firstIndex(of: "=").map { String(pair[..<$0]) }
                }
                let selectors = Set(keys).intersection(["t", "wd", "ids"])
                if selectors.count == 1 { fields.formUnion(selectors) }
            }
            guard names.count == 1, let helper = names.first else { return }
            if !fields.contains("t") {
                let alternatives = category.matches(in: script, range: scope)
                guard alternatives.count == 1, let item = alternatives.first,
                      text.substring(with: item.range(at: 4)) == helper else { return }
                fields.insert("t")
            }
            guard fields.count == 3 else { return }
            let requests = getters.matches(in: script, range: scope).filter {
                text.substring(with: $0.range(at: 1)) == helper
            }
            guard requests.count == 1, let request = requests.first,
                  text.substring(with: request.range(at: 3)) == variable,
                  text.substring(with: request.range(at: 2)) != variable else { return }
            let escaped = NSRegularExpression.escapedPattern(for: variable)
            let assignment = #"(?<![\w$.])"# + escaped + #"\s*=(?!=|>)"#
            guard let reassign = try? NSRegularExpression(pattern: assignment),
                  reassign.firstMatch(in: script, range: scope) == nil else { return }
            rows.append((module, endpoint))
            counts[module] = 0
        }
        guard inspected <= 24, !rows.isEmpty else { return [:] }
        metadata.enumerateMatches(in: script, range: full) { match, _, _ in
            guard let match else { return }
            let key = text.substring(with: match.range(at: 1)).lowercased()
            if counts[key] != nil { counts[key, default: 0] += 1 }
        }
        var result = [String: URL]()
        for (key, url) in rows where counts[key] == 1 && declarationsByURL[url] == 1 {
            result[key] = url
        }
        return result
    }
}
