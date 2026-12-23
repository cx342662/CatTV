import CatTVCore
import CryptoKit
import Foundation
import Security

enum PrivateSettings {
    static func key(_ parts: [String]) -> String {
        let data = (try? JSONEncoder().encode(parts)) ?? Data()
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    private static func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrAccount as String: account,
         kSecAttrService as String: "com.cattv.ios.settings"]
    }

    static func load(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    static func save(_ value: String, for account: String) throws {
        var q = query(account)
        let fields: [String: Any] = [kSecValueData as String: Data(value.utf8),
                                     kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        var status = SecItemUpdate(q as CFDictionary, fields as CFDictionary)
        if status == errSecItemNotFound {
            q.merge(fields) { _, new in new }
            status = SecItemAdd(q as CFDictionary, nil)
        }
        guard status == errSecSuccess else {
            throw SourceError.invalidConfiguration("系统钥匙串不可用，请检查签名或关闭记住密码。")
        }
    }

    static func remove(_ account: String) throws {
        let result = SecItemDelete(query(account) as CFDictionary)
        guard result == errSecSuccess || result == errSecItemNotFound else {
            throw SourceError.invalidConfiguration("无法移除保存的凭据，请检查系统钥匙串权限。")
        }
    }
}

struct EmbyProfile: Codable, Identifiable, Equatable {
    let label: String
    let address: String
    let user: String
    let remember: Bool
    var id: String { PrivateSettings.key([address, user]) }
    var account: String { "emby." + id }
    var display: String { label.isEmpty ? (URL(string: address)?.host ?? "Emby") : label }

    static func make(_ address: String, name: String, user: String, remember: Bool) throws -> Self {
        let root = try FileLibrary.embyAddress(address)
        let username = user.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !username.isEmpty else { throw SourceError.invalidConfiguration("请填写 Emby 用户名。") }
        return Self(label: name.trimmingCharacters(in: .whitespacesAndNewlines),
                    address: root.absoluteString, user: username, remember: remember)
    }

    static func load(_ prefs: UserDefaults = .standard) -> [Self] {
        guard let data = prefs.data(forKey: "CatTV.Emby.profiles") else { return [] }
        return (try? JSONDecoder().decode([Self].self, from: data)) ?? []
    }

    func put(password: String, prefs: UserDefaults = .standard) throws {
        let old = Self.load(prefs)
        if remember { try PrivateSettings.save(password, for: account) }
        else if old.contains(where: { $0.id == id && $0.remember }) { try PrivateSettings.remove(account) }
        let profiles = [self] + old.filter { $0.id != id }
        prefs.set(try JSONEncoder().encode(profiles), forKey: "CatTV.Emby.profiles")
    }

    func delete(prefs: UserDefaults = .standard) throws {
        if remember { try PrivateSettings.remove(account) }
        let profiles = Self.load(prefs).filter { $0.id != id }
        prefs.set(try JSONEncoder().encode(profiles), forKey: "CatTV.Emby.profiles")
    }
}
