package io.github.almightymutsum1.torrdeck.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateService
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.HubRowLabel
import io.github.almightymutsum1.torrdeck.ui.theme.HubSectionHeader
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState

@Composable
fun SettingsHubScreen(
    appState: AppState
) {
    val tokens = LocalTorrDeckTheme.current
    val themeSummary = if (appState.settings.backgroundMode == BackgroundMode.CUSTOM_IMAGE) {
        "${appState.settings.themeMode.displayName} · 壁纸"
    } else {
        appState.settings.themeMode.displayName
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_settings_hub")
    ) {
        GlassTopBar(title = "设置")

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "brand_header") {
                GlassContentCard(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.app_logo),
                            contentDescription = "TorrDeck",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "TorrDeck",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "${AppUpdateService.formattedCurrentVersion} · 本地下载器管理",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = tokens.textSecondary
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(tokens.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "本地优先",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = tokens.accent
                            )
                        }
                    }
                }
            }

            item(key = "section_appearance") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "外观与偏好")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HubRowLabel(
                                icon = TorrDeckIcons.Palette,
                                iconTint = tokens.pink,
                                title = "主题与背景",
                                subtitle = "外观、强调色与壁纸",
                                trailingText = themeSummary,
                                onClick = { appState.openThemeSettings() },
                                modifier = Modifier.testTag("settings_hub_theme_row")
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            HubRowLabel(
                                icon = TorrDeckIcons.Settings,
                                iconTint = tokens.downloadBlue,
                                title = "应用设置",
                                subtitle = "轮询、删种与配置备份",
                                trailingText = "每 ${appState.settings.pollingIntervalSeconds.toInt()} 秒",
                                onClick = { appState.openAppSettings() },
                                modifier = Modifier.testTag("settings_hub_app_settings_row")
                            )
                        }
                    }
                }
            }

            item(key = "section_servers") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "服务器")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HubRowLabel(
                            icon = TorrDeckIcons.Dns,
                            iconTint = tokens.teal,
                            title = "服务器管理",
                            subtitle = "添加、编辑或排序服务器",
                            trailingText = "${appState.servers.size} 台",
                            onClick = { appState.openServersManagement() },
                            modifier = Modifier.testTag("settings_hub_servers_row")
                        )
                    }
                }
            }

            item(key = "section_about") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "关于")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        HubRowLabel(
                            icon = TorrDeckIcons.Info,
                            iconTint = tokens.indigo,
                            title = "关于 TorrDeck",
                            subtitle = "版本、仓库与检查更新",
                            trailingText = AppUpdateService.formattedCurrentVersion,
                            onClick = { appState.openAbout() },
                            modifier = Modifier.testTag("settings_hub_about_row")
                        )
                    }
                }
            }
        }
    }
}
