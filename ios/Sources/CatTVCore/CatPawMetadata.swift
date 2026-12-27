import Foundation

extension CatPawDirectory {
    // Some catalogues keep a public siteUrl default next to the module's metadata.
    // Read only an unambiguous literal origin. Never evaluate the function or scan
    // arbitrary URLs as sites. API hosts and account configuration are not homes.
    static func declaredHomeDefaults(in index: String) -> [(String, String)] {
        let module = #"\bsiteUrl\s*:\s*([A-Za-z0-9_$.?()|]{1,180})(?:,[^{};]{0,200})?\}\s*;?\s*return\s*\{\s*meta\s*:\s*\{\s*key\s*:\s*["']([a-z0-9_]{1,48})["']\s*,\s*name\s*:\s*["'][^'"\r\n]{1,132}["']\s*,\s*type\s*:\s*3\s*[,}]"#
        let literal = #"(?:\b(?:var|let|const)\s+|[,;])\s*([a-zA-Z_$][a-zA-Z0-9_$]{0,39})\s*=\s*(?:"(https?://[a-zA-Z0-9.:-]{3,200}/?)"|'(https?://[a-zA-Z0-9.:-]{3,200}/?)')\s*(?=[,;])"#
        let allowed: Set<CatPawSite> = [.wogg, .guanying, .qwmkv, .jutou, .libvio, .pianku, .woniu4k, .wexfengye4k]
        let identifier = #"^[A-Za-z_$][A-Za-z0-9_$]{0,39}$"#
        guard let modules = try? NSRegularExpression(pattern: module),
              let literals = try? NSRegularExpression(pattern: literal) else { return [] }
        let range = NSRange(index.startIndex..., in: index)
        func field(_ match: NSTextCheckingResult, _ n: Int) -> String? {
            guard let r = Range(match.range(at: n), in: index) else { return nil }
            return String(index[r])
        }
        var bindings = [(String, String)]()
        modules.enumerateMatches(in: index, range: range) { match, _, stop in
            guard let match, var expression = field(match, 1), let key = field(match, 2),
                  let site = CatPawSite(rawValue: key), allowed.contains(site) else { return }
            if let start = expression.firstIndex(of: "(") {
                guard expression.last == ")", expression[..<start].range(of: identifier, options: .regularExpression) != nil else { return }
                expression = String(expression[expression.index(after: start)...].dropLast())
            }
            let operands = expression.components(separatedBy: "||")
            guard let name = operands.last, name.range(of: identifier, options: .regularExpression) != nil else { return }
            for option in operands.dropLast() {
                let parts = option.components(separatedBy: "?.")
                guard parts.count == 3, parts[0].range(of: identifier, options: .regularExpression) != nil,
                      CatPawSite.matching("catpaw:" + parts[1]) == site, parts[2] == "url" else { return }
            }
            bindings.append((key, name))
            if bindings.count == 48 { stop.pointee = true }
        }
        // 花卷 declares the module key and its literal default together, then
        // references both names in cfg?.[key]?.url || root. Read just this
        // form, binding the same key to the adjacent type-3 metadata. No
        // function calls, computed URLs or unrelated configuration are read.
        let pair = #"\b(?:var|let|const)\s+([A-Za-z_$][A-Za-z0-9_$]{0,39})\s*=\s*(?:"huajuan"|'huajuan')\s*,\s*([A-Za-z_$][A-Za-z0-9_$]{0,39})\s*=\s*(?:"https?://[a-zA-Z0-9.:-]{3,200}/?"|'https?://[a-zA-Z0-9.:-]{3,200}/?')\s*(?=[,;])"#
        let usage = #"\bsiteUrl\s*:\s*[A-Za-z_$][A-Za-z0-9_$]{0,39}\(\s*[A-Za-z_$][A-Za-z0-9_$]{0,39}\?\.\[\s*([A-Za-z_$][A-Za-z0-9_$]{0,39})\s*\]\?\.url\s*\|\|\s*([A-Za-z_$][A-Za-z0-9_$]{0,39})\s*\)\s*(?:,\s*classes\s*:\s*[A-Za-z_$][A-Za-z0-9_$]{0,39}\([A-Za-z0-9_$]{0,40}\))?(?:,\s*filters\s*:\s*\{\s*\})?(?:,\s*metaRefreshing\s*:\s*!1)?\s*\}\s*;?\s*return\s*\{\s*meta\s*:\s*\{\s*key\s*:\s*([A-Za-z_$][A-Za-z0-9_$]{0,39})\s*,\s*name\s*:\s*["'][^'"\r\n]{1,132}["']\s*,\s*type\s*:\s*3\s*[,}]"#
        if index.contains("huajuan"), let declarations = try? NSRegularExpression(pattern: pair),
           let reference = try? NSRegularExpression(pattern: usage),
           let match = declarations.firstMatch(in: index, range: range),
           let key = field(match, 1), let root = field(match, 2), key != root {
            let start = NSMaxRange(match.range)
            let remaining = NSMaxRange(range) - start
            if declarations.firstMatch(in: index, range: NSRange(location: start, length: remaining)) == nil,
               let use = reference.firstMatch(in: index, range: NSRange(location: start, length: min(4096, remaining))),
               field(use, 1) == key, field(use, 2) == root, field(use, 3) == key {
                bindings.append(("huajuan", root))
            }
        }
        guard !bindings.isEmpty else { return [] }
        let wanted = Set(bindings.map { $0.1 })
        var values = [String: Set<String>]()
        literals.enumerateMatches(in: index, range: range) { match, _, _ in
            guard let match, let name = field(match, 1), wanted.contains(name),
                  (values[name]?.count ?? 0) < 2, let value = field(match, 2) ?? field(match, 3) else { return }
            values[name, default: []].insert(value)
        }
        return bindings.compactMap { key, name in
            guard let roots = values[name], roots.count == 1, let root = roots.first,
                  let url = HuBanCatalog.home(root), external(url) else { return nil }
            return (key, root)
        }
    }
}
