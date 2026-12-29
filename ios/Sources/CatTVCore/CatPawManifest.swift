import Foundation

/// A declaration cannot confer an executable adapter, a home URL, or permission
/// to send credentials to a site.
enum CatPawManifest {
    struct Entry: Codable, Equatable, Sendable {
        let key: String
        let name: String
        let type: Int
        let searchable: Bool
        let isIndexSource: Bool
        let isHidden: Bool

        init(key: String, name: String, type: Int = 3, searchable: Bool = true,
             isIndexSource: Bool = false, isHidden: Bool = false) {
            self.key = key
            self.name = name
            self.type = type
            self.searchable = searchable
            self.isIndexSource = isIndexSource
            self.isHidden = isHidden
        }
    }

    static func entries(in script: String) -> [Entry] {
        inspect(script).entries
    }

    static func inspect(_ script: String) -> (entries: [Entry], catalogHome: URL?) {
        guard script.utf8.count <= 16 * 1024 * 1024, script.contains("meta") else { return ([], nil) }
        let reader = Reader(script)
        guard reader.scan() else { return ([], nil) }
        var order: [String] = []
        var seen: [String: Entry] = [:]
        for entry in reader.registered() {
            if seen[entry.key] == nil { order.append(entry.key) }
            seen[entry.key] = entry
        }
        let entries = order.compactMap { seen[$0] }
        return (entries, reader.catalogHome(entries))
    }

    /// Compact token offsets keep large bundled dependencies out of the symbol table.
    /// Only bounded literals are decoded. No expression, URL or script is evaluated.
    private final class Reader {
        struct Token {
            let start: Int32
            let end: Int32
            var close: Int32 = -1
        }

        let bytes: [UInt8]
        var tokens: [Token] = []
        var metadata: [Int] = []
        var arrays: [Int] = []
        private var statementEnd = -1
        var bindings: [String: Int] = [:]
        var factories: [String: Range<Int>] = [:]

        init(_ script: String) {
            bytes = Array(script.utf8)
        }

        func byte(_ i: Int) -> UInt8 { bytes.indices.contains(i) ? bytes[i] : 0 }
        func head(_ i: Int) -> UInt8 { tokens.indices.contains(i) ? bytes[Int(tokens[i].start)] : 0 }
        func close(_ i: Int) -> Int { tokens.indices.contains(i) ? Int(tokens[i].close) : -1 }
        func text(_ i: Int, limit: Int = 128) -> String {
            guard tokens.indices.contains(i) else { return "" }
            let t = tokens[i]
            guard t.end - t.start <= Int32(limit) else { return "" }
            return String(decoding: bytes[Int(t.start)..<Int(t.end)], as: UTF8.self)
        }

        func value(_ i: Int) -> String? {
            guard [34, 39, 96].contains(head(i)) else { return nil }
            let raw = text(i, limit: 2048)
            guard raw.count >= 2, raw.first == raw.last else { return nil }
            var body = String(raw.dropFirst().dropLast())
            if head(i) == 96 && body.contains("${") { return nil }
            if !body.contains("\\") { return body }
            if head(i) != 34 {
                body = body.replacingOccurrences(of: "\\'", with: "'")
                    .replacingOccurrences(of: "\"", with: "\\\"")
            }
            return try? JSONDecoder().decode(String.self, from: Data(("\"" + body + "\"").utf8))
        }

        func field(_ i: Int) -> String { value(i) ?? text(i) }

        func isWord(_ b: UInt8) -> Bool {
            (65...90).contains(b) || (97...122).contains(b) ||
                (48...57).contains(b) || b == 36 || b == 95 || b >= 128
        }

        func scan() -> Bool {
            tokens.reserveCapacity(min(4_000_000, bytes.count * 2 / 5))
            var stack: [Int] = []
            var p = 0
            var nextCheck = 0
            while p < bytes.count {
                if p >= nextCheck {
                    if Task.isCancelled { return false }
                    nextCheck = p + 32_768
                }
                let b = bytes[p]
                let start = p
                p += 1
                if b <= 32 { continue }
                if b == 47 && byte(p) == 47 {
                    while p < bytes.count && bytes[p] != 10 && bytes[p] != 13 { p += 1 }
                    continue
                }
                if b == 47 && byte(p) == 42 {
                    p += 1
                    while p < bytes.count && !(bytes[p] == 42 && byte(p + 1) == 47) { p += 1 }
                    p += 2
                    continue
                }
                if b == 34 || b == 39 || b == 96 {
                    while p < bytes.count {
                        let c = bytes[p]
                        p += 1
                        if c == b { break }
                        if c == 92 { p += 1 }
                    }
                } else if isWord(b) {
                    while p < bytes.count && isWord(bytes[p]) { p += 1 }
                } else if b == 47 && startsPattern() {
                    var inClass = false
                    var q = p
                    while q < bytes.count && bytes[q] != 10 && bytes[q] != 13 {
                        let c = bytes[q]
                        q += 1
                        if c == 92 { q += 1; continue }
                        if c == 91 { inClass = true }
                        if c == 93 { inClass = false }
                        if c == 47 && !inClass { p = q; break }
                    }
                }
                guard p <= bytes.count, tokens.count < 4_000_000, stack.count < 4096 else { return false }
                let i = tokens.count
                tokens.append(Token(start: Int32(start), end: Int32(p)))
                switch b {
                case 40, 91, 123: stack.append(i)
                case 41, 93, 125:
                    let expected: UInt8 = b == 41 ? 40 : b - 2
                    if let open = stack.last, head(open) == expected {
                        tokens[open].close = Int32(i)
                        if b == 41, ["if", "while", "for", "with"].contains(text(open - 1)) {
                            statementEnd = i
                        }
                        stack.removeLast()
                    }
                default: break
                }
            }
            return index()
        }

        func startsPattern() -> Bool {
            let i = tokens.count - 1
            // A regex can be the unbraced statement of a control clause.
            // A slash after an ordinary function call can instead be division.
            if i == statementEnd { return true }
            switch head(i) {
            case 0, 33, 37, 38, 40, 42, 43, 44, 45, 58, 59, 61, 62, 63, 91, 123, 124: return true
            case 114, 116, 99: return ["return", "throw", "case"].contains(text(i))
            default: return false
            }
        }

        func index() -> Bool {
            for i in tokens.indices {
                if (i & 8191) == 0 && (Task.isCancelled || metadata.count > 4096 ||
                    bindings.count > 65_536 || factories.count > 65_536 || arrays.count > 65_536) { return false }
                switch head(i) {
                case 58:
                    if field(i - 1) == "meta", head(i - 2) == 123 || head(i - 2) == 44 {
                        metadata.append(i + 1)
                    }
                case 91:
                    if head(i + 2) == 40 || head(i + 1) == 46 ||
                        (head(i + 1) == 123 && field(i + 2) == "meta") ||
                        (isWord(head(i + 1)) && [44, 93].contains(head(i + 2))) {
                        arrays.append(i)
                    }
                case 40:
                    if head(i - 2) == 102, text(i - 2) == "function", close(i) > i {
                        bindFactory(i - 1, close(i) + 1)
                    }
                case 61:
                    guard isWord(head(i - 1)), head(i - 2) != 46 else { continue }
                    let rhs = i + 1
                    if [34, 39, 96, 91, 123].contains(head(rhs)) {
                        let name = text(i - 1)
                        if name.count > 1 || head(rhs) == 91 || (head(rhs) == 123 && field(rhs + 1) == "meta") {
                            bindings[name] = rhs
                        }
                    } else if isWord(head(rhs)), head(rhs + 1) == 40, head(rhs + 2) == 123 {
                        bindFactory(i - 1, rhs + 1)
                    } else {
                        let arrow = head(rhs) == 40 ? close(rhs) + 1 : rhs + 1
                        if head(arrow) == 61, head(arrow + 1) == 62 { bindFactory(i - 1, arrow + 2) }
                    }
                default: break
                }
            }
            return true
        }

        func bindFactory(_ name: Int, _ body: Int) {
            guard close(body) > body, close(body) - body <= 180_000 else { return }
            factories[text(name)] = body..<close(body)
        }

        /// Split only at this object's own separators. Nested calls, objects and
        /// runtime filters cannot contribute fields to a site's metadata.
        func children(_ open: Int, limit: Int = 512) -> [Int] {
            let end = close(open)
            guard end > open, end - open <= 180_000 else { return [] }
            var items: [Int] = []
            var i = open + 1
            while i < end {
                if items.count >= limit { return [] }
                items.append(i)
                while i < end && head(i) != 44 { i = max(i, close(i)) + 1 }
                i += 1
            }
            return items
        }

        func fields(_ open: Int) -> [String: Int] {
            guard head(open) == 123 else { return [:] }
            var result: [String: Int] = [:]
            for i in children(open, limit: 64) where head(i + 1) == 58 {
                result[field(i)] = i + 2
            }
            return result
        }

        func registered() -> [Entry] {
            // A bundled index can contain hundreds of unrelated arrays (filters,
            // codecs, playlists). Prefer a registry of named site factory calls.
            guard metadata.count <= 4096 else { return [] }
            var best: [Entry] = []
            var cache: [Int: [Entry]] = [:]
            var budget = 8_000_000
            for open in arrays {
                if Task.isCancelled || budget <= 0 { break }
                let result = registry(open, depth: 0, cache: &cache, budget: &budget)
                if result.count > best.count { best = result }
            }
            if !best.isEmpty { return best }
            // Small unbundled sources can declare literal metadata inline.
            return metadata.prefix(512).compactMap { entry(fields($0)) }
        }

        // A registry may mix factories, named exports, literal metadata and
        // spreads. Ignore a dynamic member without dropping its siblings or
        // treating unrelated metadata elsewhere in the bundle as registered.
        func registry(_ open: Int, depth: Int, cache: inout [Int: [Entry]], budget: inout Int) -> [Entry] {
            let size = close(open) - open
            guard depth <= 3, (1...16_384).contains(size), head(open) == 91 else { return [] }
            budget -= size
            guard budget > 0 else { return [] }
            var result: [Entry] = []
            for member in children(open) {
                if budget <= 0 || result.count >= 512 || Task.isCancelled { break }
                let spread = head(member) == 46 && head(member + 1) == 46 && head(member + 2) == 46
                let i = spread ? member + 3 : member
                let named = isWord(head(i))
                let end = named ? i : close(i)
                let items: [Entry]
                if named && head(i + 1) == 40 {
                    guard close(i + 1) > i, [44, 93].contains(head(close(i + 1) + 1)),
                          let body = factories[text(i)] else { continue }
                    let id = spread ? -body.lowerBound : body.lowerBound
                    if cache[id] == nil {
                        budget -= body.count
                        guard budget > 0 else { break }
                        cache[id] = spread ? expanded(body) : factory(body)
                    }
                    items = cache[id] ?? []
                } else {
                    guard end >= i, [44, 93].contains(head(end + 1)) else { continue }
                    let source = named ? (bindings[text(i)] ?? -1) : i
                    if spread {
                        items = registry(source, depth: depth + 1, cache: &cache, budget: &budget)
                    } else {
                        guard head(source) == 123, close(source) > source else { continue }
                        budget -= close(source) - source
                        guard budget > 0, let meta = fields(source)["meta"], head(meta) == 123,
                              [44, 125].contains(head(close(meta) + 1)), let item = entry(fields(meta)) else { continue }
                        items = [item]
                    }
                }
                result.append(contentsOf: items.prefix(512 - result.count))
            }
            return result
        }

        // Some public HTML modules keep a literal default on their own config
        // rather than in the common address list. Require the registered key,
        // a single unambiguous origin and the supported home and search routes.
        func catalogHome(_ entries: [Entry]) -> URL? {
            let supported = entries.filter { $0.type == 3 && !$0.isHidden && $0.key.lowercased() == "wexduboku" }
            guard supported.count == 1, let key = supported.first?.key else { return nil }
            let candidates = metadata.filter { p in
                guard head(p) == 123, close(p) > p, close(p) - p <= 256 else { return false }
                return entry(fields(p))?.key == key
            }
            guard candidates.count == 1, let p = candidates.first else { return nil }
            let scopes = factories.values.filter { $0.contains(p) && $0.count <= 8192 }
            guard let body = scopes.min(by: { $0.count < $1.count }),
                  body.contains(where: { value($0) == "/home" }),
                  body.contains(where: { value($0) == "/vodsearch" }) else { return nil }
            let uses = body.prefix(96).filter { i in
                guard i < p, text(i) == "config", head(i - 1) == 46, isWord(head(i - 2)),
                      head(i - 3) == 40, close(i - 3) == i + 10, isWord(head(i - 4)),
                      head(i + 1) == 63, head(i + 2) == 46, text(i + 3) == key,
                      head(i + 4) == 63, head(i + 5) == 46, text(i + 6) == "url",
                      head(i + 7) == 124, head(i + 8) == 124, isWord(head(i + 9)) else { return false }
                return true
            }
            guard uses.count == 1, let i = uses.first else { return nil }
            let symbol = text(i + 9)
            guard !symbol.isEmpty, let index = bindings[symbol], index < body.lowerBound,
                  [44, 59].contains(head(index + 1)), let literal = value(index),
                  literal.range(of: #"^https://[a-zA-Z0-9.-]{3,200}/?$"#, options: .regularExpression) != nil,
                  let home = HuBanCatalog.home(literal), CatPawDirectory.external(home) else { return nil }
            for j in tokens.indices where head(j) == 61 && j != index - 1 && head(j - 1) == head(i + 9) {
                if text(j - 1) == symbol && head(j - 2) != 46 { return nil }
            }
            return home
        }

        func binding(_ name: String, before index: Int, in body: Range<Int>) -> Int? {
            guard index > body.lowerBound else { return nil }
            for i in (body.lowerBound..<index).reversed() where head(i + 1) == 61 {
                if text(i) == name, head(i - 1) != 46 { return i + 2 }
            }
            return nil
        }

        func template(_ body: Range<Int>) -> [String: Int]? {
            for p in metadata where body.contains(p) {
                let source = head(p) == 123 ? p : binding(text(p), before: p, in: body)
                if let source {
                    let props = fields(source)
                    if props["key"] != nil, props["name"] != nil { return props }
                }
            }
            return nil
        }

        func factory(_ body: Range<Int>, allowWrapper: Bool = true) -> [Entry] {
            if let props = template(body) {
                var info = props
                // Search-only factories wrap a literal meta object with a typed
                // adapter; do not infer a site type for arbitrary untyped objects.
                if info["type"] == nil, let key = info["key"],
                   head(key - 4) == 58, field(key - 5) == "meta" {
                    let outer = fields(key - 6)
                    if outer["searchImpl"] != nil, let adapter = factories[text(key - 8)] {
                        for p in metadata where adapter.contains(p) && head(p) == 123 {
                            if children(p).contains(where: { head($0) == 46 }) {
                                info["type"] = fields(p)["type"]
                            }
                        }
                    }
                }
                if let item = entry(info, body: body) { return [item] }
            }
            guard allowWrapper else { return [] }
            for p in body where head(p) == 114 && text(p) == "return" {
                guard head(p + 2) == 40, let adapter = factories[text(p + 1)] else { continue }
                if head(p + 3) == 123, let defaults = template(adapter),
                   let item = entry(fields(p + 3), defaults: defaults) { return [item] }
                if close(p + 2) == p + 4, body.count < 32 {
                    return factory(adapter, allowWrapper: false)
                }
            }
            return []
        }

        /// Only expand a literal list or dictionary mapped into a declared
        /// metadata factory. Runtime account arrays have no static membership.
        func expanded(_ body: Range<Int>) -> [Entry] {
            for i in body where head(i) == 109 && text(i) == "map" && head(i - 1) == 46 {
                let dictionary = head(i - 2) == 41 && text(i - 5) == "entries" && text(i - 7) == "Object"
                let name = text(dictionary ? i - 3 : i - 2)
                guard let source = bindings[name], head(source) == (dictionary ? 123 : 91),
                      head(i + 1) == 40, close(i + 1) > i + 2 else { continue }
                let params = i + 2
                let arrow = head(params) == 40 ? close(params) + 1 : params + 1
                guard head(arrow) == 61, head(arrow + 1) == 62, head(arrow + 3) == 40,
                      let target = factories[text(arrow + 2)], let defaults = template(target),
                      defaults["type"] != nil else { continue }
                return children(source).compactMap { p in
                    if dictionary {
                        guard head(p + 1) == 58 else { return nil }
                        return entry(fields(p + 2), defaults: defaults, dictionaryKey: field(p))
                    }
                    return entry(fields(p), defaults: defaults)
                }
            }
            return []
        }

        func entry(_ props: [String: Int], defaults: [String: Int] = [:],
                   dictionaryKey: String? = nil, body: Range<Int>? = nil) -> Entry? {
            func literal(_ i: Int) -> String? {
                guard [44, 125, 59].contains(head(i + 1)) else { return nil }
                return value(i)
            }
            func string(_ key: String) -> String? {
                guard let p = props[key] else { return nil }
                if let s = literal(p) { return s }
                guard let body, isWord(head(p)) else { return nil }
                let name = text(p)
                if head(p + 1) == 46, text(p + 2) == key,
                   let local = binding(name, before: p, in: body),
                   let field = fields(local)[key] { return literal(field) }
                guard [44, 125].contains(head(p + 1)), let rhs = bindings[name] else { return nil }
                return literal(rhs)
            }
            func flag(_ key: String, _ fallback: Bool = false) -> Bool {
                guard let i = props[key] ?? defaults[key] else { return fallback }
                switch field(i) {
                case "0", "false": return false
                case "1", "true": return true
                case "!": return text(i + 1) == "0"
                default: return fallback
                }
            }
            let identifier = CharacterSet.letters.union(.decimalDigits).union(CharacterSet(charactersIn: "._-"))
            guard let t = props["type"] ?? defaults["type"], [44, 125].contains(head(t + 1)),
                  let type = Int(field(t)), type == 3 || type == 4,
                  let key = dictionaryKey ?? string("key"), !key.isEmpty, key.utf8.count <= 100,
                  key != ".", key != "..", key.unicodeScalars.allSatisfy({ identifier.contains($0) }),
                  let name = string("name")?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !name.isEmpty, name.count <= 120, !name.contains("/"), !name.contains("\\"),
                  name.rangeOfCharacter(from: .controlCharacters) == nil else { return nil }
            return Entry(key: key, name: name, type: type, searchable: flag("searchable", true),
                         isIndexSource: flag("indexs") || flag("isIndexSource"),
                         isHidden: flag("hide") || flag("hidden") || flag("isHidden") || !flag("enable", true))
        }
    }
}
