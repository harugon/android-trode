package com.harugon.trode.ui.screens

import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.screens.settings.SettingsCard
import com.harugon.trode.ui.screens.settings.SettingsDivider
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsInfoItem
import com.harugon.trode.ui.screens.settings.SettingsSectionHeader
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.BuildConfig
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.BackupManifest
import com.harugon.trode.backup.MonthlyFormat
import com.harugon.trode.ui.BackupState
import com.harugon.trode.ui.BackupViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val backupTime = DateTimeFormatter.ofPattern("yyyy/M/d H:mm")
private fun Long.backupText(zone: ZoneId) = backupTime.format(Instant.ofEpochMilli(this).atZone(zone))

/**
 * バックアップと復元
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    onBack: () -> Unit,
    viewModel: BackupViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val auto by viewModel.autoBackup.collectAsStateWithLifecycle()
    val track = LocalAnalytics.current
    LaunchedEffect(state) {
        when (val s = state) {
            is BackupState.Created -> track(FeatureUse(Feature.BACKUP, UseResult.OK))
            is BackupState.Failed -> if (!s.restore) track(FeatureUse(Feature.BACKUP, UseResult.FAILED))
            else -> Unit
        }
    }
    val zone = LocalAppClock.current.zone()

    val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let(viewModel::create)
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::stageRestore)
    }
    val monthlyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::stageMonthlyRestore)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::setAutoBackupFolder)
    }

    when (val s = state) {
        BackupState.Working -> AlertDialog(
            onDismissRequest = {},
            title = { Text("処理しています…") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } },
            confirmButton = {}
        )
        is BackupState.Created -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            icon = { Icon(Icons.Default.Backup, contentDescription = null) },
            title = { Text("バックアップを作りました") },
            text = { Text(summary(s.manifest, zone)) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("OK") } }
        )
        is BackupState.ReadyToRestore -> AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            icon = { Icon(Icons.Default.Restore, contentDescription = null) },
            title = { Text("このバックアップで置き換えますか？") },
            text = {
                Text(
                    restoreWarning(s) + summary(s.manifest, zone) + settingsSummary(s.manifest, emptySet()) +
                        "\n\n今の記録・場所・修正は置き換わり、バックアップより後の記録は消えます。再起動して復元します。",
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::restartToRestore) { Text("再起動して復元", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text("やめる") } }
        )
        is BackupState.Failed -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text("できませんでした") },
            text = {
                Text(s.message + (s.manifest?.let { "\n\n" + summary(it, zone) + settingsSummary(it, s.missing) } ?: ""),
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                if (s.restore) TextButton(onClick = {
                    viewModel.dismiss()
                    openLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                }) { Text("選び直す") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismiss) { Text("閉じる") } }
        )
        BackupState.Idle -> Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("バックアップと復元") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                }
            )
        }
    ) { padding ->
        ReadableLazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Text(
                    "記録・場所・修正・編集の履歴と、判定や地図の設定を1つのファイル（zip）にまとめます。" +
                            "Webhook の送信先とシークレット、Mapbox のトークンは入れません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { SettingsSectionHeader("手動") }
            item {
                SettingsCard {
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.Backup,
                        title = "バックアップを作る",
                        subtitle = "保存先を選びます（端末・SD カード・Google ドライブなど）",
                        onClick = { createLauncher.launch(viewModel.suggestedFileName()) }
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.Restore,
                        title = "バックアップから復元",
                        subtitle = "中身を確かめてから、今のデータと置き換えます",
                        onClick = { openLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.CalendarMonth,
                        title = "月ごとのバックアップから復元",
                        subtitle = "保存先のフォルダ（trode-monthly-…）を選びます",
                        onClick = { monthlyLauncher.launch(null) }
                    )
                }
            }
            item { SettingsSectionHeader("自動（1日1回）") }
            item {
                SettingsCard {
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.FolderOpen,
                        title = if (auto.enabled) "保存先のフォルダを変える" else "保存先のフォルダを選んで始める",
                        subtitle = auto.folder?.lastPathSegment?.let { "保存先: $it" }
                            ?: "フォルダを他のアプリでクラウドに同期していれば、クラウドにも残ります",
                        onClick = { folderLauncher.launch(null) }
                    )
                    SettingsDivider()
                    BackupLayoutItems(auto.layout, auto.keep, viewModel::setLayout, viewModel::setKeep)
                    if (auto.enabled) {
                        SettingsDivider()
                        SettingsInfoItem(
                            icon = Icons.Default.Schedule,
                            title = "この保存先での自動保存の最終成功",
                            value = auto.lastSuccess.takeIf { it > 0 }?.backupText(zone) ?: "まだありません"
                        )
                        auto.lastFailure?.let { (at, reason) ->
                            Text(
                                "直近の失敗（${at.backupText(zone)}） $reason",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (auto.lastError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
                            )
                        }
                        SettingsDivider()
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.Backup,
                            title = "今すぐバックアップ",
                            subtitle = if (auto.layout == BackupLayout.MONTHLY) "変わった月をこのフォルダに置きます" else "このフォルダに手動保存します（残す数には入れません）",
                            onClick = viewModel::backupNow
                        )
                        SettingsDivider()
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.Schedule,
                            title = "自動バックアップをやめる",
                            onClick = { viewModel.setAutoBackupFolder(null) },
                            isDestructive = true
                        )
                    }
                }
            }
            if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) {
                item { SettingsSectionHeader("Dropbox（1日1回）") }
                item { DropboxBackupCard() }
            }
            viewModel.lastRestoreFailure?.let { (at, reason) ->
                item {
                    Text(
                        "${at.backupText(zone)} の復元は、$reason。元のデータのままです",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            viewModel.lastRestore?.let { (at, from) ->
                item {
                    Row(modifier = Modifier.padding(top = 8.dp)) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            "${at.backupText(zone)} に、${from.backupText(zone)} のバックアップから復元しました",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

/** 復元の確認で、先に伝えること（すべては戻せない・いちばん新しいものではない） */
internal fun restoreWarning(s: BackupState.ReadyToRestore): String = buildString {
    if (s.olderSet) append("いちばん新しいバックアップは、壊れているか月のファイルが揃っていないため、その前のものを使います。\n\n")
    if (s.missingMonths.isNotEmpty()) {
        val months = s.missingMonths.joinToString("、") { if (it == MonthlyFormat.OTHER) "日付の不明な記録" else "${it.take(4)}年${it.drop(5).toInt()}月" }
        append("⚠ 次の月は、ファイルがないか壊れているため、位置などの記録を戻せません: $months\n\n")
    }
}

private fun summary(m: BackupManifest, zone: ZoneId): String = buildString {
    append("作った日時: ${m.createdAt.backupText(zone)}\n")
    append("位置の記録: ${m.locationCount}件 ・ 場所: ${m.placeCount}か所\n")
    if (m.firstRecordAt != null && m.lastRecordAt != null) {
        append("記録の期間: ${m.firstRecordAt.backupText(zone)} 〜 ${m.lastRecordAt.backupText(zone)}\n")
    }
    append("アプリの版: ${m.appVersion}")
}

private fun settingsSummary(m: BackupManifest, missing: Set<String>): String {
    val labels = mapOf(
        "timeline_settings" to "判定", "timeline_materializer" to "確定処理", "poi_lookup" to "施設名",
        "map_settings" to "地図", "photo_settings" to "写真", "step_sensor_settings" to "歩数", "app_appearance" to "外観"
    )
    fun names(keys: Set<String>) = keys.joinToString("、") { labels[it] ?: it }.ifEmpty { "なし" }
    val included = labels.keys.intersect(m.prefs.toSet())
    return "\n\n復元する設定　" + names(included - missing) +
        "\n端末のまま　" + names((labels.keys - included) + setOf("Webhook", "Mapboxトークン", "自動保存先")) +
        "\n不足　" + names(missing)
}
