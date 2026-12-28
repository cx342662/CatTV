import Foundation

// Give a feed already verified by discoverFeeds its module's display name.
// Never evaluate the bundle, fetch another URL or adopt its request options.
enum CatPawFeedBinding {
    private static let declaration = #"(?:^|[;}])\s*(?:var|let|const)\s+([A-Za-z_$][\w$]{0,39})\s*=\s*(["'])(https://[A-Za-z0-9.-]{3,180}/api\.php/provide/vod/?)\2\s*(?:,\s*[\w$]{1,40}\s*=\s*["'][^"'\r\n]{1,384}["']\s*)?;\s*function\s+[\w$]{1,40}\s*\([^)]{0,64}\)\s*\{[^;]{0,180}?;?\s*return\s*\{\s*meta\s*:\s*\{\s*key\s*:\s*(["'])([a-zA-Z0-9_-]{1,64})\4\s*,\s*name\s*:\s*["'][^"'\r\n]{1,150}["']\s*,\s*type\s*:\s*3\s*[,}]"#
    private static let query = #"\bawait\s+([A-Za-z_$][\w$]{0,39})\s*\(\s*`\?ac=detail&([^`]{1,240})`\s*\)"#
    private static let get = #"\bfunction\s+([\w$]{1,40})\s*\(\s*([\w$]{1,40})\s*\)\s*\{\s*return\s*\(?\s*(?:await\s+)?(?:[\w$]{1,40}\.get|fetch)\s*\(\s*`\$\{([\w$]{1,40})\}\$\{\2\}`\s*[,)]"#

    static func matches(in script: String, verified: [URL]) -> [String: URL] {
        let allowed = Set(verified.filter(CatPawDirectory.acceptsFeed).map(\.absoluteString))
        guard !allowed.isEmpty, script.utf8.count <= 16 * 1024 * 1024,
              let declarations = try? NSRegularExpression(pattern: declaration),
              let queries = try? NSRegularExpression(pattern: query),
              let getters = try? NSRegularExpression(pattern: get),
              let metadata = try? NSRegularExpression(pattern: #"\bmeta\s*:\s*\{\s*key\s*:\s*["']([a-zA-Z0-9_-]{1,64})["']"#)
        else { return [:] }

        let text = script as NSString
        let full = NSRange(location: 0, length: text.length)
        var counts = [String: Int]()
        var rows = [(String, URL)]()
        var inspected = 0
        declarations.enumerateMatches(in: script, range: full) { match, _, stop in
            guard let match else { return }
            inspected += 1
            guard inspected <= 24 else { stop.pointee = true; return }
            let literal = text.substring(with: match.range(at: 3))
            guard allowed.contains(literal), let endpoint = URL(string: literal) else { return }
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
            guard names.count == 1, let helper = names.first,
                  fields.count == 3 else { return }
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
        let endpoints = Dictionary(grouping: rows, by: { $0.1 })
        var result = [String: URL]()
        for (key, url) in rows where counts[key] == 1 && endpoints[url]?.count == 1 {
            result[key] = url
        }
        return result
    }
}
