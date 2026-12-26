package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.service.health.HealthIssue

/**
 * 記録を止める端末の設定の警告
 *
 * 各項目から設定画面を開ける。OK（または外側のタップ）で閉じると、24時間は再表示しない。
 */
@Composable
fun RecordingHealthDialog(
    issues: List<HealthIssue>,
    onOpenSettings: (HealthIssue) -> Unit,
    onAcknowledge: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onAcknowledge,
        icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
        title = { Text("記録が途切れるおそれがあります") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                issues.forEach { issue ->
                    Column {
                        Text(issue.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(issue.detail, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { onOpenSettings(issue) }) { Text("設定を開く") }
                    }
                }
                Text(
                    "OK を押すと、次は24時間後に確認します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { TextButton(onClick = onAcknowledge) { Text("OK") } }
    )
}
