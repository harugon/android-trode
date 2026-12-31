package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.UiFormats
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
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.NearbyPoiQuery
import com.harugon.trode.ui.components.LocationConsentDialog
import com.harugon.trode.ui.NearbyPoiState
import com.harugon.trode.ui.OpenPlacesSearch
import com.harugon.trode.ui.OpenPlacesState
import com.harugon.trode.ui.NewPlace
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

private val categories by localized {
    listOf(
        PlaceEntity.CATEGORY_NONE to txt(R.string.automatic_2),
        PlaceEntity.CATEGORY_HOME to txt(R.string.home),
        PlaceEntity.CATEGORY_WORK to txt(R.string.work),
        PlaceEntity.CATEGORY_OTHER to txt(R.string.other)
    )
}

/**
 * 呼び方・種別を変える
 *
 * 名前を検索の候補から選んだときは、その施設の出どころ（検索先と ID）も一緒に保存する。
 * 選んだ後に名前を書き換えた・空にしたときは自由入力として扱い、出どころは保存しない（onSave の external が null）。
 *
 * 自動取得の施設名が付いた場所では、名前の変更と場所の作成を取り違えないよう、その施設かどうかを聞く。
 * - 呼び方だけ変える: どんな名前にしても、施設の種類は残る（onSave の external に、自動取得した施設を渡す）
 * - 別の場所として登録する: 施設名・種類・画像を消し、以後は自動で調べない（onSave の autoPoiDismissed）。
 *   前にも来ている場所なら、ほかの訪問も変えるかを保存する前に聞き、今回だけなら onOnlyThisTime に渡す
 *
 * 施設と違う名前を書いたのにまだ答えていなければ、答えるまで保存できない。
 *
 * @param searchOnOpen 「施設から名前を選ぶ」を開いたら、すぐ近くの施設を探してよいか（自動取得の設定。前に位置を送った場所だけ）
 * @param onChoosePlace ほかの場所から選ぶ「ここはどこ？」へ移る（そこから開いたなら null）
 * @param otherVisits 同じ場所へ、ほかに来た回数（null なら数えている途中）
 * @param onOnlyThisTime 今回だけ、新しい場所にする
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
    onChoosePlace: (() -> Unit)?,
    openPlaces: OpenPlacesState? = null,
    onOpenOpenPlaces: () -> Unit = {},
    onSearchOpenPlaces: (category: String) -> Unit = {},
    defaultNearbyQuery: NearbyPoiQuery = NearbyPoiQuery(PoiSource.DEFAULT, PlacePoiNamer.NEARBY_RADII_M.first()),
    save: VisitSave = VisitSave.Idle,
    nested: Boolean = false,
    onAllowNearby: (NearbyPoiQuery) -> Unit = {},
    onDeclineNearby: () -> Unit = {},
    openPlacesAllowed: Boolean = true,
    onAllowOpenPlaces: () -> Unit = {},
    otherVisits: Int? = 0,
    onOnlyThisTime: (NewPlace) -> Unit = {}
) {
    // 表示名が種別ラベル（自宅/職場）や住所の場合は、ユーザー命名ではないので空欄から始める
    val initialName = item.placeName?.takeIf {
        item.isPlaceNamed &&
                it != PlaceEntity.categoryLabel(item.placeCategory ?: "") &&
                it != item.addressShort
    }
    val initialCategory = item.placeUserCategory ?: PlaceEntity.CATEGORY_NONE
    val initialPick = initialName?.let { n -> item.placeExternal?.takeIf { it != item.autoFacility }?.let { PlacePick(n, it) } }
    var name by rememberSaveable(item.placeId) { mutableStateOf(initialName ?: "") }
    var category by rememberSaveable(item.placeId) { mutableStateOf(initialCategory) }
    // 候補から選んだ施設（前に選んで保存した名前なら、その出どころから始める）
    var picked by rememberSaveable(item.placeId, stateSaver = pickSaver) { mutableStateOf(initialPick) }
    // 名前の欄が選んだときのままなら、その施設として保存する
    val selected = picked?.takeIf { it.refFor(name) != null }
    // 自動取得した施設かどうかの、ユーザーの答え（まだ答えていなければ null。名前からの推測は入れない）
    val initialAnswer = true.takeIf { initialName != null && item.placeExternal != null && item.placeExternal == item.autoFacility }
    var answer by rememberSaveable(item.placeId) { mutableStateOf(initialAnswer) }
    // 聞くようになる前に付けた、施設と違う名前か（別の場所として扱っている。PlaceKinds.isNamedApart）
    val namedApart = item.autoPoiName != null && initialName != null && initialAnswer == null && !item.isFacilityName(initialName)
    // 画面に見せる答え（答えていなくても、名前から分かるならその通りに見せる）
    val isFacility = answer ?: when {
        item.isFacilityName(name) -> true
        namedApart && name.isNotBlank() -> false
        else -> null
    }
    val home = category == PlaceEntity.CATEGORY_HOME || category == PlaceEntity.CATEGORY_WORK ||
            category == PlaceEntity.CATEGORY_NONE && initialCategory == PlaceEntity.CATEGORY_NONE && item.placeCategory in setOf(PlaceEntity.CATEGORY_HOME, PlaceEntity.CATEGORY_WORK)
    // 自宅・職場には施設の種類を付けないので、答えなくてもよい
    val needsAnswer = item.autoPoiName != null && isFacility == null && name.isNotBlank() && !home
    // 別の場所として登録した後に、施設名の自動取得をまた使うか
    var lookUpAgain by rememberSaveable(item.placeId) { mutableStateOf(false) }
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
            answer != initialAnswer || lookUpAgain || selected?.ref != initialPick?.ref
    fun pick(choice: PlacePick) {
        name = choice.name
        picked = choice
        // 別の施設を選んだなら、自動取得した施設ではない
        if (item.autoPoiName != null) answer = if (item.isFacilityName(choice.name)) null else false
    }
    fun answerFacility(same: Boolean) {
        answer = same
        // 選んだ施設と答えが食い違うときは、答えの方に合わせる
        if (same != item.isFacilityName(name)) picked = null
    }

    // 今までこの施設として記録していた場所を、別の場所にするか
    val apart = answer == false && !namedApart
    var askEveryVisit by rememberSaveable(item.placeId) { mutableStateOf(false) }
    val external = selected?.ref ?: item.autoFacility.takeIf { answer == true }
    val saveAll = { onSave(name.ifBlank { null }, category, external, if (item.isAutoPoiDismissed) !lookUpAgain else answer == false) }
    if (askEveryVisit) EveryVisitDialog(from = detailTitle(item), to = name.trim(), count = otherVisits ?: 0, onDismiss = { askEveryVisit = false }) { every ->
        askEveryVisit = false
        // 自宅・職場は1か所だけなので、選び直していないのに引き継ぐと、元の場所の指定が外れてしまう
        val own = category.takeUnless { it == initialCategory && (it == PlaceEntity.CATEGORY_HOME || it == PlaceEntity.CATEGORY_WORK) }
        if (every) saveAll() else onOnlyThisTime(NewPlace(name.trim().ifEmpty { null }, own ?: PlaceEntity.CATEGORY_NONE, external))
    }

    EditorScaffold(
        title = txt(R.string.change_name_or_type),
        // 呼び方は、いつ来たときも同じになる（選ばせずに、変わる回数だけを伝える）
        subtitle = if (apart || otherVisits == null || otherVisits == 0) null else txt(R.string.also_changes_the_other_visits, otherVisits),
        onClose = onClose, nested = nested, changed = changed, save = save,
        action = EditorAction(
            when {
                needsAnswer -> txt(R.string.choose_whether_it_is_this_venue)
                apart -> txt(R.string.register_as_a_different_place)
                changed -> txt(R.string.save_changes)
                else -> txt(R.string.no_changes)
            },
            enabled = changed && !needsAnswer && (!apart || otherVisits != null)
        ) { if (apart && (otherVisits ?: 0) > 0) askEveryVisit = true else saveAll() }
    ) {
        item(key = "place") {
            SegmentedListItem(
                shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
                leadingContent = { Icon(placeIcon(item.placeCategory), contentDescription = null, tint = activityStyle(item).contentColor()) },
                overlineContent = { Text(nameOrigin(item, initialName)) },
                supportingContent = item.address?.let { { Text(it) } }
            ) { Text(detailTitle(item)) }
        }
        item.autoPoiName?.let { facility ->
            editorSection(txt(R.string.is_this_place, facility), txt(R.string.a_venue_found_automatically_from_the))
            item(key = "facility") { FacilityQuestion(item.autoFacility?.facilityType, isFacility, ::answerFacility) }
        }
        item(key = "name") {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(txt(R.string.name)) },
                placeholder = { SingleLinePlaceholder(if (isFacility == false) txt(R.string.example_friends_house) else autoName ?: txt(R.string.example_cafe_by_the_station)) },
                supportingText = {
                    Text(
                        selected?.let { txt(R.string.saved_as_a_venue_from_if_you_edit_it_it, externalSourceLabel(it.ref.source)) }
                            ?: txt(if (isFacility == false) R.string.if_empty_the_address_is_shown else R.string.if_empty_the_venue_name_or_address_is)
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp)
            )
        }
        editorSection(txt(R.string.type), txt(R.string.with_automatic_home_and_work_are))
        item(key = "category") {
            ChoiceButtons(categories.map { it.second }, categories.indexOfFirst { it.first == category }, { category = categories[it].first })
        }
        editorSection(txt(R.string.choose_a_name_from_venues))
        if (!searching) item(key = "search") {
            EditorItem(
                0, 1, Icons.Default.Search, txt(R.string.search_nearby_venues),
                if (searchAtOnce) txt(R.string.searches, nearbyQuery.source.label) else txt(R.string.search_for_a_venue_and_choose_its_name),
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
        // 別の場所として登録した場所だけ、施設名の自動取得へ戻せるようにする
        if (item.isAutoPoiDismissed) {
            editorSection(txt(R.string.automatic_venue_name))
            item(key = "auto") { LookUpAgainRow(lookUpAgain) { lookUpAgain = it } }
        }
        if (onChoosePlace != null) {
            editorSection(txt(R.string.if_it_was_another_place))
            item(key = "assign") {
                EditorItem(
                    0, 1, Icons.Default.AddLocationAlt, txt(R.string.choose_from_other_places),
                    if (changed) txt(R.string.apply_or_undo_the_changes_on_this_screen) else txt(R.string.places_you_have_been_and_nearby_venues),
                    onChoosePlace.takeUnless { changed }
                )
            }
        }
    }
}

/** [name] が、自動取得した施設を指す名前か */
private fun TimelineItem.isFacilityName(name: String): Boolean =
    name.isNotBlank() && autoPoiName?.let { PlaceKinds.isSameName(name, it) } == true

/** いま出ている名前の決まり方 */
private fun nameOrigin(item: TimelineItem, userName: String?): String = when {
    userName != null -> txt(R.string.name_you_gave_it)
    item.isPlaceNamed -> txt(R.string.shown_by_type)
    item.hasPoiName -> txt(R.string.automatic_venue_name)
    item.placeCategory == PlaceEntity.CATEGORY_HOME || item.placeCategory == PlaceEntity.CATEGORY_WORK -> txt(R.string.estimated_from_your_stays)
    else -> txt(R.string.it_has_no_name_so_the_address_is_shown)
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
                Text(txt(R.string.find_nearby_venues))
            }
            is NearbyPoiState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    txt(R.string.searching_within, state.query.source.label, radiusLabel(state.query.radiusM)),
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            }
            is NearbyPoiState.Loaded -> if (state.candidates.isEmpty()) {
                Text(
                    text = txt(R.string.no_venues_found_within_change_the_search, radiusLabel(state.query.radiusM)),
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            } else {
                PickList(state.candidates.map { PlacePick(it.name, it.externalRef(state.source)) to poiDetail(it) }, selected, onPick)
                if (state.source == PoiSource.WIKIPEDIA) {
                    Text(
                        text = txt(R.string.article_coordinates_are_a_typical_point),
                        style = MaterialTheme.typography.labelSmall,
                        color = dimmed
                    )
                }
            }
            is NearbyPoiState.Busy -> RetryRow(
                txt(R.string.is_busy_try_again_in_a_while_or_switch, state.query.source.label),
                onSearch
            )
            is NearbyPoiState.Failed -> RetryRow(
                if (state.query.source == PoiSource.FSQ_OS_PLACES) {
                    txt(R.string.couldnt_read_the_data_import_it_in, state.query.source.label)
                } else {
                    txt(R.string.couldnt_get_venues_from_check_your, state.query.source.label)
                },
                onSearch
            )
        }
        // 候補を表示したときは、その検索先の出典をリンク付きで添える
        if (state is NearbyPoiState.Loaded && state.candidates.isNotEmpty()) {
            val uriHandler = LocalUriHandler.current
            Text(
                text = txt(R.string.venue_data_2, state.source.credit),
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
    if (radiusM >= 1_000 && radiusM % 1_000 == 0) txt(R.string.distance_in_kilometers, radiusM / 1_000) else UiFormats.meters(radiusM)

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
                Text(txt(R.string.search_with_open_places))
            }
            return@Column
        }

        Text(text = txt(R.string.search_with_open_places_within_100_m), style = MaterialTheme.typography.labelMedium)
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
                    label = { Text(txt(R.string.category)) },
                    placeholder = { SingleLinePlaceholder(if (state.categories.isEmpty()) txt(R.string.loading_2) else txt(R.string.choose_one)) },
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
            ) { Text(txt(R.string.search)) }
        }

        when (val search = state.search) {
            OpenPlacesSearch.Idle -> Unit
            is OpenPlacesSearch.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(modifier = Modifier.width(8.dp))
                Text(txt(R.string.searching), style = MaterialTheme.typography.bodySmall, color = dimmed)
            }
            is OpenPlacesSearch.Loaded -> if (search.places.isEmpty()) {
                Text(
                    text = txt(R.string.nothing_found_within_100_m_choose),
                    style = MaterialTheme.typography.bodySmall,
                    color = dimmed
                )
            } else {
                PickList(search.places.map { PlacePick(it.name, it.externalRef()) to txt(R.string.m, it.categoryLabel, it.distanceM.roundToInt()) }, selected, onPick)
                val uriHandler = LocalUriHandler.current
                Text(
                    text = txt(R.string.venue_data_2, OpenPlacesApi.CREDIT),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.clickable { uriHandler.openUri(OpenPlacesApi.CREDIT_URL) }
                )
            }
            is OpenPlacesSearch.Failed -> when (search.error) {
                OpenPlacesError.AUTH -> Text(
                    text = txt(R.string.open_places_api_authentication_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OpenPlacesError.LIMIT -> Text(
                    text = txt(R.string.the_open_places_api_limit_was_reached),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                OpenPlacesError.NETWORK -> RetryRow(txt(R.string.couldnt_get_venues_check_your_connection)) {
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
 * 自動取得した施設かどうかを選ぶ（名前の変更と、場所の作成を見分ける）
 *
 * @param type 自動取得した施設の種類（分からなければ null）
 * @param isFacility その施設か（まだ答えていなければ null）
 */
@Composable
private fun FacilityQuestion(type: String?, isFacility: Boolean?, onAnswer: (Boolean) -> Unit) {
    val label = type?.let(PoiSource::typeLabel)?.takeIf { it != txt(R.string.venue) }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
        ChoiceItem(
            0, 2, isFacility == true, txt(R.string.yes_only_change_what_i_call_it),
            label?.let { txt(R.string.keeps_the_type, it) } ?: txt(R.string.keeps_the_venue_type)
        ) { onAnswer(true) }
        ChoiceItem(1, 2, isFacility == false, txt(R.string.no_register_as_a_different_place), txt(R.string.removes_the_venue_name_and_type)) { onAnswer(false) }
    }
}

/** 別の場所として登録した場所の、「施設名を自動で調べる」 */
@Composable
private fun LookUpAgainRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SegmentedListItem(
        checked = checked, onCheckedChange = onChange,
        shapes = ListItemDefaults.segmentedShapes(0, 1), colors = editorItemColors(),
        supportingContent = { Text(txt(if (checked) R.string.when_there_is_no_name_a_venue_name_is else R.string.off_because_you_registered_this_as_a)) },
        trailingContent = { Switch(checked, onCheckedChange = null) }
    ) { Text(txt(R.string.look_up_a_venue_name_automatically)) }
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
        TextButton(onClick = onRetry) { Text(txt(R.string.retry)) }
    }
}

/** 名前を選んだ施設の検索先の表示名 */
private fun externalSourceLabel(source: String): String = when (source) {
    ExternalPlaceRef.SOURCE_OPEN_PLACES -> "Open Places"
    ExternalPlaceRef.SOURCE_OPEN_STREET_MAP -> PoiSource.OPEN_STREET_MAP.label
    ExternalPlaceRef.SOURCE_OPEN_POI -> PoiSource.OPEN_POI.label
    ExternalPlaceRef.SOURCE_WIKIPEDIA -> PoiSource.WIKIPEDIA.label
    ExternalPlaceRef.SOURCE_FSQ -> PoiSource.FSQ_OS_PLACES.label
    else -> txt(R.string.search)
}

/** 例: カフェ ・ 30m（建物・敷地は距離が目安にならないので種類だけ） */
private fun poiDetail(candidate: PoiCandidate): String {
    val label = PoiSource.typeLabel(candidate.type)
    return if (candidate.isArea) label else txt(R.string.m, label, candidate.distanceM.roundToInt())
}

private fun NearbyPoiState.placeIdOrNull(): Long? = when (this) {
    NearbyPoiState.Idle -> null
    is NearbyPoiState.Loading -> placeId
    is NearbyPoiState.Loaded -> placeId
    is NearbyPoiState.NeedsConsent -> placeId
    is NearbyPoiState.Busy -> placeId
    is NearbyPoiState.Failed -> placeId
}
