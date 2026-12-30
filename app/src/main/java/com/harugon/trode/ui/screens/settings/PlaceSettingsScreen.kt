package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.FsqDataInfo
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocationConsentDialog

/**
 * 設定 → 場所と移動（自宅・職場・施設名の自動取得と検索先）
 */
@Composable
internal fun PlaceSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?,
    section: SettingsSection? = null
) {
    val homeWork by viewModel.homeWork.collectAsStateWithLifecycle()
    val placeCandidates by viewModel.placeCandidates.collectAsStateWithLifecycle()
    val isLocating by viewModel.isLocating.collectAsStateWithLifecycle()
    val poiLookupEnabled by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
    val routeLookupEnabled by viewModel.routeLookupEnabled.collectAsStateWithLifecycle()
    val poiSource by viewModel.poiSource.collectAsStateWithLifecycle()
    val osmFallback by viewModel.osmFallback.collectAsStateWithLifecycle()
    val fsqData by viewModel.fsqData.collectAsStateWithLifecycle()
    val isImportingFsq by viewModel.isImportingFsq.collectAsStateWithLifecycle()
    // SQLite の MIME は端末やアプリによってまちまちなので、種類で絞らない
    val fsqLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFsqData(uri)
    }

    var showRouteDetails by rememberSaveable { mutableStateOf(section == SettingsSection.TRIP) }
    var showPoiSourceDialog by remember { mutableStateOf(false) }
    var showRouteConsent by remember { mutableStateOf(false) }
    if (showRouteConsent) {
        RouteLookupConsentDialog(
            onConfirm = {
                viewModel.setRouteLookupEnabled(true)
                showRouteConsent = false
            },
            onDismiss = { showRouteConsent = false }
        )
    }
    // 座標を外へ送る検索先は、送る内容を説明してから使う
    var consentFor by rememberSaveable { mutableStateOf<PoiSource?>(null) }
    consentFor?.let { source ->
        LocationConsentDialog(
            source.label, automatic = true,
            onConfirm = {
                viewModel.setPoiSource(source)
                consentFor = null
            },
            onDismiss = { consentFor = null }
        )
    }
    var showFallbackConsent by rememberSaveable { mutableStateOf(false) }
    if (showFallbackConsent) {
        LocationConsentDialog(
            PoiSource.OPEN_STREET_MAP.label, automatic = true,
            onConfirm = {
                viewModel.setOsmFallback(true)
                showFallbackConsent = false
            },
            onDismiss = { showFallbackConsent = false }
        )
    }
    if (showPoiSourceDialog) {
        OptionPickerDialog(
            title = "施設名の検索先",
            description = PoiSource.AUTO_LOOKUP.joinToString("\n") { "${it.label}: ${it.description}" } +
                    "\n\n切り替えると、施設が見つからなかった場所を新しい検索先で調べ直します。" +
                    "すでに付いている施設名はそのまま残ります（編集画面で選び直せます）。" +
                    (if (fsqData == null) "\n\nFSQ OS Places は下の「FSQ OS Places のデータ」で取り込んでから使います。" else "") +
                    "\n\n編集画面では、${PoiSource.WIKIPEDIA.label}（ランドマーク）も含めて、その場で検索先を切り替えられます。",
            options = PoiSource.AUTO_LOOKUP.map { it to it.label + if (it == PoiSource.DEFAULT) "（標準）" else "" },
            selected = poiSource,
            onSelect = {
                if (viewModel.isPoiSourceAllowed(it)) viewModel.setPoiSource(it) else consentFor = it
                showPoiSourceDialog = false
            },
            onDismiss = { showPoiSourceDialog = false }
        )
    }

    // 自宅・職場の選択ダイアログ（表示中の種別、null なら非表示）
    var pickingCategory by remember { mutableStateOf<String?>(null) }
    pickingCategory?.let { category ->
        val isHome = category == PlaceEntity.CATEGORY_HOME
        HomeWorkPickerDialog(
            label = if (isHome) "自宅" else "職場",
            current = if (isHome) homeWork.home else homeWork.work,
            isManual = if (isHome) homeWork.homeIsManual else homeWork.workIsManual,
            candidates = placeCandidates,
            isLocating = isLocating,
            onPick = { placeId ->
                viewModel.setPlaceCategory(placeId, category)
                pickingCategory = null
            },
            onUseCurrentLocation = {
                viewModel.setCategoryAtCurrentLocation(category, if (isHome) "自宅" else "職場")
                pickingCategory = null
            },
            onClearManual = {
                viewModel.clearManualCategory(category)
                pickingCategory = null
            },
            onDismiss = { pickingCategory = null }
        )
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    val start = when (section) {
        SettingsSection.POI -> 2
        SettingsSection.TRIP -> 4
        else -> 0
    }
    SettingsScaffold(SettingsCategory.PLACES.title, onBack, snackbarHostState, rememberLazyListState(start)) {
        item { SettingsSectionHeader("自宅・職場") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Home,
                    title = "自宅",
                    subtitle = homeWorkSubtitle(homeWork.home, homeWork.homeIsManual),
                    onClick = { pickingCategory = PlaceEntity.CATEGORY_HOME },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Work,
                    title = "職場",
                    subtitle = homeWorkSubtitle(homeWork.work, homeWork.workIsManual),
                    onClick = { pickingCategory = PlaceEntity.CATEGORY_WORK },
                    showChevron = false
                )
            }
        }
        item { SettingsSectionHeader("施設名") }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Storefront,
                    title = "施設名を自動で取得",
                    subtitle = "滞在した場所の近くの店や駅の名前を ${poiSource.label} から調べて表示します。どこか決めきれないときは住所にします" +
                            if (poiSource == PoiSource.FSQ_OS_PLACES) "（端末の中で探し、位置は送信しません）" else "（自宅や夜に過ごした場所の位置は送信しません）",
                    checked = poiLookupEnabled,
                    onCheckedChange = { viewModel.setPoiLookupEnabled(it) }
                )
                if (poiLookupEnabled || section == SettingsSection.POI) {
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.TravelExplore,
                        title = "施設名の検索先",
                        subtitle = "${poiSource.label}（${poiSource.description}）" +
                                if (poiSource == PoiSource.FSQ_OS_PLACES && fsqData == null) "。データを取り込むまで施設名は付きません" else "",
                        onClick = { showPoiSourceDialog = true },
                        showChevron = false
                    )
                    if (poiSource == PoiSource.FSQ_OS_PLACES) {
                        SettingsDivider()
                        SettingsToggleItem(
                            icon = Icons.Default.Public,
                            title = "データのない国は OpenStreetMap で調べる",
                            subtitle = "施設データを用意していない国では、滞在した場所の座標を送って調べます。オフなら住所で表示します",
                            checked = osmFallback,
                            onCheckedChange = { if (it) showFallbackConsent = true else viewModel.setOsmFallback(false) }
                        )
                    }
                } else {
                    TextButton(onClick = { showPoiSourceDialog = true }) { Text("検索先を変更") }
                }
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Storefront,
                    title = "${PoiSource.FSQ_OS_PLACES.label} のデータ",
                    subtitle = fsqDataSubtitle(fsqData, isImportingFsq),
                    onClick = { if (!isImportingFsq) fsqLauncher.launch(arrayOf("*/*")) },
                    showChevron = false
                )
                if (fsqData?.bundled == false) {
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.DeleteSweep,
                        title = "${PoiSource.FSQ_OS_PLACES.label} のデータを消す",
                        subtitle = "取り込んだデータをこの端末から消します（付いている施設名は残ります）",
                        onClick = { viewModel.deleteFsqData() },
                        showChevron = false
                    )
                }
            }
        }
        item { SettingsSectionHeader("移動") }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Train,
                    title = "電車・車の自動判別（試験中）",
                    subtitle = "出発地と目的地の近くを除いた経路を OpenStreetMap に送信します",
                    checked = routeLookupEnabled,
                    // オンにするときは、外へ送る内容を説明してから
                    onCheckedChange = { if (it) showRouteConsent = true else viewModel.setRouteLookupEnabled(false) }
                )
                TextButton(onClick = { showRouteDetails = !showRouteDetails }) {
                    Text(if (showRouteDetails) "説明を閉じる" else "詳しく見る")
                }
                if (showRouteDetails) {
                    SettingsFootnote(
                        "線路や道路と経路を照合し、移動手段と路線・道路の名前を表示します。電車の移動は、地図の経路を線路に沿って描きます" +
                            "（線路に沿わせる計算は端末の中で行います）。\n\n" +
                            "同じ場所から同じ場所への移動は、手で直した結果や前に調べた結果から推定し、「同じ区間の移動から推定」と表示します" +
                            "（端末の中で行います）。最近の結果がそろっている区間は、地図への問い合わせを省きます。その移動の路線・道路の名前は出ませんが、" +
                            "移動手段を直す画面の「調べ直す」で調べられます。オフにすると調べた結果と推定も非表示になります。"
                    )
                }
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = "調べた結果を消す",
                    subtitle = "移動の記録を残し、判別結果だけを消します",
                    onClick = { viewModel.clearTripRoutes() },
                    showChevron = false
                )
            }
        }
    }
}

/**
 * FSQ OS Places のデータの説明文
 */
private fun fsqDataSubtitle(info: FsqDataInfo?, isImporting: Boolean): String = when {
    isImporting -> "取り込んでいます…"
    info == null -> "取り込んでいません。Foursquare の Places Portal から取得したデータを、" +
            "リポジトリの tools/fsq の手順で端末用ファイル（fsq_places_jp.sqlite）にしてから選んでください"
    info.bundled -> "アプリに同梱・${info.release} 版・${info.rowCount}件（タップで別のデータを取り込み）"
    else -> "${info.release?.let { "$it 版・" } ?: ""}${info.rowCount}件（タップで入れ替え）"
}

/**
 * 自宅・職場の設定状態の説明文
 */
private fun homeWorkSubtitle(place: PlaceEntity?, isManual: Boolean): String {
    if (place == null) return "未設定（滞在履歴から自動で推定します）"
    val where = place.name ?: place.poiName ?: place.addressShort ?: place.address ?: "住所を取得中"
    return if (isManual) "$where（手動設定）" else "$where（自動推定）"
}

/**
 * 自宅・職場を選ぶダイアログ
 *
 * - 現在地をそのまま設定
 * - よく行く場所（直近90日）から選択
 * - 手動設定を解除して自動推定に戻す
 */
@Composable
fun HomeWorkPickerDialog(
    label: String,
    current: PlaceEntity?,
    isManual: Boolean,
    candidates: List<FrequentPlace>,
    isLocating: Boolean,
    onPick: (Long) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onClearManual: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (label == "自宅") Icons.Default.Home else Icons.Default.Work,
                contentDescription = null
            )
        },
        title = { Text("${label}を設定") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onUseCurrentLocation,
                    enabled = !isLocating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLocating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("現在地を${label}にする")
                }

                Text(
                    text = "よく行く場所から選ぶ",
                    style = MaterialTheme.typography.labelMedium
                )

                if (candidates.isEmpty()) {
                    Text(
                        text = "まだ滞在の記録がありません。現在地から設定するか、記録が貯まってから選んでください",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp).selectableGroup()) {
                        items(candidates, key = { it.place.placeId }) { candidate ->
                            val place = candidate.place
                            val selected = current?.placeId == place.placeId
                            val detail = listOfNotNull(
                                place.addressShort?.takeIf { it != place.displayName },
                                "${candidate.stats.visitCount}回",
                                formatHours(candidate.stats.totalDurationMs)
                            ).joinToString(" ・ ")
                            ListItem(
                                modifier = Modifier.selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onPick(place.placeId) }
                                ),
                                headlineContent = {
                                    Text(place.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                leadingContent = { RadioButton(selected = selected, onClick = null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("閉じる") }
        },
        dismissButton = if (isManual) {
            {
                TextButton(onClick = onClearManual) { Text("自動推定に戻す") }
            }
        } else null
    )
}

private fun formatHours(durationMs: Long): String {
    val minutes = durationMs / 60_000
    return if (minutes < 60) "${minutes}分" else "${minutes / 60}時間"
}

/**
 * 「電車・車の自動判別」をオンにする前に、外へ送る内容を説明する
 */
@Composable
private fun RouteLookupConsentDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Train, contentDescription = null) },
        title = { Text("経路を外部に送ります") },
        text = {
            Text(
                text = "画面で開いた日の「車/電車」の移動について、経路から約150mおきに選んだ点（最大100点）を、" +
                        "OpenStreetMap の公開 Overpass サーバーに送ります。どのサーバーに送るかは、混み具合などに合わせて" +
                        "アプリが選びます（運営する団体はプライバシーの説明に載せています）。\n\n" +
                        "・移動の始まりと終わりから400m以内の点は送りません\n" +
                        "・時刻や端末を識別する情報は送りません\n" +
                        "・送った点は、あとから取り消せません。通勤のように同じ経路を何度も送ると、" +
                        "送り先で経路を推測される可能性があります\n\n" +
                        "決めきれない移動は「車/電車」のままにします。オフにすれば、それ以降は送りません。",
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("オンにする") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } }
    )
}
