package com.harugon.trode.ui.screens

import com.harugon.trode.ui.components.SingleLinePlaceholder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import kotlinx.serialization.json.Json
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PlacePick
import com.harugon.trode.timeline.OpenPlacesApi
import com.harugon.trode.timeline.OpenPlacesCategory
import com.harugon.trode.timeline.OpenPlacesError
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.NearbyPoiQuery
import com.harugon.trode.ui.NearbyPoiState
import com.harugon.trode.ui.OpenPlacesSearch
import com.harugon.trode.ui.OpenPlacesState
import com.harugon.trode.ui.TimelineItem
import kotlin.math.roundToInt

private val pickSaver = Saver<PlacePick?, List<String>>(
    save = { pick -> pick?.let { listOf(it.name, Json.encodeToString(ExternalPlaceRef.serializer(), it.ref)) } },
    restore = { PlacePick(it[0], Json.decodeFromString(ExternalPlaceRef.serializer(), it[1])) }
)

private val querySaver = Saver<NearbyPoiQuery, List<String>>(
    save = { listOf(it.source.name, it.radiusM.toString()) },
    restore = { NearbyPoiQuery(PoiSource.valueOf(it[0]), it[1].toInt()) }
)

// 場所の編集ダイアログ（名前・種別・近くの施設から選ぶ）

/**
 * 場所の名前・種別を編集するダイアログ
 *
 * 名前を検索の候補から選んだときは、その施設の出どころ（検索先と ID）も一緒に保存する。
 * 選んだ後に名前を書き換えた・空にしたときは自由入力として扱い、出どころは保存しない（onSave の external が null）。
 *
 * 自動取得の施設名が合っていないときは「使わない」にできる（onSave の autoPoiDismissed）。
 * 施設名と画像を消して住所で表示し、その場所は以後自動で調べない。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaceEditDialog(
    item: TimelineItem,
    nearbyPoi: NearbyPoiState,
    searchOnOpen: Boolean,
    onSearchNearby: (NearbyPoiQuery) -> Unit,
    onDismiss: () -> Unit,
    onSave: (name: String?, category: String, external: ExternalPlaceRef?, autoPoiDismissed: Boolean) -> Unit,
    showNearby: Boolean = true,
    openPlaces: OpenPlacesState? = null,
    onOpenOpenPlaces: () -> Unit = {},
    onSearchOpenPlaces: (category: String) -> Unit = {},
    defaultNearbyQuery: NearbyPoiQuery = NearbyPoiQuery(PoiSource.DEFAULT, PlacePoiNamer.NEARBY_RADII_M.first())
) {
    // 表示名が種別ラベル（自宅/職場）や住所の場合は、ユーザー命名ではないので空欄から始める
    val initialName = item.placeName?.takeIf {
        item.isPlaceNamed &&
                it != PlaceEntity.categoryLabel(item.placeCategory ?: "") &&
                it != item.addressShort
    }
    var name by rememberSaveable(item.placeId) { mutableStateOf(initialName ?: "") }
    var category by rememberSaveable(item.placeId) {
        mutableStateOf(item.placeUserCategory ?: PlaceEntity.CATEGORY_NONE)
    }
    // 候補から選んだ施設（前に選んで保存した名前なら、その出どころから始める）
    var picked by rememberSaveable(item.placeId, stateSaver = pickSaver) {
        mutableStateOf(initialName?.let { n -> item.placeExternal?.let { PlacePick(n, it) } })
    }
    // 名前の欄が選んだときのままなら、その施設として保存する
    val selected = picked?.takeIf { it.refFor(name) != null }
    var autoPoiDismissed by rememberSaveable(item.placeId) { mutableStateOf(item.isAutoPoiDismissed) }
    // 「近くの施設」で選んでいる検索先と半径（この画面だけの切り替え。自動取得の設定は変えない）
    var nearbyQuery by rememberSaveable(item.placeId, stateSaver = querySaver) { mutableStateOf(defaultNearbyQuery) }

    // 自動で付いた名前（施設名など）は、空欄のときのヒントとして見せる
    val autoName = item.placeName?.takeIf {
        !item.isPlaceNamed &&
                it != PlaceEntity.categoryLabel(item.placeCategory ?: "") &&
                it != item.addressShort
    }

    // 自動取得で施設名が付いた場所（すでに位置を送った場所）だけ、開いたときに近くの施設を探す。
    // 自宅やその候補は位置を送らないよう、ボタンを押すまで探さない
    LaunchedEffect(item.placeId) {
        if (showNearby && searchOnOpen && item.hasPoiName && item.placeCategory != PlaceEntity.CATEGORY_HOME) onSearchNearby(nearbyQuery)
    }

    val categories = listOf(
        PlaceEntity.CATEGORY_NONE to "自動",
        PlaceEntity.CATEGORY_HOME to "自宅",
        PlaceEntity.CATEGORY_WORK to "職場",
        PlaceEntity.CATEGORY_OTHER to "その他"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(placeIcon(item.placeCategory), contentDescription = null) },
        title = { Text("この場所を編集") },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                item.address?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名前") },
                    placeholder = { SingleLinePlaceholder(autoName.takeUnless { autoPoiDismissed } ?: "例: 駅前のカフェ") },
                    supportingText = selected?.let { pick ->
                        { Text("${externalSourceLabel(pick.ref.source)}の施設として保存します。書き換えると自由入力になります") }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                // 自動取得の施設名がある（または使わないにした）場所だけ出す
                if (item.autoPoiName != null || item.isAutoPoiDismissed) {
                    AutoPoiDismissRow(
                        autoPoiName = item.autoPoiName,
                        dismissed = autoPoiDismissed,
                        onChange = { autoPoiDismissed = it }
                    )
                }
                if (showNearby) {
                    val state = nearbyPoi.takeIf { it.placeIdOrNull() == item.placeId } ?: NearbyPoiState.Idle
                    NearbyPoiSection(
                        state = state,
                        query = nearbyQuery,
                        selected = selected,
                        onQueryChange = {
                            nearbyQuery = it
                            // 探し始めた後なら、切り替えたらすぐ探し直す（探す前は、ボタンを押すまで位置を送らない）
                            if (state != NearbyPoiState.Idle) onSearchNearby(it)
                        },
                        onSearch = { onSearchNearby(nearbyQuery) },
                        onPick = {
                            name = it.name
                            picked = it
                        }
                    )
                }
                // Open Places API での手動検索（APIキーがあるときだけ。押すまで位置は送らない）
                if (openPlaces != null) {
                    OpenPlacesSection(
                        state = openPlaces.takeIf { it.placeId == item.placeId } ?: OpenPlacesState(),
                        selected = selected,
                        onOpen = onOpenOpenPlaces,
                        onSearch = onSearchOpenPlaces,
                        onPick = {
                            name = it.name
                            picked = it
                        }
                    )
                }
                Text(
                    text = "種別",
                    style = MaterialTheme.typography.labelMedium
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { (value, label) ->
                        FilterChip(
                            selected = category == value,
                            onClick = { category = value },
                            label = { Text(label) }
                        )
                    }
                }
                Text(
                    text = "「自動」にすると、滞在履歴から自宅・職場を推定します",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name.ifBlank { null }, category, selected?.ref, autoPoiDismissed) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

/**
 * 編集ダイアログの「近くの施設」: 検索先（FSQ OS Places / OpenPOI API / OpenStreetMap / Wikipedia）と半径を選び、その候補から名前を選ぶ
 *
 * 検索先は設定の自動取得の検索先から始め、この画面の中で切り替えられる（設定は変えない）。
 *
 * @param query いま選んでいる検索先と半径
 * @param selected いま名前の欄に入っている、候補から選んだ施設（自由入力なら null）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NearbyPoiSection(
    state: NearbyPoiState,
    query: NearbyPoiQuery,
    selected: PlacePick?,
    onQueryChange: (NearbyPoiQuery) -> Unit,
    onSearch: () -> Unit,
    onPick: (PlacePick) -> Unit
) {
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = "近くの施設から選ぶ", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PoiSource.entries.forEach { source ->
                FilterChip(
                    selected = query.source == source,
                    onClick = { if (query.source != source) onQueryChange(query.copy(source = source)) },
                    label = { Text(source.shortLabel) }
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlacePoiNamer.NEARBY_RADII_M.forEach { radius ->
                FilterChip(
                    selected = query.radiusM == radius,
                    onClick = { if (query.radiusM != radius) onQueryChange(query.copy(radiusM = radius)) },
                    label = { Text(radiusLabel(radius)) }
                )
            }
        }
        when (state) {
            NearbyPoiState.Idle -> OutlinedButton(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("近くの施設を探す")
            }
            is NearbyPoiState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "${state.query.source.label}で${radiusLabel(state.query.radiusM)}以内を探しています…",
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            }
            is NearbyPoiState.Loaded -> if (state.candidates.isEmpty()) {
                Text(
                    text = "${radiusLabel(state.query.radiusM)}以内に登録された施設が見つかりませんでした。" +
                            "検索先や範囲を変えるか、名前を入力してください",
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            } else {
                // 候補が多いときは、この中だけをスクロールする（ダイアログ全体の高さを抑える）
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    items(state.candidates, key = { "${it.name}/${it.externalId}" }) { candidate ->
                        val pick = PlacePick(candidate.name, candidate.externalRef(state.source))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(pick) }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selected == pick, onClick = { onPick(pick) })
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = poiDetail(candidate),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = dimmed
                                )
                            }
                        }
                    }
                }
                if (state.source == PoiSource.WIKIPEDIA) {
                    Text(
                        text = "記事の座標は施設の代表点で、入口とは限りません（距離は目安）",
                        style = MaterialTheme.typography.labelSmall,
                        color = dimmed
                    )
                }
            }
            is NearbyPoiState.Busy -> RetryRow(
                "${state.query.source.label}が混雑しています。しばらくしてから試すか、ほかの検索先に切り替えてください",
                onSearch
            )
            is NearbyPoiState.Failed -> RetryRow(
                if (state.query.source == PoiSource.FSQ_OS_PLACES) {
                    "${state.query.source.label}のデータを読めませんでした。設定 → 場所と移動 で取り込むか、ほかの検索先に切り替えてください"
                } else {
                    "${state.query.source.label}から施設を取得できませんでした。通信状況を確認するか、ほかの検索先に切り替えてください"
                },
                onSearch
            )
        }
        // 候補を表示したときは、その検索先の出典をリンク付きで添える
        if (state is NearbyPoiState.Loaded && state.candidates.isNotEmpty()) {
            val uriHandler = LocalUriHandler.current
            Text(
                text = "施設データ ${state.source.credit}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.clickable { uriHandler.openUri(state.source.creditUrl) }
            )
        }
    }
}

/** 例: 300m・1km */
private fun radiusLabel(radiusM: Int): String =
    if (radiusM >= 1_000 && radiusM % 1_000 == 0) "${radiusM / 1_000}km" else "${radiusM}m"

/**
 * 編集ダイアログの「Open Placesで検索」: 大カテゴリを選んで、滞在場所の中心から100m以内の施設を近い順に出す
 *
 * 候補から選ぶと名前の欄に入る（確定は「保存」。施設の place_id も一緒に保存する）。
 * 見つからなくても名前の欄に自由に入力できる。
 *
 * @param selected いま名前の欄に入っている、候補から選んだ施設（自由入力なら null）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenPlacesSection(
    state: OpenPlacesState,
    selected: PlacePick?,
    onOpen: () -> Unit,
    onSearch: (category: String) -> Unit,
    onPick: (PlacePick) -> Unit
) {
    val dimmed = MaterialTheme.colorScheme.onSurfaceVariant
    var expanded by remember { mutableStateOf(state.placeId != null) }
    var menuOpen by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf<OpenPlacesCategory?>(null) }
    val loading = state.search is OpenPlacesSearch.Loading

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!expanded) {
            OutlinedButton(
                onClick = {
                    expanded = true
                    onOpen()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Open Placesで検索")
            }
            return@Column
        }

        Text(text = "Open Placesで検索（100m以内）", style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ExposedDropdownMenuBox(
                expanded = menuOpen,
                onExpandedChange = { menuOpen = it && state.categories.isNotEmpty() },
                modifier = Modifier.weight(1f)
            ) {
                OutlinedTextField(
                    value = category?.label ?: "",
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text("カテゴリ") },
                    placeholder = { SingleLinePlaceholder(if (state.categories.isEmpty()) "読み込み中…" else "選んでください") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) },
                    modifier = Modifier
                        .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    state.categories.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                category = option
                                menuOpen = false
                            }
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Button(
                onClick = { category?.let { onSearch(it.slug) } },
                enabled = category != null && !loading
            ) { Text("検索") }
        }

        when (val search = state.search) {
            OpenPlacesSearch.Idle -> Unit
            is OpenPlacesSearch.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text("探しています…", style = MaterialTheme.typography.bodySmall, color = dimmed)
            }
            is OpenPlacesSearch.Loaded -> if (search.places.isEmpty()) {
                Text(
                    text = "100m以内に見つかりませんでした。別のカテゴリを選ぶか、名前を入力してください",
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            } else {
                search.places.forEach { place ->
                    val pick = PlacePick(place.name, place.externalRef())
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(pick) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected == pick, onClick = { onPick(pick) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = place.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${place.categoryLabel} ・ ${place.distanceM.roundToInt()}m",
                                style = MaterialTheme.typography.labelSmall,
                                color = dimmed
                            )
                        }
                    }
                }
                val uriHandler = LocalUriHandler.current
                Text(
                    text = "施設データ ${OpenPlacesApi.CREDIT}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.clickable { uriHandler.openUri(OpenPlacesApi.CREDIT_URL) }
                )
            }
            is OpenPlacesSearch.Failed -> when (search.error) {
                OpenPlacesError.AUTH -> Text(
                    text = "Open Places API の認証に失敗しました。APIキーを確認してください",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OpenPlacesError.LIMIT -> Text(
                    text = "Open Places API の利用制限に達しました。しばらくしてからお試しください",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OpenPlacesError.NETWORK -> RetryRow("施設を取得できませんでした。通信状況を確認してください") {
                    onSearch(search.category)
                }
            }
        }
    }
}

/**
 * 編集ダイアログの「自動取得の施設名を使わない」
 *
 * @param autoPoiName いま付いている自動取得の施設名（使わないにした後は null）
 */
@Composable
private fun AutoPoiDismissRow(autoPoiName: String?, dismissed: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChange(!dismissed) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = dismissed, onCheckedChange = onChange)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = "自動取得の施設名を使わない", style = MaterialTheme.typography.bodyMedium)
            Text(
                text = when {
                    autoPoiName != null -> "「$autoPoiName」を消して住所で表示し、この場所は自動で調べません"
                    dismissed -> "住所で表示しています。外すと、名前がないときに施設名を自動で調べ直します"
                    else -> "名前がないときに施設名を自動で調べ直します"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun RetryRow(message: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry) { Text("再試行") }
    }
}

/** 名前を選んだ施設の検索先の表示名 */
private fun externalSourceLabel(source: String): String = when (source) {
    ExternalPlaceRef.SOURCE_OPEN_PLACES -> "Open Places"
    ExternalPlaceRef.SOURCE_OPEN_STREET_MAP -> PoiSource.OPEN_STREET_MAP.label
    ExternalPlaceRef.SOURCE_OPEN_POI -> PoiSource.OPEN_POI.label
    ExternalPlaceRef.SOURCE_WIKIPEDIA -> PoiSource.WIKIPEDIA.label
    ExternalPlaceRef.SOURCE_FSQ -> PoiSource.FSQ_OS_PLACES.label
    else -> "検索"
}

/** 例: カフェ ・ 30m（建物・敷地は距離が目安にならないので種類だけ） */
private fun poiDetail(candidate: PoiCandidate): String {
    val label = PoiSource.typeLabel(candidate.type)
    return if (candidate.isArea) label else "$label ・ ${candidate.distanceM.roundToInt()}m"
}

private fun NearbyPoiState.placeIdOrNull(): Long? = when (this) {
    NearbyPoiState.Idle -> null
    is NearbyPoiState.Loading -> placeId
    is NearbyPoiState.Loaded -> placeId
    is NearbyPoiState.Busy -> placeId
    is NearbyPoiState.Failed -> placeId
}
