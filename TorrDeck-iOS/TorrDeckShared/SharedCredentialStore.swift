import Foundation
import Security

enum CredentialStorageError: LocalizedError, Sendable {
    case keychainWriteFailed(serverName: String, kind: String)

    var errorDescription: String? {
        switch self {
        case .keychainWriteFailed(let serverName, let kind):
            return "系统钥匙串写入失败（\(serverName) - \(kind)），凭证未保存，请解锁设备或检查签名权限"
        }
    }
}

protocol ServerCredentialStoring: Sendable {
    @discardableResult
    func savePassword(_ password: String, for serverID: UUID) -> Bool
    func loadPassword(for serverID: UUID) -> String?
    @discardableResult
    func deletePassword(for serverID: UUID) -> Bool

    @discardableResult
    func saveHeaderSecrets(_ secrets: [UUID: String], for serverID: UUID) -> Bool
    func loadHeaderSecrets(for serverID: UUID) -> [UUID: String]
    @discardableResult
    func deleteHeaderSecrets(for serverID: UUID) -> Bool
}

struct KeychainCredentialStore: ServerCredentialStoring {
    static let shared = KeychainCredentialStore()
    var service: String = "io.github.almightymutsum1.torrdeck.server-credentials"
    var headerSecretsService: String = "io.github.almightymutsum1.torrdeck.server-header-secrets"

    /// On iOS, any App Group declared in `com.apple.security.application-groups` is automatically
    /// a valid Keychain access group (`kSecAttrAccessGroup`), allowing the Widget Extension to
    /// read credentials securely without modifying entitlements or breaking AltStore/SideStore resigning.
    private var sharedAccessGroup: String? {
        WidgetDataStore.resolvedSharedContainer()?.groupID
    }

    private func saveGenericData(_ data: Data, service: String, account: String) -> Bool {
        if let group = sharedAccessGroup {
            let status = upsertGenericData(data, service: service, account: account, accessGroup: group)
            if status == errSecSuccess {
                // Remove only legacy items in OTHER access groups; omitting kSecAttrAccessGroup
                // in SecItemDelete would match all accessible groups and wipe the item just saved.
                deleteLegacyDuplicates(service: service, account: account, excludingAccessGroup: group)
                return true
            }
            // Only fall back to default access group when running unsigned/simulator without entitlements
            if status != errSecMissingEntitlement {
                return false
            }
        }
        return upsertGenericData(data, service: service, account: account, accessGroup: nil) == errSecSuccess
    }

    private func upsertGenericData(_ data: Data, service: String, account: String, accessGroup: String?) -> OSStatus {
        var baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        if let accessGroup {
            baseQuery[kSecAttrAccessGroup as String] = accessGroup
        }

        let updateAttrs: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]

        let updateStatus = SecItemUpdate(baseQuery as CFDictionary, updateAttrs as CFDictionary)
        if updateStatus == errSecSuccess {
            return errSecSuccess
        }

        if updateStatus == errSecItemNotFound {
            var addQuery = baseQuery
            addQuery[kSecValueData as String] = data
            addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            return SecItemAdd(addQuery as CFDictionary, nil)
        }

        return updateStatus
    }

    private func loadGenericData(service: String, account: String) -> Data? {
        if let group = sharedAccessGroup {
            if let sharedData = fetchGenericData(service: service, account: account, accessGroup: group) {
                return sharedData
            }
            // Seamless read-migration for existing users whose items were written without accessGroup
            if let legacyData = fetchGenericData(service: service, account: account, accessGroup: nil) {
                if upsertGenericData(legacyData, service: service, account: account, accessGroup: group) == errSecSuccess {
                    deleteLegacyDuplicates(service: service, account: account, excludingAccessGroup: group)
                }
                return legacyData
            }
            return nil
        }
        return fetchGenericData(service: service, account: account, accessGroup: nil)
    }

    private func fetchGenericData(service: String, account: String, accessGroup: String?) -> Data? {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        if let accessGroup {
            query[kSecAttrAccessGroup as String] = accessGroup
        }
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        return data
    }

    private func deleteGenericData(service: String, account: String, accessGroup: String?) -> Bool {
        var query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        if let accessGroup {
            query[kSecAttrAccessGroup as String] = accessGroup
        }
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound || status == errSecMissingEntitlement
    }

    private func deleteLegacyDuplicates(service: String, account: String, excludingAccessGroup group: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnAttributes as String: true,
            kSecMatchLimit as String: kSecMatchLimitAll
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess,
              let items = result as? [[String: Any]] else {
            return
        }
        for item in items {
            if let itemGroup = item[kSecAttrAccessGroup as String] as? String,
               itemGroup != group,
               !itemGroup.hasSuffix(".\(group)") {
                _ = deleteGenericData(service: service, account: account, accessGroup: itemGroup)
            }
        }
    }

    private func deleteAllGenericData(service: String, account: String) -> Bool {
        var ok = true
        if let group = sharedAccessGroup {
            ok = deleteGenericData(service: service, account: account, accessGroup: group) && ok
        }
        ok = deleteGenericData(service: service, account: account, accessGroup: nil) && ok
        return ok
    }

    @discardableResult
    func savePassword(_ password: String, for serverID: UUID) -> Bool {
        let account = serverID.uuidString
        guard !password.isEmpty else {
            return deletePassword(for: serverID)
        }
        guard let passwordData = password.data(using: .utf8) else { return false }
        return saveGenericData(passwordData, service: service, account: account)
    }

    func loadPassword(for serverID: UUID) -> String? {
        guard let data = loadGenericData(service: service, account: serverID.uuidString) else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    func deletePassword(for serverID: UUID) -> Bool {
        deleteAllGenericData(service: service, account: serverID.uuidString)
    }

    @discardableResult
    func saveHeaderSecrets(_ secrets: [UUID: String], for serverID: UUID) -> Bool {
        let filtered = secrets.filter { !$0.value.isEmpty }
        guard !filtered.isEmpty else {
            return deleteHeaderSecrets(for: serverID)
        }
        let rawMap = Dictionary(uniqueKeysWithValues: filtered.map { ($0.key.uuidString, $0.value) })
        guard let data = try? JSONEncoder().encode(rawMap) else { return false }
        return saveGenericData(data, service: headerSecretsService, account: serverID.uuidString)
    }

    func loadHeaderSecrets(for serverID: UUID) -> [UUID: String] {
        guard let data = loadGenericData(service: headerSecretsService, account: serverID.uuidString),
              let rawMap = try? JSONDecoder().decode([String: String].self, from: data) else {
            return [:]
        }
        var result: [UUID: String] = [:]
        for (k, v) in rawMap {
            if let uuid = UUID(uuidString: k), !v.isEmpty {
                result[uuid] = v
            }
        }
        return result
    }

    @discardableResult
    func deleteHeaderSecrets(for serverID: UUID) -> Bool {
        deleteAllGenericData(service: headerSecretsService, account: serverID.uuidString)
    }
}
