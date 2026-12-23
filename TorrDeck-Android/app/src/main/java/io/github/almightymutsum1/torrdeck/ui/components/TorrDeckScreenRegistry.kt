package io.github.almightymutsum1.torrdeck.ui.components

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination

/**
 * Clean screen slot registry decoupling M3 shell/navigation from M4 & M5 feature screens.
 * M4 and M5 populate their screen composables via [TorrDeckScreenSlots] without circular dependencies.
 */
@Immutable
data class TorrDeckScreenSlots(
    val overview: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.OVERVIEW) },
    val torrents: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.TORRENTS) },
    val toolsHub: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.TOOLS_HUB) },
    val settingsHub: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.SETTINGS_HUB) },
    val trackerDiagnostics: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.TRACKER_DIAGNOSTICS) },
    val hrGuard: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.HR_GUARD) },
    val servers: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.SERVERS) },
    val serverSettings: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.SERVER_SETTINGS) },
    val qbLogs: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.QB_LOGS) },
    val appLogs: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.APP_LOGS) },
    val theme: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.THEME) },
    val settings: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.SETTINGS) },
    val about: @Composable (AppState) -> Unit = { DefaultDestinationPlaceholder(RootDestination.ABOUT) },
    val torrentDetail: @Composable (AppState, String, () -> Unit) -> Unit = { _, torrentId, onBack ->
        DefaultTorrentDetailPlaceholder(torrentId = torrentId, onBack = onBack)
    },
    val torrentAddSheet: @Composable (AppState, () -> Unit) -> Unit = { _, onDismiss ->
        DefaultAddSheetPlaceholder(onDismiss = onDismiss)
    }
) {
    @Composable
    fun RenderDestination(destination: RootDestination, appState: AppState) {
        when (destination) {
            RootDestination.OVERVIEW -> overview(appState)
            RootDestination.TORRENTS -> torrents(appState)
            RootDestination.TOOLS_HUB -> toolsHub(appState)
            RootDestination.SETTINGS_HUB -> settingsHub(appState)
            RootDestination.TRACKER_DIAGNOSTICS -> trackerDiagnostics(appState)
            RootDestination.HR_GUARD -> hrGuard(appState)
            RootDestination.SERVERS -> servers(appState)
            RootDestination.SERVER_SETTINGS -> serverSettings(appState)
            RootDestination.QB_LOGS -> qbLogs(appState)
            RootDestination.APP_LOGS -> appLogs(appState)
            RootDestination.THEME -> theme(appState)
            RootDestination.SETTINGS -> settings(appState)
            RootDestination.ABOUT -> about(appState)
        }
    }
}

val LocalTorrDeckScreenSlots = staticCompositionLocalOf { TorrDeckScreenSlots() }

@Composable
fun DefaultDestinationPlaceholder(destination: RootDestination) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_${destination.rawValue}")
    ) {
        GlassTopBar(title = destination.title)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = destination.icon,
                        contentDescription = null,
                        tint = tokens.accent
                    )
                    Column {
                        Text(
                            text = destination.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "路由: ${destination.rawValue}",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DefaultTorrentDetailPlaceholder(
    torrentId: String,
    onBack: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_torrent_detail")
    ) {
        GlassTopBar(
            title = "种子详情",
            leadingOverride = {
                GlassTopBackButton(onClick = onBack)
            }
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "种子 ID: $torrentId",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary
                )
                Spacer(modifier = Modifier.height(12.dp))
                Button(onClick = onBack) {
                    Icon(
                        imageVector = TorrDeckIcons.ArrowBack,
                        contentDescription = null
                    )
                    Text(text = "返回", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
fun DefaultAddSheetPlaceholder(onDismiss: () -> Unit) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
            .testTag("sheet_add_torrent")
    ) {
        Text(
            text = "添加种子",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = tokens.textPrimary
        )
        Spacer(modifier = Modifier.height(12.dp))
        Button(onClick = onDismiss) {
            Text("关闭")
        }
    }
}
