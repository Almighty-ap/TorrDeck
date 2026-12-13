package io.github.almightymutsum1.torrdeck.ui.components

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.ClipboardDetectionResult
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState

@Composable
fun ClipboardSniffBannerView(
    prompt: ClipboardPromptState,
    onPasteRequest: () -> Unit,
    onAcceptDetected: (ClipboardDetectionResult) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current

    LiquidGlassSurface(
        shape = CircleShape,
        isFloatingOverlay = true,
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .testTag("clipboard_sniff_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.ContentPaste,
                contentDescription = null,
                tint = tokens.accent,
                modifier = Modifier.size(18.dp)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                when (prompt) {
                    is ClipboardPromptState.SilentChange -> {
                        Text(
                            text = "剪贴板内容已更新",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "轻点粘贴解析磁力链、InfoHash 或 .torrent",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    is ClipboardPromptState.Detected -> {
                        Text(
                            text = prompt.result.summaryText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = prompt.result.normalizedLinks.firstOrNull().orEmpty(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            ),
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.size(2.dp))

            when (prompt) {
                is ClipboardPromptState.SilentChange -> {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.accent)
                            .clickable(onClick = onPasteRequest)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("clipboard_paste_button")
                    ) {
                        Text(
                            text = "粘贴",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = Color.White
                        )
                    }
                }
                is ClipboardPromptState.Detected -> {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.accent)
                            .clickable { onAcceptDetected(prompt.result) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("clipboard_accept_button")
                    ) {
                        Text(
                            text = "添加",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = Color.White
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .semantics { contentDescription = "忽略剪贴板提示" }
                    .testTag("clipboard_dismiss_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Close,
                    contentDescription = "忽略剪贴板提示",
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
