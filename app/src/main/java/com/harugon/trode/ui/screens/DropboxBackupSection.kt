package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.cloud.DropboxConfig
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.DropboxViewModel
import com.harugon.trode.ui.screens.settings.SettingsCard
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsDivider
import com.harugon.trode.ui.screens.settings.SettingsInfoItem
import com.harugon.trode.ui.screens.settings.SettingsToggleItem
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Dropbox への自動バックアップの項目（Dropbox のアプリのキーを入れてビルドしたときだけ出す） */
@Composable
fun DropboxBackupCard(viewModel: DropboxViewModel = hiltViewModel()) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val running by viewModel.running.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Dropbox で許可して戻ってきたら、結果を受け取る
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    error?.let {
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text("Dropbox につなげませんでした") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text("OK") } }
        )
    }
    DropboxBackupContent(
        config = config,
        running = running,
        onConnect = { viewModel.connect(context) },
        onDisconnect = viewModel::disconnect,
        onFullBackupChange = viewModel::setFullBackup,
        onLayoutChange = viewModel::setLayout,
        onKeepChange = viewModel::setKeep,
        onDailyJsonChange = viewModel::setDailyJson,
        onWifiOnlyChange = viewModel::setWifiOnly,
        onRunNow = viewModel::runNow
    )
}

private val sentTime = DateTimeFormatter.ofPattern("yyyy/M/d H:mm")

@Composable
internal fun DropboxBackupContent(
    config: DropboxConfig,
    running: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onFullBackupChange: (Boolean) -> Unit,
    onLayoutChange: (BackupLayout) -> Unit,
    onKeepChange: (Int) -> Unit,
    onDailyJsonChange: (Boolean) -> Unit,
    onWifiOnlyChange: (Boolean) -> Unit,
    onRunNow: () -> Unit
) {
    val zone = LocalAppClock.current.zone()
    var confirmDisconnect by rememberSaveable { mutableStateOf(false) }
    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Dropbox との接続を切りますか？") },
            text = { Text("これからは送りません。Dropbox に送ったファイルは、そのまま残ります。") },
            confirmButton = {
                TextButton(onClick = { confirmDisconnect = false; onDisconnect() }) {
                    Text("接続を切る", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("やめる") } }
        )
    }

    val selected = config.fullBackup || config.dailyJson
    SettingsCard {
        if (config.connected) {
            SettingsInfoItem(
                icon = Icons.Default.Cloud,
                title = "つないでいる Dropbox",
                value = config.accountName ?: "Dropbox",
                supporting = "アプリ/Trode/devices/${config.deviceFolder ?: "（この端末）"} に送ります（端末ごとに分けます）"
            )
            SettingsDivider()
        }
        // 送るものは、つなぐ前に選ぶ（つないだ直後から、選んだものだけを送る）
        SettingsToggleItem(
            icon = Icons.Default.Archive,
            title = "フルバックアップ（zip）",
            subtitle = "位置の記録を含むすべての記録・場所・設定を1日1回。" +
                if (config.layout == BackupLayout.MONTHLY) "Dropbox で monthly フォルダをダウンロードすると、「バックアップから復元」で戻せます"
                else "「バックアップから復元」で戻せます",
            checked = config.fullBackup,
            onCheckedChange = onFullBackupChange
        )
        if (config.fullBackup) {
            SettingsDivider()
            BackupLayoutItems(config.layout, config.keep, onLayoutChange, onKeepChange)
        }
        SettingsDivider()
        SettingsToggleItem(
            icon = Icons.Default.DataObject,
            title = "日ごとの JSON",
            subtitle = "確定した日（翌日以降）の滞在と移動を days/年/日付.json に1日1ファイル。後で直した日は送り直します",
            checked = config.dailyJson,
            onCheckedChange = onDailyJsonChange
        )
        SettingsDivider()
        SettingsToggleItem(
            icon = Icons.Default.Wifi,
            title = "Wi-Fi のときだけ送る",
            subtitle = "モバイルデータ通信では送りません（「今すぐ送る」は除く）",
            checked = config.wifiOnly,
            onCheckedChange = onWifiOnlyChange
        )
        if (!config.connected) {
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.Cloud,
                title = "Dropbox につなぐ",
                subtitle = if (selected) {
                    "つなぐと、選んだものをすぐに送ります。アプリ専用のフォルダ（アプリ/Trode）だけに書き込み、ほかのファイルは見ません"
                } else {
                    "先に、送るものを1つ以上選んでください"
                },
                onClick = onConnect,
                enabled = selected
            )
            return@SettingsCard
        }
        SettingsDivider()
        SettingsInfoItem(
            icon = Icons.Default.Schedule,
            title = "最後に送った日時",
            value = when {
                running -> "送っています…"
                config.lastAt == 0L -> "まだありません"
                config.lastError != null -> "失敗（${sentTime.format(Instant.ofEpochMilli(config.lastAt).atZone(zone))}）"
                else -> sentTime.format(Instant.ofEpochMilli(config.lastAt).atZone(zone))
            },
            supporting = if (running) null else config.lastMessage.takeIf { config.lastError == null }
        )
        config.lastError?.takeIf { !running }?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
            )
        }
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.CloudUpload,
            title = "今すぐ送る",
            subtitle = if (config.fullBackup || config.dailyJson) "フルバックアップも作って送ります" else "送るものを1つ以上選んでください",
            onClick = onRunNow
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.LinkOff,
            title = "Dropbox との接続を切る",
            onClick = { confirmDisconnect = true },
            isDestructive = true
        )
    }
}
