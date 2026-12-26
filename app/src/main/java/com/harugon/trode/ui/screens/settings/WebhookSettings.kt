package com.harugon.trode.ui.screens.settings

import android.icu.text.SimpleDateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.integration.WebhookConfig
import com.harugon.trode.integration.WebhookDetail
import com.harugon.trode.integration.WebhookFrequency
import com.harugon.trode.integration.WebhookPayload
import com.harugon.trode.integration.WebhookSettingsStore
import com.harugon.trode.integration.WebhookStatus
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.WebhookViewModel
import com.harugon.trode.ui.components.SingleLinePlaceholder
import java.net.URI
import java.time.ZoneId
import java.util.Date
import java.util.Locale

@Composable
internal fun WebhookSettingsScreen(
    onBack: (() -> Unit)?,
    showOptions: Boolean,
    viewModel: WebhookViewModel = hiltViewModel()
) {
    SettingsScaffold(SettingsCategory.WEBHOOK.title, onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item { WebhookSettingsCard(viewModel, showOptions) }
    }
}

@Composable
private fun WebhookSettingsCard(viewModel: WebhookViewModel, showOptions: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(showOptions) }
    val history by viewModel.history.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val isSending by viewModel.isSending.collectAsStateWithLifecycle()

    var showEnableConfirm by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showSecretDialog by remember { mutableStateOf(false) }
    var showFrequencyDialog by remember { mutableStateOf(false) }
    var showDetailDialog by remember { mutableStateOf(false) }
    var showHistoryConfirm by remember { mutableStateOf(false) }

    if (showDetailDialog) {
        WebhookChoiceDialog(
            title = "送る位置の詳しさ",
            description = "場所の名前・種別（自宅/職場）・住所・滞在時間・移動手段と距離は、どれを選んでも送ります。" +
                    "変えると、昨日と今日の分から新しい詳しさで送り直します。",
            options = WebhookDetail.entries.map { Triple(it, it.label, it.description) },
            selected = config.detail,
            onSelect = {
                viewModel.setDetail(it)
                showDetailDialog = false
            },
            onDismiss = { showDetailDialog = false }
        )
    }

    if (showFrequencyDialog) {
        WebhookChoiceDialog(
            title = "送る頻度",
            description = "中身が変わっていない日は送りません。" +
                    "ネットワークにつながっていないときは、つながってから送ります。",
            options = WebhookFrequency.entries.map { Triple(it, it.label, it.description) },
            selected = config.frequency,
            onSelect = {
                viewModel.setFrequency(it)
                showFrequencyDialog = false
            },
            onDismiss = { showFrequencyDialog = false }
        )
    }

    if (showHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showHistoryConfirm = false },
            title = { Text("過去の記録を送りますか？") },
            text = {
                Text(
                    "記録を始めた日から今日までを、1日ずつ送り直します。取り込んだ日と場所も送ります。" +
                            "日数が多いと時間がかかります（途中で止まっても、次回の送信で続きから送ります）。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.resendHistory()
                    showHistoryConfirm = false
                }) { Text("送る") }
            },
            dismissButton = {
                TextButton(onClick = { showHistoryConfirm = false }) { Text("キャンセル") }
            }
        )
    }

    if (showEnableConfirm) {
        AlertDialog(
            onDismissRequest = { showEnableConfirm = false },
            title = { Text("タイムラインを送信しますか？") },
            text = {
                Text(
                    "自宅を含む滞在場所・時刻（「送る位置の詳しさ」によっては座標や移動経路も）が、" +
                            "「${destinationHost(config.url)}」へ定期的に送られます。\n\n" +
                            "自分で管理しているサーバーなど、信頼できる送信先だけを設定してください。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setEnabled(true)
                    showEnableConfirm = false
                }) { Text("送信する") }
            },
            dismissButton = {
                TextButton(onClick = { showEnableConfirm = false }) { Text("キャンセル") }
            }
        )
    }

    if (showUrlDialog) {
        WebhookUrlDialog(
            initial = config.url,
            onSave = {
                viewModel.setUrl(it)
                expanded = true
                showUrlDialog = false
            },
            onDismiss = { showUrlDialog = false }
        )
    }

    if (showSecretDialog) {
        WebhookSecretDialog(
            initial = config.secret,
            onSave = {
                viewModel.setSecret(it)
                showSecretDialog = false
            },
            onDismiss = { showSecretDialog = false }
        )
    }

    WebhookPanel(
        config = config,
        lastFailed = status?.success == false,
        expanded = expanded,
        onExpand = { expanded = it },
        onDisable = { viewModel.setEnabled(false) },
        onSetUrl = { showUrlDialog = true },
        onRequestConsent = { showEnableConfirm = true }
    ) {
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Link,
            title = "送信先URL",
            subtitle = when {
                config.url.isBlank() -> "未設定"
                config.url.startsWith("http://", ignoreCase = true) ->
                    "${destinationHost(config.url)}\n暗号化されない http です（家庭内・VPN 内の送信先だけに使えます）"
                else -> destinationHost(config.url)
            },
            onClick = { showUrlDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Key,
            title = "署名シークレット",
            subtitle = if (config.secret.isNotEmpty()) "設定済み（HMAC-SHA256 で本文に署名します）"
            else "未設定（署名しません。送信先で送り主を確かめられません）",
            onClick = { showSecretDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Tune,
            title = "送る位置の詳しさ",
            subtitle = config.detail.label,
            onClick = { showDetailDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Schedule,
            title = "送る頻度",
            subtitle = config.frequency.label,
            onClick = { showFrequencyDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.AutoMirrored.Filled.Send,
            title = "テスト送信",
            subtitle = if (isSending) "送信中…" else "接続確認用のデータ（ping）を送ります",
            onClick = { viewModel.sendTest() }
        )
        if (config.isReady) {
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.Sync,
                title = "今すぐ送信",
                subtitle = if (isSending) "送信中…" else statusLabel(status, LocalAppClock.current.zone()),
                onClick = { viewModel.sendNow() }
            )
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.History,
                title = "過去の記録を送る",
                subtitle = "記録を始めた日から送り直します（初回は昨日と今日だけを送ります）",
                onClick = { showHistoryConfirm = true }
            )
        }
        SettingsDivider()
        val time = SimpleDateFormat("M/d HH:mm:ss", Locale.JAPAN).inZone(LocalAppClock.current.zone())
        SettingsInfoItem(
            Icons.Default.History, "送信履歴（直近10件）",
            if (history.isEmpty()) "送信履歴はありません" else history.joinToString("\n") { entry ->
                val kind = when (entry.event) {
                    WebhookPayload.EVENT_PING -> "テスト"
                    WebhookPayload.EVENT_DAY -> "タイムライン"
                    WebhookPayload.EVENT_PLACES -> "場所"
                    else -> "現在の状態"
                }
                "${time.format(Date(entry.at))}　$kind　${if (entry.success) "成功" else "失敗"}"
            }
        )
    }
}

/** URL のパスやクエリに含まれる秘密情報は、編集ダイアログだけで表示する。 */
internal fun destinationHost(url: String): String =
    runCatching { URI(url).host }.getOrNull() ?: "送信先を確認してください"

@Composable
internal fun WebhookPanel(
    config: WebhookConfig,
    lastFailed: Boolean,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    onDisable: () -> Unit,
    onSetUrl: () -> Unit,
    onRequestConsent: () -> Unit,
    options: @Composable () -> Unit
) {
    val hasUrl = WebhookSettingsStore.isValidUrl(config.url)

    SettingsCard {
        SettingsToggleItem(
            icon = Icons.Default.Webhook,
            title = "Webhook で送信",
            subtitle = when {
                config.url.isBlank() -> "日ごとのタイムライン（JSON）を自分のサーバーへ送ります。先に送信先URLを設定してください"
                !hasUrl -> "送信先URLが使えないため送れません。" + WebhookSettingsStore.urlProblem(config.url)
                !config.enabled -> "停止中・オンにすると指定のサーバーにタイムラインを送信します"
                else -> "自動送信オン（${config.frequency.label}）"
            },
            checked = config.enabled,
            onCheckedChange = { enabled ->
                when {
                    !enabled -> onDisable()
                    !hasUrl -> onSetUrl()
                    else -> onRequestConsent()
                }
            },
            hasWarning = config.enabled && (!hasUrl || lastFailed)
        )
        if (!config.enabled) {
            TextButton(onClick = { onExpand(!expanded) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(if (expanded) "送信設定を閉じる" else "送信設定と履歴を表示")
            }
            if (!expanded) return@SettingsCard
        }
        options()
    }
}

/**
 * 説明つきの選択肢から1つ選ぶダイアログ（options は 値・名前・説明）
 */
@Composable
private fun <T> WebhookChoiceDialog(
    title: String,
    description: String,
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(description, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                options.forEach { (value, label, detail) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        }
    )
}

@Composable
private fun WebhookUrlDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf(initial) }
    val problem = if (url.isBlank()) null else WebhookSettingsStore.urlProblem(url)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("送信先URL") },
        text = {
            Column {
                Text(
                    "タイムラインを POST で受け取るURLです（例: https://example.com/trode/webhook）。" +
                            "形式は docs/webhook.md を参照してください。" +
                            "暗号化されない http:// は、家庭内・VPN 内の送信先（192.168.x.x、.local など）だけに使えます。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = { SingleLinePlaceholder("https://") },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = when {
                        problem != null -> {
                            { Text(problem) }
                        }
                        url.isBlank() && initial.isNotBlank() -> {
                            { Text("空にして保存すると、送信を止めます") }
                        }
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(url) }, enabled = problem == null) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        }
    )
}

@Composable
private fun WebhookSecretDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var secret by remember { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("署名シークレット") },
        text = {
            Column {
                Text(
                    "送信先と共有する合言葉です。本文の署名（X-Trode-Signature）に使い、" +
                            "シークレット自体は送りません。送信先にも同じ値を設定してください。",
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { secret = WebhookViewModel.generateSecret() }) {
                    Text("ランダムに生成")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(secret) }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        }
    )
}

private fun statusLabel(status: WebhookStatus?, zone: ZoneId): String {
    status ?: return "未送信の日を送ります"
    val time = SimpleDateFormat("M/d HH:mm", Locale.JAPAN).inZone(zone).format(Date(status.at))
    return "前回 $time: ${status.message}"
}
