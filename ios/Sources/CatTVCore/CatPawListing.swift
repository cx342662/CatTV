import Foundation

extension CatPawDirectory {
    // Only map known module identifiers to existing native actions. Never
    // adopt an arbitrary script's URL, ext, headers or initialization code.
    private static let localModules = [
        "baseset": "csp_PanConfigGuard", "panconfig": "csp_PanConfigGuard",
        "mypan": "csp_MyPanGuard", "fake115share": "csp_FakeAi115ShareGuard",
        "douban": "csp_Douban", "biliys": "csp_BiliYsGuard",
        "huya": "csp_LiveAiHuyaGuard", "douyu": "csp_LiveAiDouyuGuard",
        "push": "csp_Push"
    ]

    func orderedSites(including native: [[String: Any]]) -> [[String: Any]] {
        guard let manifest, !manifest.isEmpty else { return native }
        var result = [[String: Any]]()
        var used = Set<String>()
        var declarations = Set<String>()
        let byKey = Dictionary(native.compactMap { row -> (String, [String: Any])? in
            guard let key = row["key"] as? String else { return nil }
            return (key, row)
        }, uniquingKeysWith: { first, _ in first })

        func append(_ row: [String: Any]) {
            guard let key = row["key"] as? String, used.insert(key).inserted else { return }
            result.append(row)
        }

        for entry in manifest {
            guard declarations.insert(entry.key).inserted else { continue }
            let module = entry.key.lowercased()
            let kind = CatPawSite.matching("catpaw:" + module)
            let identifier = module == "baseset" ? "panconfig" : (kind?.rawValue ?? (Self.localModules[module] == nil ? entry.key : module))
            let key = "catpaw." + identifier
            var row: [String: Any]
            if Self.localModules[module] == nil, kind == nil,
               let endpoint = feedBindings?[module], let host = endpoint.host?.lowercased(),
               let verified = byKey["catpaw.feed." + host], verified["api"] as? String == endpoint.absoluteString {
                row = verified
            } else if let existing = byKey[key] {
                row = existing
            } else if let action = Self.localModules[module] {
                row = ["key": key, "type": 3, "api": action, "searchable": module == "biliys" ? 1 : 0]
            } else {
                // This identifies a module for an explicit endpoint binding.
                // It is deliberately not an HTTP URL or an executable script.
                row = ["key": key, "type": 3, "api": "catpaw:" + identifier, "searchable": 1]
            }
            // A native adapter is not a site identity. A subscription can
            // register multiple distinct aliases for the same adapter. Keep
            // the first saved key stable and give later aliases their own
            // selection/history key, without cloning drive actions.
            if let previous = row["key"] as? String, used.contains(previous), Self.localModules[module] == nil {
                row["key"] = "catpaw.module." + entry.key
                if (row["api"] as? String)?.hasPrefix("catpaw:") == true {
                    row["api"] = "catpaw:" + entry.key
                }
            }
            row["name"] = entry.name
            row["catpawDeclared"] = true
            if entry.isIndexSource { row["indexs"] = 1 }
            if entry.isHidden { row["hide"] = 1 }
            if !entry.searchable { row["searchable"] = 0 }
            append(row)
        }
        // Preserve working, stable keys from older directories and verified
        // feeds, including modules whose registration is generated at runtime.
        for row in native { append(row) }
        return result
    }
}

public extension SourceSite {
    var isCatPawModule: Bool {
        guard type == 3, isCatPawDeclared, api.hasPrefix("catpaw:") else { return false }
        let id = api.dropFirst(7)
        let allowed = CharacterSet.letters.union(.decimalDigits).union(CharacterSet(charactersIn: "._-"))
        return (1...100).contains(id.utf8.count) && id != "." && id != ".." &&
            id.unicodeScalars.allSatisfy { allowed.contains($0) }
    }

    var isFocusedSource: Bool {
        isCatPawDeclared || isCatPawCatalog || isCatPawCandidate || isPythonSource ||
            publicCSPHome != nil || drivePanel != nil || isDouban
    }

    var canFindEpisodes: Bool {
        drivePanel == nil && !isIndexSource && !isDouban && !isWidgetFeed && permitsSearch &&
            (canLoadCatalog || platform == .series)
    }
}
