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
import com.harugon.trode.R
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.cloud.DropboxConfig
import com.harugon.trode.i18n.txt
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
            title = { Text(txt(R.string.couldnt_connect_to_dropbox_2)) },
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
            title = { Text(txt(R.string.disconnect_from_dropbox)) },
            text = { Text(txt(R.string.nothing_more_is_sent_files_already_sent)) },
            confirmButton = {
                TextButton(onClick = { confirmDisconnect = false; onDisconnect() }) {
                    Text(txt(R.string.disconnect), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text(txt(R.string.cancel)) } }
        )
    }

    val selected = config.fullBackup || config.dailyJson
    SettingsCard {
        if (config.connected) {
            SettingsInfoItem(
                icon = Icons.Default.Cloud,
                title = txt(R.string.connected_dropbox),
                value = config.accountName ?: "Dropbox",
                supporting = txt(R.string.sent_to_apps_trode_devices_separate_for, config.deviceFolder ?: txt(R.string.this_device))
            )
            SettingsDivider()
        }
        // 送るものは、つなぐ前に選ぶ（つないだ直後から、選んだものだけを送る）
        SettingsToggleItem(
            icon = Icons.Default.Archive,
            title = txt(R.string.full_backup_zip),
            subtitle = txt(R.string.all_records_including_locations_places) +
                if (config.layout == BackupLayout.MONTHLY) txt(R.string.download_the_monthly_folder_from_dropbox)
                else txt(R.string.can_be_restored_with_restore_from_backup),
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
            title = txt(R.string.daily_json),
            subtitle = txt(R.string.stays_and_trips_of_finished_days_one),
            checked = config.dailyJson,
            onCheckedChange = onDailyJsonChange
        )
        SettingsDivider()
        SettingsToggleItem(
            icon = Icons.Default.Wifi,
            title = txt(R.string.send_only_on_wi_fi),
            subtitle = txt(R.string.nothing_is_sent_on_mobile_data_except),
            checked = config.wifiOnly,
            onCheckedChange = onWifiOnlyChange
        )
        if (!config.connected) {
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.Cloud,
                title = txt(R.string.connect_to_dropbox),
                subtitle = if (selected) {
                    txt(R.string.once_connected_the_items_you_chose_are)
                } else {
                    txt(R.string.choose_at_least_one_item_to_send_first)
                },
                onClick = onConnect,
                enabled = selected
            )
            return@SettingsCard
        }
        SettingsDivider()
        SettingsInfoItem(
            icon = Icons.Default.Schedule,
            title = txt(R.string.last_sent),
            value = when {
                running -> txt(R.string.sending)
                config.lastAt == 0L -> txt(R.string.none_yet)
                config.lastError != null -> txt(R.string.failed, sentTime.format(Instant.ofEpochMilli(config.lastAt).atZone(zone)))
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
            title = txt(R.string.send_now),
            subtitle = if (config.fullBackup || config.dailyJson) txt(R.string.also_creates_and_sends_a_full_backup) else txt(R.string.choose_at_least_one_item_to_send),
            onClick = onRunNow
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.LinkOff,
            title = txt(R.string.disconnect_from_dropbox_2),
            onClick = { confirmDisconnect = true },
            isDestructive = true
        )
    }
}
