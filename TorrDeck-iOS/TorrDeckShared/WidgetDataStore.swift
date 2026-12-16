import Foundation

struct WidgetDataStore: Sendable {
    /// Generates ordered App Group identifier candidates so both standard Xcode signing
    /// (`io.github.almightymutsum1.torrdeck` / `io.github.almightymutsum1.torrdeck.widget`) and AltStore/SideStore
    /// dynamically suffixed bundle identifiers (`io.github.almightymutsum1.torrdeck.<TEAM>.widget`)
    /// resolve the same shared sandbox container.
    static func candidateAppGroupIDs(for bundleIdentifier: String?) -> [String] {
        var candidates: [String] = []

        func appendUnique(_ id: String) {
            guard !id.isEmpty, !candidates.contains(id) else { return }
            candidates.append(id)
        }

        if let raw = bundleIdentifier?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty {
            let parts = raw.split(separator: ".").map(String.init)
            let strippedParts = parts.filter { part in
                let lower = part.lowercased()
                return lower != "widget" && lower != "torrdeckwidgetextension" && lower != "tests"
            }
            let baseBundleID = strippedParts.joined(separator: ".")
            if !baseBundleID.isEmpty {
                appendUnique("group.\(baseBundleID)")
            }
            appendUnique("group.\(raw)")
        }

        appendUnique(TorrDeckWidgetConstants.defaultAppGroupID)
        return candidates
    }

    static func resolvedSharedContainer(
        bundleIdentifier: String? = Bundle.main.bundleIdentifier,
        fileManager: FileManager = .default
    ) -> (groupID: String, containerURL: URL)? {
        for candidate in candidateAppGroupIDs(for: bundleIdentifier) {
            if let url = fileManager.containerURL(forSecurityApplicationGroupIdentifier: candidate) {
                return (candidate, url)
            }
        }
        return nil
    }

    static func snapshotFileURL(in containerURL: URL) -> URL {
        containerURL
            .appendingPathComponent("Library", isDirectory: true)
            .appendingPathComponent("Application Support", isDirectory: true)
            .appendingPathComponent("TorrDeckWidget", isDirectory: true)
            .appendingPathComponent(TorrDeckWidgetConstants.snapshotFileName, isDirectory: false)
    }

    static func saveSnapshot(
        _ snapshot: WidgetDashboardSnapshot,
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

        if let shared = resolvedSharedContainer() {
            let fileURL = snapshotFileURL(in: shared.containerURL)
            let folderURL = fileURL.deletingLastPathComponent()
            try? FileManager.default.createDirectory(at: folderURL, withIntermediateDirectories: true)
            try? data.write(to: fileURL, options: [.atomic])
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
                suiteDefaults.set(data, forKey: TorrDeckWidgetConstants.snapshotStorageKey)
            }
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

        if let shared = resolvedSharedContainer() {
            let fileURL = snapshotFileURL(in: shared.containerURL)
            if let data = try? Data(contentsOf: fileURL),
               let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                return decoded
            }
            if let suiteDefaults = UserDefaults(suiteName: shared.groupID),
               let data = suiteDefaults.data(forKey: TorrDeckWidgetConstants.snapshotStorageKey),
               let decoded = try? decoder.decode(WidgetDashboardSnapshot.self, from: data) {
                return decoded
            }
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

    private static let sharedServersKey = "torrdeck.widget.sanitizedServersMetadata"
    private static let sharedPasswordProtectedIDsKey = "torrdeck.widget.passwordProtectedServerIDs"
    private static let sharedAccentHexKey = "torrdeck.widget.accentHex"

    static func saveSharedServersMetadata(
        _ sanitizedServersJSON: Data,
        passwordProtectedServerIDs: Set<UUID> = []
    ) {
        let protectedIDStrings = passwordProtectedServerIDs.map(\.uuidString).sorted()
        if let shared = resolvedSharedContainer(),
           let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
            suiteDefaults.set(sanitizedServersJSON, forKey: sharedServersKey)
            suiteDefaults.set(protectedIDStrings, forKey: sharedPasswordProtectedIDsKey)
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID) {
            fallbackSuite.set(sanitizedServersJSON, forKey: sharedServersKey)
            fallbackSuite.set(protectedIDStrings, forKey: sharedPasswordProtectedIDsKey)
        }
    }

    static func loadSharedServersMetadata() -> Data? {
        if let shared = resolvedSharedContainer(),
           let suiteDefaults = UserDefaults(suiteName: shared.groupID),
           let data = suiteDefaults.data(forKey: sharedServersKey) {
            return data
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
           let data = fallbackSuite.data(forKey: sharedServersKey) {
            return data
        }
        return UserDefaults.standard.data(forKey: "savedServers")
    }

    static func loadSharedPasswordProtectedServerIDs() -> Set<UUID> {
        let raw: [String]
        if let shared = resolvedSharedContainer(),
           let suiteDefaults = UserDefaults(suiteName: shared.groupID),
           let list = suiteDefaults.stringArray(forKey: sharedPasswordProtectedIDsKey) {
            raw = list
        } else if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
                  let list = fallbackSuite.stringArray(forKey: sharedPasswordProtectedIDsKey) {
            raw = list
        } else {
            return []
        }
        return Set(raw.compactMap(UUID.init(uuidString:)))
    }

    static func saveSharedAccentHex(_ hex: String) {
        if let shared = resolvedSharedContainer(),
           let suiteDefaults = UserDefaults(suiteName: shared.groupID) {
            suiteDefaults.set(hex, forKey: sharedAccentHexKey)
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID) {
            fallbackSuite.set(hex, forKey: sharedAccentHexKey)
        }
    }

    static func loadSharedAccentHex() -> String? {
        if let shared = resolvedSharedContainer(),
           let suiteDefaults = UserDefaults(suiteName: shared.groupID),
           let hex = suiteDefaults.string(forKey: sharedAccentHexKey), !hex.isEmpty {
            return hex
        }
        if let fallbackSuite = UserDefaults(suiteName: TorrDeckWidgetConstants.defaultAppGroupID),
           let hex = fallbackSuite.string(forKey: sharedAccentHexKey), !hex.isEmpty {
            return hex
        }
        return nil
    }
}
