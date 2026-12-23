import Foundation

extension AppState {
    // MARK: - PT Workflow Helpers

    var defaultQuickActionServer: ServerConfig? {
        activeServer ?? servers.first(where: \.isDefault) ?? servers.first
    }

    func openHRGuard() {
        navigation.openHRGuard()
    }

    private func resolveServer(by serverId: String) -> ServerConfig? {
        let trimmed = serverId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if let uuid = UUID(uuidString: trimmed),
           let match = servers.first(where: { $0.id == uuid }) {
            return match
        }
        return servers.first { $0.id.uuidString.caseInsensitiveCompare(trimmed) == .orderedSame }
    }

    // MARK: - Saved Filter Presets & Numeric Criteria

    func applySavedFilterPreset(_ preset: SavedFilterPreset) {
        isApplyingFilterPreset = true
        defer { isApplyingFilterPreset = false }

        let nextFilter = SavedViewEngine.applyPreset(preset, current: settings.savedFilter)
        var nextSettings = settings
        if let sortField = SavedViewEngine.resolvedSortField(for: preset) {
            nextSettings.sortField = sortField
        }
        if let sortAscending = preset.sortAscending {
            nextSettings.sortDescending = !sortAscending
        }
        nextSettings.savedFilter = nextFilter

        selectedStatusTab = SavedViewEngine.resolvedStatusTab(for: preset) ?? .all
        settings = nextSettings
        saveSettings()
    }

    func clearSavedFilterPreset() {
        isApplyingFilterPreset = true
        defer { isApplyingFilterPreset = false }

        selectedStatusTab = .all
        var nextSettings = settings
        nextSettings.savedFilter.clear()
        settings = nextSettings
        saveSettings()
    }

    func saveCurrentFilterAsPreset(name: String) {
        let preset = SavedViewEngine.createPresetFromFilter(
            name: name,
            filter: settings.savedFilter,
            statusTab: selectedStatusTab,
            sortField: settings.sortField,
            sortAscending: !settings.sortDescending
        )
        isApplyingFilterPreset = true
        var nextSettings = settings
        nextSettings.savedFilterPresets.append(preset)
        nextSettings.savedFilter.activePresetId = preset.id
        settings = nextSettings
        isApplyingFilterPreset = false
        saveSettings()
        showToast("已保存视图: \(preset.name)")
    }

    func deleteSavedFilterPreset(id: String) {
        var nextSettings = settings
        nextSettings.savedFilterPresets.removeAll { $0.id == id }
        if nextSettings.savedFilter.activePresetId == id {
            nextSettings.savedFilter.activePresetId = nil
        }
        settings = nextSettings
        saveSettings()
    }

    func updateNumericFilter(_ criteria: NumericFilterCriteria) {
        var nextSettings = settings
        nextSettings.savedFilter.numeric = criteria
        nextSettings.savedFilter.activePresetId = nil
        settings = nextSettings
        saveSettings()
    }

    // MARK: - H&R Guard

    func evaluateHR(for torrent: TorrentItem) -> HRGuardEngine.HREvaluation {
        HRGuardEngine.evaluate(torrent: torrent, index: hrRuleIndex)
    }

    func summarizeDeleteRisk(for torrents: [TorrentItem]) -> HRGuardEngine.HRDeleteWarningSummary {
        HRGuardEngine.summarizeDeleteRisk(torrents: torrents, index: hrRuleIndex)
    }

    func updateSiteHRRules(_ rules: [SiteHRRule]) {
        settings.siteHRRules = rules
        saveSettings()
    }

    func syncShareLimitsForHR(torrent: TorrentItem, rule: SiteHRRule) async {
        let ratioLimit: Double = (rule.minRatio.isFinite && rule.minRatio > 0) ? rule.minRatio : -1.0
        let seedingTimeMinutes: Int64 = (rule.minSeedingHours.isFinite && rule.minSeedingHours > 0)
            ? max(Int64(1), Int64((rule.minSeedingHours * 60.0).rounded()))
            : -1

        await performAction(on: [torrent], label: "下发 H&R 做种限制") { cli, items in
            try await cli.setShareLimits(
                items,
                ratioLimit: ratioLimit,
                seedingTimeMinutes: seedingTimeMinutes
            )
        }
    }

    // MARK: - Global Speed Limits, Alt Speed & Schedule

    func fetchServerPreferences(serverId: String) async -> ServerPreferences? {
        guard let server = resolveServer(by: serverId),
              let cli = client(for: server.id) else {
            return nil
        }
        do {
            return try await cli.fetchPreferences()
        } catch {
            if error.isTaskCancellation || Task.isCancelled { return nil }
            AppLogger.shared.warn("Preferences[\(server.name)]", "读取服务端参数失败: \(error.localizedDescription)")
            return nil
        }
    }

    func applyGlobalSpeedLimits(serverId: String, downloadLimit: Int64, uploadLimit: Int64) async {
        guard let server = resolveServer(by: serverId),
              let cli = client(for: server.id) else {
            showToast("未找到目标服务器", isError: true)
            return
        }
        let cleanDl = max(Int64(0), downloadLimit)
        let cleanUl = max(Int64(0), uploadLimit)
        do {
            try await cli.setGlobalSpeedLimits(downloadLimit: cleanDl, uploadLimit: cleanUl)
            if var state = transferStateByServer[server.id] {
                state.dlRateLimit = cleanDl
                state.upRateLimit = cleanUl
                transferStateByServer[server.id] = state
            }
            await refreshServer(server, reset: false)
            let dlDesc = cleanDl > 0 ? Formatters.speed(cleanDl) : "不限"
            let ulDesc = cleanUl > 0 ? Formatters.speed(cleanUl) : "不限"
            AppLogger.shared.info("SpeedLimit[\(server.name)]", "已设置全局限速 ↓\(dlDesc) ↑\(ulDesc)")
            showToast("已应用限速: ↓\(dlDesc) ↑\(ulDesc)")
        } catch {
            if error.isTaskCancellation || Task.isCancelled { return }
            AppLogger.shared.error("SpeedLimit[\(server.name)]", "设置全局限速失败: \(error.localizedDescription)")
            showToast("设置限速失败: \(error.localizedDescription)", isError: true)
        }
    }

    func toggleAltSpeedLimits(serverId: String) async {
        guard let server = resolveServer(by: serverId),
              let cli = client(for: server.id) else {
            showToast("未找到目标服务器", isError: true)
            return
        }
        do {
            try await cli.toggleAltSpeedLimits()
            if var state = transferStateByServer[server.id] {
                state.useAltSpeedLimits.toggle()
                transferStateByServer[server.id] = state
            }
            await refreshServer(server, reset: false)
            let isEnabled = transferStateByServer[server.id]?.useAltSpeedLimits ?? false
            AppLogger.shared.info("SpeedLimit[\(server.name)]", isEnabled ? "已开启备用限速（龟速）" : "已关闭备用限速（龟速）")
            showToast(isEnabled ? "已开启备用限速" : "已关闭备用限速")
        } catch {
            if error.isTaskCancellation || Task.isCancelled { return }
            AppLogger.shared.error("SpeedLimit[\(server.name)]", "切换备用限速失败: \(error.localizedDescription)")
            showToast("切换备用限速失败: \(error.localizedDescription)", isError: true)
        }
    }

    func saveSpeedSchedule(serverId: String, preferences: ServerPreferences) async {
        guard let server = resolveServer(by: serverId),
              let cli = client(for: server.id) else {
            showToast("未找到目标服务器", isError: true)
            return
        }
        do {
            try await cli.updatePreferences(preferences)
            await refreshServer(server, reset: false)
            AppLogger.shared.info(
                "SpeedSchedule[\(server.name)]",
                preferences.schedulerEnabled ? "已保存并启用定时备用限速计划" : "已关闭定时备用限速计划"
            )
            showToast(preferences.schedulerEnabled ? "已保存定时限速计划" : "已关闭定时限速计划")
        } catch {
            if error.isTaskCancellation || Task.isCancelled { return }
            AppLogger.shared.error("SpeedSchedule[\(server.name)]", "保存定时限速失败: \(error.localizedDescription)")
            showToast("保存定时计划失败: \(error.localizedDescription)", isError: true)
        }
    }

    func updateSpeedLimitPresets(_ presets: [SpeedLimitPreset]) {
        settings.speedLimitPresets = presets
        saveSettings()
    }

    // MARK: - Server Health & Port Connectivity

    func testPortConnectivity(serverId: String) async -> Bool? {
        guard let server = resolveServer(by: serverId),
              let cli = client(for: server.id) else {
            AppLogger.shared.warn("PortTest", "端口探测失败：未找到目标服务器")
            return nil
        }
        do {
            let isOpen = try await cli.testPortConnectivity()
            var state = transferStateByServer[server.id] ?? ServerTransferState()
            state.portOpen = isOpen
            if server.type == .transmission || state.connectionStatus.isEmpty || state.connectionStatus == "unknown" {
                state.connectionStatus = isOpen ? "connected" : "firewalled"
            }
            transferStateByServer[server.id] = state
            AppLogger.shared.info(
                "PortTest[\(server.name)]",
                isOpen ? "入站端口探测通过（可连接）" : "入站端口探测受限（防火墙拦截或未开放）"
            )
            return isOpen
        } catch {
            if error.isTaskCancellation || Task.isCancelled { return nil }
            AppLogger.shared.error("PortTest[\(server.name)]", "入站端口探测失败: \(error.localizedDescription)")
            return nil
        }
    }

    // MARK: - Add Torrent Presets & Smart Path Suggestions

    func pathSuggestions(for serverId: String?) -> [PathSuggestionEngine.PathSuggestion] {
        let trimmed = serverId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let targetId = (trimmed?.isEmpty == false) ? trimmed : nil
        let targetUUID = targetId.flatMap(UUID.init(uuidString:))

        let torrents: [TorrentItem]
        let categories: [TorrentCategory]
        if let targetUUID {
            torrents = torrentsByServer[targetUUID] ?? []
            categories = categoriesByServer[targetUUID] ?? []
        } else {
            torrents = allTorrents
            var seen = Set<String>()
            categories = categoriesByServer.values.flatMap { $0 }.filter { seen.insert($0.name).inserted }
        }

        return PathSuggestionEngine.computeSuggestions(
            torrents: torrents,
            categories: categories,
            presets: settings.addTorrentPresets,
            serverId: targetId
        )
    }

    func saveAddTorrentPreset(_ preset: AddTorrentPreset) {
        var next = settings.addTorrentPresets
        if let idx = next.firstIndex(where: { $0.id == preset.id }) {
            next[idx] = preset
        } else {
            next.append(preset)
        }
        settings.addTorrentPresets = next
        saveSettings()
        showToast("已保存添加预设: \(preset.name)")
    }

    func deleteAddTorrentPreset(id: String) {
        settings.addTorrentPresets.removeAll { $0.id == id }
        saveSettings()
    }
}
