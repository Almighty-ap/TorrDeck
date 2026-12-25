import Foundation
import XCTest
@testable import TorrDeck

private enum PTWorkflowTestFixtures {
    static func makeTorrent(
        serverID: UUID = UUID(),
        serverType: ServerType = .qbittorrent,
        hash: String = "abc123",
        name: String = "Sample.Release.2026.mkv",
        size: Int64 = 10_000_000_000,
        totalSize: Int64? = nil,
        progress: Double = 1.0,
        state: TorrentUnifiedState = .stalledUP,
        ratio: Double = 0.5,
        category: String = "",
        tags: [String] = [],
        savePath: String = "/downloads/pt",
        tracker: String = "https://tracker.alpha.example/announce",
        trackerDomainOverride: String? = nil,
        numSeeds: Int = 2,
        numComplete: Int = 10,
        downloaded: Int64 = 10_000_000_000,
        uploaded: Int64 = 5_000_000_000,
        addedOn: Int64 = 1_700_000_000,
        lastActivity: Int64 = 1_700_100_000,
        seedingTime: Int64 = 36_000
    ) -> TorrentItem {
        let resolvedTotal = totalSize ?? size
        let resolvedDomain = trackerDomainOverride ?? TorrentItem.extractTrackerDomain(from: tracker)
        return TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: serverType,
            trNumericID: nil,
            hash: hash,
            name: name,
            size: size,
            totalSize: resolvedTotal,
            progress: progress,
            state: state,
            rawState: state.rawValue,
            dlSpeed: 0,
            upSpeed: 0,
            eta: 8_640_000,
            ratio: ratio,
            category: category,
            tags: tags,
            savePath: savePath,
            contentPath: "\(savePath)/\(name)",
            tracker: tracker,
            trackersCount: tracker.isEmpty ? 0 : 1,
            numSeeds: numSeeds,
            numComplete: numComplete,
            numLeechs: 0,
            numIncomplete: 0,
            downloaded: downloaded,
            uploaded: uploaded,
            amountLeft: progress >= 1.0 ? 0 : max(0, resolvedTotal - downloaded),
            addedOn: addedOn,
            completionOn: progress >= 1.0 ? addedOn + 600 : 0,
            lastActivity: lastActivity,
            timeActive: seedingTime,
            seedingTime: seedingTime,
            availability: 1.0,
            priority: 1,
            autoTmm: false,
            forceStart: false,
            superSeeding: false,
            sequentialDownload: false,
            firstLastPiecePrio: false,
            dlLimit: 0,
            upLimit: 0,
            ratioLimit: -2,
            seedingTimeLimit: -2,
            magnetUri: "",
            comment: "",
            errorString: "",
            trackerDomain: resolvedDomain
        )
    }
}

final class PTWorkflowEngineTests: XCTestCase {
    // MARK: - SavedViewEngine Tests

    func testBuiltInSavedViewsAndNumericCriteriaMatching() {
        let views: [BuiltInSavedView] = SavedViewEngine.builtInViews
        XCTAssertEqual(views.count, 4)
        XCTAssertEqual(views.map(\.id), [
            "builtin_stale_30d",
            "builtin_low_ratio",
            "builtin_large_50g",
            "builtin_rare_seeds"
        ])
        XCTAssertFalse(views.contains(where: { $0.id == "builtin_hr_risk" }))

        let now: Int64 = 1_750_000_000

        // Empty criteria matches anything
        let baseTorrent = PTWorkflowTestFixtures.makeTorrent(
            totalSize: 60 * 1024 * 1024 * 1024,
            ratio: 0.8,
            tracker: "https://tracker.alpha.example/announce",
            numComplete: 2,
            addedOn: now - 40 * 86_400,
            lastActivity: now - 35 * 86_400,
            seedingTime: 10 * 3600
        )
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: baseTorrent,
            criteria: NumericFilterCriteria(),
            nowEpochSeconds: now,
            isTransmission: false
        ))

        // Ratio boundary: < 1.0 excludes exact 1.0; >= 1.0 includes exact 1.0
        let exactOne = PTWorkflowTestFixtures.makeTorrent(ratio: 1.0)
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: exactOne,
            criteria: NumericFilterCriteria(maxRatio: 1.0),
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: exactOne,
            criteria: NumericFilterCriteria(minRatio: 1.0),
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: baseTorrent,
            criteria: NumericFilterCriteria(minRatio: 0.5, maxRatio: 1.0),
            nowEpochSeconds: now,
            isTransmission: false
        ))

        // Size filter: >= 50 GiB and fallback to `size` when `totalSize == 0`
        let fiftyGiB: Int64 = 50 * 1024 * 1024 * 1024
        let smallTorrent = PTWorkflowTestFixtures.makeTorrent(size: fiftyGiB - 1, totalSize: fiftyGiB - 1)
        let exact50G = PTWorkflowTestFixtures.makeTorrent(size: fiftyGiB, totalSize: 0)
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: smallTorrent,
            criteria: NumericFilterCriteria(minSizeBytes: fiftyGiB),
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: exact50G,
            criteria: NumericFilterCriteria(minSizeBytes: fiftyGiB),
            nowEpochSeconds: now,
            isTransmission: false
        ))

        // Inactive days: uses lastActivity when > 0, falls back to addedOn when lastActivity == 0
        let fallbackOld = PTWorkflowTestFixtures.makeTorrent(addedOn: now - 31 * 86_400, lastActivity: 0)
        let activeRecent = PTWorkflowTestFixtures.makeTorrent(addedOn: now - 60 * 86_400, lastActivity: now - 5 * 86_400)
        let unknownTimestamps = PTWorkflowTestFixtures.makeTorrent(addedOn: 0, lastActivity: 0)
        let staleCriteria = NumericFilterCriteria(inactiveDaysMin: 30)
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: fallbackOld,
            criteria: staleCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: activeRecent,
            criteria: staleCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: unknownTimestamps,
            criteria: staleCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))

        // Max seeders: qB matches 0...maxSeeders, rejects < 0; TR returns false to prevent false matches
        let rareCriteria = NumericFilterCriteria(maxSeeders: 3)
        let rareQb = PTWorkflowTestFixtures.makeTorrent(numComplete: 3)
        let commonQb = PTWorkflowTestFixtures.makeTorrent(numComplete: 4)
        let unknownQb = PTWorkflowTestFixtures.makeTorrent(numComplete: -1)
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: rareQb,
            criteria: rareCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: commonQb,
            criteria: rareCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: unknownQb,
            criteria: rareCriteria,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: rareQb,
            criteria: rareCriteria,
            nowEpochSeconds: now,
            isTransmission: true
        ))

        // TorrentEngine.filter / computeFilterFacets / facetPool work with numeric criteria directly
        let filterState = TorrentFilterState(numeric: NumericFilterCriteria(maxRatio: 1.0))
        let filtered = TorrentEngine.filter(
            [baseTorrent, exactOne],
            searchText: "",
            statusTab: .all,
            filterState: filterState,
            nowEpochSeconds: now,
            isTransmission: false
        )
        XCTAssertEqual(filtered.map(\.id), [baseTorrent.id])
        let facets = TorrentEngine.computeFilterFacets(
            allTorrents: [baseTorrent, exactOne],
            filterState: filterState,
            crossCalculation: true,
            nowEpochSeconds: now,
            isTransmission: false
        )
        XCTAssertEqual(facets.trackerFacets.first?.count, 1)
        let pool = TorrentEngine.facetPool(
            allTorrents: [baseTorrent, exactOne],
            excluding: .tracker,
            filterState: filterState,
            crossCalculation: true,
            nowEpochSeconds: now,
            isTransmission: false
        )
        XCTAssertEqual(pool.count, 1)
    }

    func testSavedViewApplyAndCreatePresetRoundTrip() {
        var existing = TorrentFilterState()
        existing.selectedCategories = ["OldCategory"]
        existing.onlyTrackerIssues = true
        existing.minSizeMB = 512

        let customFilter = TorrentFilterState(
            selectedTrackers: ["tracker.alpha.example"],
            selectedCategories: ["Movies"],
            selectedTags: ["4K"],
            minSizeMB: 1024,
            numeric: NumericFilterCriteria(
                minRatio: 0.2,
                maxRatio: 1.5,
                inactiveDaysMin: 14,
                maxSeeders: 5
            )
        )

        let preset = SavedViewEngine.createPresetFromFilter(
            name: "  4K 保种排查  ",
            filter: customFilter,
            statusTab: .seeding,
            sortField: .ratio,
            sortAscending: true,
            id: "custom-1"
        )
        XCTAssertEqual(preset.id, "custom-1")
        XCTAssertEqual(preset.name, "4K 保种排查")
        XCTAssertEqual(preset.statusKey, StatusTabKey.seeding.rawValue)
        XCTAssertEqual(preset.category, "Movies")
        XCTAssertEqual(preset.tag, "4K")
        XCTAssertEqual(preset.trackerDomain, "tracker.alpha.example")
        XCTAssertEqual(preset.sortField, TorrentSortField.ratio.rawValue)
        XCTAssertEqual(preset.sortAscending, true)
        XCTAssertEqual(preset.minSizeBytes, 1024 * 1024 * 1024)
        XCTAssertEqual(SavedViewEngine.resolvedStatusTab(for: preset), .seeding)
        XCTAssertEqual(SavedViewEngine.resolvedSortField(for: preset), .ratio)

        // Applying preset replaces stale filters from `current`
        let applied = SavedViewEngine.applyPreset(preset, current: existing)
        XCTAssertEqual(applied.activePresetId, "custom-1")
        XCTAssertEqual(applied.selectedCategories, ["Movies"])
        XCTAssertEqual(applied.selectedTags, ["4K"])
        XCTAssertEqual(applied.selectedTrackers, ["tracker.alpha.example"])
        XCTAssertFalse(applied.onlyTrackerIssues)
        XCTAssertEqual(applied.numeric, preset.toNumericCriteria())

        // Blank preset name gets fallback title
        let fallbackNamed = SavedViewEngine.createPresetFromFilter(name: "   ", filter: TorrentFilterState())
        XCTAssertEqual(fallbackNamed.name, "自定义视图")
    }

    // MARK: - PathSuggestionEngine Tests

    func testPathNormalizationPosixRootAndWindowsPaths() {
        XCTAssertEqual(PathSuggestionEngine.normalizePath("/"), "/")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("///"), "/")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("  /downloads/movies///  "), "/downloads/movies")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("C:\\"), "C:\\")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("C:\\\\\\"), "C:\\")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("C:/"), "C:/")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("D:\\Downloads\\Movies\\"), "D:\\Downloads\\Movies")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("\\\\NAS\\Media\\PT\\"), "\\\\NAS\\Media\\PT")
        XCTAssertEqual(PathSuggestionEngine.normalizePath("   "), "")
    }

    func testPathSuggestionMergingRankingServerScopingAndLimit() {
        let serverA = UUID()
        let serverB = UUID()

        let torrents: [TorrentItem] = [
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "1", savePath: "/data/movies/"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "2", savePath: "/data/movies"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "3", savePath: "/data/tv///"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "4", savePath: "/data/tv"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "5", savePath: "/data/tv/"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverA, hash: "6", savePath: "/"),
            PTWorkflowTestFixtures.makeTorrent(serverID: serverB, hash: "7", savePath: "/other-server/ignore")
        ]

        let categories = [
            TorrentCategory(name: "Movies", savePath: "/data/movies/"),
            TorrentCategory(name: "Anime", savePath: "/data/anime")
        ]

        let presets = [
            AddTorrentPreset(id: "p1", name: "MoviesPreset", savePath: "/data/movies", serverId: serverA.uuidString),
            AddTorrentPreset(id: "p2", name: "GlobalMusic", savePath: "/data/music/", serverId: nil),
            AddTorrentPreset(id: "p3", name: "ServerBOnly", savePath: "/data/server-b", serverId: serverB.uuidString)
        ]

        let suggestions: [PathSuggestion] = PathSuggestionEngine.computeSuggestions(
            torrents: torrents,
            categories: categories,
            presets: presets,
            serverId: serverA.uuidString,
            limit: 12
        )

        // Server B torrent & preset excluded
        XCTAssertFalse(suggestions.contains(where: { $0.path == "/other-server/ignore" }))
        XCTAssertFalse(suggestions.contains(where: { $0.path == "/data/server-b" }))

        // Curated paths first (ordered by torrentCount desc, then preset before category, then path asc),
        // followed by common torrent-only paths ordered by torrentCount desc
        XCTAssertEqual(suggestions.map(\.path), [
            "/data/movies",
            "/data/music",
            "/data/anime",
            "/data/tv",
            "/"
        ])
        XCTAssertEqual(suggestions[0].torrentCount, 2)
        XCTAssertEqual(suggestions[0].sourceLabel, "预设 · 分类")
        XCTAssertEqual(suggestions[1].sourceLabel, "预设")
        XCTAssertEqual(suggestions[2].sourceLabel, "分类")
        XCTAssertEqual(suggestions[3].torrentCount, 3)
        XCTAssertEqual(suggestions[3].sourceLabel, "常用")
        XCTAssertEqual(suggestions[4].path, "/")

        // Limit enforcement
        XCTAssertEqual(
            PathSuggestionEngine.computeSuggestions(
                torrents: torrents,
                categories: categories,
                presets: presets,
                serverId: serverA.uuidString,
                limit: 2
            ).count,
            2
        )
        XCTAssertTrue(
            PathSuggestionEngine.computeSuggestions(
                torrents: torrents,
                categories: categories,
                presets: presets,
                serverId: serverA.uuidString,
                limit: 0
            ).isEmpty
        )
    }

    // MARK: - SpeedLimitPreset Defaults & Migration Tests

    func testSpeedLimitDefaultPresetsAndLegacyMigration() throws {
        // 1. New 3 default presets & builtInIDs
        let defaults = SpeedLimitPreset.defaultPresets
        XCTAssertEqual(defaults.count, 3)
        XCTAssertEqual(defaults.map(\.id), ["preset_unlimited", "preset_anti_ban", "preset_daily_seed"])
        XCTAssertEqual(defaults.map(\.name), ["不限速", "防封上传", "日常保种"])
        XCTAssertEqual(defaults[0].downloadLimitBytes, 0)
        XCTAssertEqual(defaults[0].uploadLimitBytes, 0)
        XCTAssertEqual(defaults[1].downloadLimitBytes, 0)
        XCTAssertEqual(defaults[1].uploadLimitBytes, 1_572_864)
        XCTAssertEqual(defaults[2].downloadLimitBytes, 0)
        XCTAssertEqual(defaults[2].uploadLimitBytes, 3_145_728)
        XCTAssertEqual(
            SpeedLimitPreset.builtInIDs,
            Set(["preset_unlimited", "preset_anti_ban", "preset_daily_seed"])
        )

        // 2. Untouched legacy 4-preset list auto-upgrades to the new 3 default presets
        let legacyFour: [SpeedLimitPreset] = [
            SpeedLimitPreset(id: "preset_unlimited", name: "不限速", downloadLimitBytes: 0, uploadLimitBytes: 0),
            SpeedLimitPreset(id: "preset_light", name: "日常轻限", downloadLimitBytes: 10_485_760, uploadLimitBytes: 5_242_880),
            SpeedLimitPreset(id: "preset_seed_cap", name: "保种控上", downloadLimitBytes: 0, uploadLimitBytes: 10_485_760),
            SpeedLimitPreset(id: "preset_eco", name: "观影低占", downloadLimitBytes: 2_097_152, uploadLimitBytes: 1_048_576)
        ]
        XCTAssertEqual(SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(legacyFour), defaults)

        // 3. Legacy 4-preset list with an appended custom preset is preserved untouched
        let customAdded = legacyFour + [
            SpeedLimitPreset(id: "custom-night", name: "夜间满速", downloadLimitBytes: 0, uploadLimitBytes: 20_971_520)
        ]
        XCTAssertEqual(SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(customAdded), customAdded)

        // 4. Legacy 4-preset list with modified byte value is preserved untouched
        var modifiedLegacy = legacyFour
        modifiedLegacy[1].uploadLimitBytes = 2_097_152
        XCTAssertEqual(SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(modifiedLegacy), modifiedLegacy)

        // 5. Completely custom preset list is preserved untouched
        let pureCustom = [
            SpeedLimitPreset(id: "custom-1", name: "仅上传 500K", downloadLimitBytes: 0, uploadLimitBytes: 512_000)
        ]
        XCTAssertEqual(SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(pureCustom), pureCustom)

        // 6. GlobalSettings.init(from:) automatically invokes migration when decoding legacy 4 presets
        let legacyFourJSON = """
        {
          "speedLimitPresets": [
            {"id": "preset_unlimited", "name": "不限速", "downloadLimitBytes": 0, "uploadLimitBytes": 0},
            {"id": "preset_light", "name": "日常轻限", "downloadLimitBytes": 10485760, "uploadLimitBytes": 5242880},
            {"id": "preset_seed_cap", "name": "保种控上", "downloadLimitBytes": 0, "uploadLimitBytes": 10485760},
            {"id": "preset_eco", "name": "观影低占", "downloadLimitBytes": 2097152, "uploadLimitBytes": 1048576}
          ]
        }
        """
        let migratedSettings = try JSONDecoder().decode(GlobalSettings.self, from: Data(legacyFourJSON.utf8))
        XCTAssertEqual(migratedSettings.speedLimitPresets, defaults)

        let customJSON = """
        {
          "speedLimitPresets": [
            {"id": "preset_unlimited", "name": "不限速", "downloadLimitBytes": 0, "uploadLimitBytes": 0},
            {"id": "custom-1", "name": "自定义", "downloadLimitBytes": 1048576, "uploadLimitBytes": 524288}
          ]
        }
        """
        let customSettings = try JSONDecoder().decode(GlobalSettings.self, from: Data(customJSON.utf8))
        XCTAssertEqual(customSettings.speedLimitPresets.map(\.id), ["preset_unlimited", "custom-1"])
    }

    // MARK: - Cross-Platform JSON & Backward Compatibility Tests

    func testPTWorkflowModelsCrossPlatformJSONRoundTrip() throws {
        // Simulated payload produced by Android Kotlinx Serialization (including legacy H&R keys for backward compat)
        let crossPlatformJSON = """
        {
          "savedFilterPresets": [
            {
              "id": "preset-1",
              "name": "低分享率大种",
              "statusKey": "seeding",
              "category": "Movies",
              "tag": "4K",
              "trackerDomain": "tracker.alpha.example",
              "sortField": "ratio",
              "sortAscending": true,
              "minRatio": 0.1,
              "maxRatio": 1.0,
              "minSizeBytes": 53687091200,
              "maxSizeBytes": 214748364800,
              "inactiveDaysMin": 30,
              "maxSeeders": 3,
              "hrFilterMode": "atRisk"
            }
          ],
          "speedLimitPresets": [
            {
              "id": "preset_anti_ban",
              "name": "防封上传",
              "downloadLimitBytes": 0,
              "uploadLimitBytes": 1572864
            }
          ],
          "addTorrentPresets": [
            {
              "id": "add-1",
              "name": "电影默认",
              "savePath": "/data/movies",
              "category": "Movies",
              "tags": ["PT", "4K"],
              "paused": true,
              "skipHashCheck": false,
              "autoTmm": true,
              "sequentialDownload": true,
              "firstLastPiecePrio": true,
              "downloadLimitBytes": 20971520,
              "uploadLimitBytes": 10485760,
              "serverId": "srv-1"
            }
          ],
          "siteHRRules": [
            {
              "id": "hr-1",
              "trackerDomain": "tracker.alpha.example",
              "displayName": "Alpha",
              "minSeedingHours": 72.0,
              "minRatio": 1.0,
              "satisfyMode": "all",
              "enabled": true
            }
          ],
          "showHRBadgesInList": false,
          "showSavedViewBar": false,
          "savedFilter": {
            "selectedCategories": ["Movies"],
            "numeric": {
              "minRatio": 0.5,
              "hrFilterMode": "satisfied"
            },
            "activePresetId": "preset-1"
          }
        }
        """

        // Legacy H&R fields in JSON must be ignored cleanly without throwing
        let decoded = try JSONDecoder().decode(GlobalSettings.self, from: Data(crossPlatformJSON.utf8))
        XCTAssertEqual(decoded.savedFilterPresets.count, 1)
        XCTAssertEqual(decoded.savedFilterPresets[0].minSizeBytes, 53_687_091_200)
        XCTAssertEqual(decoded.savedFilterPresets[0].toNumericCriteria().activeCount, 6)

        XCTAssertEqual(decoded.speedLimitPresets.count, 1)
        XCTAssertEqual(decoded.speedLimitPresets[0].id, "preset_anti_ban")
        XCTAssertEqual(decoded.speedLimitPresets[0].uploadLimitBytes, 1_572_864)

        XCTAssertEqual(decoded.addTorrentPresets.count, 1)
        XCTAssertEqual(decoded.addTorrentPresets[0].tags, ["PT", "4K"])
        XCTAssertEqual(decoded.addTorrentPresets[0].autoTmm, true)
        XCTAssertTrue(decoded.addTorrentPresets[0].paused)
        XCTAssertTrue(decoded.addTorrentPresets[0].sequentialDownload)
        XCTAssertTrue(decoded.addTorrentPresets[0].firstLastPiecePrio)

        XCTAssertFalse(decoded.showSavedViewBar)
        XCTAssertEqual(decoded.savedFilter.numeric.minRatio, 0.5)
        XCTAssertEqual(decoded.savedFilter.numeric.activeCount, 1)
        XCTAssertEqual(decoded.savedFilter.activePresetId, "preset-1")
        XCTAssertFalse(decoded.savedFilter.isEmpty)

        // Encode back and verify JSON keys stay exact & removed H&R keys are no longer emitted
        let reEncoded = try JSONEncoder().encode(decoded)
        let roundTripped = try JSONDecoder().decode(GlobalSettings.self, from: reEncoded)
        XCTAssertEqual(roundTripped, decoded)

        let rawObject = try XCTUnwrap(JSONSerialization.jsonObject(with: reEncoded) as? [String: Any])
        XCTAssertNil(rawObject["siteHRRules"])
        XCTAssertNil(rawObject["showHRBadgesInList"])
        let presetsArr = try XCTUnwrap(rawObject["savedFilterPresets"] as? [[String: Any]])
        XCTAssertNil(presetsArr.first?["hrFilterMode"])
        XCTAssertEqual(presetsArr.first?["inactiveDaysMin"] as? Int, 30)
    }

    func testLegacyGlobalSettingsAndFilterStateBackwardCompatibility() throws {
        // Legacy pre-Phase-2 payload with none of the new PT workflow fields
        let legacyJSON = """
        {
          "pollingIntervalSeconds": 5.0,
          "themeAccentHex": "#FF9F0A",
          "savedFilter": {
            "selectedTrackers": ["tracker.legacy.example"],
            "onlyTrackerIssues": true
          }
        }
        """

        let decoded = try JSONDecoder().decode(GlobalSettings.self, from: Data(legacyJSON.utf8))
        XCTAssertEqual(decoded.pollingIntervalSeconds, 5.0)
        XCTAssertEqual(decoded.themeAccentHex, "#FF9F0A")
        XCTAssertTrue(decoded.savedFilterPresets.isEmpty)
        XCTAssertEqual(decoded.speedLimitPresets, SpeedLimitPreset.defaultPresets)
        XCTAssertEqual(decoded.speedLimitPresets.count, 3)
        XCTAssertEqual(decoded.speedLimitPresets.map(\.id), [
            "preset_unlimited",
            "preset_anti_ban",
            "preset_daily_seed"
        ])
        XCTAssertTrue(decoded.addTorrentPresets.isEmpty)
        XCTAssertTrue(decoded.showSavedViewBar)
        XCTAssertEqual(decoded.savedFilter.selectedTrackers, ["tracker.legacy.example"])
        XCTAssertTrue(decoded.savedFilter.onlyTrackerIssues)
        XCTAssertTrue(decoded.savedFilter.numeric.isEmpty)
        XCTAssertNil(decoded.savedFilter.activePresetId)

        // BackupArchive round-trip preserves all PT workflow settings
        var configured = GlobalSettings()
        configured.savedFilterPresets = [
            SavedFilterPreset(id: "sv-1", name: "测试视图", maxRatio: 0.8)
        ]
        configured.addTorrentPresets = [
            AddTorrentPreset(id: "ap-1", name: "剧集", savePath: "/data/tv", category: "TV", tags: ["HD"])
        ]

        let backupData = try PersistenceService.exportBackupData(servers: [], settings: configured)
        let restored = try PersistenceService.importBackupData(backupData)
        XCTAssertEqual(restored.savedGlobalData.savedFilterPresets, configured.savedFilterPresets)
        XCTAssertEqual(restored.savedGlobalData.addTorrentPresets, configured.addTorrentPresets)
        XCTAssertEqual(restored.savedGlobalData.speedLimitPresets, SpeedLimitPreset.defaultPresets)
    }
}
