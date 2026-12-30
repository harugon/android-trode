package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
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
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionStatus
import com.harugon.trode.region.RegionTexts
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.RegionViewModel
import com.harugon.trode.ui.components.LocationConsentDialog

/** 設定 → 地域データ（端末の中で施設名を調べるデータの、ダウンロード・削除・取り込み） */
@Composable
internal fun RegionSettingsScreen(onBack: (() -> Unit)?, viewModel: RegionViewModel = hiltViewModel()) {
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
            title = { Text("モバイル回線でダウンロードしますか？") },
            text = { Text("「${RegionTexts.name(pack)}」は ${RegionTexts.size(pack.size)} です。Wi-Fi を待つと、つながったときに自動で始めます。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.download(pack, allowMetered = false)
                    metered = null
                }) { Text("Wi-Fi を待つ") }
            },
            dismissButton = {
                TextButton(onClick = {
                    viewModel.download(pack, allowMetered = true)
                    metered = null
                }) { Text("今すぐダウンロード") }
            }
        )
    }
    var removing by remember { mutableStateOf<RegionPack?>(null) }
    removing?.let { pack ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("「${RegionTexts.name(pack)}」のデータを削除しますか？") },
            text = { Text("記録と、すでに付いている施設名は残ります。もう一度ダウンロードすれば、また使えます。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.remove(pack)
                    removing = null
                }) { Text("削除") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("やめる") } }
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
                "滞在した場所の店や駅の名前を、端末の中で調べるためのデータです。入れた国では、名前を調べるために位置を外に送りません。" +
                        "入れていない国では住所で表示します。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
        val (mine, others) = viewModel.packs.partition { pack ->
            pack.id in nearby || states[pack.id].let { it?.file != null || it?.download != null }
        }
        section("使っている国・行った国", mine)
        section(if (mine.isEmpty()) "国と地域" else "ほかの国と地域", others)
        item("fallback") { SettingsSectionHeader("データのない国") }
        item("fallback-toggle") {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Public,
                    title = "データのない国は OpenStreetMap で調べる",
                    subtitle = "施設データを用意していない国では、滞在した場所の座標を送って調べます。オフなら住所で表示します",
                    checked = osmFallback,
                    onCheckedChange = { if (it) consent = true else viewModel.setOsmFallback(false) }
                )
            }
        }
        item("manual") { SettingsSectionHeader("自分で作ったデータ") }
        item("manual-import") {
            SettingsCard {
                val info = manual
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = "ファイルから取り込む",
                    subtitle = when {
                        importing -> "取り込んでいます…"
                        info == null -> "Foursquare の Places Portal から取得したデータを、リポジトリの tools/fsq の手順で" +
                                "端末用ファイル（SQLite）にしたものを使えます"
                        else -> "${info.release?.let { "$it 版・" } ?: ""}${info.rowCount}件・ダウンロードしたデータより優先（タップで入れ替え）"
                    },
                    onClick = { if (!importing) importLauncher.launch(arrayOf("*/*")) },
                    showChevron = false
                )
                if (info != null) {
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.DeleteSweep,
                        title = "取り込んだデータを消す",
                        subtitle = "取り込んだデータをこの端末から消します（付いている施設名は残ります）",
                        onClick = { viewModel.deleteImported() },
                        showChevron = false
                    )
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
    ListItem(
        headlineContent = { Text(RegionTexts.name(pack)) },
        supportingContent = {
            Column {
                Text("${RegionTexts.size(pack.size)}・${pack.release} 版")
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
                    status.outdated -> Text("新しい版があります")
                    installed -> Text("ダウンロード済み")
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
                        if (download.step == Step.NEEDS_CONFIRMATION) TextButton(onClick = onConfirm) { Text("続ける") }
                        if (download.step != Step.INSTALLING) TextButton(onClick = onCancel) { Text("やめる") }
                    }
                    else -> {
                        if (!installed || status.outdated) TextButton(onClick = onDownload) { Text(if (installed) "更新" else "ダウンロード") }
                        if (installed) TextButton(onClick = onRemove) { Text("削除") }
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent)
    )
}

private fun downloadText(step: Step, fraction: Float?): String = when (step) {
    Step.WAITING -> "始まるのを待っています（Wi-Fi につながると始まります）"
    Step.NEEDS_CONFIRMATION -> "モバイル回線で受け取るか、確認が必要です"
    Step.RECEIVING -> "ダウンロード中" + (fraction?.let { " ${(it * 100).toInt()}%" } ?: "")
    Step.INSTALLING -> "データを確かめています"
}
