import CatTVCore
import CryptoKit
import Foundation

struct PythonReview: Error, Identifiable, Sendable {
    let id = UUID()
    let title: String
    let source: String
    let generation: UUID
    let domains: [String]

    init(name: String, source: String, generation: UUID) {
        self.title = name.isEmpty ? "本地 PY" : String(name.prefix(120))
        self.source = source
        self.generation = generation
        let text = source as NSString
        let pattern = #"(?i)https://([a-z0-9.-]{3,253})(?=[/?#'"\s]|$)"#
        var found: [String] = []
        if let regex = try? NSRegularExpression(pattern: pattern) {
            regex.enumerateMatches(in: source, range: NSRange(location: 0, length: text.length)) { match, _, stop in
                guard let match else { return }
                let host = text.substring(with: match.range(at: 1)).lowercased()
                if LocalPythonStorage.valid(host), !found.contains(host) { found.append(host) }
                if found.count == 16 { stop.pointee = true }
            }
        }
        self.domains = found
    }
}

struct LocalPythonStorage: Codable, Sendable {
    let source: String
    let domains: [String]

    static func valid(_ host: String) -> Bool {
        guard host.utf8.count <= 253, host.contains("."), !host.hasSuffix(".local"),
              !host.hasSuffix(".localhost"), !host.hasSuffix(".internal"),
              !host.hasSuffix(".arpa"), !host.hasSuffix(".lan"),
              let last = host.split(separator: ".").last, last.count >= 2,
              last.allSatisfy({ $0.isASCII && $0.isLetter }) else { return false }
        return host.split(separator: ".", omittingEmptySubsequences: false).allSatisfy { label in
            (1...63).contains(label.count) && !label.hasPrefix("-") && !label.hasSuffix("-") &&
            label.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || $0 == "-") }
        }
    }

    static var folder: URL {
        URL.applicationSupportDirectory.appendingPathComponent("CatTV/LocalPython", isDirectory: true)
    }

    private static func file(_ id: UUID) -> URL {
        folder.appendingPathComponent(id.uuidString).appendingPathExtension("json")
    }

    private static func digest(_ bytes: Data) -> String {
        SHA256.hash(data: bytes).map { String(format: "%02x", $0) }.joined()
    }

    static func store(_ review: PythonReview, approved: Set<String>) throws -> LocalPythonReference {
        guard approved.isSubset(of: Set(review.domains)), review.source.utf8.count <= ConfigurationImport.pythonFileLimit else {
            throw SourceError.invalidConfiguration("本地 PY 与确认内容不一致。")
        }
        let item = Self(source: review.source, domains: approved.sorted())
        let data = try JSONEncoder().encode(item)
        var directory = folder
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var attributes = URLResourceValues()
        attributes.isExcludedFromBackup = true
        try directory.setResourceValues(attributes)
        let id = review.id
        try data.write(to: file(id), options: [.atomic, .completeFileProtection])
        return LocalPythonReference(id: id, digest: digest(data))
    }

    static func load(_ reference: LocalPythonReference) throws -> Self {
        let url = file(reference.id)
        guard let info = try? url.resourceValues(forKeys: [.fileSizeKey, .isSymbolicLinkKey]),
              info.isSymbolicLink == false, let size = info.fileSize, size <= 13 * 1024 * 1024,
              let data = try? Data(contentsOf: url), digest(data) == reference.digest,
              let stored = try? JSONDecoder().decode(Self.self, from: data),
              stored.source.utf8.count <= ConfigurationImport.pythonFileLimit,
              stored.domains.count <= 16, stored.domains.allSatisfy(valid) else {
            throw SourceError.invalidConfiguration("本地 PY 文件不可用或已变更，请解锁手机后重试或重新导入。")
        }
        return stored
    }

    static func remove(_ reference: LocalPythonReference) {
        try? FileManager.default.removeItem(at: file(reference.id))
    }
}
