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
    // MARK: - HRGuardEngine Tests

    func testHRDomainNormalizationAndIndexLookup() {
        XCTAssertEqual(
            HRGuardEngine.normalizeDomain("  HTTPS://WWW.Tracker.Example.ORG:8443/announce?passkey=secret#frag  "),
            "tracker.example.org"
        )
        XCTAssertEqual(HRGuardEngine.normalizeDomain("udp://tracker.open.org:6969/announce"), "tracker.open.org")
        XCTAssertEqual(HRGuardEngine.normalizeDomain("user:pass@www.Site.Net.:443/path"), "site.net")
        XCTAssertEqual(HRGuardEngine.normalizeDomain("http://[2001:db8::1]:8080/announce"), "2001:db8::1")
        XCTAssertEqual(HRGuardEngine.normalizeDomain("  *  "), "*")
        XCTAssertEqual(HRGuardEngine.normalizeDomain("   "), "")
        XCTAssertEqual(HRGuardEngine.normalizeDomain("无 Tracker"), "")

        let disabledRule = SiteHRRule(
            id: "r-disabled",
            trackerDomain: "tracker.alpha.example",
            displayName: "Disabled",
            minSeedingHours: 24,
            minRatio: 1.0,
            satisfyMode: .any,
            enabled: false
        )
        let firstAlpha = SiteHRRule(
            id: "r-alpha-1",
            trackerDomain: "https://www.tracker.alpha.example:443/announce",
            displayName: "Alpha",
            minSeedingHours: 72,
            minRatio: 1.0,
            satisfyMode: .any,
            enabled: true
        )
        let dupAlpha = SiteHRRule(
            id: "r-alpha-2",
            trackerDomain: "tracker.alpha.example",
            displayName: "Alpha Duplicate",
            minSeedingHours: 168,
            minRatio: 2.0,
            satisfyMode: .all,
            enabled: true
        )
        let wildcard = SiteHRRule(
            id: "r-wild",
            trackerDomain: "*",
            displayName: "全局默认",
            minSeedingHours: 48,
            minRatio: 1.0,
            satisfyMode: .any,
            enabled: true
        )

        let index = HRGuardEngine.buildIndex(rules: [disabledRule, firstAlpha, dupAlpha, wildcard])
        XCTAssertFalse(index.isEmpty)
        XCTAssertTrue(index.hasRules)
        XCTAssertEqual(index.match(trackerDomain: "TRACKER.ALPHA.EXAMPLE")?.id, "r-alpha-1")
        XCTAssertEqual(index.match(trackerDomain: "tracker.unknown.example")?.id, "r-wild")
        XCTAssertTrue(HRGuardEngine.buildIndex(rules: [disabledRule]).isEmpty)
    }

    func testHREvaluationAnyAllWildcardAndThresholdEdgeCases() {
        let anyRule = SiteHRRule(
            id: "r-any",
            trackerDomain: "tracker.any.example",
            displayName: "AnySite",
            minSeedingHours: 72,
            minRatio: 1.0,
            satisfyMode: .any,
            enabled: true
        )
        let allRule = SiteHRRule(
            id: "r-all",
            trackerDomain: "tracker.all.example",
            displayName: "AllSite",
            minSeedingHours: 72,
            minRatio: 1.0,
            satisfyMode: .all,
            enabled: true
        )
        let timeOnlyRule = SiteHRRule(
            id: "r-time-only",
            trackerDomain: "tracker.time.example",
            displayName: "TimeOnly",
            minSeedingHours: 48,
            minRatio: 0.0,
            satisfyMode: .any,
            enabled: true
        )
        let ratioOnlyRule = SiteHRRule(
            id: "r-ratio-only",
            trackerDomain: "tracker.ratio.example",
            displayName: "RatioOnly",
            minSeedingHours: 0.0,
            minRatio: 1.5,
            satisfyMode: .any,
            enabled: true
        )
        let index = HRGuardEngine.buildIndex(rules: [anyRule, allRule, timeOnlyRule, ratioOnlyRule])

        // 1. No rule matched -> untracked
        let unmatched = PTWorkflowTestFixtures.makeTorrent(tracker: "https://other.example/announce")
        let unmatchedEval: HREvaluation = HRGuardEngine.evaluate(torrent: unmatched, index: index)
        XCTAssertEqual(unmatchedEval.state, HRStateKind.untracked)
        XCTAssertNil(unmatchedEval.matchedRule)

        // 2. Unstarted torrent (downloaded == 0 && progress == 0 && seedingTime == 0) -> untracked
        let unstarted = PTWorkflowTestFixtures.makeTorrent(
            progress: 0.0,
            ratio: 0.0,
            tracker: "https://tracker.any.example/announce",
            downloaded: 0,
            seedingTime: 0
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: unstarted, index: index).state, .untracked)

        // 3. ANY mode: neither met -> atRisk
        let anyRisk = PTWorkflowTestFixtures.makeTorrent(
            ratio: 0.4,
            tracker: "https://tracker.any.example/announce",
            seedingTime: 36 * 3600
        )
        let anyRiskEval = HRGuardEngine.evaluate(torrent: anyRisk, index: index)
        XCTAssertEqual(anyRiskEval.state, .atRisk)
        XCTAssertEqual(anyRiskEval.matchedRule?.id, "r-any")
        XCTAssertEqual(anyRiskEval.requiredSeedingSeconds, 72 * 3600)
        XCTAssertEqual(anyRiskEval.remainingSeedingSeconds, 36 * 3600)
        XCTAssertEqual(anyRiskEval.timeProgress, 0.5, accuracy: 0.0001)
        XCTAssertEqual(anyRiskEval.ratioProgress, 0.4, accuracy: 0.0001)
        XCTAssertFalse(anyRiskEval.satisfiedByTime)
        XCTAssertFalse(anyRiskEval.satisfiedByRatio)

        // 4. ANY mode: ratio satisfied only -> satisfied
        let anyByRatio = PTWorkflowTestFixtures.makeTorrent(
            ratio: 1.25,
            tracker: "https://tracker.any.example/announce",
            seedingTime: 1000
        )
        let anyByRatioEval = HRGuardEngine.evaluate(torrent: anyByRatio, index: index)
        XCTAssertEqual(anyByRatioEval.state, .satisfied)
        XCTAssertFalse(anyByRatioEval.satisfiedByTime)
        XCTAssertTrue(anyByRatioEval.satisfiedByRatio)
        XCTAssertEqual(anyByRatioEval.ratioProgress, 1.0, accuracy: 0.0001)

        // 5. ANY mode: time satisfied only -> satisfied
        let anyByTime = PTWorkflowTestFixtures.makeTorrent(
            ratio: 0.1,
            tracker: "https://tracker.any.example/announce",
            seedingTime: 80 * 3600
        )
        let anyByTimeEval = HRGuardEngine.evaluate(torrent: anyByTime, index: index)
        XCTAssertEqual(anyByTimeEval.state, .satisfied)
        XCTAssertTrue(anyByTimeEval.satisfiedByTime)
        XCTAssertFalse(anyByTimeEval.satisfiedByRatio)
        XCTAssertEqual(anyByTimeEval.remainingSeedingSeconds, 0)
        XCTAssertEqual(anyByTimeEval.timeProgress, 1.0, accuracy: 0.0001)

        // 6. ALL mode: only time met -> still atRisk
        let allOnlyTime = PTWorkflowTestFixtures.makeTorrent(
            ratio: 0.9,
            tracker: "https://tracker.all.example/announce",
            seedingTime: 100 * 3600
        )
        let allOnlyTimeEval = HRGuardEngine.evaluate(torrent: allOnlyTime, index: index)
        XCTAssertEqual(allOnlyTimeEval.state, .atRisk)
        XCTAssertTrue(allOnlyTimeEval.satisfiedByTime)
        XCTAssertFalse(allOnlyTimeEval.satisfiedByRatio)

        // 7. ALL mode: both met -> satisfied
        let allBoth = PTWorkflowTestFixtures.makeTorrent(
            ratio: 1.0,
            tracker: "https://tracker.all.example/announce",
            seedingTime: 72 * 3600
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: allBoth, index: index).state, .satisfied)

        // 8. Time-only rule (minRatio == 0) in ANY mode must NOT auto-satisfy before seeding hours met
        let timeOnlyRisk = PTWorkflowTestFixtures.makeTorrent(
            ratio: 5.0,
            tracker: "https://tracker.time.example/announce",
            seedingTime: 10 * 3600
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: timeOnlyRisk, index: index).state, .atRisk)
        let timeOnlyPass = PTWorkflowTestFixtures.makeTorrent(
            ratio: 0.0,
            tracker: "https://tracker.time.example/announce",
            seedingTime: 48 * 3600
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: timeOnlyPass, index: index).state, .satisfied)

        // 9. Ratio-only rule (minSeedingHours == 0) in ANY mode must NOT auto-satisfy before ratio met
        let ratioOnlyRisk = PTWorkflowTestFixtures.makeTorrent(
            ratio: 1.2,
            tracker: "https://tracker.ratio.example/announce",
            seedingTime: 500 * 3600
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: ratioOnlyRisk, index: index).state, .atRisk)
        let ratioOnlyPass = PTWorkflowTestFixtures.makeTorrent(
            ratio: 1.5,
            tracker: "https://tracker.ratio.example/announce",
            seedingTime: 60
        )
        XCTAssertEqual(HRGuardEngine.evaluate(torrent: ratioOnlyPass, index: index).state, .satisfied)

        // 10. Negative/NaN resilience
        let weirdTorrent = PTWorkflowTestFixtures.makeTorrent(
            progress: 0.2,
            ratio: .nan,
            tracker: "https://tracker.any.example/announce",
            downloaded: 0,
            seedingTime: -100
        )
        let weirdEval = HRGuardEngine.evaluate(torrent: weirdTorrent, index: index)
        XCTAssertEqual(weirdEval.state, .atRisk)
        XCTAssertEqual(weirdEval.seedingSeconds, 0)
        XCTAssertEqual(weirdEval.currentRatio, 0.0, accuracy: 0.0001)
    }

    func testHRDeleteWarningSummaryAndTemplates() {
        let rules = [
            SiteHRRule(
                id: "r1",
                trackerDomain: "tracker.alpha.example",
                displayName: "Alpha",
                minSeedingHours: 72,
                minRatio: 1.0,
                satisfyMode: .any,
                enabled: true
            ),
            SiteHRRule(
                id: "r-wild",
                trackerDomain: "*",
                displayName: "全局规则",
                minSeedingHours: 120,
                minRatio: 1.0,
                satisfyMode: .any,
                enabled: true
            )
        ]

        let riskA = PTWorkflowTestFixtures.makeTorrent(
            hash: "h1",
            ratio: 0.2,
            tracker: "https://tracker.alpha.example/announce",
            seedingTime: 12 * 3600 // 60h left
        )
        let riskB = PTWorkflowTestFixtures.makeTorrent(
            hash: "h2",
            ratio: 0.1,
            tracker: "https://tracker.beta.example/announce",
            seedingTime: 20 * 3600 // 100h left via wildcard
        )
        let safeC = PTWorkflowTestFixtures.makeTorrent(
            hash: "h3",
            ratio: 2.0,
            tracker: "https://tracker.alpha.example/announce",
            seedingTime: 1 * 3600
        )
        let unstarted = PTWorkflowTestFixtures.makeTorrent(
            hash: "h4",
            progress: 0,
            ratio: 0,
            tracker: "https://tracker.alpha.example/announce",
            downloaded: 0,
            seedingTime: 0
        )

        let summary: HRDeleteWarningSummary = HRGuardEngine.summarizeDeleteRisk(
            torrents: [riskA, riskB, safeC, unstarted],
            rules: rules
        )
        XCTAssertTrue(summary.hasRisk)
        XCTAssertEqual(summary.atRiskCount, 2)
        XCTAssertEqual(summary.atRiskTorrents.map(\.hash), ["h1", "h2"])
        XCTAssertEqual(summary.maxRemainingSeconds, 100 * 3600)
        XCTAssertEqual(summary.affectedSites, ["tracker.alpha.example", "tracker.beta.example"])

        let safeSummary = HRGuardEngine.summarizeDeleteRisk(torrents: [safeC, unstarted], rules: rules)
        XCTAssertFalse(safeSummary.hasRisk)
        XCTAssertEqual(safeSummary, .empty)

        // Templates validation: 5 neutral templates with no hardcoded site domains
        let templates: [HRRuleTemplate] = HRGuardEngine.templates
        XCTAssertEqual(templates.count, 5)
        XCTAssertTrue(templates.contains(where: { $0.satisfyMode == .any }))
        XCTAssertTrue(templates.contains(where: { $0.satisfyMode == .all }))
        XCTAssertTrue(templates.allSatisfy { !$0.name.isEmpty && $0.minSeedingHours > 0 && $0.minRatio > 0 })
    }

    // MARK: - SavedViewEngine Tests

    func testBuiltInSavedViewsAndNumericCriteriaMatching() {
        let views: [BuiltInSavedView] = SavedViewEngine.builtInViews
        XCTAssertEqual(views.map(\.id), [
            "builtin_hr_risk",
            "builtin_stale_30d",
            "builtin_low_ratio",
            "builtin_large_50g",
            "builtin_rare_seeds"
        ])

        let now: Int64 = 1_750_000_000
        let hrIndex = HRGuardEngine.buildIndex(rules: [
            SiteHRRule(
                id: "r1",
                trackerDomain: "tracker.alpha.example",
                displayName: "Alpha",
                minSeedingHours: 72,
                minRatio: 1.0,
                satisfyMode: .any,
                enabled: true
            )
        ])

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
            hrIndex: hrIndex,
            nowEpochSeconds: now,
            isTransmission: false
        ))

        // Ratio boundary: < 1.0 excludes exact 1.0; >= 1.0 includes exact 1.0
        let exactOne = PTWorkflowTestFixtures.makeTorrent(ratio: 1.0)
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: exactOne,
            criteria: NumericFilterCriteria(maxRatio: 1.0),
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: exactOne,
            criteria: NumericFilterCriteria(minRatio: 1.0),
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: baseTorrent,
            criteria: NumericFilterCriteria(minRatio: 0.5, maxRatio: 1.0),
            hrIndex: .empty,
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
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: exact50G,
            criteria: NumericFilterCriteria(minSizeBytes: fiftyGiB),
            hrIndex: .empty,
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
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: activeRecent,
            criteria: staleCriteria,
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: unknownTimestamps,
            criteria: staleCriteria,
            hrIndex: .empty,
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
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: commonQb,
            criteria: rareCriteria,
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: unknownQb,
            criteria: rareCriteria,
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: rareQb,
            criteria: rareCriteria,
            hrIndex: .empty,
            nowEpochSeconds: now,
            isTransmission: true
        ))

        // HR filter modes
        let satisfiedTorrent = PTWorkflowTestFixtures.makeTorrent(
            ratio: 2.0,
            tracker: "https://tracker.alpha.example/announce",
            seedingTime: 100
        )
        let untrackedTorrent = PTWorkflowTestFixtures.makeTorrent(
            tracker: "https://tracker.other.example/announce"
        )
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: baseTorrent,
            criteria: NumericFilterCriteria(hrFilterMode: .atRisk),
            hrIndex: hrIndex,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: satisfiedTorrent,
            criteria: NumericFilterCriteria(hrFilterMode: .atRisk),
            hrIndex: hrIndex,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertTrue(SavedViewEngine.matchesNumericCriteria(
            torrent: satisfiedTorrent,
            criteria: NumericFilterCriteria(hrFilterMode: .satisfied),
            hrIndex: hrIndex,
            nowEpochSeconds: now,
            isTransmission: false
        ))
        XCTAssertFalse(SavedViewEngine.matchesNumericCriteria(
            torrent: untrackedTorrent,
            criteria: NumericFilterCriteria(hrFilterMode: .satisfied),
            hrIndex: hrIndex,
            nowEpochSeconds: now,
            isTransmission: false
        ))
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
                maxSeeders: 5,
                hrFilterMode: .atRisk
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

    // MARK: - Cross-Platform JSON & Backward Compatibility Tests

    func testPTWorkflowModelsCrossPlatformJSONRoundTrip() throws {
        // Simulated payload produced by Android Kotlinx Serialization matching contract #12 verbatim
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
              "id": "preset_light",
              "name": "日常轻限",
              "downloadLimitBytes": 10485760,
              "uploadLimitBytes": 5242880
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

        let decoded = try JSONDecoder().decode(GlobalSettings.self, from: Data(crossPlatformJSON.utf8))
        XCTAssertEqual(decoded.savedFilterPresets.count, 1)
        XCTAssertEqual(decoded.savedFilterPresets[0].hrFilterMode, .atRisk)
        XCTAssertEqual(decoded.savedFilterPresets[0].minSizeBytes, 53_687_091_200)
        XCTAssertEqual(decoded.savedFilterPresets[0].toNumericCriteria().activeCount, 7)

        XCTAssertEqual(decoded.speedLimitPresets.count, 1)
        XCTAssertEqual(decoded.speedLimitPresets[0].downloadLimitBytes, 10_485_760)

        XCTAssertEqual(decoded.addTorrentPresets.count, 1)
        XCTAssertEqual(decoded.addTorrentPresets[0].tags, ["PT", "4K"])
        XCTAssertEqual(decoded.addTorrentPresets[0].autoTmm, true)
        XCTAssertTrue(decoded.addTorrentPresets[0].paused)
        XCTAssertTrue(decoded.addTorrentPresets[0].sequentialDownload)
        XCTAssertTrue(decoded.addTorrentPresets[0].firstLastPiecePrio)

        XCTAssertEqual(decoded.siteHRRules.count, 1)
        XCTAssertEqual(decoded.siteHRRules[0].satisfyMode, .all)
        XCTAssertFalse(decoded.showHRBadgesInList)
        XCTAssertFalse(decoded.showSavedViewBar)
        XCTAssertEqual(decoded.savedFilter.numeric.minRatio, 0.5)
        XCTAssertEqual(decoded.savedFilter.numeric.hrFilterMode, .satisfied)
        XCTAssertEqual(decoded.savedFilter.activePresetId, "preset-1")
        XCTAssertFalse(decoded.savedFilter.isEmpty)

        // Encode back and verify JSON keys & raw enum strings stay exact
        let reEncoded = try JSONEncoder().encode(decoded)
        let roundTripped = try JSONDecoder().decode(GlobalSettings.self, from: reEncoded)
        XCTAssertEqual(roundTripped, decoded)

        let rawObject = try XCTUnwrap(JSONSerialization.jsonObject(with: reEncoded) as? [String: Any])
        let presetsArr = try XCTUnwrap(rawObject["savedFilterPresets"] as? [[String: Any]])
        XCTAssertEqual(presetsArr.first?["hrFilterMode"] as? String, "atRisk")
        let rulesArr = try XCTUnwrap(rawObject["siteHRRules"] as? [[String: Any]])
        XCTAssertEqual(rulesArr.first?["satisfyMode"] as? String, "all")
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
        XCTAssertEqual(decoded.speedLimitPresets.count, 4)
        XCTAssertEqual(decoded.speedLimitPresets.map(\.id), [
            "preset_unlimited",
            "preset_light",
            "preset_seed_cap",
            "preset_eco"
        ])
        XCTAssertTrue(decoded.addTorrentPresets.isEmpty)
        XCTAssertTrue(decoded.siteHRRules.isEmpty)
        XCTAssertTrue(decoded.showHRBadgesInList)
        XCTAssertTrue(decoded.showSavedViewBar)
        XCTAssertEqual(decoded.savedFilter.selectedTrackers, ["tracker.legacy.example"])
        XCTAssertTrue(decoded.savedFilter.onlyTrackerIssues)
        XCTAssertTrue(decoded.savedFilter.numeric.isEmpty)
        XCTAssertNil(decoded.savedFilter.activePresetId)

        // BackupArchive round-trip preserves all Phase-2 settings
        var configured = GlobalSettings()
        configured.siteHRRules = [
            SiteHRRule(
                id: "hr-default",
                trackerDomain: "*",
                displayName: "全局",
                minSeedingHours: 72,
                minRatio: 1.0,
                satisfyMode: .any,
                enabled: true
            )
        ]
        configured.savedFilterPresets = [
            SavedFilterPreset(id: "sv-1", name: "测试视图", maxRatio: 0.8, hrFilterMode: .atRisk)
        ]
        configured.addTorrentPresets = [
            AddTorrentPreset(id: "ap-1", name: "剧集", savePath: "/data/tv", category: "TV", tags: ["HD"])
        ]

        let backupData = try PersistenceService.exportBackupData(servers: [], settings: configured)
        let restored = try PersistenceService.importBackupData(backupData)
        XCTAssertEqual(restored.savedGlobalData.siteHRRules, configured.siteHRRules)
        XCTAssertEqual(restored.savedGlobalData.savedFilterPresets, configured.savedFilterPresets)
        XCTAssertEqual(restored.savedGlobalData.addTorrentPresets, configured.addTorrentPresets)
        XCTAssertEqual(restored.savedGlobalData.speedLimitPresets, SpeedLimitPreset.defaultPresets)
    }
}
