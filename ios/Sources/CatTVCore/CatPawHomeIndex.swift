import Foundation

/// A snapshot of the picker, independent of search eligibility and playback.
/// Visibility (including a currently selected hidden site) is handled by the caller.
public struct CatPawHomeIndex: Sendable {
    public let homes: [SourceSite]
    public let modules: [SourceSite]
    private let terms: [String: [String]]

    public init(sites: [SourceSite]) {
        let sections = Self.split(sites)
        homes = sections.homes
        modules = sections.modules
        var terms = [String: [String]]()
        for site in sites { terms[site.key] = Self.searchTerms(for: site) }
        self.terms = terms
    }

    public static func split(_ sites: [SourceSite]) -> (homes: [SourceSite], modules: [SourceSite]) {
        // A manifest may also have native fallback feeds appended to it. Keep
        // their stable keys available without inflating the registered count.
        let declared = sites.contains(where: \.isCatPawDeclared)
        var homes = [SourceSite]()
        var modules = [SourceSite]()
        for site in sites {
            let home = declared ? site.isCatPawDeclared : (site.isFocusedSource && !site.isPythonSource)
            if home { homes.append(site) } else { modules.append(site) }
        }
        return (homes, modules)
    }

    public func matches(_ site: SourceSite, query: String) -> Bool {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return true }
        let needle = Self.normalized(text)
        guard !needle.isEmpty else { return site.name.contains(text) }
        return terms[site.key]?.contains { $0.contains(needle) } == true
    }

    private static func normalized(_ text: String) -> String {
        text.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive],
                     locale: Locale(identifier: "en_US_POSIX")).filter { $0.isLetter || $0.isNumber }
    }

    private static func searchTerms(for site: SourceSite) -> [String] {
        var terms = [normalized(site.name)]
        // Keys may be URLs. Never index URL credentials, paths, query strings,
        // headers or initialization arguments.
        if site.key.allSatisfy({ $0.isLetter || $0.isNumber || "._-".contains($0) }) {
            terms.append(normalized(site.key))
        }
        if let url = URL(string: site.api), ["https", "http"].contains(url.scheme?.lowercased() ?? ""),
           let host = url.host {
            terms.append(normalized(host))
        }

        // Transliterate each Chinese phrase together for contextual readings.
        // Preserve literal Latin letters and numbers in initials (e.g. "wo4k").
        var full = ""
        var initials = ""
        var phrase = ""
        func flush() {
            guard !phrase.isEmpty else { return }
            let latin = phrase.applyingTransform(.mandarinToLatin, reverse: false) ?? phrase
            full += normalized(latin)
            for part in latin.split(whereSeparator: { !$0.isLetter }) {
                initials += normalized(String(part.prefix(1)))
            }
            phrase = ""
        }
        for character in site.name.prefix(256) {
            if character.unicodeScalars.first?.properties.isIdeographic == true {
                phrase.append(character)
            } else {
                flush()
                full.append(character)
                initials.append(character)
            }
        }
        flush()
        terms.append(normalized(full))
        terms.append(normalized(initials))
        return terms
    }
}
