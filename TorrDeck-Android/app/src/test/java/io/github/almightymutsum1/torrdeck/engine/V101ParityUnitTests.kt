package io.github.almightymutsum1.torrdeck.engine

import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.RedTorrentBadgeMode
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TrackerBadgeCalculator
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateCheckError
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateCheckResult
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateService
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppNavigationState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppTab
import io.github.almightymutsum1.torrdeck.ui.viewmodel.DataRoute
import io.github.almightymutsum1.torrdeck.ui.viewmodel.SettingsRoute
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ToolsRoute
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class V101ParityUnitTests {

    @Test
    fun testAppNavigationStateTabAndRouteTransitions() {
        var nav = AppNavigationState()
        assertEquals(AppTab.DATA, nav.selectedTab)
        assertTrue(nav.isViewingOverview)
        assertFalse(nav.isViewingTorrents)
        assertFalse(nav.canPopCurrentTab)

        nav = nav.openTorrents()
        assertEquals(AppTab.DATA, nav.selectedTab)
        assertTrue(nav.isViewingTorrents)
        assertEquals(listOf(DataRoute.Torrents), nav.dataPath)

        nav = nav.openTorrentDetail("srv::hash1")
        assertEquals("srv::hash1", nav.activeDetailTorrentID)
        assertEquals(
            listOf(DataRoute.Torrents, DataRoute.TorrentDetail("srv::hash1")),
            nav.dataPath
        )

        // Deduplicates Torrents when opening another detail
        nav = nav.openTorrentDetail("srv::hash2")
        assertEquals(
            listOf(DataRoute.Torrents, DataRoute.TorrentDetail("srv::hash2")),
            nav.dataPath
        )

        // Switching servers clears only torrent detail while keeping Torrents list open
        nav = nav.clearTorrentDetails()
        assertNull(nav.activeDetailTorrentID)
        assertTrue(nav.isViewingTorrents)
        assertEquals(listOf(DataRoute.Torrents), nav.dataPath)

        // Opening diagnostics preserves Data tab stack
        nav = nav.openTrackerDiagnostics()
        assertEquals(AppTab.TOOLS, nav.selectedTab)
        assertEquals(listOf(ToolsRoute.TrackerDiagnostics), nav.toolsPath)
        assertEquals(listOf(DataRoute.Torrents), nav.dataPath)

        // Context-aware servers/serverSettings push onto currently active tab and deduplicate
        nav = nav.openServersManagement()
        assertEquals(listOf(ToolsRoute.TrackerDiagnostics, ToolsRoute.Servers), nav.toolsPath)
        nav = nav.openServersManagement()
        assertEquals(listOf(ToolsRoute.TrackerDiagnostics, ToolsRoute.Servers), nav.toolsPath)

        // Switch to Settings tab, push About & ServerSettings, popToRoot preserves other tabs
        nav = nav.selectTab(AppTab.SETTINGS)
        nav = nav.openAbout().openServerSettings()
        assertEquals(listOf(SettingsRoute.About, SettingsRoute.ServerSettings), nav.settingsPath)
        nav = nav.selectTab(AppTab.SETTINGS) // re-tapping active tab pops to root
        assertTrue(nav.settingsPath.isEmpty())
        assertEquals(listOf(DataRoute.Torrents), nav.dataPath)

        // Open Overview resets Data stack
        nav = nav.openOverview()
        assertEquals(AppTab.DATA, nav.selectedTab)
        assertTrue(nav.isViewingOverview)
        assertTrue(nav.dataPath.isEmpty())
    }

    @Test
    fun testRedTorrentBadgeModeCalculationAndLegacyDecoding() {
        val decoded = TorrDeckJson.compact.decodeFromString(GlobalSettings.serializer(), "{}")
        assertEquals(RedTorrentBadgeMode.OFF, decoded.redTorrentBadgeMode)
        assertEquals(0, decoded.acknowledgedRedTorrentCount)

        // OFF always returns 0
        assertEquals(
            0,
            TrackerBadgeCalculator.tabBadgeCount(
                mode = RedTorrentBadgeMode.OFF,
                totalIssueCount = 15,
                diagnosedIssueIDs = setOf("a", "b"),
                acknowledgedIssueIDs = emptySet(),
                hasAcknowledgedInSession = false,
                persistedAcknowledgedCount = 0
            )
        )

        // ALWAYS returns total
        assertEquals(
            15,
            TrackerBadgeCalculator.tabBadgeCount(
                mode = RedTorrentBadgeMode.ALWAYS,
                totalIssueCount = 15,
                diagnosedIssueIDs = setOf("a", "b"),
                acknowledgedIssueIDs = setOf("a", "b"),
                hasAcknowledgedInSession = true,
                persistedAcknowledgedCount = 15
            )
        )

        // NEW_ONLY before session ack uses delta from persisted baseline
        assertEquals(
            3,
            TrackerBadgeCalculator.tabBadgeCount(
                mode = RedTorrentBadgeMode.NEW_ONLY,
                totalIssueCount = 10,
                diagnosedIssueIDs = emptySet(),
                acknowledgedIssueIDs = emptySet(),
                hasAcknowledgedInSession = false,
                persistedAcknowledgedCount = 7
            )
        )

        // NEW_ONLY after session ack subtracts acknowledged IDs
        assertEquals(
            1,
            TrackerBadgeCalculator.tabBadgeCount(
                mode = RedTorrentBadgeMode.NEW_ONLY,
                totalIssueCount = 3,
                diagnosedIssueIDs = setOf("a", "b", "c"),
                acknowledgedIssueIDs = setOf("a", "b"),
                hasAcknowledgedInSession = true,
                persistedAcknowledgedCount = 2
            )
        )
    }

    @Test
    fun testAppUpdateServiceVersionComparisonReleaseParsingAndHttpResponses() = runBlocking {
        assertEquals(0, AppUpdateService.compareVersions("v1.0.0", "1.0.0"))
        assertEquals(0, AppUpdateService.compareVersions("v1.2", "1.2.0"))
        assertTrue(AppUpdateService.compareVersions("v1.0.10", "v1.0.2") > 0)
        assertTrue(AppUpdateService.compareVersions("v1.1.0", "v1.0.9") > 0)
        assertTrue(AppUpdateService.compareVersions("v1.0.0", "v1.0.0-beta.1") > 0)
        assertTrue(AppUpdateService.compareVersions("v1.0.0-beta.1", "v1.0.0") < 0)
        assertTrue(AppUpdateService.compareVersions("v1.0.0-beta.10", "v1.0.0-beta.2") > 0)
        assertTrue(AppUpdateService.compareVersions("v0.9.9", "1.0.0") < 0)

        val releaseJson = """
            {
              "tag_name": "v1.1.0",
              "name": "TorrDeck v1.1.0",
              "body": "Bug fixes and improvements",
              "html_url": "https://github.com/Almighty-ap/TorrDeck/releases/tag/v1.1.0",
              "published_at": "2026-12-12T12:00:00Z",
              "assets": [
                {
                  "name": "TorrDeck-v1.1.0-unsigned.ipa",
                  "browser_download_url": "https://github.com/Almighty-ap/TorrDeck/releases/download/v1.1.0/TorrDeck-v1.1.0-unsigned.ipa"
                },
                {
                  "name": "TorrDeck-v1.1.0-android.apk",
                  "browser_download_url": "https://github.com/Almighty-ap/TorrDeck/releases/download/v1.1.0/TorrDeck-v1.1.0-android.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = AppUpdateService.parseLatestReleaseJson(releaseJson)
        assertEquals("v1.1.0", parsed.tagName)
        assertEquals("TorrDeck v1.1.0", parsed.displayTitle)
        assertEquals(
            "https://github.com/Almighty-ap/TorrDeck/releases/download/v1.1.0/TorrDeck-v1.1.0-android.apk",
            parsed.apkDownloadUrl
        )

        assertTrue(AppUpdateService.evaluate(parsed, "1.0.1") is AppUpdateCheckResult.UpdateAvailable)
        assertTrue(AppUpdateService.evaluate(parsed, "1.1.0") is AppUpdateCheckResult.UpToDate)

        val server = MockWebServer()
        server.start()
        try {
            val client = OkHttpClient()
            val url = server.url("/repos/Almighty-ap/TorrDeck/releases/latest").toString()

            server.enqueue(MockResponse().setResponseCode(200).setBody(releaseJson))
            val result = AppUpdateService.checkForUpdates(
                currentVersion = "1.0.1",
                client = client,
                apiUrl = url
            )
            assertTrue(result is AppUpdateCheckResult.UpdateAvailable)
            val recorded = server.takeRequest()
            assertEquals("TorrDeck-Android/1.0.1", recorded.getHeader("User-Agent"))
            assertEquals("application/vnd.github+json", recorded.getHeader("Accept"))

            server.enqueue(MockResponse().setResponseCode(404))
            val noReleases = AppUpdateService.checkForUpdates(
                currentVersion = "1.0.1",
                client = client,
                apiUrl = url
            )
            assertTrue(noReleases is AppUpdateCheckResult.NoReleasesYet)

            server.enqueue(MockResponse().setResponseCode(403))
            val rateErr = runCatching {
                AppUpdateService.checkForUpdates(currentVersion = "1.0.1", client = client, apiUrl = url)
            }.exceptionOrNull()
            assertTrue(rateErr is AppUpdateCheckError.RateLimited)
        } finally {
            server.shutdown()
        }
    }
}
