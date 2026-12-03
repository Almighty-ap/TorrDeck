import Foundation
import Security
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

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

    private func saveGenericData(_ data: Data, service: String, account: String) -> Bool {
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]

        let updateAttrs: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]

        let updateStatus = SecItemUpdate(baseQuery as CFDictionary, updateAttrs as CFDictionary)
        if updateStatus == errSecSuccess {
            return true
        }

        if updateStatus == errSecItemNotFound {
            var addQuery = baseQuery
            addQuery[kSecValueData as String] = data
            addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
            let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
            return addStatus == errSecSuccess
        }

        return false
    }

    private func loadGenericData(service: String, account: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        return data
    }

    private func deleteGenericData(service: String, account: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account
        ]
        let status = SecItemDelete(query as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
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
        deleteGenericData(service: service, account: serverID.uuidString)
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
        deleteGenericData(service: headerSecretsService, account: serverID.uuidString)
    }
}

struct PersistenceService: Sendable {
    private static let savedServersKey = "savedServers"
    private static let savedGlobalDataKey = "savedGlobalData"

    private static var documentsDir: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
    }

    static var customBackgroundURL: URL {
        documentsDir.appendingPathComponent("custom_background.jpg")
    }

    static var customDrawerBackgroundURL: URL {
        documentsDir.appendingPathComponent("custom_drawer_background.jpg")
    }

    static func loadServers(
        defaults: UserDefaults = .standard,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) -> [ServerConfig] {
        guard let data = defaults.data(forKey: savedServersKey),
              var decoded = try? JSONDecoder().decode([ServerConfig].self, from: data) else {
            return []
        }

        var migratedCount = 0
        var sanitizedForDisk = decoded
        var needsDiskScrub = false

        for idx in decoded.indices {
            let serverID = decoded[idx].id
            let legacyPlaintextPassword = decoded[idx].password

            if !legacyPlaintextPassword.isEmpty {
                // 老版本升级无缝迁移：UserDefaults 中若仍存有明文密码，写入 Keychain 成功后立即擦除 UserDefaults 明文
                if credentialStore.savePassword(legacyPlaintextPassword, for: serverID) {
                    sanitizedForDisk[idx].password = ""
                    migratedCount += 1
                    needsDiskScrub = true
                }
            } else if let keychainPassword = credentialStore.loadPassword(for: serverID) {
                decoded[idx].password = keychainPassword
            }

            // 敏感自定义 Header 同样按 serverID 从 Keychain 回填并擦除磁盘明文
            var headerSecrets = credentialStore.loadHeaderSecrets(for: serverID)
            var headerSecretsDirty = false
            for hIdx in decoded[idx].customHeaders.indices {
                let header = decoded[idx].customHeaders[hIdx]
                guard header.isSensitive else { continue }
                if !header.value.isEmpty {
                    headerSecrets[header.id] = header.value
                    headerSecretsDirty = true
                    sanitizedForDisk[idx].customHeaders[hIdx].value = ""
                    needsDiskScrub = true
                } else if let secret = headerSecrets[header.id] {
                    decoded[idx].customHeaders[hIdx].value = secret
                }
            }
            if headerSecretsDirty {
                _ = credentialStore.saveHeaderSecrets(headerSecrets, for: serverID)
            }
        }

        if needsDiskScrub {
            if let scrubbedData = try? JSONEncoder().encode(sanitizedForDisk) {
                defaults.set(scrubbedData, forKey: savedServersKey)
            }
            if migratedCount > 0 {
                let count = migratedCount
                Task { @MainActor in
                    AppLogger.shared.info("Security", "已将 \(count) 台服务器密码从 UserDefaults 无缝迁移至 Keychain")
                }
            }
        }

        return decoded
    }

    static func saveServers(
        _ servers: [ServerConfig],
        defaults: UserDefaults = .standard,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) {
        var sanitizedForDisk = servers
        for idx in servers.indices {
            let srv = servers[idx]
            if srv.password.isEmpty {
                _ = credentialStore.deletePassword(for: srv.id)
                sanitizedForDisk[idx].password = ""
            } else if credentialStore.savePassword(srv.password, for: srv.id) {
                sanitizedForDisk[idx].password = ""
            }

            var headerSecrets: [UUID: String] = [:]
            for header in srv.customHeaders where header.isSensitive && !header.value.isEmpty {
                headerSecrets[header.id] = header.value
            }
            if headerSecrets.isEmpty {
                _ = credentialStore.deleteHeaderSecrets(for: srv.id)
            } else if credentialStore.saveHeaderSecrets(headerSecrets, for: srv.id) {
                for hIdx in sanitizedForDisk[idx].customHeaders.indices where sanitizedForDisk[idx].customHeaders[hIdx].isSensitive {
                    sanitizedForDisk[idx].customHeaders[hIdx].value = ""
                }
            }
        }
        if let data = try? JSONEncoder().encode(sanitizedForDisk) {
            defaults.set(data, forKey: savedServersKey)
        }
    }

    static func deleteServerCredentials(
        for serverID: UUID,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) {
        _ = credentialStore.deletePassword(for: serverID)
        _ = credentialStore.deleteHeaderSecrets(for: serverID)
    }

    static func loadGlobalSettings() -> GlobalSettings {
        guard let data = UserDefaults.standard.data(forKey: savedGlobalDataKey) else {
            return GlobalSettings()
        }
        var settings = (try? JSONDecoder().decode(GlobalSettings.self, from: data)) ?? GlobalSettings()
        // 旧版本默认 0.35 会让主界面透出，升级时迁移到 0.85
        if settings.drawerBackgroundAlpha == 0.35 {
            settings.drawerBackgroundAlpha = 0.85
            saveGlobalSettings(settings)
        }
        return settings
    }

    static func saveGlobalSettings(_ settings: GlobalSettings) {
        if let data = try? JSONEncoder().encode(settings) {
            UserDefaults.standard.set(data, forKey: savedGlobalDataKey)
        }
    }

    // MARK: - Speed History Persistence

    private static let speedHistoryKey = "speedHistoryByServer"

    static func loadSpeedHistory() -> [UUID: [SpeedSample]] {
        guard let data = UserDefaults.standard.data(forKey: speedHistoryKey) else { return [:] }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        guard let raw = try? decoder.decode([String: [SpeedSample]].self, from: data) else { return [:] }
        var result: [UUID: [SpeedSample]] = [:]
        for (key, samples) in raw {
            if let uuid = UUID(uuidString: key) {
                result[uuid] = samples
            }
        }
        return result
    }

    static func saveSpeedHistory(_ history: [UUID: [SpeedSample]]) {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        let raw = Dictionary(uniqueKeysWithValues: history.map { ($0.key.uuidString, $0.value) })
        if let data = try? encoder.encode(raw) {
            UserDefaults.standard.set(data, forKey: speedHistoryKey)
        }
    }

    static func exportBackupData(
        servers: [ServerConfig],
        settings: GlobalSettings,
        includeSecrets: Bool = true
    ) throws -> Data {
        let exportedServers: [ServerConfig] = includeSecrets ? servers : servers.map { srv in
            var copy = srv
            copy.password = ""
            copy.customHeaders = copy.customHeaders.map { header in
                var h = header
                if h.isSensitive { h.value = "" }
                return h
            }
            return copy
        }
        let archive = BackupArchive(
            version: "1.0.0",
            exportedAt: Date(),
            savedServers: exportedServers,
            savedGlobalData: settings
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        return try encoder.encode(archive)
    }

    static func importBackupData(_ data: Data) throws -> BackupArchive {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(BackupArchive.self, from: data)
    }

    #if canImport(UIKit)
    private final class CustomImageCache: @unchecked Sendable {
        static let shared = CustomImageCache()
        private let lock = NSLock()
        private var images: [Bool: UIImage] = [:]

        func get(forDrawer: Bool) -> UIImage? {
            lock.lock()
            defer { lock.unlock() }
            return images[forDrawer]
        }

        func set(_ image: UIImage?, forDrawer: Bool) {
            lock.lock()
            defer { lock.unlock() }
            images[forDrawer] = image
        }
    }

    private static func normalizedImage(_ image: UIImage) -> UIImage {
        guard image.imageOrientation != .up else { return image }
        let format = UIGraphicsImageRendererFormat()
        format.scale = image.scale
        let renderer = UIGraphicsImageRenderer(size: image.size, format: format)
        return renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
    }
    #endif

    static func saveCustomImageData(_ data: Data, forDrawer: Bool) throws {
        let targetURL = forDrawer ? customDrawerBackgroundURL : customBackgroundURL
        #if canImport(UIKit)
        if let rawImage = UIImage(data: data) {
            let normalized = normalizedImage(rawImage)
            if let jpeg = normalized.jpegData(compressionQuality: 0.90) {
                try jpeg.write(to: targetURL, options: .atomic)
                CustomImageCache.shared.set(normalized, forDrawer: forDrawer)
                return
            }
        }
        CustomImageCache.shared.set(nil, forDrawer: forDrawer)
        #endif
        try data.write(to: targetURL, options: .atomic)
    }

    static func removeCustomImage(forDrawer: Bool) {
        let targetURL = forDrawer ? customDrawerBackgroundURL : customBackgroundURL
        try? FileManager.default.removeItem(at: targetURL)
        #if canImport(UIKit)
        CustomImageCache.shared.set(nil, forDrawer: forDrawer)
        #endif
    }

    static func hasCustomImage(forDrawer: Bool) -> Bool {
        let url = forDrawer ? customDrawerBackgroundURL : customBackgroundURL
        return FileManager.default.fileExists(atPath: url.path)
    }

    #if canImport(UIKit)
    static func loadCustomUIImage(forDrawer: Bool) -> UIImage? {
        if let cached = CustomImageCache.shared.get(forDrawer: forDrawer) {
            return cached
        }
        let url = forDrawer ? customDrawerBackgroundURL : customBackgroundURL
        guard FileManager.default.fileExists(atPath: url.path),
              let loaded = UIImage(contentsOfFile: url.path) else { return nil }
        CustomImageCache.shared.set(loaded, forDrawer: forDrawer)
        return loaded
    }
    #endif
}

struct BackupDocument: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }

    var data: Data

    init(data: Data = Data()) {
        self.data = data
    }

    init(configuration: ReadConfiguration) throws {
        self.data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}

struct ExportedTorrentDocument: FileDocument {
    static var readableContentTypes: [UTType] { [UTType(filenameExtension: "torrent") ?? .data] }

    var data: Data

    init(data: Data = Data()) {
        self.data = data
    }

    init(configuration: ReadConfiguration) throws {
        self.data = configuration.file.regularFileContents ?? Data()
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: data)
    }
}
