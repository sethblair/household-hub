import Foundation
import Security

/// The key this Mac got when it was paired, kept in the login keychain.
enum KeyStore {
    private static let base: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "app.householdhub.mac", kSecAttrAccount: "hub"]

    static func load() -> String? {
        var out: CFTypeRef?
        let q = base.merging([kSecReturnData: true, kSecMatchLimit: kSecMatchLimitOne]) { $1 }
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data else { return nil }
        return String(data: d, encoding: .utf8)
    }

    static func save(_ token: String) throws {
        delete()
        let q = base.merging([kSecValueData: Data(token.utf8)]) { $1 }
        guard SecItemAdd(q as CFDictionary, nil) == errSecSuccess else { throw Problem("The keychain did not accept the key.") }
    }

    static func delete() { SecItemDelete(base as CFDictionary) }
}
