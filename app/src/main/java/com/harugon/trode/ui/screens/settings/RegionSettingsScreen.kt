package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionPackSourceFactory
import com.harugon.trode.region.RegionStatus
import com.harugon.trode.region.RegionTexts
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.RegionViewModel
import com.harugon.trode.ui.components.LocationConsentDialog

/**
 * 設定 → 地域データ（端末の中で施設名を調べるデータの、ダウンロード・削除・取り込み）
 *
 * @param manualImport 自分で作ったデータの取り込みを出すか（false でも、前に取り込んだデータがあれば消せるようにする）
 */
@Composable
internal fun RegionSettingsScreen(
    onBack: (() -> Unit)?,
    viewModel: RegionViewModel = hiltViewModel(),
    manualImport: Boolean = RegionPackSourceFactory.MANUAL_IMPORT
) {
    val states by viewModel.states.collectAsStateWithLifecycle()
    val nearby by viewModel.nearby.collectAsStateWithLifecycle()
    val osmFallback by viewModel.osmFallback.collectAsStateWithLifecycle()
    val manual by viewModel.manual.collectAsStateWithLifecycle()
    val importing by viewModel.importing.collectAsStateWithLifecycle()
    val activity = LocalActivity.current
    // SQLite の MIME は端末やアプリによってまちまちなので、種類で絞らない
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFile(uri)
    }

    var consent by rememberSaveable { mutableStateOf(false) }
    if (consent) {
        LocationConsentDialog(
            PoiSource.OPEN_STREET_MAP.label, automatic = true, settingsTitle = SettingsCategory.REGIONS.title,
            onConfirm = {
                viewModel.setOsmFallback(true)
                consent = false
            },
            onDismiss = { consent = false }
        )
    }
    var metered by remember { mutableStateOf<RegionPack?>(null) }
    metered?.let { pack ->
        AlertDialog(
            onDismissRequest = { metered = null },
            title = { Text(txt(R.string.download_on_mobile_data)) },
            text = { Text(txt(R.string.is_if_you_wait_for_wi_fi_the_download, RegionTexts.name(pack), RegionTexts.size(pack.size))) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.download(pack, allowMetered = false)
                    metered = null
                }) { Text(txt(R.string.wait_for_wi_fi)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.download(pack, allowMetered = true)
                    metered = null
                }) { Text(txt(R.string.download_now)) }
            }
        )
    }
    var removing by remember { mutableStateOf<RegionPack?>(null) }
    removing?.let { pack ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(txt(R.string.delete_the_data_for, RegionTexts.name(pack))) },
            text = { Text(txt(R.string.your_records_and_venue_names_already_set)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.remove(pack)
                    removing = null
                }) { Text(txt(R.string.delete_2)) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(txt(R.string.cancel)) } }
        )
    }

    SettingsScaffold(SettingsCategory.REGIONS.title, onBack, rememberSettingsSnackbar(viewModel.messages)) {
        fun section(title: String, packs: List<RegionPack>) {
            if (packs.isEmpty()) return
            item(title) { SettingsSectionHeader(title) }
            item("$title-packs") {
                SettingsCard {
                    packs.forEachIndexed { index, pack ->
                        if (index > 0) SettingsDivider()
                        RegionPackItem(
                            pack, states[pack.id] ?: RegionStatus(),
                            onDownload = { if (viewModel.isMetered) metered = pack else viewModel.download(pack, allowMetered = false) },
                            onCancel = { viewModel.cancel(pack) },
                            onRemove = { removing = pack },
                            onConfirm = { activity?.let(viewModel::confirm) }
                        )
                    }
                }
            }
        }
        item("about") {
            Text(
                txt(R.string.data_for_finding_the_names_of_shops_and),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
        val (mine, others) = viewModel.packs.partition { pack ->
            pack.id in nearby || states[pack.id].let { it?.file != null || it?.download != null }
        }
        section(txt(R.string.countries_you_live_in_or_visited), mine)
        section(if (mine.isEmpty()) txt(R.string.countries_and_regions) else txt(R.string.other_countries_and_regions), others)
        item("fallback") { SettingsSectionHeader(txt(R.string.countries_without_data)) }
        item("fallback-toggle") {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Public,
                    title = txt(R.string.use_openstreetmap_in_countries_without),
                    subtitle = txt(R.string.in_countries_without_venue_data_sends),
                    checked = osmFallback,
                    onCheckedChange = { if (it) consent = true else viewModel.setOsmFallback(false) }
                )
            }
        }
        if (manualImport || manual != null) {
            item("manual") { SettingsSectionHeader(txt(R.string.your_own_data)) }
            item("manual-import") {
                SettingsCard {
                    val info = manual
                    if (manualImport) {
                        SettingsClickableItem(
                            icon = Icons.Default.Storefront,
                            title = txt(R.string.import_from_file),
                            subtitle = when {
                                importing -> txt(R.string.importing)
                                info == null -> txt(R.string.you_can_use_a_file_sqlite_made_with_the)
                                else -> txt(R.string.venues_used_before_downloaded_data_tap, info.release?.let { txt(R.string.release, it) } ?: "", info.rowCount)
                            },
                            onClick = { if (!importing) importLauncher.launch(arrayOf("*/*")) },
                            showChevron = false
                        )
                    }
                    if (info != null) {
                        if (manualImport) SettingsDivider()
                        SettingsClickableItem(
                            icon = Icons.Default.DeleteSweep,
                            title = txt(R.string.delete_imported_data),
                            subtitle = txt(R.string.deletes_the_imported_data_from_this),
                            onClick = { viewModel.deleteImported() },
                            showChevron = false
                        )
                    }
                }
            }
        }
    }
}

/** パック1つの行（名前・容量・状態と、いまできる操作） */
@Composable
internal fun RegionPackItem(
    pack: RegionPack,
    status: RegionStatus,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onConfirm: () -> Unit
) {
    val download = status.download
    val installed = status.file != null
    var showAll by rememberSaveable(pack.id) { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(RegionTexts.name(pack)) },
        supportingContent = {
            Column {
                Text(txt(R.string.release_2, RegionTexts.size(pack.size), pack.release))
                (if (showAll) RegionTexts.states(pack) else RegionTexts.mainStates(pack))?.let { Text(it) }
                if (RegionTexts.hasMoreStates(pack) && !showAll) {
                    TextButton(onClick = { showAll = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(txt(R.string.show_all_states, pack.states.size))
                    }
                }
                if (RegionTexts.hasMore(pack)) {
                    if (showAll) Text(RegionTexts.countries(pack))
                    else TextButton(onClick = { showAll = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(txt(R.string.show_all_countries, pack.countries.size))
                    }
                }
                when {
                    download != null -> {
                        Text(downloadText(download.step, download.fraction))
                        val bar = Modifier.fillMaxWidth().padding(top = 6.dp)
                        val fraction = download.fraction
                        when {
                            fraction != null -> LinearProgressIndicator(progress = { fraction }, modifier = bar)
                            download.step == Step.INSTALLING -> LinearProgressIndicator(modifier = bar)
                        }
                    }
                    status.failure != null -> Text(RegionTexts.failure(status.failure), color = MaterialTheme.colorScheme.error)
                    status.outdated -> Text(txt(R.string.a_new_version_is_available))
                    installed -> Text(txt(R.string.downloaded))
                }
            }
        },
        leadingContent = {
            Icon(
                if (installed) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                contentDescription = null,
                tint = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingContent = {
            Column {
                when {
                    download != null -> {
                        if (download.step == Step.NEEDS_CONFIRMATION) TextButton(onClick = onConfirm) { Text(txt(R.string.continue_text)) }
                        if (download.step != Step.INSTALLING) TextButton(onClick = onCancel) { Text(txt(R.string.cancel)) }
                    }
                    else -> {
                        if (!installed || status.outdated) TextButton(onClick = onDownload) { Text(if (installed) txt(R.string.update_2) else txt(R.string.download)) }
                        if (installed) TextButton(onClick = onRemove) { Text(txt(R.string.delete_2)) }
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

private fun downloadText(step: Step, fraction: Float?): String = when (step) {
    Step.WAITING -> txt(R.string.waiting_to_start_starts_when_you_connect)
    Step.NEEDS_CONFIRMATION -> txt(R.string.confirm_whether_to_download_on_mobile)
    Step.RECEIVING -> txt(R.string.downloading_2) + (fraction?.let { " ${(it * 100).toInt()}%" } ?: "")
    Step.INSTALLING -> txt(R.string.checking_the_data)
}
