package io.github.almightymutsum1.torrdeck.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.PathSuggestionEngine
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.HRSatisfyMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.SavedFilterPreset
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRDeleteWarningBanner
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRDetailProgressCard
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRStatusChip
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.AddPresetSelectorRow
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.NumericFilterEditorSection
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.SavedViewChipBar
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.SmartPathPickerChips
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentRowCard
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class PTWorkflowTorrentsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleTorrent(
        id: String = "srv1:hash1",
        name: String = "Ubuntu.24.04.LTS.ISO",
        trackerDomain: String = "tracker.example.org",
        seedingTime: Long = 3600L * 10L,
        ratio: Double = 0.45
    ): TorrentItem = TorrentItem(
        id = id,
        serverID = "srv1",
        serverType = ServerType.QBITTORRENT,
        hash = id.substringAfter(':'),
        name = name,
        size = 4_294_967_296L,
        totalSize = 4_294_967_296L,
        progress = 1.0,
        state = TorrentUnifiedState.UPLOADING,
        rawState = "uploading",
        dlSpeed = 0L,
        upSpeed = 524_288L,
        eta = 8_640_000L,
        ratio = ratio,
        category = "linux",
        tags = listOf("iso"),
        savePath = "/downloads/linux",
        contentPath = "/downloads/linux/Ubuntu.24.04.LTS.ISO",
        tracker = "https://$trackerDomain/announce",
        trackersCount = 1,
        numSeeds = 12,
        numComplete = 40,
        numLeechs = 2,
        numIncomplete = 3,
        downloaded = 4_294_967_296L,
        uploaded = (4_294_967_296L * ratio).toLong(),
        amountLeft = 0L,
        addedOn = 1_700_000_000L,
        completionOn = 1_700_001_000L,
        lastActivity = 1_700_010_000L,
        timeActive = seedingTime,
        seedingTime = seedingTime,
        availability = 1.0,
        priority = 0,
        autoTmm = false,
        forceStart = false,
        superSeeding = false,
        sequentialDownload = false,
        firstLastPiecePrio = false,
        dlLimit = 0L,
        upLimit = 0L,
        ratioLimit = -2.0,
        seedingTimeLimit = -2L,
        magnetUri = "",
        comment = "",
        errorString = "",
        trackerDomain = trackerDomain
    )

    @Test
    fun savedViewChipBar_appliesClearsSavesAndManagesPresets() {
        val customPreset = SavedFilterPreset(
            id = "custom_big_low_ratio",
            name = "大体积低分享",
            maxRatio = 1.0,
            minSizeBytes = 50L * 1024L * 1024L * 1024L
        )
        var activePresetId by mutableStateOf<String?>(null)
        val appliedIds = mutableListOf<String>()
        var clearedCount = 0
        var saveClicked = false
        var manageClicked = false

        composeRule.setContent {
            TorrDeckTheme {
                SavedViewChipBar(
                    savedPresets = listOf(customPreset),
                    activePresetId = activePresetId,
                    onApplyPreset = { preset ->
                        appliedIds.add(preset.id)
                        activePresetId = preset.id
                    },
                    onClearPreset = {
                        clearedCount++
                        activePresetId = null
                    },
                    onRequestSaveCurrent = { saveClicked = true },
                    onOpenManageSheet = { manageClicked = true }
                )
            }
        }

        val firstBuiltIn = SavedViewEngine.builtInViews.first()
        composeRule.onNodeWithTag("saved_view_chip_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("saved_view_chip_${firstBuiltIn.id}").assertIsDisplayed().performClick()
        assertEquals(listOf(firstBuiltIn.preset.id), appliedIds)

        // Tapping the already-active built-in chip clears it
        composeRule.onNodeWithTag("saved_view_chip_${firstBuiltIn.id}").performClick()
        assertEquals(1, clearedCount)

        // Scroll to custom preset, save current button, and manage button
        composeRule.onNodeWithTag("saved_view_chip_bar")
            .performScrollToNode(hasTestTag("saved_view_chip_${customPreset.id}"))
        composeRule.onNodeWithTag("saved_view_chip_${customPreset.id}").performClick()
        assertEquals(customPreset.id, activePresetId)

        composeRule.onNodeWithTag("saved_view_chip_bar")
            .performScrollToNode(hasTestTag("saved_view_save_current_chip"))
        composeRule.onNodeWithTag("saved_view_save_current_chip").performClick()
        assertTrue(saveClicked)

        composeRule.onNodeWithTag("saved_view_chip_bar")
            .performScrollToNode(hasTestTag("saved_view_manage_button"))
        composeRule.onNodeWithTag("saved_view_manage_button").performClick()
        assertTrue(manageClicked)
    }

    @Test
    fun numericFilterEditorSection_updatesCriteriaAndClears() {
        var criteria by mutableStateOf(NumericFilterCriteria())

        composeRule.setContent {
            TorrDeckTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    NumericFilterEditorSection(
                        criteria = criteria,
                        hasHRRules = true,
                        onChange = { criteria = it }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("numeric_filter_editor_section").assertIsDisplayed()
        composeRule.onNodeWithTag("numeric_ratio_lt_1_0").performScrollTo().performClick()
        assertEquals(1.0, criteria.maxRatio ?: -1.0, 1e-6)

        composeRule.onNodeWithTag("numeric_size_ge_50g").performScrollTo().performClick()
        assertEquals(50L * 1024L * 1024L * 1024L, criteria.minSizeBytes)

        composeRule.onNodeWithTag("numeric_hr_mode_at_risk").performScrollTo().performClick()
        assertEquals(HRFilterMode.AT_RISK, criteria.hrFilterMode)
        assertEquals(3, criteria.activeCount)

        composeRule.onNodeWithTag("numeric_filter_clear_button").performScrollTo().performClick()
        assertTrue(criteria.isEmpty)
        assertEquals(0, criteria.activeCount)
    }

    @Test
    fun hrDeleteWarningBanner_showsWhenAtRiskAndHidesWhenSafe() {
        val rule = SiteHRRule(
            id = "rule_1",
            trackerDomain = "tracker.example.org",
            displayName = "ExamplePT",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY,
            enabled = true
        )
        val atRiskTorrent = sampleTorrent(seedingTime = 3600L * 12L, ratio = 0.25)
        val safeTorrent = sampleTorrent(id = "srv1:hash2", seedingTime = 3600L * 100L, ratio = 2.0)
        var summary by mutableStateOf(
            HRGuardEngine.summarizeDeleteRisk(listOf(atRiskTorrent), listOf(rule))
        )

        composeRule.setContent {
            TorrDeckTheme {
                HRDeleteWarningBanner(summary = summary)
            }
        }

        composeRule.onNodeWithTag("hr_delete_warning_banner").assertIsDisplayed()
        composeRule.onNodeWithText("H&R 风险警告：1 个种子尚未达标").assertIsDisplayed()

        composeRule.runOnIdle {
            summary = HRGuardEngine.summarizeDeleteRisk(listOf(safeTorrent), listOf(rule))
        }
        composeRule.onNodeWithTag("hr_delete_warning_banner").assertDoesNotExist()
    }

    @Test
    fun hrStatusChipAndTorrentRowCard_renderAtRiskSatisfiedAndDetailCard() {
        val rule = SiteHRRule(
            id = "rule_1",
            trackerDomain = "tracker.example.org",
            displayName = "ExamplePT",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY,
            enabled = true
        )
        val index = HRGuardEngine.buildIndex(listOf(rule))
        val atRiskTorrent = sampleTorrent(id = "srv1:risk", seedingTime = 3600L * 24L, ratio = 0.3)
        val satisfiedTorrent = sampleTorrent(id = "srv1:safe", seedingTime = 3600L * 80L, ratio = 1.5)
        val atRiskEval = HRGuardEngine.evaluate(atRiskTorrent, index)
        val satisfiedEval = HRGuardEngine.evaluate(satisfiedTorrent, index)
        var syncedClicked = false

        composeRule.setContent {
            TorrDeckTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    TorrentRowCard(
                        torrent = atRiskTorrent,
                        isMultiSelectMode = false,
                        isSelected = false,
                        hrEvaluation = atRiskEval
                    )
                    HRStatusChip(evaluation = satisfiedEval, compact = true)
                    HRDetailProgressCard(
                        evaluation = atRiskEval,
                        onSyncShareLimits = { syncedClicked = true }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("torrent_row_card_srv1:risk").assertIsDisplayed()
        composeRule.onNode(
            hasTestTag("hr_status_chip_at_risk") and hasAnyAncestor(hasTestTag("torrent_row_card_srv1:risk"))
        ).assertIsDisplayed()
        composeRule.onAllNodesWithTag("hr_status_chip_at_risk").assertCountEquals(2)
        composeRule.onNodeWithTag("hr_status_chip_satisfied").assertIsDisplayed()
        composeRule.onNodeWithTag("hr_detail_progress_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("hr_detail_sync_limits_button").performScrollTo().performClick()
        assertTrue(syncedClicked)
    }

    @Test
    fun addPresetSelectorRowAndSmartPathPickerChips_triggerCallbacks() {
        val preset = AddTorrentPreset(
            id = "preset_4k",
            name = "4K 保种",
            savePath = "/downloads/movies/4k",
            category = "movies",
            tags = listOf("4k", "pt"),
            paused = true,
            downloadLimitBytes = 10_240_000L
        )
        val suggestions = listOf(
            PathSuggestionEngine.PathSuggestion(
                path = "/downloads/movies/4k",
                torrentCount = 18,
                sourceLabel = "分类"
            ),
            PathSuggestionEngine.PathSuggestion(
                path = "/downloads/tv",
                torrentCount = 7,
                sourceLabel = "常用"
            )
        )
        var selectedPreset by mutableStateOf<AddTorrentPreset?>(null)
        var selectedPath by mutableStateOf("")
        var saveCurrentCalled = false
        var manageCalled = false

        composeRule.setContent {
            TorrDeckTheme {
                Column {
                    AddPresetSelectorRow(
                        presets = listOf(preset),
                        selectedPresetId = selectedPreset?.id,
                        onSelectPreset = { selectedPreset = it },
                        onRequestSaveCurrent = { saveCurrentCalled = true },
                        onManagePresets = { manageCalled = true }
                    )
                    SmartPathPickerChips(
                        suggestions = suggestions,
                        currentPath = selectedPath,
                        onSelectPath = { selectedPath = it }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("add_preset_selector_section").assertIsDisplayed()
        composeRule.onNodeWithTag("add_preset_chip_preset_4k").performClick()
        assertEquals("preset_4k", selectedPreset?.id)

        composeRule.onNodeWithTag("add_preset_selector_row")
            .performScrollToNode(hasTestTag("add_preset_save_current_chip"))
        composeRule.onNodeWithTag("add_preset_save_current_chip").performClick()
        assertTrue(saveCurrentCalled)

        composeRule.onNodeWithTag("add_preset_manage_button").performClick()
        assertTrue(manageCalled)

        composeRule.onNodeWithTag("smart_path_picker_chips").assertIsDisplayed()
        composeRule.onNodeWithTag("smart_path_chip_0").performClick()
        assertEquals("/downloads/movies/4k", selectedPath)

        composeRule.onNodeWithTag("smart_path_chip_1").performClick()
        assertEquals("/downloads/tv", selectedPath)
    }
}
