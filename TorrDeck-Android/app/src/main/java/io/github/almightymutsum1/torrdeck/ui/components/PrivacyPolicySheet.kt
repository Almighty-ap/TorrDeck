package io.github.almightymutsum1.torrdeck.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState

@Composable
fun PrivacyPolicySheet(
    appState: AppState,
    onDismiss: () -> Unit = { appState.showPrivacySheet = false }
) {
    val tokens = LocalTorrDeckTheme.current
    val canDismiss = appState.settings.agreedPrivacyPolicy

    Dialog(
        onDismissRequest = {
            if (canDismiss) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            dismissOnBackPress = canDismiss,
            dismissOnClickOutside = canDismiss,
            usePlatformDefaultWidth = false
        )
    ) {
        GlassContentCard(
            cornerRadius = 26.dp,
            isModalSheet = true,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = 24.dp,
                vertical = 22.dp
            ),
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .testTag("privacy_policy_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "隐私说明",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = tokens.textPrimary
                )

                Text(
                    text = "服务器地址、账号密码和自定义请求头只保存在本机，不会上传到任何服务器。查看 Peer 归属地时，仅会把公网 IP 发给第三方公共接口，内网地址只在本地识别。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textSecondary
                )

                Text(
                    text = "应用不含账号系统、统计埋点、广告或任何付费功能。",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = {
                        appState.agreePrivacyPolicy()
                        onDismiss()
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("privacy_agree_button")
                ) {
                    Text(
                        text = "同意并继续",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                }
            }
        }
    }
}
