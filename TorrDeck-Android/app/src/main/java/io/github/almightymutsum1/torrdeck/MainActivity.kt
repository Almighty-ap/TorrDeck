package io.github.almightymutsum1.torrdeck

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.TorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.servers.ServersScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AboutScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AppLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.QbLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ServerSettingScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsHubScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRGuardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.tools.ToolsHubScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import java.io.File

class MainActivity : ComponentActivity() {

    private val appState: AppState
        get() = (application as TorrDeckApplication).appState

    private var syntheticClipboardToken: Int = 0
    private var lastClipDescriptionStamp: Long = -1L
    private var pendingForegroundClipboardCheck: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appState.attachSnapshotCacheDir(File(applicationContext.cacheDir, "torrdeck_snapshots"))
        handleIntent(intent)

        val screenSlots = TorrDeckScreenSlots(
            overview = { OverviewDashboardScreen(it) },
            torrents = { TorrentsDashboardScreen(it) },
            toolsHub = { ToolsHubScreen(it) },
            settingsHub = { SettingsHubScreen(it) },
            trackerDiagnostics = { TrackerDiagnosticsScreen(it) },
            hrGuard = { state ->
                HRGuardScreen(
                    torrents = state.allTorrents,
                    rules = state.settings.siteHRRules,
                    onUpdateRules = { state.updateSiteHRRules(it) },
                    onSelectTorrent = { state.openTorrentDetail(it.id) },
                    onSyncShareLimits = { torrent, rule -> state.syncShareLimitsForHR(torrent, rule) }
                )
            },
            servers = { ServersScreen(it) },
            serverSettings = { ServerSettingScreen(it) },
            qbLogs = { QbLogsScreen(it) },
            appLogs = { AppLogsScreen(it) },
            theme = { ThemeSettingsScreen(it) },
            settings = { SettingsScreen(it) },
            about = { AboutScreen(it) },
            torrentDetail = { state, torrentId, onBack ->
                TorrentDetailScreen(
                    appState = state,
                    torrentId = torrentId,
                    onBack = onBack
                )
            },
            torrentAddSheet = { state, onDismiss ->
                TorrentAddSheet(
                    appState = state,
                    onDismiss = onDismiss
                )
            }
        )

        setContent {
            TorrDeckTheme(
                themeMode = appState.settings.themeMode,
                accentHex = appState.settings.themeAccentHex
            ) {
                AdaptiveRootShell(
                    appState = appState,
                    screenSlots = screenSlots,
                    onPasteFromClipboard = { handleUserPasteRequest() },
                    autoStartPolling = false
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        appState.startPolling()
        // Android 10+ (API 29+) restricts clipboard reads until the Activity window actually gains focus.
        if (hasWindowFocus()) {
            pendingForegroundClipboardCheck = false
            triggerClipboardSniffOnForeground()
        } else {
            pendingForegroundClipboardCheck = true
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && pendingForegroundClipboardCheck) {
            pendingForegroundClipboardCheck = false
            triggerClipboardSniffOnForeground()
        }
    }

    override fun onPause() {
        super.onPause()
        pendingForegroundClipboardCheck = false
        appState.stopPolling()
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                appState.handleIncomingUri(uri.toString()) {
                    readTorrentUri(uri)
                }
            }
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    val detected = TorrentLinkDetector.detect(sharedText)
                    if (detected != null) {
                        appState.acceptDetectedClipboard(detected)
                        appState.openTorrents()
                    } else {
                        appState.handleIncomingUri(sharedText) { null }
                    }
                }
                val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                if (streamUri != null) {
                    appState.handleIncomingUri(streamUri.toString()) {
                        readTorrentUri(streamUri)
                    }
                }
            }
        }
    }

    private fun readTorrentUri(uri: Uri): Pair<String, ByteArray>? {
        return try {
            val fileName = resolveDisplayName(uri) ?: "imported.torrent"
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.isEmpty()) return null
            fileName to bytes
        } catch (e: Exception) {
            AppLogger.shared.warn("DeepLink", "读取 URI 失败: ${e.message}")
            null
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (idx >= 0) {
                                val name = cursor.getString(idx)
                                if (!name.isNullOrBlank()) return name
                            }
                        }
                    }
            } catch (_: Exception) {
            }
        }
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    private fun triggerClipboardSniffOnForeground() {
        val mode = appState.settings.clipboardSniffMode
        if (mode == ClipboardSniffMode.DISABLED) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        if (!cm.hasPrimaryClip()) return
        val desc = cm.primaryClipDescription ?: return

        val hasText = desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        val hasTorrentMime = desc.hasMimeType("application/x-bittorrent")
        val hasPotentialContent = hasText || hasTorrentMime
        if (!hasPotentialContent) return

        val descStamp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            desc.timestamp
        } else {
            0L
        }
        val changeToken = if (descStamp > 0L) {
            descStamp.toInt()
        } else {
            if (lastClipDescriptionStamp != descStamp) {
                syntheticClipboardToken += 1
            }
            syntheticClipboardToken
        }
        lastClipDescriptionStamp = descStamp

        appState.checkClipboardOnForeground(
            changeToken = changeToken,
            hasPotentialContent = hasPotentialContent,
            readTorrentBytes = { readClipboardTorrentBytes(cm) },
            readText = { readClipboardText(cm) }
        )
    }

    private fun handleUserPasteRequest() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val torrentBytes = readClipboardTorrentBytes(cm)
        if (torrentBytes != null && torrentBytes.isNotEmpty()) {
            appState.pendingClipboardPrompt = null
            appState.pendingTorrentFiles = appState.pendingTorrentFiles + TorrentFileUpload("clipboard.torrent", torrentBytes)
            appState.showAddTorrentSheet = true
            AppLogger.shared.info("Clipboard", "粘贴导入 .torrent 文件")
            return
        }
        val text = readClipboardText(cm).orEmpty()
        appState.handleClipboardPastedText(text)
    }

    private fun readClipboardText(cm: ClipboardManager): String? {
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(this)?.toString()
    }

    private fun readClipboardTorrentBytes(cm: ClipboardManager): ByteArray? {
        val desc = cm.primaryClipDescription ?: return null
        if (!desc.hasMimeType("application/x-bittorrent")) return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        val uri = clip.getItemAt(0).uri ?: return null
        return try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (_: Exception) {
            null
        }
    }
}
