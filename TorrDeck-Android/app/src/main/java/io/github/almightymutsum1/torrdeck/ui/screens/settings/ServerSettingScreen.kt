package io.github.almightymutsum1.torrdeck.ui.screens.settings

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ServerSettingScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()
    var selectedTargetServerID by remember { mutableStateOf(appState.selectedServerID) }
    var serverMenuExpanded by remember { mutableStateOf(false) }

    val srv = remember(selectedTargetServerID, appState.selectedServerID, appState.servers) {
        appState.servers.firstOrNull { it.id == selectedTargetServerID }
            ?: appState.activeServer
            ?: appState.servers.firstOrNull()
    }

    LaunchedEffect(appState.selectedServerID, appState.servers) {
        val activeId = appState.activeServer?.id
        if (activeId != null) {
            selectedTargetServerID = activeId
        } else if (selectedTargetServerID == null || appState.servers.none { it.id == selectedTargetServerID }) {
            selectedTargetServerID = appState.servers.firstOrNull()?.id
        }
    }

    var prefs by remember { mutableStateOf(ServerPreferences()) }
    var isLoading by remember { mutableStateOf(false) }
    var dlKBText by remember { mutableStateOf("0") }
    var ulKBText by remember { mutableStateOf("0") }
    var altDlKBText by remember { mutableStateOf("0") }
    var altUpKBText by remember { mutableStateOf("0") }
    var ratioText by remember { mutableStateOf("-1") }
    var idleMinText by remember { mutableStateOf("-1") }

    suspend fun loadPrefs(server: ServerConfig) {
        val cli = appState.client(server.id) ?: return
        isLoading = true
        try {
            val loaded = cli.fetchPreferences()
            prefs = loaded
            dlKBText = (loaded.dlLimit / 1024L).toString()
            ulKBText = (loaded.upLimit / 1024L).toString()
            altDlKBText = (loaded.altDlLimit / 1024L).toString()
            altUpKBText = (loaded.altUpLimit / 1024L).toString()
            ratioText = loaded.maxRatio.toString()
            idleMinText = loaded.maxSeedingTime.toString()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.shared.error("ServerSetting[${server.name}]", "获取服务器设置失败: ${e.message}")
            appState.showToast("获取服务器设置失败: ${e.message}", isError = true)
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(srv?.id) {
        if (srv != null) {
            loadPrefs(srv)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_serverSettings")
    ) {
        GlassTopBar(
            title = "服务器设置",
            subtitle = srv?.name,
            actions = {
                if (appState.servers.size > 1) {
                    Box {
                        GlassIconButton(
                            onClick = { serverMenuExpanded = true },
                            contentDescription = "切换服务器",
                            modifier = Modifier.testTag("server_settings_server_switcher")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Dns,
                                contentDescription = "切换服务器",
                                tint = tokens.accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = serverMenuExpanded,
                            onDismissRequest = { serverMenuExpanded = false }
                        ) {
                            for (item in appState.servers) {
                                DropdownMenuItem(
                                    text = { Text(item.name) },
                                    trailingIcon = {
                                        if (item.id == srv?.id) {
                                            Icon(
                                                imageVector = TorrDeckIcons.Check,
                                                contentDescription = null,
                                                tint = tokens.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    onClick = {
                                        selectedTargetServerID = item.id
                                        appState.selectServer(item.id)
                                        serverMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appState.servers.size > 1) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(items = appState.servers, key = { it.id }) { item ->
                        val assetRes = if (item.type == ServerType.QBITTORRENT) {
                            R.drawable.qbittorrent
                        } else {
                            R.drawable.transmission
                        }
                        GlassChip(
                            title = item.name,
                            assetResId = assetRes,
                            isSelected = srv?.id == item.id,
                            onClick = {
                                selectedTargetServerID = item.id
                                appState.selectServer(item.id)
                            }
                        )
                    }
                }
            }

            if (srv == null) {
                GlassContentCard(cornerRadius = 22.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Dns,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(38.dp)
                        )
                        Text(
                            text = "暂无下载服务器",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "请先添加服务器后再调整下载器设置",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                }
            } else {
                // Speed Limits
                GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "当前服务器: ${srv.name} (${srv.type.displayName})",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        SettingToggleRow(
                            label = "启用备用限速",
                            checked = prefs.altSpeedEnabled,
                            onCheckedChange = { prefs = prefs.copy(altSpeedEnabled = it) }
                        )
                        OutlinedTextField(
                            value = dlKBText,
                            onValueChange = { dlKBText = it },
                            label = { Text("全局下载限速 (KB/s, 0=不限)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = ulKBText,
                            onValueChange = { ulKBText = it },
                            label = { Text("全局上传限速 (KB/s, 0=不限)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = altDlKBText,
                            onValueChange = { altDlKBText = it },
                            label = { Text("备用下载限速 (KB/s)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = altUpKBText,
                            onValueChange = { altUpKBText = it },
                            label = { Text("备用上传限速 (KB/s)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // Paths & Files
                GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "保存路径与文件选项",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        OutlinedTextField(
                            value = prefs.savePath,
                            onValueChange = { prefs = prefs.copy(savePath = it) },
                            label = { Text("默认保存路径") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        SettingToggleRow(
                            label = "启用临时路径",
                            checked = prefs.tempPathEnabled,
                            onCheckedChange = { prefs = prefs.copy(tempPathEnabled = it) }
                        )
                        if (prefs.tempPathEnabled) {
                            OutlinedTextField(
                                value = prefs.tempPath,
                                onValueChange = { prefs = prefs.copy(tempPath = it) },
                                label = { Text("临时保存路径") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        SettingToggleRow(
                            label = if (srv.type == ServerType.QBITTORRENT) {
                                "未完成文件添加扩展名 .!qB"
                            } else {
                                "未完成文件添加扩展名 .part"
                            },
                            checked = prefs.incompleteFilesExt,
                            onCheckedChange = { prefs = prefs.copy(incompleteFilesExt = it) }
                        )
                        if (srv.type == ServerType.QBITTORRENT) {
                            SettingToggleRow(
                                label = "为文件预分配磁盘空间",
                                checked = prefs.preallocateAll,
                                onCheckedChange = { prefs = prefs.copy(preallocateAll = it) }
                            )
                        }
                    }
                }

                // Connection limits
                GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "连接限制 (-1 表示无限制)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        SettingIntStepperRow(
                            label = "全局最大连接数",
                            value = prefs.maxConnec,
                            step = 10,
                            range = -1..5000,
                            onValueChange = { prefs = prefs.copy(maxConnec = it) }
                        )
                        SettingIntStepperRow(
                            label = "单种最大连接数",
                            value = prefs.maxConnecPerTorrent,
                            step = 5,
                            range = -1..1000,
                            onValueChange = { prefs = prefs.copy(maxConnecPerTorrent = it) }
                        )
                        if (srv.type == ServerType.QBITTORRENT) {
                            SettingIntStepperRow(
                                label = "全局上传连接数",
                                value = prefs.maxUploads,
                                step = 2,
                                range = -1..1000,
                                onValueChange = { prefs = prefs.copy(maxUploads = it) }
                            )
                            SettingIntStepperRow(
                                label = "单种上传连接数",
                                value = prefs.maxUploadsPerTorrent,
                                step = 1,
                                range = -1..500,
                                onValueChange = { prefs = prefs.copy(maxUploadsPerTorrent = it) }
                            )
                        }
                    }
                }

                // Queue limits
                GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "队列限制",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        SettingToggleRow(
                            label = "启用队列限制",
                            checked = prefs.queueingEnabled,
                            onCheckedChange = { prefs = prefs.copy(queueingEnabled = it) }
                        )
                        if (prefs.queueingEnabled) {
                            SettingIntStepperRow(
                                label = "最大活动下载数",
                                value = prefs.maxActiveDownloads,
                                step = 1,
                                range = -1..100,
                                onValueChange = { prefs = prefs.copy(maxActiveDownloads = it) }
                            )
                            SettingIntStepperRow(
                                label = "最大活动上传数",
                                value = prefs.maxActiveUploads,
                                step = 1,
                                range = -1..100,
                                onValueChange = { prefs = prefs.copy(maxActiveUploads = it) }
                            )
                            if (srv.type == ServerType.QBITTORRENT) {
                                SettingIntStepperRow(
                                    label = "最大活动种子数",
                                    value = prefs.maxActiveTorrents,
                                    step = 1,
                                    range = -1..200,
                                    onValueChange = { prefs = prefs.copy(maxActiveTorrents = it) }
                                )
                            }
                        }
                    }
                }

                // Seeding limits
                GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "做种限制 (任何一个限制达到标准即停止做种)",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                        SettingToggleRow(
                            label = "启用最大分享比率",
                            checked = prefs.maxRatioEnabled,
                            onCheckedChange = { prefs = prefs.copy(maxRatioEnabled = it) }
                        )
                        if (prefs.maxRatioEnabled) {
                            OutlinedTextField(
                                value = ratioText,
                                onValueChange = { ratioText = it },
                                label = { Text("最大分享比率") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        SettingToggleRow(
                            label = "启用最长做种时间",
                            checked = prefs.maxSeedingTimeEnabled,
                            onCheckedChange = { prefs = prefs.copy(maxSeedingTimeEnabled = it) }
                        )
                        if (prefs.maxSeedingTimeEnabled) {
                            OutlinedTextField(
                                value = idleMinText,
                                onValueChange = { idleMinText = it },
                                label = { Text("最长做种时间 (分钟)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                Button(
                    onClick = {
                        val cli = appState.client(srv.id) ?: return@Button
                        val updated = prefs.copy(
                            dlLimit = (dlKBText.toLongOrNull() ?: 0L) * 1024L,
                            upLimit = (ulKBText.toLongOrNull() ?: 0L) * 1024L,
                            altDlLimit = (altDlKBText.toLongOrNull() ?: 0L) * 1024L,
                            altUpLimit = (altUpKBText.toLongOrNull() ?: 0L) * 1024L,
                            maxRatio = ratioText.toDoubleOrNull() ?: -1.0,
                            maxSeedingTime = idleMinText.toIntOrNull() ?: -1
                        )
                        prefs = updated
                        coroutineScope.launch {
                            isLoading = true
                            try {
                                cli.updatePreferences(updated)
                                AppLogger.shared.info("ServerSetting[${srv.name}]", "保存服务器设置成功")
                                appState.showToast("保存服务器设置成功")
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                AppLogger.shared.error("ServerSetting[${srv.name}]", "保存服务器设置失败: ${e.message}")
                                appState.showToast("保存失败: ${e.message}", isError = true)
                            } finally {
                                isLoading = false
                            }
                        }
                    },
                    enabled = !isLoading,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("server_setting_save_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = Color.White,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = TorrDeckIcons.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("保存服务器设置", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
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
            )
        )
    }
}

@Composable
private fun SettingIntStepperRow(
    label: String,
    value: Int,
    step: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "$label: $value",
            style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
            color = tokens.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { onValueChange((value - step).coerceIn(range)) },
                enabled = value > range.first
            ) {
                Icon(TorrDeckIcons.Remove, contentDescription = "减少", tint = tokens.accent)
            }
            IconButton(
                onClick = { onValueChange((value + step).coerceIn(range)) },
                enabled = value < range.last
            ) {
                Icon(TorrDeckIcons.Add, contentDescription = "增加", tint = tokens.accent)
            }
        }
    }
}
