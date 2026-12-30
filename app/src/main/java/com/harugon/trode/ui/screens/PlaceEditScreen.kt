package com.harugon.trode.ui.screens

import com.harugon.trode.ui.components.SingleLinePlaceholder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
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
import com.harugon.trode.ui.components.LocationConsentDialog
import com.harugon.trode.ui.NearbyPoiState
import com.harugon.trode.ui.OpenPlacesSearch
import com.harugon.trode.ui.OpenPlacesState
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitSave
import kotlin.math.roundToInt

private val pickSaver = Saver<PlacePick?, List<String>>(
    save = { pick -> pick?.let { listOf(it.name, Json.encodeToString(ExternalPlaceRef.serializer(), it.ref)) } },
    restore = { PlacePick(it[0], Json.decodeFromString(ExternalPlaceRef.serializer(), it[1])) }
)

private val querySaver = Saver<NearbyPoiQuery, List<String>>(
    save = { listOf(it.source.name, it.radiusM.toString()) },
    restore = { NearbyPoiQuery(PoiSource.valueOf(it[0]), it[1].toInt()) }
)

// 場所の名前・種別の編集（同じ場所への訪問すべてに反映する）

private val categories = listOf(
    PlaceEntity.CATEGORY_NONE to "自動",
    PlaceEntity.CATEGORY_HOME to "自宅",
    PlaceEntity.CATEGORY_WORK to "職場",
    PlaceEntity.CATEGORY_OTHER to "その他"
)

/**
 * 場所の名前・種別を編集
 *
 * 名前を検索の候補から選んだときは、その施設の出どころ（検索先と ID）も一緒に保存する。
 * 選んだ後に名前を書き換えた・空にしたときは自由入力として扱い、出どころは保存しない（onSave の external が null）。
 *
 * 自動取得の施設名が合っていないときは「使わない」にできる（onSave の autoPoiDismissed）。
 * 施設名と画像を消して住所で表示し、その場所は以後自動で調べない。
 *
 * @param searchOnOpen 「施設から名前を選ぶ」を開いたら、すぐ近くの施設を探してよいか（自動取得の設定。前に位置を送った場所だけ）
 * @param onAssignPlace この滞在だけ場所が違うときに、「滞在先を変更」へ移る
 * @param onAllowNearby 座標を外へ送る検索先を初めて使うときに、説明を読んで同意した
 * @param openPlacesAllowed Open Places へ座標を送ることに、もう同意しているか
 */
@Composable
internal fun PlaceEditScreen(
    item: TimelineItem,
    nearbyPoi: NearbyPoiState,
    searchOnOpen: Boolean,
    onSearchNearby: (NearbyPoiQuery) -> Unit,
    onClose: () -> Unit,
    onSave: (name: String?, category: String, external: ExternalPlaceRef?, autoPoiDismissed: Boolean) -> Unit,
    onAssignPlace: () -> Unit,
    openPlaces: OpenPlacesState? = null,
    onOpenOpenPlaces: () -> Unit = {},
    onSearchOpenPlaces: (category: String) -> Unit = {},
    defaultNearbyQuery: NearbyPoiQuery = NearbyPoiQuery(PoiSource.DEFAULT, PlacePoiNamer.NEARBY_RADII_M.first()),
    save: VisitSave = VisitSave.Idle,
    nested: Boolean = false,
    onAllowNearby: (NearbyPoiQuery) -> Unit = {},
    onDeclineNearby: () -> Unit = {},
    openPlacesAllowed: Boolean = true,
    onAllowOpenPlaces: () -> Unit = {}
) {
    // 表示名が種別ラベル（自宅/職場）や住所の場合は、ユーザー命名ではないので空欄から始める
    val initialName = item.placeName?.takeIf {
        item.isPlaceNamed &&
                it != PlaceEntity.categoryLabel(item.placeCategory ?: "") &&
                it != item.addressShort
    }
    val initialCategory = item.placeUserCategory ?: PlaceEntity.CATEGORY_NONE
    val initialPick = initialName?.let { n -> item.placeExternal?.let { PlacePick(n, it) } }
    var name by rememberSaveable(item.placeId) { mutableStateOf(initialName ?: "") }
    var category by rememberSaveable(item.placeId) { mutableStateOf(initialCategory) }
    // 候補から選んだ施設（前に選んで保存した名前なら、その出どころから始める）
    var picked by rememberSaveable(item.placeId, stateSaver = pickSaver) { mutableStateOf(initialPick) }
    // 名前の欄が選んだときのままなら、その施設として保存する
    val selected = picked?.takeIf { it.refFor(name) != null }
    var autoPoiDismissed by rememberSaveable(item.placeId) { mutableStateOf(item.isAutoPoiDismissed) }
    // 「近くの施設」で選んでいる検索先と半径（この画面だけの切り替え。自動取得の設定は変えない）
    var nearbyQuery by rememberSaveable(item.placeId, defaultNearbyQuery, stateSaver = querySaver) { mutableStateOf(defaultNearbyQuery) }
    var searching by rememberSaveable(item.placeId) { mutableStateOf(false) }

    // 自動で付いた名前（施設名など）は、空欄のときのヒントとして見せる
    val autoName = item.placeName?.takeIf {
        !item.isPlaceNamed &&
                it != PlaceEntity.categoryLabel(item.placeCategory ?: "") &&
                it != item.addressShort
    }
    val nearby = nearbyPoi.takeIf { it.placeIdOrNull() == item.placeId } ?: NearbyPoiState.Idle
    if (nearby is NearbyPoiState.NeedsConsent) {
        LocationConsentDialog(nearby.query.source.label, automatic = false, onConfirm = { onAllowNearby(nearby.query) }, onDismiss = onDeclineNearby)
    }
    // Open Places で探そうとしているカテゴリ（座標を送ることに同意したら探す）
    var openPlacesAsk by remember { mutableStateOf<String?>(null) }
    openPlacesAsk?.let { category ->
        LocationConsentDialog(
            OPEN_PLACES_LABEL, automatic = false,
            onConfirm = {
                openPlacesAsk = null
                onAllowOpenPlaces()
                onSearchOpenPlaces(category)
            },
            onDismiss = { openPlacesAsk = null }
        )
    }
    // 自動取得で施設名が付いた場所（すでに位置を送った場所）だけ、開いたときに近くの施設を探す。
    // 自宅やその候補は位置を送らないよう、ボタンを押すまで探さない
    val searchAtOnce = searchOnOpen && item.hasPoiName && item.placeCategory != PlaceEntity.CATEGORY_HOME
    val changed = name.trim() != initialName.orEmpty() || category != initialCategory ||
            autoPoiDismissed != item.isAutoPoiDismissed || selected?.ref != initialPick?.ref
    fun pick(choice: PlacePick) {
        name = choice.name
        picked = choice
    }

    EditorScaffold(
        title = "場所の名前・種別", subtitle = "同じ場所への訪問すべてに反映します", onClose = onClose, nested = nested, changed = changed, save = save,
        action = EditorAction(if (changed) "すべての訪問に反映" else "変更はありません", enabled = changed) {
            onSave(name.ifBlank { null }, category, selected?.ref, autoPoiDismissed)
        }
    ) {
        item(key = "place") {
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
                leadingContent = { Icon(placeIcon(item.placeCategory), contentDescription = null, tint = activityStyle(item).contentColor()) },
                overlineContent = { Text(nameOrigin(item, initialName)) },
                supportingContent = item.address?.let { { Text(it) } }
            ) { Text(detailTitle(item)) }
        }
        item(key = "name") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("名前") },
                placeholder = { SingleLinePlaceholder(autoName.takeUnless { autoPoiDismissed } ?: "例: 駅前のカフェ") },
                supportingText = {
                    Text(
                        selected?.let { "${externalSourceLabel(it.ref.source)}の施設として保存します。書き換えると自由入力になります" }
                            ?: "空欄にすると、施設名か住所で表示します"
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
            )
        }
        editorSection("種別", "「自動」にすると、滞在の履歴から自宅と職場を推定します")
        item(key = "category") {
            ChoiceButtons(categories.map { it.second }, categories.indexOfFirst { it.first == category }, { category = categories[it].first })
        }
        editorSection("施設から名前を選ぶ")
        if (!searching) item(key = "search") {
            EditorItem(
                0, 1, Icons.Default.Search, "近くの施設を検索",
                if (searchAtOnce) "${nearbyQuery.source.label}で探します" else "施設名を検索して選べます",
                onClick = {
                    searching = true
                    if (searchAtOnce && nearby == NearbyPoiState.Idle) onSearchNearby(nearbyQuery)
                }
            )
        } else {
            item(key = "nearby") {
                StatsCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        NearbyPoiSection(
                            state = nearby,
                            query = nearbyQuery,
                            selected = selected,
                            onQueryChange = {
                                nearbyQuery = it
                                // 探し始めた後なら、切り替えたらすぐ探し直す（探す前は、ボタンを押すまで位置を送らない）
                                if (nearby != NearbyPoiState.Idle) onSearchNearby(it)
                            },
                            onSearch = { onSearchNearby(nearbyQuery) },
                            onPick = ::pick
                        )
                        // Open Places API での手動検索（APIキーがあるときだけ。押すまで位置は送らない）
                        if (openPlaces != null) {
                            OpenPlacesSection(
                                state = openPlaces.takeIf { it.placeId == item.placeId } ?: OpenPlacesState(),
                                selected = selected,
                                onOpen = onOpenOpenPlaces,
                                onSearch = { if (openPlacesAllowed) onSearchOpenPlaces(it) else openPlacesAsk = it },
                                onPick = ::pick
                            )
                        }
                    }
                }
            }
        }
        // 自動取得の施設名がある（または使わないにした）場所だけ出す
        if (item.autoPoiName != null || item.isAutoPoiDismissed) {
            editorSection("自動取得の施設名")
            item(key = "auto") { AutoPoiDismissRow(item.autoPoiName, autoPoiDismissed) { autoPoiDismissed = it } }
        }
        editorSection("この滞在だけ場所が違うとき")
        item(key = "assign") {
            EditorItem(
                0, 1, Icons.Default.AddLocationAlt, "滞在先を変更",
                if (changed) "先に、この画面の変更を反映するか元に戻してください" else "この場所の名前はそのまま、この滞在の場所だけを選び直します",
                onAssignPlace.takeUnless { changed }
            )
        }
    }
}

/** いま出ている名前の決まり方 */
private fun nameOrigin(item: TimelineItem, userName: String?): String = when {
    userName != null -> "自分で付けた名前"
    item.isPlaceNamed -> "種別で表示しています"
    item.hasPoiName -> "自動取得の施設名"
    item.placeCategory == PlaceEntity.CATEGORY_HOME || item.placeCategory == PlaceEntity.CATEGORY_WORK -> "滞在の履歴からの推定"
    else -> "名前がないので、住所で表示しています"
}

/**
 * 編集画面の「近くの施設」: 検索先（FSQ OS Places / OpenPOI API / OpenStreetMap / Wikipedia）と半径を選び、その候補から名前を選ぶ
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
            NearbyPoiState.Idle, is NearbyPoiState.NeedsConsent -> OutlinedButton(onClick = onSearch, modifier = Modifier.fillMaxWidth()) {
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
                PickList(state.candidates.map { PlacePick(it.name, it.externalRef(state.source)) to poiDetail(it) }, selected, onPick)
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

private const val OPEN_PLACES_LABEL = "Open Places API"

/** 例: 300m・1km */
private fun radiusLabel(radiusM: Int): String =
    if (radiusM >= 1_000 && radiusM % 1_000 == 0) "${radiusM / 1_000}km" else "${radiusM}m"

/**
 * 編集画面の「Open Placesで検索」: 大カテゴリを選んで、滞在場所の中心から100m以内の施設を近い順に出す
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
                PickList(search.places.map { PlacePick(it.name, it.externalRef()) to "${it.categoryLabel} ・ ${it.distanceM.roundToInt()}m" }, selected, onPick)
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

/** 施設の候補から1つを選ぶ、つながった項目（多いときは、この中だけをスクロールする） */
@Composable
private fun PickList(picks: List<Pair<PlacePick, String>>, selected: PlacePick?, onPick: (PlacePick) -> Unit) {
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = 360.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)
    ) {
        itemsIndexed(picks) { i, (pick, detail) -> ChoiceItem(i, picks.size, selected == pick, pick.name, detail) { onPick(pick) } }
    }
}

/**
 * 編集画面の「自動取得の施設名を使わない」
 *
 * @param autoPoiName いま付いている自動取得の施設名（使わないにした後は null）
 */
@Composable
private fun AutoPoiDismissRow(autoPoiName: String?, dismissed: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedListItem(
        checked = dismissed, onCheckedChange = onChange,
        shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
        supportingContent = {
            Text(
                when {
                    autoPoiName != null -> "「$autoPoiName」を消して住所で表示します。この場所は、今後も施設名を自動で調べません"
                    dismissed -> "住所で表示しています。オフにすると、名前がないときに施設名を自動で調べ直します"
                    else -> "名前がないときに、施設名を自動で調べ直します"
                }
            )
        },
        trailingContent = { Switch(dismissed, onCheckedChange = null) }
    ) { Text("自動取得の施設名を使わない") }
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
    is NearbyPoiState.NeedsConsent -> placeId
    is NearbyPoiState.Busy -> placeId
    is NearbyPoiState.Failed -> placeId
}
