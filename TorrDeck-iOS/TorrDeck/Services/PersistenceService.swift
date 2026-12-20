import CommonCrypto
import CryptoKit
import Foundation
import os
import Security
import SwiftUI
import UniformTypeIdentifiers
#if canImport(UIKit)
import UIKit
#endif

enum BackupCryptoError: LocalizedError, Sendable, Equatable {
    case emptyPassphrase
    case passphraseRequired
    case unsupportedFormat
    case decryptionFailed
    case keyDerivationFailed

    var errorDescription: String? {
        switch self {
        case .emptyPassphrase:
            return "加密备份密码不能为空"
        case .passphraseRequired:
            return "该备份文件已加密，请输入备份密码"
        case .unsupportedFormat:
            return "不支持的加密备份版本或算法参数"
        case .decryptionFailed:
            return "备份密码错误或文件已损坏"
        case .keyDerivationFailed:
            return "备份密钥派生失败"
        }
    }
}

struct EncryptedBackupEnvelope: Codable, Sendable {
    static let formatID = "torrdeck-encrypted-backup"
    static let currentVersion = 1
    static let kdfName = "PBKDF2-HMAC-SHA256"
    static let defaultIterations = 200_000

    var format: String
    var version: Int
    var kdf: String
    var iterations: Int
    var salt: String
    var nonce: String
    var ciphertext: String
    var tag: String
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

    static func loadServerMetadataOnly(defaults: UserDefaults = .standard) -> [ServerConfig] {
        guard let data = defaults.data(forKey: savedServersKey),
              let decoded = try? JSONDecoder().decode([ServerConfig].self, from: data) else {
            return []
        }
        return decoded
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
            let serverName = decoded[idx].name
            let legacyPlaintextPassword = decoded[idx].password

            if !legacyPlaintextPassword.isEmpty {
                // 老版本升级无缝迁移：UserDefaults 中若仍存有明文密码，写入 Keychain 成功后才擦除 UserDefaults 明文
                if credentialStore.savePassword(legacyPlaintextPassword, for: serverID) {
                    sanitizedForDisk[idx].password = ""
                    migratedCount += 1
                    needsDiskScrub = true
                } else {
                    Task { @MainActor in
                        AppLogger.shared.error("Security", "迁移服务器「\(serverName)」密码至 Keychain 失败，暂保留原配置以防丢失")
                    }
                }
            } else if let keychainPassword = credentialStore.loadPassword(for: serverID) {
                decoded[idx].password = keychainPassword
            }

            // 敏感自定义 Header 同样按 serverID 从 Keychain 回填，且仅在 Keychain 确认写入成功后才擦除磁盘明文
            var headerSecrets = credentialStore.loadHeaderSecrets(for: serverID)
            var headerSecretsDirty = false
            var pendingScrubHeaderIndices: [Int] = []
            for hIdx in decoded[idx].customHeaders.indices {
                let header = decoded[idx].customHeaders[hIdx]
                guard header.isSensitive else { continue }
                if !header.value.isEmpty {
                    headerSecrets[header.id] = header.value
                    headerSecretsDirty = true
                    pendingScrubHeaderIndices.append(hIdx)
                } else if let secret = headerSecrets[header.id] {
                    decoded[idx].customHeaders[hIdx].value = secret
                }
            }
            if headerSecretsDirty {
                if credentialStore.saveHeaderSecrets(headerSecrets, for: serverID) {
                    for hIdx in pendingScrubHeaderIndices {
                        sanitizedForDisk[idx].customHeaders[hIdx].value = ""
                    }
                    needsDiskScrub = true
                } else {
                    Task { @MainActor in
                        AppLogger.shared.error("Security", "迁移服务器「\(serverName)」敏感请求头至 Keychain 失败，暂保留原配置以防丢失")
                    }
                }
            }
        }

        if needsDiskScrub {
            if let scrubbedData = try? JSONEncoder().encode(sanitizedForDisk) {
                defaults.set(scrubbedData, forKey: savedServersKey)
                if defaults == .standard {
                    let protectedIDs = Set(decoded.filter { !$0.password.isEmpty }.map(\.id))
                    WidgetDataStore.saveSharedServersMetadata(scrubbedData, passwordProtectedServerIDs: protectedIDs)
                }
            }
            if migratedCount > 0 {
                let count = migratedCount
                Task { @MainActor in
                    AppLogger.shared.info("Security", "已将 \(count) 台服务器密码从 UserDefaults 无缝迁移至 Keychain")
                }
            }
        } else if defaults == .standard {
            // Ensure widget extension always has sanitized metadata mirrored even for existing installs
            var safeForWidget = decoded
            for idx in safeForWidget.indices {
                safeForWidget[idx].password = ""
                for hIdx in safeForWidget[idx].customHeaders.indices where safeForWidget[idx].customHeaders[hIdx].isSensitive {
                    safeForWidget[idx].customHeaders[hIdx].value = ""
                }
            }
            if let mirrored = try? JSONEncoder().encode(safeForWidget) {
                let protectedIDs = Set(decoded.filter { !$0.password.isEmpty }.map(\.id))
                WidgetDataStore.saveSharedServersMetadata(mirrored, passwordProtectedServerIDs: protectedIDs)
            }
        }

        return decoded
    }

    static func mirrorWidgetMetadata(servers: [ServerConfig], accentHex: String? = nil) {
        var safeForWidget = servers
        for idx in safeForWidget.indices {
            safeForWidget[idx].password = ""
            for hIdx in safeForWidget[idx].customHeaders.indices where safeForWidget[idx].customHeaders[hIdx].isSensitive {
                safeForWidget[idx].customHeaders[hIdx].value = ""
            }
        }
        if let mirrored = try? JSONEncoder().encode(safeForWidget) {
            let protectedIDs = Set(servers.filter { !$0.password.isEmpty }.map(\.id))
            WidgetDataStore.saveSharedServersMetadata(mirrored, passwordProtectedServerIDs: protectedIDs)
        }
        if let accentHex, !accentHex.isEmpty {
            WidgetDataStore.saveSharedAccentHex(accentHex)
        }
    }

    static func saveServersOrThrow(
        _ servers: [ServerConfig],
        defaults: UserDefaults = .standard,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) throws {
        var sanitizedForDisk = servers
        for idx in servers.indices {
            let srv = servers[idx]
            // Always strip secrets before persisting to UserDefaults; NEVER write plaintext to disk.
            sanitizedForDisk[idx].password = ""
            for hIdx in sanitizedForDisk[idx].customHeaders.indices where sanitizedForDisk[idx].customHeaders[hIdx].isSensitive {
                sanitizedForDisk[idx].customHeaders[hIdx].value = ""
            }

            if srv.password.isEmpty {
                _ = credentialStore.deletePassword(for: srv.id)
            } else if !credentialStore.savePassword(srv.password, for: srv.id) {
                throw CredentialStorageError.keychainWriteFailed(serverName: srv.name, kind: "密码")
            }

            var headerSecrets: [UUID: String] = [:]
            for header in srv.customHeaders where header.isSensitive && !header.value.isEmpty {
                headerSecrets[header.id] = header.value
            }
            if headerSecrets.isEmpty {
                _ = credentialStore.deleteHeaderSecrets(for: srv.id)
            } else if !credentialStore.saveHeaderSecrets(headerSecrets, for: srv.id) {
                throw CredentialStorageError.keychainWriteFailed(serverName: srv.name, kind: "敏感请求头")
            }
        }

        let data = try JSONEncoder().encode(sanitizedForDisk)
        defaults.set(data, forKey: savedServersKey)
        if defaults == .standard {
            let protectedIDs = Set(servers.filter { !$0.password.isEmpty }.map(\.id))
            WidgetDataStore.saveSharedServersMetadata(data, passwordProtectedServerIDs: protectedIDs)
        }
    }

    @discardableResult
    static func saveServers(
        _ servers: [ServerConfig],
        defaults: UserDefaults = .standard,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) -> Bool {
        do {
            try saveServersOrThrow(servers, defaults: defaults, credentialStore: credentialStore)
            return true
        } catch {
            let msg = error.localizedDescription
            Task { @MainActor in
                AppLogger.shared.error("Security", msg)
            }
            return false
        }
    }

    static func deleteServerCredentials(
        for serverID: UUID,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) {
        _ = credentialStore.deletePassword(for: serverID)
        _ = credentialStore.deleteHeaderSecrets(for: serverID)
    }

    static func loadGlobalSettings(defaults: UserDefaults = .standard) -> GlobalSettings {
        guard let data = defaults.data(forKey: savedGlobalDataKey) else {
            return GlobalSettings()
        }
        var settings = (try? JSONDecoder().decode(GlobalSettings.self, from: data)) ?? GlobalSettings()
        // 旧版本默认 0.35 会让主界面透出，升级时迁移到 0.85
        if settings.drawerBackgroundAlpha == 0.35 {
            settings.drawerBackgroundAlpha = 0.85
            saveGlobalSettings(settings, defaults: defaults)
        }
        return settings
    }

    static func saveGlobalSettings(_ settings: GlobalSettings, defaults: UserDefaults = .standard) {
        if let data = try? JSONEncoder().encode(settings) {
            defaults.set(data, forKey: savedGlobalDataKey)
        }
        if defaults == .standard {
            WidgetDataStore.saveSharedAccentHex(settings.themeAccentHex)
        }
    }

    // MARK: - Speed History Persistence

    private static let speedHistoryKey = "speedHistoryByServer"
    private static let speedHistoryQueue = DispatchQueue(label: "com.torrdeck.persistence.speedHistory", qos: .utility)
    private static let speedHistorySaveGeneration = OSAllocatedUnfairLock(initialState: UInt64(0))

    static func loadSpeedHistory(defaults: UserDefaults = .standard) -> [UUID: [SpeedSample]] {
        guard let data = defaults.data(forKey: speedHistoryKey) else { return [:] }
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

    private static func encodeSpeedHistory(_ history: [UUID: [SpeedSample]]) -> Data? {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        let raw = Dictionary(uniqueKeysWithValues: history.map { ($0.key.uuidString, $0.value) })
        return try? encoder.encode(raw)
    }

    /// 持久化速度历史。生产环境默认在后台串行队列完成 JSON 编码与写盘并按世代号合并高频调用，
    /// 避免在 `@MainActor` 主线程同步编码；传入自定义 `UserDefaults` 或 `synchronously: true` 时同步落盘以兼容测试与退后台刷盘。
    static func saveSpeedHistory(
        _ history: [UUID: [SpeedSample]],
        defaults: UserDefaults = .standard,
        synchronously: Bool = false
    ) {
        if defaults != .standard {
            if let data = encodeSpeedHistory(history) {
                defaults.set(data, forKey: speedHistoryKey)
            }
            return
        }
        let generation = speedHistorySaveGeneration.withLock { gen -> UInt64 in
            gen &+= 1
            return gen
        }
        if synchronously {
            speedHistoryQueue.sync {
                if let data = encodeSpeedHistory(history) {
                    UserDefaults.standard.set(data, forKey: speedHistoryKey)
                }
            }
            return
        }
        speedHistoryQueue.async {
            let latest = speedHistorySaveGeneration.withLock { $0 }
            guard generation == latest else { return }
            if let data = encodeSpeedHistory(history) {
                UserDefaults.standard.set(data, forKey: speedHistoryKey)
            }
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

    static func exportEncryptedBackupData(
        servers: [ServerConfig],
        settings: GlobalSettings,
        passphrase: String,
        iterations: Int = EncryptedBackupEnvelope.defaultIterations
    ) throws -> Data {
        guard !passphrase.isEmpty else {
            throw BackupCryptoError.emptyPassphrase
        }
        let plaintext = try exportBackupData(
            servers: servers,
            settings: settings,
            includeSecrets: true
        )
        let salt = try randomBytes(count: 16)
        let nonceBytes = try randomBytes(count: 12)
        let key = try deriveBackupKey(passphrase: passphrase, salt: salt, iterations: iterations)
        let nonce = try AES.GCM.Nonce(data: nonceBytes)
        let sealed = try AES.GCM.seal(plaintext, using: key, nonce: nonce)

        let envelope = EncryptedBackupEnvelope(
            format: EncryptedBackupEnvelope.formatID,
            version: EncryptedBackupEnvelope.currentVersion,
            kdf: EncryptedBackupEnvelope.kdfName,
            iterations: iterations,
            salt: salt.base64EncodedString(),
            nonce: nonceBytes.base64EncodedString(),
            ciphertext: sealed.ciphertext.base64EncodedString(),
            tag: sealed.tag.base64EncodedString()
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        return try encoder.encode(envelope)
    }

    static func isEncryptedBackup(_ data: Data) -> Bool {
        guard let envelope = try? JSONDecoder().decode(EncryptedBackupEnvelope.self, from: data) else {
            return false
        }
        return envelope.format == EncryptedBackupEnvelope.formatID
    }

    static func importBackupData(_ data: Data, passphrase: String? = nil) throws -> BackupArchive {
        if isEncryptedBackup(data) {
            guard let passphrase, !passphrase.isEmpty else {
                throw BackupCryptoError.passphraseRequired
            }
            guard let envelope = try? JSONDecoder().decode(EncryptedBackupEnvelope.self, from: data),
                  envelope.version == EncryptedBackupEnvelope.currentVersion,
                  envelope.kdf == EncryptedBackupEnvelope.kdfName,
                  (10_000...2_000_000).contains(envelope.iterations) else {
                throw BackupCryptoError.unsupportedFormat
            }
            guard let salt = Data(base64Encoded: envelope.salt),
                  let nonceBytes = Data(base64Encoded: envelope.nonce),
                  let ciphertext = Data(base64Encoded: envelope.ciphertext),
                  let tag = Data(base64Encoded: envelope.tag),
                  nonceBytes.count == 12,
                  tag.count == 16 else {
                throw BackupCryptoError.decryptionFailed
            }
            let key = try deriveBackupKey(passphrase: passphrase, salt: salt, iterations: envelope.iterations)
            let plaintext: Data
            do {
                let nonce = try AES.GCM.Nonce(data: nonceBytes)
                let box = try AES.GCM.SealedBox(nonce: nonce, ciphertext: ciphertext, tag: tag)
                plaintext = try AES.GCM.open(box, using: key)
            } catch {
                throw BackupCryptoError.decryptionFailed
            }
            let decoder = JSONDecoder()
            decoder.dateDecodingStrategy = .iso8601
            return try decoder.decode(BackupArchive.self, from: plaintext)
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        return try decoder.decode(BackupArchive.self, from: data)
    }

    private static func randomBytes(count: Int) throws -> Data {
        var bytes = [UInt8](repeating: 0, count: count)
        let status = SecRandomCopyBytes(kSecRandomDefault, count, &bytes)
        guard status == errSecSuccess else {
            throw BackupCryptoError.keyDerivationFailed
        }
        return Data(bytes)
    }

    private static func deriveBackupKey(passphrase: String, salt: Data, iterations: Int) throws -> SymmetricKey {
        let passwordData = Data(passphrase.utf8)
        var derived = [UInt8](repeating: 0, count: 32)
        let status: Int32 = passwordData.withUnsafeBytes { passRaw in
            salt.withUnsafeBytes { saltRaw in
                let passPtr = passRaw.bindMemory(to: Int8.self).baseAddress
                let saltPtr = saltRaw.bindMemory(to: UInt8.self).baseAddress
                return CCKeyDerivationPBKDF(
                    CCPBKDFAlgorithm(kCCPBKDF2),
                    passPtr,
                    passwordData.count,
                    saltPtr,
                    salt.count,
                    CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                    UInt32(iterations),
                    &derived,
                    derived.count
                )
            }
        }
        guard status == CCCryptorStatus(kCCSuccess) else {
            throw BackupCryptoError.keyDerivationFailed
        }
        return SymmetricKey(data: derived)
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
