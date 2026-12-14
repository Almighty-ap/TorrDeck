package io.github.almightymutsum1.torrdeck.ui.screens.settings

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.RedTorrentBadgeMode
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateCheckResult
import io.github.almightymutsum1.torrdeck.core.network.AppUpdateService
import io.github.almightymutsum1.torrdeck.core.network.GitHubReleaseInfo
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val context = LocalContext.current
    val settings = appState.settings

    var pendingExportJson by remember { mutableStateOf("") }
    var sniffMenuExpanded by remember { mutableStateOf(false) }
    var badgeModeMenuExpanded by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null || pendingExportJson.isEmpty()) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(pendingExportJson.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            AppLogger.shared.info("Backup", "导出配置备份成功 (${appState.servers.size} 台服务器)")
            appState.showToast("导出备份文件成功!")
        } catch (e: Exception) {
            AppLogger.shared.error("Backup", "导出配置备份失败: ${e.message}")
            appState.showToast("导出备份失败: ${e.message}", isError = true)
        } finally {
            pendingExportJson = ""
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val raw = context.contentResolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            }.orEmpty()
            if (raw.isBlank()) {
                appState.showToast("备份文件内容为空", isError = true)
                return@rememberLauncherForActivityResult
            }
            appState.importBackupJson(raw)
        } catch (e: Exception) {
            AppLogger.shared.error("Backup", "读取备份文件出错: ${e.message}")
            appState.showToast("读取备份文件出错: ${e.message}", isError = true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_settings")
    ) {
        GlassTopBar(title = "应用设置")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Polling
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "数据轮询",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "自动刷新间隔: ${settings.pollingIntervalSeconds.toInt()} 秒",
                            style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                            color = tokens.textPrimary
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = {
                                    val next = (settings.pollingIntervalSeconds.toInt() - 1).coerceIn(1, 60)
                                    appState.updateSettings { it.copy(pollingIntervalSeconds = next.toDouble()) }
                                    appState.startPolling()
                                },
                                enabled = settings.pollingIntervalSeconds.toInt() > 1,
                                modifier = Modifier.testTag("settings_polling_minus")
                            ) {
                                Icon(TorrDeckIcons.Remove, contentDescription = "减少", tint = tokens.accent)
                            }
                            IconButton(
                                onClick = {
                                    val next = (settings.pollingIntervalSeconds.toInt() + 1).coerceIn(1, 60)
                                    appState.updateSettings { it.copy(pollingIntervalSeconds = next.toDouble()) }
                                    appState.startPolling()
                                },
                                enabled = settings.pollingIntervalSeconds.toInt() < 60,
                                modifier = Modifier.testTag("settings_polling_plus")
                            ) {
                                Icon(TorrDeckIcons.Add, contentDescription = "增加", tint = tokens.accent)
                            }
                        }
                    }
                }
            }

            // UI & Stats Toggles (8 toggles)
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "界面与统计显示",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    SettingsToggleItem("显示汇总速度面板", settings.displayTotalSpeed) { v ->
                        appState.updateSettings { it.copy(displayTotalSpeed = v) }
                    }
                    SettingsToggleItem("显示统计扩展指标", settings.displayStatistical) { v ->
                        appState.updateSettings { it.copy(displayStatistical = v) }
                    }
                    SettingsToggleItem(
                        label = "隐藏服务器真实地址/域名",
                        checked = settings.isHideAddress,
                        tag = "settings_toggle_hide_address"
                    ) { v ->
                        appState.updateSettings { it.copy(isHideAddress = v) }
                    }
                    SettingsToggleItem("启用服务器分组", settings.displayGroup) { v ->
                        appState.updateSettings { it.copy(displayGroup = v) }
                    }
                    SettingsToggleItem("服务器分组默认展开", settings.displayGroupExpand) { v ->
                        appState.updateSettings { it.copy(displayGroupExpand = v) }
                    }
                    SettingsToggleItem("图表按 Tracker 站点统计", settings.displayBarChartTrackers) { v ->
                        appState.updateSettings { it.copy(displayBarChartTrackers = v) }
                    }
                    SettingsToggleItem("筛选项交叉计算数量", settings.crossCalculation) { v ->
                        appState.updateSettings { it.copy(crossCalculation = v) }
                    }
                    SettingsToggleItem("筛选项显示总体积", settings.displayFilterSize) { v ->
                        appState.updateSettings { it.copy(displayFilterSize = v) }
                    }
                }
            }

            // Delete Default Toggles (4 toggles)
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "删种默认策略",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    SettingsToggleItem(
                        label = "删种默认勾选删除文件",
                        checked = settings.deleteDefaultFiles,
                        tag = "settings_toggle_delete_files"
                    ) { v ->
                        appState.updateSettings { it.copy(deleteDefaultFiles = v) }
                    }
                    SettingsToggleItem(
                        label = "删种默认勾选无辅种则删除文件",
                        checked = settings.deleteDataIfNotCrossSeed,
                        tag = "settings_toggle_delete_if_no_cross"
                    ) { v ->
                        appState.updateSettings { it.copy(deleteDataIfNotCrossSeed = v) }
                    }
                    SettingsToggleItem(
                        label = "删种默认勾选同时删除辅种",
                        checked = settings.deleteDefaultCrossSeed,
                        tag = "settings_toggle_delete_cross"
                    ) { v ->
                        appState.updateSettings { it.copy(deleteDefaultCrossSeed = v) }
                    }
                    SettingsToggleItem(
                        label = "删除前重新汇报",
                        checked = settings.reannounceBeforeDelete,
                        tag = "settings_toggle_reannounce_before_delete"
                    ) { v ->
                        appState.updateSettings { it.copy(reannounceBeforeDelete = v) }
                    }
                }
            }

            // Red Torrent Badge Policy
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "红种提醒策略",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(tokens.textSecondary.copy(alpha = 0.08f))
                                .clickable { badgeModeMenuExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("settings_red_badge_mode_picker"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("红种底部栏角标", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Text(
                                text = settings.redTorrentBadgeMode.displayName,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.accent
                            )
                        }
                        DropdownMenu(
                            expanded = badgeModeMenuExpanded,
                            onDismissRequest = { badgeModeMenuExpanded = false }
                        ) {
                            for (mode in RedTorrentBadgeMode.entries) {
                                DropdownMenuItem(
                                    text = { Text(mode.displayName) },
                                    onClick = {
                                        if (mode == RedTorrentBadgeMode.NEW_ONLY) {
                                            appState.acknowledgeTrackerDiagnostics()
                                        }
                                        appState.updateSettings { it.copy(redTorrentBadgeMode = mode) }
                                        badgeModeMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        text = "保种时偶发少量红种很常见，默认不显示底栏角标。设为「仅新增异常」时，打开一次诊断页即清零，之后有新增异常再提醒。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            // Clipboard Sniff Mode
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "剪贴板嗅探",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(tokens.textSecondary.copy(alpha = 0.08f))
                                .clickable { sniffMenuExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                                .testTag("settings_clipboard_mode_picker"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("剪贴板磁力/种子嗅探", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                            Text(
                                text = settings.clipboardSniffMode.displayName,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.accent
                            )
                        }
                        DropdownMenu(
                            expanded = sniffMenuExpanded,
                            onDismissRequest = { sniffMenuExpanded = false }
                        ) {
                            for (mode in ClipboardSniffMode.entries) {
                                DropdownMenuItem(
                                    text = { Text(mode.displayName) },
                                    onClick = {
                                        if (mode == ClipboardSniffMode.DISABLED) {
                                            appState.dismissClipboardPrompt()
                                        }
                                        appState.updateSettings { it.copy(clipboardSniffMode = mode) }
                                        sniffMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                    Text(
                        text = "「静默胶囊」在底部显示粘贴提示条，切回应用不弹系统剪贴板提醒；「自动解析」检测到磁力链、InfoHash 或种子链接时直接打开添加页。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            // Widgets
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "桌面小组件",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    SettingsActionRow(
                        icon = TorrDeckIcons.Widgets,
                        label = "立即同步小组件数据",
                        tint = tokens.accent,
                        tag = "settings_sync_widget_button",
                        onClick = {
                            appState.syncWidgetSnapshot(forceReload = true)
                            appState.showToast("已同步桌面小组件数据")
                        }
                    )
                    Text(
                        text = "可在桌面添加「全服速率总览」和「单服务器状态」小组件；点击「单服务器状态」可切换或刷新服务器。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            // Backup Export / Import
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "配置备份与恢复",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    SettingsActionRow(
                        icon = TorrDeckIcons.FileUpload,
                        label = "完整导出备份 (含密码与敏感头)",
                        tint = tokens.accent,
                        tag = "settings_export_full_button",
                        onClick = {
                            pendingExportJson = appState.exportBackupJson(includeSecrets = true)
                            exportLauncher.launch("TorrDeck-serversBackup.json")
                        }
                    )
                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.12f))
                    SettingsActionRow(
                        icon = TorrDeckIcons.Lock,
                        label = "脱敏导出备份 (不含密码与敏感头)",
                        tint = tokens.accent,
                        tag = "settings_export_sanitized_button",
                        onClick = {
                            pendingExportJson = appState.exportBackupJson(includeSecrets = false)
                            exportLauncher.launch("TorrDeck-serversBackup-sanitized.json")
                        }
                    )
                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.12f))
                    SettingsActionRow(
                        icon = TorrDeckIcons.Download,
                        label = "恢复备份 (JSON)",
                        tint = tokens.accent,
                        tag = "settings_import_backup_button",
                        onClick = {
                            importLauncher.launch(arrayOf("application/json", "text/*", "*/*"))
                        }
                    )
                    Text(
                        text = "完整备份包含明文密码和敏感请求头，注意保管；只导出配置结构时请用脱敏导出。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

private sealed class AboutUpdateUiState {
    data object Idle : AboutUpdateUiState()
    data object Checking : AboutUpdateUiState()
    data class UpToDate(val latestTag: String) : AboutUpdateUiState()
    data class UpdateAvailable(val release: GitHubReleaseInfo) : AboutUpdateUiState()
    data object NoReleasesYet : AboutUpdateUiState()
    data class Failed(val message: String) : AboutUpdateUiState()
}

@Composable
fun AboutScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var updateState by remember { mutableStateOf<AboutUpdateUiState>(AboutUpdateUiState.Idle) }

    fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            appState.showToast("无法打开链接：${e.message}", isError = true)
        }
    }

    fun triggerUpdateCheck() {
        if (updateState is AboutUpdateUiState.Checking) return
        updateState = AboutUpdateUiState.Checking
        coroutineScope.launch {
            try {
                when (val result = AppUpdateService.checkForUpdates()) {
                    is AppUpdateCheckResult.UpToDate -> {
                        updateState = AboutUpdateUiState.UpToDate(result.latestTag)
                        AppLogger.shared.info("Update", "检查更新完成：当前已是最新 (${result.latestTag})")
                    }
                    is AppUpdateCheckResult.UpdateAvailable -> {
                        updateState = AboutUpdateUiState.UpdateAvailable(result.release)
                        AppLogger.shared.info("Update", "发现新版本：${result.release.tagName}")
                    }
                    is AppUpdateCheckResult.NoReleasesYet -> {
                        updateState = AboutUpdateUiState.NoReleasesYet
                        AppLogger.shared.info("Update", "检查更新完成：仓库暂无已发布版本")
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "检查更新失败"
                updateState = AboutUpdateUiState.Failed(msg)
                AppLogger.shared.warn("Update", "检查更新失败：$msg")
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_about")
    ) {
        GlassTopBar(title = "关于")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.app_logo),
                        contentDescription = "TorrDeck Logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(60.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "TorrDeck",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "当前版本 ${AppUpdateService.formattedCurrentVersion}",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            // Open Source Repo & Manual Update Check
            GlassContentCard(
                cornerRadius = 20.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("about_open_source_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "开源仓库与更新",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { openExternalUrl(AppUpdateService.REPOSITORY_URL) }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("about_github_repo_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Code,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "GitHub 公开仓库",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = AppUpdateService.REPOSITORY_PATH,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                        Icon(
                            imageVector = TorrDeckIcons.OpenInNew,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.12f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = updateState !is AboutUpdateUiState.Checking) {
                                triggerUpdateCheck()
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("about_check_update_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Sync,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "检查更新",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        when (val st = updateState) {
                            AboutUpdateUiState.Idle -> Unit
                            AboutUpdateUiState.Checking -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = tokens.accent
                                )
                            }
                            is AboutUpdateUiState.UpToDate -> {
                                Text(
                                    text = "已是最新 (${st.latestTag})",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.uploadGreen
                                )
                            }
                            is AboutUpdateUiState.UpdateAvailable -> {
                                Text(
                                    text = "发现 ${st.release.tagName}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.accent
                                )
                            }
                            AboutUpdateUiState.NoReleasesYet -> {
                                Text(
                                    text = "暂无发行版",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            is AboutUpdateUiState.Failed -> {
                                Text(
                                    text = "点击重试",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.orange
                                )
                            }
                        }
                    }

                    when (val st = updateState) {
                        is AboutUpdateUiState.UpdateAvailable -> {
                            HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.12f))
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.AutoAwesome,
                                        contentDescription = null,
                                        tint = tokens.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "新版本可用：${st.release.displayTitle}",
                                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = tokens.textPrimary
                                    )
                                }
                                if (st.release.body.isNotEmpty()) {
                                    Text(
                                        text = st.release.body,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tokens.textSecondary,
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = { openExternalUrl(st.release.htmlUrl) },
                                        shape = CircleShape,
                                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accent),
                                        modifier = Modifier.testTag("about_open_release_page_button")
                                    ) {
                                        Icon(
                                            imageVector = TorrDeckIcons.Language,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("前往发布页", style = MaterialTheme.typography.labelMedium)
                                    }
                                    st.release.apkDownloadUrl?.let { apkUrl ->
                                        OutlinedButton(
                                            onClick = { openExternalUrl(apkUrl) },
                                            shape = CircleShape,
                                            modifier = Modifier.testTag("about_download_apk_button")
                                        ) {
                                            Icon(
                                                imageVector = TorrDeckIcons.ArrowCircleDown,
                                                contentDescription = null,
                                                tint = tokens.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "下载 APK",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = tokens.accent
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        is AboutUpdateUiState.Failed -> {
                            Text(
                                text = st.message,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.orange
                            )
                        }
                        else -> Unit
                    }

                    Text(
                        text = "仅在点击检查更新时访问 GitHub Releases，平时不会后台联网。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }

            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "说明",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "用于远程管理 qBittorrent 和 Transmission，服务器配置和密码只保存在本地设备。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                    Text(
                        text = "无账号系统、无广告、无订阅或付费功能。",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )
                }
            }

            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                SettingsActionRow(
                    icon = TorrDeckIcons.PrivacyTip,
                    label = "隐私说明",
                    tint = tokens.accent,
                    tag = "about_privacy_button",
                    onClick = { appState.showPrivacySheet = true }
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleItem(
    label: String,
    checked: Boolean,
    tag: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = tokens.accent
            ),
            modifier = if (tag != null) Modifier.testTag(tag) else Modifier
        )
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    tag: String? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .let { if (tag != null) it.testTag(tag) else it },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = tint
        )
    }
}
