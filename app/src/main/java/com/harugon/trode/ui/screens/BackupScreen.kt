package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.txt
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
            title = { Text(txt(R.string.working)) },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } },
            confirmButton = {}
        )
        is BackupState.Created -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            icon = { Icon(Icons.Default.Backup, contentDescription = null) },
            title = { Text(txt(R.string.backup_created)) },
            text = { Text(summary(s.manifest, zone)) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("OK") } }
        )
        is BackupState.ReadyToRestore -> AlertDialog(
            onDismissRequest = viewModel::cancelRestore,
            icon = { Icon(Icons.Default.Restore, contentDescription = null) },
            title = { Text(txt(R.string.replace_with_this_backup)) },
            text = {
                Text(
                    restoreWarning(s) + summary(s.manifest, zone) + settingsSummary(s.manifest, emptySet()) +
                        txt(R.string.your_current_records_places_and_edits),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::restartToRestore) { Text(txt(R.string.restart_and_restore), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelRestore) { Text(txt(R.string.cancel)) } }
        )
        is BackupState.Failed -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(txt(R.string.it_didnt_work)) },
            text = {
                Text(s.message + (s.manifest?.let { "\n\n" + summary(it, zone) + settingsSummary(it, s.missing) } ?: ""),
                    modifier = Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                if (s.restore) TextButton(onClick = {
                    viewModel.dismiss()
                    openLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
                }) { Text(txt(R.string.choose_again)) }
            },
            dismissButton = { TextButton(onClick = viewModel::dismiss) { Text(txt(R.string.close)) } }
        )
        BackupState.Idle -> Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.backup_and_restore)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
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
                    txt(R.string.puts_records_places_edits_edit_history),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item {
                Text(
                    txt(R.string.backups_arent_encrypted),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            item { SettingsSectionHeader(txt(R.string.manual)) }
            item {
                SettingsCard {
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.Backup,
                        title = txt(R.string.create_a_backup),
                        subtitle = txt(R.string.choose_where_to_save_it_device_sd_card),
                        onClick = { createLauncher.launch(viewModel.suggestedFileName()) }
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.Restore,
                        title = txt(R.string.restore_from_backup),
                        subtitle = txt(R.string.check_the_contents_then_replace_the),
                        onClick = { openLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.CalendarMonth,
                        title = txt(R.string.restore_from_monthly_backup),
                        subtitle = txt(R.string.choose_the_backup_folder_trode_monthly),
                        onClick = { monthlyLauncher.launch(null) }
                    )
                }
            }
            item { SettingsSectionHeader(txt(R.string.automatic_once_a_day)) }
            item {
                SettingsCard {
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.FolderOpen,
                        title = if (auto.enabled) txt(R.string.change_the_backup_folder) else txt(R.string.choose_a_backup_folder_to_start),
                        subtitle = auto.folder?.lastPathSegment?.let { txt(R.string.saved_to, it) }
                            ?: txt(R.string.if_another_app_syncs_the_folder_to_the),
                        onClick = { folderLauncher.launch(null) }
                    )
                    SettingsDivider()
                    BackupLayoutItems(auto.layout, auto.keep, viewModel::setLayout, viewModel::setKeep)
                    if (auto.enabled) {
                        SettingsDivider()
                        SettingsInfoItem(
                            icon = Icons.Default.Schedule,
                            title = txt(R.string.last_successful_automatic_backup_to_this),
                            value = auto.lastSuccess.takeIf { it > 0 }?.backupText(zone) ?: txt(R.string.none_yet)
                        )
                        auto.lastFailure?.let { (at, reason) ->
                            Text(
                                txt(R.string.last_failure, at.backupText(zone), reason),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (auto.lastError == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 56.dp, end = 16.dp, bottom = 12.dp)
                            )
                        }
                        SettingsDivider()
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.Backup,
                            title = txt(R.string.back_up_now),
                            subtitle = if (auto.layout == BackupLayout.MONTHLY) txt(R.string.saves_the_months_that_changed_to_this) else txt(R.string.saves_manually_to_this_folder_not),
                            onClick = viewModel::backupNow
                        )
                        SettingsDivider()
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.Schedule,
                            title = txt(R.string.stop_automatic_backup),
                            onClick = { viewModel.setAutoBackupFolder(null) },
                            isDestructive = true
                        )
                    }
                }
            }
            if (BuildConfig.DROPBOX_APP_KEY.isNotEmpty()) {
                item { SettingsSectionHeader(txt(R.string.dropbox_once_a_day)) }
                item { DropboxBackupCard() }
            }
            viewModel.lastRestoreFailure?.let { (at, reason) ->
                item {
                    Text(
                        txt(R.string.restore_on_your_original_data_is, at.backupText(zone), reason),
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
                            txt(R.string.restored_on_from_the_backup_of, at.backupText(zone), from.backupText(zone)),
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
    if (s.olderSet) append(txt(R.string.the_newest_backup_is_damaged_or_missing))
    if (s.missingMonths.isNotEmpty()) {
        val months = s.missingMonths.joinToString(txt(R.string.list_separator)) { if (it == MonthlyFormat.OTHER) txt(R.string.records_without_a_date) else txt(R.string.year_month, it.take(4), monthText(it.drop(5).toInt())) }
        append(txt(R.string.locations_and_other_records_cant_be, months))
    }
}

private fun summary(m: BackupManifest, zone: ZoneId): String = buildString {
    append(txt(R.string.created, m.createdAt.backupText(zone)))
    append(txt(R.string.location_records_places, m.locationCount, m.placeCount))
    if (m.firstRecordAt != null && m.lastRecordAt != null) {
        append(txt(R.string.period, m.firstRecordAt.backupText(zone), m.lastRecordAt.backupText(zone)))
    }
    append(txt(R.string.app_version, m.appVersion))
}

private fun settingsSummary(m: BackupManifest, missing: Set<String>): String {
    val labels = mapOf(
        "timeline_settings" to txt(R.string.detection), "timeline_materializer" to txt(R.string.finalizing), "poi_lookup" to txt(R.string.venue_names),
        "map_settings" to txt(R.string.map), "photo_settings" to txt(R.string.photos), "app_appearance" to txt(R.string.appearance)
    )
    fun names(keys: Set<String>) = keys.joinToString(txt(R.string.list_separator)) { labels[it] ?: it }.ifEmpty { txt(R.string.none) }
    val included = labels.keys.intersect(m.prefs.toSet())
    return txt(R.string.settings_restored) + names(included - missing) +
        txt(R.string.kept_on_this_device) + names((labels.keys - included) + setOf("Webhook", txt(R.string.mapbox_token), txt(R.string.automatic_backup_location))) +
        txt(R.string.missing) + names(missing)
}
