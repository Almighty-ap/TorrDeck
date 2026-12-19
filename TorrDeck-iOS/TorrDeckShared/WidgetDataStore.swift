import Foundation
import Security

struct ProvisioningProfileInfo: Sendable, Equatable {
    var appGroups: [String] = []
    var keychainAccessGroups: [String] = []
    var teamIdentifier: String? = nil
    var applicationIdentifier: String? = nil

    static func parse(from rawData: Data) -> ProvisioningProfileInfo? {
        let startMarker = Data("<plist".utf8)
        let endMarker = Data("</plist>".utf8)
        guard let start = rawData.range(of: startMarker)?.lowerBound,
              let end = rawData.range(of: endMarker, options: .backwards)?.upperBound,
              start < end else {
            return nil
        }

        let plistData = Data(rawData[start..<end])
        guard let root = try? PropertyListSerialization.propertyList(
            from: plistData,
            options: [],
            format: nil
        ) as? [String: Any] else {
            return nil
        }

        let entitlements = root["Entitlements"] as? [String: Any]
        let appGroups = (entitlements?["com.apple.security.application-groups"] as? [String] ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        let keychainGroups = (entitlements?["keychain-access-groups"] as? [String] ?? [])
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        let appID = (entitlements?["application-identifier"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)

        var teamID = (root["TeamIdentifier"] as? [String])?
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
        if teamID == nil {
            teamID = (entitlements?["com.apple.developer.team-identifier"] as? String)?
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if (teamID == nil || teamID?.isEmpty == true),
           let appID,
           let dot = appID.firstIndex(of: "."),
           dot > appID.startIndex {
            let prefix = String(appID[..<dot])
            if !prefix.isEmpty && !prefix.contains("*") {
                teamID = prefix
            }
        }

        return ProvisioningProfileInfo(
            appGroups: appGroups,
            keychainAccessGroups: keychainGroups,
            teamIdentifier: teamID?.isEmpty == true ? nil : teamID,
            applicationIdentifier: appID?.isEmpty == true ? nil : appID
        )
    }

    static func loadCurrent(bundle: Bundle = .main) -> ProvisioningProfileInfo? {
        if let url = bundle.url(forResource: "embedded", withExtension: "mobileprovision"),
           let data = try? Data(contentsOf: url),
           let parsed = parse(from: data) {
            return parsed
        }
        // Fallback hint when running inside an embedded .appex whose own profile wasn't readable;
        // every extracted ID is still strictly validated by iOS kernel container/keychain APIs.
        if bundle.bundleURL.pathExtension.lowercased() == "appex" {
            let parentProfileURL = bundle.bundleURL
                .deletingLastPathComponent()
                .deletingLastPathComponent()
                .appendingPathComponent("embedded.mobileprovision")
            if let data = try? Data(contentsOf: parentProfileURL),
               let parsed = parse(from: data) {
                return parsed
            }
        }
        return nil
    }
}

enum WidgetSharedChannelStatus: Equatable, Sendable {
    case appGroup(groupID: String)
    case keychainGroup(accessGroup: String)
    case unavailable(bundleID: String, provisionedAppGroups: [String], provisionedKeychainGroups: [String])

    var isAvailable: Bool {
        switch self {
        case .appGroup, .keychainGroup:
            return true
        case .unavailable:
            return false
        }
    }

    var summaryText: String {
        switch self {
        case .appGroup(let groupID):
            return "共享通道正常（App Group: \(groupID)）"
        case .keychainGroup:
            return "共享通道正常（Keychain 共享组回退）"
        case .unavailable:
            return "当前签名未包含可用的 App Group 或 Keychain 共享组，小组件无法读取主应用配置。"
        }
    }

    var diagnosticLogText: String {
        switch self {
        case .appGroup(let groupID):
            return "小组件共享通道: App Group (\(groupID))"
        case .keychainGroup(let accessGroup):
            return "小组件共享通道: Keychain 共享组回退 (\(accessGroup))"
        case .unavailable(let bundleID, let appGroups, let keychainGroups):
            let ag = appGroups.isEmpty ? "无" : appGroups.joined(separator: ",")
            let kg = keychainGroups.isEmpty ? "无" : keychainGroups.joined(separator: ",")
            return "小组件共享通道不可用 (bundleID=\(bundleID), profileAppGroups=[\(ag)], profileKeychainGroups=[\(kg)])"
        }
    }
}

private final class WidgetRuntimeProbeCache: @unchecked Sendable {
    static let shared = WidgetRuntimeProbeCache()

    private let lock = NSLock()
    private var loadedProfile = false
    private var cachedProfile: ProvisioningProfileInfo?

    private var probedKeychain = false
    private var cachedKeychainGroup: String?

    var provisioningProfile: ProvisioningProfileInfo? {
        lock.lock()
        if loadedProfile {
            let value = cachedProfile
            lock.unlock()
            return value
        }
        lock.unlock()

        let parsed = ProvisioningProfileInfo.loadCurrent()

        lock.lock()
        if !loadedProfile {
            cachedProfile = parsed
            loadedProfile = true
        }
        let finalValue = cachedProfile
        lock.unlock()
        return finalValue
    }

    func sharedKeychainGroup(resolver: () -> String?) -> String? {
        lock.lock()
        if probedKeychain {
            let value = cachedKeychainGroup
            lock.unlock()
            return value
        }
        lock.unlock()

        let resolved = resolver()

        lock.lock()
        if !probedKeychain {
            cachedKeychainGroup = resolved
            probedKeychain = true
        }
        let finalValue = cachedKeychainGroup
        lock.unlock()
        return finalValue
    }
}

struct WidgetDataStore: Sendable {
    private static let sharedServersKey = "torrdeck.widget.sanitizedServersMetadata"
    private static let sharedPasswordProtectedIDsKey = "torrdeck.widget.passwordProtectedServerIDs"
    private static let sharedAccentHexKey = "torrdeck.widget.accentHex"

    private static let sharedServersFileName = "widget_shared_servers_v1.json"
    private static let sharedAccentFileName = "widget_shared_accent_v1.txt"

    private static let sharedKeychainStoreService = "io.github.almightymutsum1.torrdeck.widget-shared-store"
    private static let sharedKeychainSnapshotAccount = "dashboardSnapshot"
    private static let sharedKeychainServersAccount = "sharedServersMetadata"
    private static let sharedKeychainAccentAccount = "sharedAccentHex"
    private static let sharedKeychainSuffix = "io.github.almightymutsum1.torrdeck.shared"

    private struct SharedServersFilePayload: Codable, Sendable {
        var sanitizedServersJSON: Data
        var passwordProtectedServerIDs: [String]
    }

    /// Generates ordered App Group identifier candidates combining:
    /// 1. Actual concrete App Groups from `embedded.mobileprovision` (handles AltStore/SideStore
    ///    remapped groups, ESign/Feather/personal P12 certificate groups, custom bundle IDs).
    /// 2. `ALTAppGroups` in `Info.plist` if injected by AltStore/SideStore.
    /// 3. Bundle-ID derived candidates (`group.<strippedBundleID>`, team-suffixed variants, etc.).
    /// 4. Default compile-time App Group (`group.io.github.almightymutsum1.torrdeck`).
    static func candidateAppGroupIDs(
        for bundleIdentifier: String?,
        provisioningInfo: ProvisioningProfileInfo? = nil,
        altAppGroups: [String] = []
    ) -> [String] {
        var candidates: [String] = []

        func appendUnique(_ id: String) {
            let trimmed = id.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty, !trimmed.contains("*"), !candidates.contains(trimmed) else { return }
            candidates.append(trimmed)
        }

        func prioritizeDeterministic(_ groups: [String]) -> [String] {
            let concrete = groups
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty && !$0.contains("*") }
            let preferred = concrete.filter { $0.lowercased().contains("torrdeck") }.sorted()
            let others = concrete.filter { !$0.lowercased().contains("torrdeck") }.sorted()
            return preferred + others
        }

        if let provisioningInfo {
            for group in prioritizeDeterministic(provisioningInfo.appGroups) {
                appendUnique(group)
            }
        }

        for group in prioritizeDeterministic(altAppGroups) {
            appendUnique(group)
        }

        let teamID = provisioningInfo?.teamIdentifier

        if let raw = bundleIdentifier?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty {
            let parts = raw.split(separator: ".").map(String.init)
            let strippedParts = parts.filter { part in
                let lower = part.lowercased()
                return lower != "widget"
                    && lower != "torrdeckwidget"
                    && lower != "torrdeckwidgetextension"
                    && lower != "widgetextension"
                    && lower != "tests"
            }
            let baseBundleID = strippedParts.joined(separator: ".")
            if !baseBundleID.isEmpty {
                appendUnique("group.\(baseBundleID)")
                if let teamID, !teamID.isEmpty, !baseBundleID.hasSuffix(".\(teamID)") {
                    appendUnique("group.\(baseBundleID).\(teamID)")
                }
            }
            if parts.count >= 4 {
                let parentBundleID = parts.dropLast().joined(separator: ".")
                if !parentBundleID.isEmpty {
                    appendUnique("group.\(parentBundleID)")
                }
            }
            appendUnique("group.\(raw)")
        }

        if let teamID, !teamID.isEmpty {
            appendUnique("\(TorrDeckWidgetConstants.defaultAppGroupID).\(teamID)")
            appendUnique("group.com.rileytestut.AltStore.\(teamID)")
            appendUnique("group.com.SideStore.SideStore.\(teamID)")
        }

        appendUnique(TorrDeckWidgetConstants.defaultAppGroupID)
        return candidates
    }

    private static func bundleAltAppGroups(_ bundle: Bundle = .main) -> [String] {
        guard let raw = bundle.infoDictionary?["ALTAppGroups"] else { return [] }
        if let list = raw as? [String] {
            return list
        }
        if let dict = raw as? [String: String] {
            return Array(dict.values)
        }
        return []
    }

    static func resolvedSharedContainers(
        bundleIdentifier: String? = Bundle.main.bundleIdentifier,
        fileManager: FileManager = .default,
        provisioningInfo: ProvisioningProfileInfo? = nil,
        altAppGroups: [String]? = nil
    ) -> [(groupID: String, containerURL: URL)] {
        let effectiveProfile = provisioningInfo ?? WidgetRuntimeProbeCache.shared.provisioningProfile
        let effectiveAltGroups = altAppGroups ?? bundleAltAppGroups()
        var results: [(groupID: String, containerURL: URL)] = []
        var seenPaths: Set<String> = []
        let candidates = candidateAppGroupIDs(
            for: bundleIdentifier,
            provisioningInfo: effectiveProfile,
            altAppGroups: effectiveAltGroups
        )
        for candidate in candidates {
            if let url = fileManager.containerURL(forSecurityApplicationGroupIdentifier: candidate) {
                let normalizedPath = url.standardizedFileURL.path
                if seenPaths.insert(normalizedPath).inserted {
                    results.append((candidate, url))
                    if results.count >= 4 {
                        break
                    }
                }
            }
        }
        return results
    }

    static func resolvedSharedContainer(
        bundleIdentifier: String? = Bundle.main.bundleIdentifier,
        fileManager: FileManager = .default
    ) -> (groupID: String, containerURL: URL)? {
        resolvedSharedContainers(bundleIdentifier: bundleIdentifier, fileManager: fileManager).first
    }

    /// Generates candidate Keychain access groups shared between the main app and widget extension
    /// when a signing profile omits `com.apple.security.application-groups` but retains wildcard
    /// `keychain-access-groups` (`<TEAMID>.*`) or an explicit shared keychain access group.
    static func candidateSharedKeychainAccessGroups(
        provisioningInfo: ProvisioningProfileInfo?
    ) -> [String] {
        guard let info = provisioningInfo else { return [] }
        var candidates: [String] = []

        func appendUnique(_ group: String) {
            let trimmed = group.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty, !trimmed.contains("*"), !candidates.contains(trimmed) else { return }
            candidates.append(trimmed)
        }

        let teamID = info.teamIdentifier
        let hasWildcard = info.keychainAccessGroups.contains { entry in
            entry == "*" || (teamID != nil && entry == "\(teamID!).*")
        }
        if hasWildcard, let teamID, !teamID.isEmpty {
            appendUnique("\(teamID).\(sharedKeychainSuffix)")
        }

        for entry in info.keychainAccessGroups where !entry.contains("*") {
            let lower = entry.lowercased()
            if lower.hasSuffix(".widget")
                || lower.hasSuffix(".torrdeckwidget")
                || lower.hasSuffix(".torrdeckwidgetextension")
                || lower.hasSuffix(".widgetextension")
                || lower.hasSuffix(".tests") {
                continue
            }
            appendUnique(entry)
        }

        return candidates
    }

    static func resolvedSharedKeychainAccessGroup() -> String? {
        let profile = WidgetRuntimeProbeCache.shared.provisioningProfile
        return WidgetRuntimeProbeCache.shared.sharedKeychainGroup {
            let candidates = candidateSharedKeychainAccessGroups(provisioningInfo: profile)
            for candidate in candidates {
                if probeKeychainAccessGroup(candidate) {
                    return candidate
                }
            }
            return nil
        }
    }

    static func sharedChannelStatus() -> WidgetSharedChannelStatus {
        if let container = resolvedSharedContainer() {
            return .appGroup(groupID: container.groupID)
        }
        if let kcGroup = resolvedSharedKeychainAccessGroup() {
            return .keychainGroup(accessGroup: kcGroup)
        }
        let profile = WidgetRuntimeProbeCache.shared.provisioningProfile
        return .unavailable(
            bundleID: Bundle.main.bundleIdentifier ?? "(unknown)",
            provisionedAppGroups: profile?.appGroups ?? [],
            provisionedKeychainGroups: profile?.keychainAccessGroups ?? []
        )
    }

    private static func probeKeychainAccessGroup(_ accessGroup: String) -> Bool {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: sharedKeychainStoreService,
            kSecAttrAccount as String: "__entitlement_probe__",
            kSecAttrAccessGroup as String: accessGroup,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        let status = SecItemCopyMatching(query as CFDictionary, nil)
        return status == errSecSuccess || status == errSecItemNotFound || status == errSecInteractionNotAllowed
    }

    @discardableResult
    private static func saveKeychainSharedBlob(_ data: Data, account: String, accessGroup: String) -> Bool {
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: sharedKeychainStoreService,
            kSecAttrAccount as String: account,
            kSecAttrAccessGroup as String: accessGroup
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
            return SecItemAdd(addQuery as CFDictionary, nil) == errSecSuccess
        }
        return false
    }

    private static func loadKeychainSharedBlob(account: String, accessGroup: String) -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: sharedKeychainStoreService,
            kSecAttrAccount as String: account,
            kSecAttrAccessGroup as String: accessGroup,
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

    private static func widgetSupportDirectoryURL(in containerURL: URL) -> URL {
        containerURL
            .appendingPathComponent("Library", isDirectory: true)
            .appendingPathComponent("Application Support", isDirectory: true)
            .appendingPathComponent("TorrDeckWidget", isDirectory: true)
    }

    static func snapshotFileURL(in containerURL: URL) -> URL {
        widgetSupportDirectoryURL(in: containerURL)
            .appendingPathComponent(TorrDeckWidgetConstants.snapshotFileName, isDirectory: false)
    }

    private static func sharedServersFileURL(in containerURL: URL) -> URL {
        widgetSupportDirectoryURL(in: containerURL)
            .appendingPathComponent(sharedServersFileName, isDirectory: false)
    }

    private static func sharedAccentFileURL(in containerURL: URL) -> URL {
        widgetSupportDirectoryURL(in: containerURL)
            .appendingPathComponent(sharedAccentFileName, isDirectory: false)
    }

    // MARK: - Dashboard Snapshot Persistence

    static func saveSnapshot(
        _ snapshot: WidgetDashboardSnapshot,
        mirrorToKeychainFallback: Bool = false,
        overrideDirectoryURL: URL? = nil,
        overrideDefaults: UserDefaults? = nil
    ) {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        guard let data = try? encoder.encode(snapshot) else { return }

        if overrideDirectoryURL != nil || overrideDefaults != nil {
            if let overrideDirectoryURL {
                let fileURL = overrideDirectoryURL.appendingPathComponent(TorrDeckWidgetConstants.snapshotFileName)
                try? FileManager.default.createDirectory(at: overrideDirectoryURL, withIntermediateDirectories: true)
                try? data.write(to: fileURL, options: [.atomic])
            }
            if let overrideDefaults {
                overrideDefaults.set(data, forKey: TorrDeckWidgetConstants.snapshotStorageKey)
            }
            return
        }

        let containers = resolvedSharedContainers()
        for shared in containers {
            let fileURL = snapshotFileURL(in: shared.containerURL)
            let folderURL = fileURL.deletingLastPathComponent()
            try? FileManager.default.createDirectory(at: folderURL, withIntermediateDirectories: true)
            try? data.write(to: fileURL, options: [.atomic])
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
                suiteDefaults.set(data, forKey: TorrDeckWidgetConstants.snapshotStorageKey)
            }
        }

        if (containers.isEmpty || mirrorToKeychainFallback),
           let kcGroup = resolvedSharedKeychainAccessGroup() {
            _ = saveKeychainSharedBlob(data, account: sharedKeychainSnapshotAccount, accessGroup: kcGroup)
        }

        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID) {
            fallbackSuite.set(data, forKey: TorrDeckWidgetConstants.snapshotStorageKey)
        } else {
            UserDefaults.standard.set(data, forKey: TorrDeckWidgetConstants.snapshotStorageKey)
        }
    }

    static func loadSnapshot(
        overrideDirectoryURL: URL? = nil,
        overrideDefaults: UserDefaults? = nil
    ) -> WidgetDashboardSnapshot? {
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601

        if overrideDirectoryURL != nil || overrideDefaults != nil {
            if let overrideDirectoryURL {
                let fileURL = overrideDirectoryURL.appendingPathComponent(TorrDeckWidgetConstants.snapshotFileName)
                if let data = try? Data(contentsOf: fileURL),
                   let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                    return decoded
                }
            }
            if let overrideDefaults,
               let data = overrideDefaults.data(forKey: TorrDeckWidgetConstants.snapshotStorageKey),
               let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                return decoded
            }
            return nil
        }

        var emptyFallback: WidgetDashboardSnapshot?

        for shared in resolvedSharedContainers() {
            let fileURL = snapshotFileURL(in: shared.containerURL)
            if let data = try? Data(contentsOf: fileURL),
               let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                if decoded.hasServers {
                    return decoded
                }
                if emptyFallback == nil { emptyFallback = decoded }
            }
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID),
               let data = suiteDefaults.data(forKey: TorrDeckWidgetConstants.snapshotStorageKey),
               let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                if decoded.hasServers {
                    return decoded
                }
                if emptyFallback == nil { emptyFallback = decoded }
            }
        }

        if let kcGroup = resolvedSharedKeychainAccessGroup(),
           let data = loadKeychainSharedBlob(account: sharedKeychainSnapshotAccount, accessGroup: kcGroup),
           let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
            if decoded.hasServers {
                return decoded
            }
            if emptyFallback == nil { emptyFallback = decoded }
        }

        if let emptyFallback {
            return emptyFallback
        }

        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
           let data = fallbackSuite.data(forKey: TorrDeckWidgetConstants.snapshotStorageKey),
           let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
            return decoded
        }

        if let data = UserDefaults.standard.data(forKey: TorrDeckWidgetConstants.snapshotStorageKey),
           let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
            return decoded
        }

        return nil
    }

    // MARK: - Shared Sanitized Server Metadata (Zero Secrets) for Widget Extension Live Sync

    static func saveSharedServersMetadata(
        _ sanitizedServersJSON: Data,
        passwordProtectedServerIDs: Set<UUID> = []
    ) {
        let protectedIDStrings = passwordProtectedServerIDs.map(\.uuidString).sorted()
        let payload = SharedServersFilePayload(
            sanitizedServersJSON: sanitizedServersJSON,
            passwordProtectedServerIDs: protectedIDStrings
        )
        let encodedPayload = try? JSONEncoder().encode(payload)

        for shared in resolvedSharedContainers() {
            if let encodedPayload {
                let fileURL = sharedServersFileURL(in: shared.containerURL)
                try? FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
                try? encodedPayload.write(to: fileURL, options: [.atomic])
            }
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
                suiteDefaults.set(sanitizedServersJSON, forKey: sharedServersKey)
                suiteDefaults.set(protectedIDStrings, forKey: sharedPasswordProtectedIDsKey)
            }
        }

        if let encodedPayload, let kcGroup = resolvedSharedKeychainAccessGroup() {
            _ = saveKeychainSharedBlob(encodedPayload, account: sharedKeychainServersAccount, accessGroup: kcGroup)
        }

        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID) {
            fallbackSuite.set(sanitizedServersJSON, forKey: sharedServersKey)
            fallbackSuite.set(protectedIDStrings, forKey: sharedPasswordProtectedIDsKey)
        }
    }

    private static func loadSharedServersPayload() -> SharedServersFilePayload? {
        for shared in resolvedSharedContainers() {
            let fileURL = sharedServersFileURL(in: shared.containerURL)
            if let raw = try? Data(contentsOf: fileURL),
               let payload = try? JSONDecoder().decode(SharedServersFilePayload.self, from: raw) {
                return payload
            }
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID),
               let data = suiteDefaults.data(forKey: sharedServersKey) {
                let ids = suiteDefaults.stringArray(forKey: sharedPasswordProtectedIDsKey) ?? []
                return SharedServersFilePayload(sanitizedServersJSON: data, passwordProtectedServerIDs: ids)
            }
        }

        if let kcGroup = resolvedSharedKeychainAccessGroup(),
           let raw = loadKeychainSharedBlob(account: sharedKeychainServersAccount, accessGroup: kcGroup),
           let payload = try? JSONDecoder().decode(SharedServersFilePayload.self, from: raw) {
            return payload
        }

        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
           let data = fallbackSuite.data(forKey: sharedServersKey) {
            let ids = fallbackSuite.stringArray(forKey: sharedPasswordProtectedIDsKey) ?? []
            return SharedServersFilePayload(sanitizedServersJSON: data, passwordProtectedServerIDs: ids)
        }

        return nil
    }

    static func loadSharedServersMetadata() -> Data? {
        if let payload = loadSharedServersPayload() {
            return payload.sanitizedServersJSON
        }
        return UserDefaults.standard.data(forKey: "savedServers")
    }

    static func loadSharedPasswordProtectedServerIDs() -> Set<UUID> {
        guard let payload = loadSharedServersPayload() else { return [] }
        return Set(payload.passwordProtectedServerIDs.compactMap(UUID.init(uuidString:)))
    }

    static func saveSharedAccentHex(_ hex: String) {
        let accentData = Data(hex.utf8)
        for shared in resolvedSharedContainers() {
            let fileURL = sharedAccentFileURL(in: shared.containerURL)
            try? FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            try? accentData.write(to: fileURL, options: [.atomic])
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
                suiteDefaults.set(hex, forKey: sharedAccentHexKey)
            }
        }
        if let kcGroup = resolvedSharedKeychainAccessGroup() {
            _ = saveKeychainSharedBlob(accentData, account: sharedKeychainAccentAccount, accessGroup: kcGroup)
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID) {
            fallbackSuite.set(hex, forKey: sharedAccentHexKey)
        }
    }

    static func loadSharedAccentHex() -> String? {
        for shared in resolvedSharedContainers() {
            let fileURL = sharedAccentFileURL(in: shared.containerURL)
            if let data = try? Data(contentsOf: fileURL),
               let hex = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
               !hex.isEmpty {
                return hex
            }
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID),
               let hex = suiteDefaults.string(forKey: sharedAccentHexKey), !hex.isEmpty {
                return hex
            }
        }
        if let kcGroup = resolvedSharedKeychainAccessGroup(),
           let data = loadKeychainSharedBlob(account: sharedKeychainAccentAccount, accessGroup: kcGroup),
           let hex = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines),
           !hex.isEmpty {
            return hex
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
           let hex = fallbackSuite.string(forKey: sharedAccentHexKey), !hex.isEmpty {
            return hex
        }
        return nil
    }
}
