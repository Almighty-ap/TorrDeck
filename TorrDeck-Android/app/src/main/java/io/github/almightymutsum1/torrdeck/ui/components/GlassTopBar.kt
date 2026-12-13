package io.github.almightymutsum1.torrdeck.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits

@Immutable
data class ShellNavigationBridge(
    val showBackButton: Boolean = false,
    val onNavigateBack: () -> Unit = {}
)

val LocalShellNavigationBridge = staticCompositionLocalOf { ShellNavigationBridge() }

@Composable
fun GlassTopBackButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    GlassIconButton(
        onClick = onClick,
        contentDescription = "返回",
        modifier = modifier.testTag("top_bar_back_button")
    ) {
        Icon(
            imageVector = TorrDeckIcons.ArrowBack,
            contentDescription = "返回",
            tint = tokens.accent,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun GlassTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    centerTitle: Boolean = false,
    leadingOverride: (@Composable () -> Unit)? = null,
    titleContent: (@Composable RowScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val tokens = LocalTorrDeckTheme.current
    val navBridge = LocalShellNavigationBridge.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingOverride != null) {
            leadingOverride()
            Spacer(modifier = Modifier.width(10.dp))
        } else if (navBridge.showBackButton) {
            GlassTopBackButton(onClick = navBridge.onNavigateBack)
            Spacer(modifier = Modifier.width(10.dp))
        }

        if (titleContent != null) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                content = titleContent
            )
        } else if (title.isNotEmpty() || !subtitle.isNullOrEmpty()) {
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = if (centerTitle) Alignment.CenterHorizontally else Alignment.Start
            ) {
                if (title.isNotEmpty()) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp
                        ).withTabularDigits(),
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = actions
        )
    }
}
