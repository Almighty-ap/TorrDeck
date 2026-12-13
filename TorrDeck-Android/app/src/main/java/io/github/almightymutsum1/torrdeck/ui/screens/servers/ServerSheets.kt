package io.github.almightymutsum1.torrdeck.ui.screens.servers

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private data class ProbeResultLine(
    val text: String,
    val isSuccess: Boolean
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerEditorSheet(
    appState: AppState,
    initial: ServerConfig,
    onDismiss: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    var draft by remember(initial) { mutableStateOf(initial) }
    var passwordVisible by remember { mutableStateOf(false) }
    var isAdvancedExpanded by remember(initial) {
        mutableStateOf(initial.allowInvalidTLS || initial.customHeaders.isNotEmpty())
    }
    var isTesting by remember { mutableStateOf(false) }
    var testResultLines by remember { mutableStateOf<List<ProbeResultLine>>(emptyList()) }

    suspend fun probeEndpoint(route: ServerEndpointRoute, config: ServerConfig): ProbeResultLine {
        val cli = appState.makeClient(config)
        val startMs = System.currentTimeMillis()
        val routePrefix = if (draft.hasLocalURL) "[${route.badgeLabel}] " else ""
        return try {
            val ver = cli.testConnection()
            val ms = (System.currentTimeMillis() - startMs).coerceAtLeast(0L)
            val formattedVer = Formatters.serverVersion(ver)
            if (formattedVer.isEmpty()) {
                ProbeResultLine("${routePrefix}连接成功 (${ms}ms)", true)
            } else {
                ProbeResultLine("${routePrefix}连接成功 · $formattedVer (${ms}ms)", true)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            ProbeResultLine("${routePrefix}连接失败: ${e.message ?: "未知错误"}", false)
        }
    }

    fun runConnectionTest() {
        coroutineScope.launch {
            isTesting = true
            testResultLines = emptyList()
            try {
                val label = draft.name.ifEmpty { draft.url }
                val localCfg = draft.probeConfig(ServerEndpointRoute.LOCAL)
                val remoteCfg = draft.probeConfig(ServerEndpointRoute.REMOTE)
                val results: List<ProbeResultLine> = coroutineScope {
                    if (localCfg != null && remoteCfg != null) {
                        val localDeferred = async { probeEndpoint(ServerEndpointRoute.LOCAL, localCfg) }
                        val remoteDeferred = async { probeEndpoint(ServerEndpointRoute.REMOTE, remoteCfg) }
                        listOf(localDeferred.await(), remoteDeferred.await())
                    } else if (remoteCfg != null) {
                        listOf(probeEndpoint(ServerEndpointRoute.REMOTE, remoteCfg))
                    } else {
                        emptyList()
                    }
                }
                testResultLines = results
                val summary = results.joinToString(" | ") { it.text }
                if (results.any { it.isSuccess }) {
                    AppLogger.shared.info("Test[$label]", summary)
                } else {
                    AppLogger.shared.error("Test[$label]", summary)
                }
            } finally {
                isTesting = false
            }
        }
    }

    val isEditingExisting = remember(initial.id, initial.name, initial.url) {
        initial.name.isNotBlank() || initial.url.isNotBlank()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(14.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .imePadding()
                .testTag("server_editor_sheet")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                    Text(
                        text = if (isEditingExisting) "编辑服务器" else "添加服务器",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    TextButton(
                        onClick = {
                            val trimmedName = draft.name.trim()
                            val trimmedUrl = draft.url.trim()
                            if (trimmedName.isEmpty()) {
                                appState.showToast("请输入服务器名称", isError = true)
                                return@TextButton
                            }
                            if (trimmedUrl.isEmpty()) {
                                appState.showToast("请输入地址", isError = true)
                                return@TextButton
                            }
                            val cleanedHeaders = draft.customHeaders.mapNotNull { h ->
                                val cleanKey = h.key.trim()
                                if (cleanKey.isEmpty()) null else h.copy(key = cleanKey)
                            }
                            appState.saveServer(
                                draft.copy(
                                    name = trimmedName,
                                    url = trimmedUrl,
                                    localURL = draft.localURL.trim(),
                                    group = draft.group.ifBlank { "默认分组" },
                                    customHeaders = cleanedHeaders
                                )
                            )
                            onDismiss()
                        },
                        modifier = Modifier.testTag("server_editor_save_button")
                    ) {
                        Text("保存", fontWeight = FontWeight.SemiBold)
                    }
                }

                HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "服务器类型",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(tokens.textSecondary.copy(alpha = 0.12f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (type in ServerType.entries) {
                            val selected = draft.type == type
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) tokens.accent else Color.Transparent)
                                    .clickable { draft = draft.copy(type = type) }
                                    .padding(vertical = 8.dp)
                                    .testTag("server_editor_type_${type.rawValue}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = type.displayName,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) Color.White else tokens.textPrimary
                                )
                            }
                        }
                    }

                    Text(
                        text = "连接配置",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    OutlinedTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = { Text("服务器名称") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_name_input")
                    )
                    OutlinedTextField(
                        value = draft.url,
                        onValueChange = { draft = draft.copy(url = it) },
                        label = { Text("主地址 / 公网地址（如 https://qb.example.com）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_url_input")
                    )
                    OutlinedTextField(
                        value = draft.localURL,
                        onValueChange = { draft = draft.copy(localURL = it) },
                        label = { Text("局域网首选地址（可选，如 http://192.168.1.10:8080）") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_local_url_input")
                    )
                    if (draft.localURL.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "局域网优先连接（不可达自动切主地址）",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = draft.preferLocalURL,
                                onCheckedChange = { draft = draft.copy(preferLocalURL = it) },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent)
                            )
                        }
                        Text(
                            text = "Wi-Fi / VPN 下优先探测局域网地址，超时自动回退公网主地址；纯蜂窝流量将直连主地址。",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    OutlinedTextField(
                        value = draft.username,
                        onValueChange = { draft = draft.copy(username = it) },
                        label = { Text("用户名") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_username_input")
                    )
                    OutlinedTextField(
                        value = draft.password,
                        onValueChange = { draft = draft.copy(password = it) },
                        label = { Text("密码") },
                        singleLine = true,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) TorrDeckIcons.VisibilityOff else TorrDeckIcons.Visibility,
                                    contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_password_input")
                    )

                    // Collapsible TLS & Custom Headers
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(tokens.textSecondary.copy(alpha = 0.08f))
                            .clickable { isAdvancedExpanded = !isAdvancedExpanded }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("server_editor_advanced_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "自签证书与自定义请求头",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.textPrimary
                        )
                        Icon(
                            imageVector = if (isAdvancedExpanded) TorrDeckIcons.ExpandLess else TorrDeckIcons.ExpandMore,
                            contentDescription = null,
                            tint = tokens.textSecondary
                        )
                    }

                    AnimatedVisibility(visible = isAdvancedExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "允许自签 HTTPS 证书（仅限本服务器）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = draft.allowInvalidTLS,
                                    onCheckedChange = { draft = draft.copy(allowInvalidTLS = it) },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent),
                                    modifier = Modifier.testTag("server_editor_tls_switch")
                                )
                            }

                            Text(
                                text = "快捷模板",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.textSecondary
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val existingKeys = draft.customHeaders.mapTo(mutableSetOf()) { it.key.lowercase() }
                                        val next = draft.customHeaders.toMutableList()
                                        if ("cf-access-client-id" !in existingKeys) {
                                            next.add(
                                                ServerCustomHeader(
                                                    key = "CF-Access-Client-Id",
                                                    value = "",
                                                    isSensitive = true,
                                                    scope = HeaderScope.REMOTE_ONLY
                                                )
                                            )
                                        }
                                        if ("cf-access-client-secret" !in existingKeys) {
                                            next.add(
                                                ServerCustomHeader(
                                                    key = "CF-Access-Client-Secret",
                                                    value = "",
                                                    isSensitive = true,
                                                    scope = HeaderScope.REMOTE_ONLY
                                                )
                                            )
                                        }
                                        draft = draft.copy(customHeaders = next)
                                    },
                                    modifier = Modifier.testTag("server_editor_preset_cf")
                                ) {
                                    Text("+ Cloudflare Access", fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    onClick = {
                                        draft = draft.copy(
                                            customHeaders = draft.customHeaders + ServerCustomHeader(
                                                key = "Authorization",
                                                value = "Bearer ",
                                                isSensitive = true,
                                                scope = HeaderScope.REMOTE_ONLY
                                            )
                                        )
                                    },
                                    modifier = Modifier.testTag("server_editor_preset_bearer")
                                ) {
                                    Text("+ Bearer", fontSize = 12.sp)
                                }

                                OutlinedButton(
                                    onClick = {
                                        draft = draft.copy(
                                            customHeaders = draft.customHeaders + ServerCustomHeader(
                                                key = "",
                                                value = "",
                                                isSensitive = false,
                                                scope = HeaderScope.ALL
                                            )
                                        )
                                    },
                                    modifier = Modifier.testTag("server_editor_preset_custom")
                                ) {
                                    Text("+ 自定义", fontSize = 12.sp)
                                }
                            }

                            if (draft.hasTransmissionAuthConflict) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(tokens.orange.copy(alpha = 0.14f))
                                        .padding(10.dp)
                                        .testTag("server_editor_tr_auth_conflict"),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.Warning,
                                        contentDescription = null,
                                        tint = tokens.orange,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "已同时配置 Transmission 账号密码与自定义 Authorization 请求头，生效线路将优先使用自定义 Authorization。",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.orange
                                    )
                                }
                            }

                            draft.customHeaders.forEachIndexed { idx, header ->
                                CustomHeaderEditorCard(
                                    header = header,
                                    onChange = { updated ->
                                        val list = draft.customHeaders.toMutableList()
                                        list[idx] = updated
                                        draft = draft.copy(customHeaders = list)
                                    },
                                    onDelete = {
                                        draft = draft.copy(
                                            customHeaders = draft.customHeaders.filterNot { it.id == header.id }
                                        )
                                    }
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                    Text(
                        text = "分组与默认",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    OutlinedTextField(
                        value = draft.group,
                        onValueChange = { draft = draft.copy(group = it) },
                        label = { Text("请输入分组名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("设为默认服务器", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                        Switch(
                            checked = draft.isDefault,
                            onCheckedChange = { draft = draft.copy(isDefault = it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent)
                        )
                    }

                    for (line in testResultLines) {
                        Text(
                            text = line.text,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = if (line.isSuccess) tokens.uploadGreen else tokens.red,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background((if (line.isSuccess) tokens.uploadGreen else tokens.red).copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }

                    Button(
                        onClick = { runConnectionTest() },
                        enabled = !isTesting && draft.url.isNotBlank(),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_editor_test_button")
                    ) {
                        if (isTesting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = if (draft.hasLocalURL) "测试双线路连接" else "测试连接",
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomHeaderEditorCard(
    header: ServerCustomHeader,
    onChange: (ServerCustomHeader) -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var scopeExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.textSecondary.copy(alpha = 0.08f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = header.key,
                onValueChange = { onChange(header.copy(key = it)) },
                label = { Text("Header 名称（如 CF-Access-Client-Id）") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onDelete) {
                Icon(TorrDeckIcons.Delete, contentDescription = "删除 Header", tint = tokens.red)
            }
        }

        OutlinedTextField(
            value = header.value,
            onValueChange = { onChange(header.copy(value = it)) },
            label = { Text(if (header.isSensitive) "Header 值（加密存入 Keystore）" else "Header 值") },
            singleLine = true,
            visualTransformation = if (header.isSensitive) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box {
                TextButton(onClick = { scopeExpanded = true }) {
                    Text(header.scope.displayName, color = tokens.accent)
                }
                DropdownMenu(
                    expanded = scopeExpanded,
                    onDismissRequest = { scopeExpanded = false }
                ) {
                    for (scope in HeaderScope.entries) {
                        DropdownMenuItem(
                            text = { Text(scope.displayName) },
                            onClick = {
                                onChange(header.copy(scope = scope))
                                scopeExpanded = false
                            }
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("敏感加密", style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                Switch(
                    checked = header.isSensitive,
                    onCheckedChange = { onChange(header.copy(isSensitive = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent)
                )
            }
        }
    }
}

@Composable
fun CategoryAndTagManagerSheet(
    appState: AppState,
    onDismiss: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    var newCatName by remember { mutableStateOf("") }
    var newCatPath by remember { mutableStateOf("") }
    var newTagsInput by remember { mutableStateOf("") }
    var editingCategory by remember { mutableStateOf<TorrentCategory?>(null) }
    var editCatPath by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(14.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .imePadding()
                .testTag("category_tag_manager_sheet")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "管理分类与标签",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    TextButton(onClick = onDismiss) {
                        Text("完成", fontWeight = FontWeight.SemiBold)
                    }
                }

                HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("创建分类", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = tokens.textPrimary)
                    OutlinedTextField(
                        value = newCatName,
                        onValueChange = { newCatName = it },
                        label = { Text("分类名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newCatPath,
                        onValueChange = { newCatPath = it },
                        label = { Text("保存路径 (可选)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            val srv = appState.activeServer ?: return@Button
                            val cli = appState.client(srv.id) ?: return@Button
                            coroutineScope.launch {
                                try {
                                    cli.createCategory(name = newCatName.trim(), savePath = newCatPath.trim())
                                    AppLogger.shared.info("Category", "创建分类: ${newCatName.trim()}")
                                    appState.refreshServer(srv, reset = false)
                                    newCatName = ""
                                    newCatPath = ""
                                    appState.showToast("已创建分类")
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    AppLogger.shared.error("Category", "创建分类失败: ${e.message}")
                                    appState.showToast("创建分类失败: ${e.message}", isError = true)
                                }
                            }
                        },
                        enabled = newCatName.isNotBlank(),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("添加分类")
                    }

                    if (appState.scopedCategories.isNotEmpty()) {
                        Text("现有分类", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = tokens.textPrimary)
                        for (cat in appState.scopedCategories) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tokens.textSecondary.copy(alpha = 0.08f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cat.name, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                    if (cat.savePath.isNotEmpty()) {
                                        Text(cat.savePath, style = MaterialTheme.typography.labelSmall, color = tokens.textSecondary)
                                    }
                                }
                                IconButton(onClick = {
                                    editingCategory = cat
                                    editCatPath = cat.savePath
                                }) {
                                    Icon(TorrDeckIcons.Edit, contentDescription = "编辑分类", tint = tokens.accent)
                                }
                                IconButton(onClick = {
                                    val srv = appState.activeServer ?: return@IconButton
                                    val cli = appState.client(srv.id) ?: return@IconButton
                                    coroutineScope.launch {
                                        try {
                                            cli.removeCategories(listOf(cat.name))
                                            AppLogger.shared.info("Category", "删除分类: ${cat.name}")
                                            appState.refreshServer(srv, reset = false)
                                            appState.showToast("已删除所选分类")
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (e: Exception) {
                                            AppLogger.shared.error("Category", "删除分类失败: ${e.message}")
                                            appState.showToast("删除分类失败: ${e.message}", isError = true)
                                        }
                                    }
                                }) {
                                    Icon(TorrDeckIcons.Delete, contentDescription = "删除分类", tint = tokens.red)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                    Text("创建标签 (多个使用英文逗号 , 分隔)", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = tokens.textPrimary)
                    OutlinedTextField(
                        value = newTagsInput,
                        onValueChange = { newTagsInput = it },
                        label = { Text("标签1, 标签2") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            val tags = newTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                            if (tags.isEmpty()) return@Button
                            val srv = appState.activeServer ?: return@Button
                            val cli = appState.client(srv.id) ?: return@Button
                            coroutineScope.launch {
                                try {
                                    cli.createTags(tags)
                                    AppLogger.shared.info("Tag", "创建标签: ${tags.joinToString(", ")}")
                                    appState.refreshServer(srv, reset = false)
                                    newTagsInput = ""
                                    appState.showToast("已创建标签")
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Exception) {
                                    AppLogger.shared.error("Tag", "创建标签失败: ${e.message}")
                                    appState.showToast("创建标签失败: ${e.message}", isError = true)
                                }
                            }
                        },
                        enabled = newTagsInput.isNotBlank(),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = tokens.accent, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("添加标签")
                    }

                    if (appState.scopedTags.isNotEmpty()) {
                        Text("现有标签", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = tokens.textPrimary)
                        for (tag in appState.scopedTags) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tokens.textSecondary.copy(alpha = 0.08f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(tag, style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary, modifier = Modifier.weight(1f))
                                IconButton(onClick = {
                                    val srv = appState.activeServer ?: return@IconButton
                                    val cli = appState.client(srv.id) ?: return@IconButton
                                    coroutineScope.launch {
                                        try {
                                            cli.deleteTags(listOf(tag))
                                            AppLogger.shared.info("Tag", "删除标签: $tag")
                                            appState.refreshServer(srv, reset = false)
                                            appState.showToast("已删除标签")
                                        } catch (ce: CancellationException) {
                                            throw ce
                                        } catch (e: Exception) {
                                            AppLogger.shared.error("Tag", "删除标签失败: ${e.message}")
                                            appState.showToast("删除标签失败: ${e.message}", isError = true)
                                        }
                                    }
                                }) {
                                    Icon(TorrDeckIcons.Delete, contentDescription = "删除标签", tint = tokens.red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingCategory?.let { cat ->
        Dialog(
            onDismissRequest = { editingCategory = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            GlassContentCard(
                cornerRadius = 24.dp,
                isModalSheet = true,
                contentPadding = PaddingValues(20.dp),
                modifier = Modifier
                    .padding(20.dp)
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "编辑分类: ${cat.name}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    OutlinedTextField(
                        value = editCatPath,
                        onValueChange = { editCatPath = it },
                        label = { Text("保存路径") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { editingCategory = null }) {
                            Text("取消")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(onClick = {
                            val srv = appState.activeServer
                            val cli = srv?.let { appState.client(it.id) }
                            val target = editingCategory
                            editingCategory = null
                            if (srv != null && cli != null && target != null) {
                                coroutineScope.launch {
                                    try {
                                        cli.editCategory(target.name, editCatPath.trim())
                                        AppLogger.shared.info("Category", "更新分类路径: ${target.name}")
                                        appState.refreshServer(srv, reset = false)
                                        appState.showToast("已更新分类")
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        AppLogger.shared.error("Category", "更新分类失败: ${e.message}")
                                        appState.showToast("更新分类失败: ${e.message}", isError = true)
                                    }
                                }
                            }
                        }) {
                            Text("保存", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
