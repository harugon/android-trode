package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PlaceVisitStats
import com.harugon.trode.i18n.isJapaneseText
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.SearchResults
import com.harugon.trode.ui.SearchViewModel
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.SingleLinePlaceholder
import com.harugon.trode.ui.components.TintedIcon

/**
 * 訪問履歴の検索（場所の名前・施設名・住所で探し、場所の訪問履歴を開く）
 *
 * 入力する前は直近のよく行く場所を候補に出し、1回のタップで開けるようにする。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onOpenPlace: (placeId: Long) -> Unit,
    onAsk: (question: String) -> Unit,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val suggestions by viewModel.suggestions.collectAsStateWithLifecycle()

    // 検索が使われ、見つかっているか（入力が 2 秒止まったら 1 回。探した言葉は渡さない）
    val track = LocalAnalytics.current
    LaunchedEffect(results) {
        if (results.query.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(2_000)
        track(FeatureUse(Feature.SEARCH, if (results.places.isEmpty()) UseResult.NOT_FOUND else UseResult.OK))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.search_places)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
                }
            )
        }
    ) { padding ->
        SearchContent(
            query = query,
            results = results,
            suggestions = suggestions,
            onQueryChange = viewModel::setQuery,
            onOpenPlace = onOpenPlace,
            onAsk = onAsk,
            modifier = Modifier.padding(padding)
        )
    }
}

/**
 * 検索の中身（入力欄・候補・結果・空の状態）
 *
 * @param results 最後に探し終えた結果。[query] と同じ言葉の結果のときだけ「見つかりませんでした」を出す
 * @param onAsk 「履歴に聞く」を開く（入力した言葉があれば、それを質問として渡す）
 * @param requestFocus 開いたときに入力欄へ移るか（テストでは止められる）
 */
@Composable
internal fun SearchContent(
    query: String,
    results: SearchResults,
    suggestions: List<FrequentPlace>,
    onQueryChange: (String) -> Unit,
    onOpenPlace: (placeId: Long) -> Unit,
    onAsk: (question: String) -> Unit,
    modifier: Modifier = Modifier,
    requestFocus: Boolean = true
) {
    val clock = LocalAppClock.current
    val focus = remember { FocusRequester() }
    if (requestFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    val searching = query.isNotBlank()
    val searched = searching && results.query == query.trim()

    Column(modifier = modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { SingleLinePlaceholder(txt(R.string.search_by_name_shop_or_address)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQueryChange("") }) { Icon(Icons.Default.Close, contentDescription = txt(R.string.clear_text)) } }
            } else null,
            singleLine = true,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier
                // 広い画面では、下の一覧と同じ幅にそろえて中央に置く
                .align(Alignment.CenterHorizontally)
                .widthIn(max = AdaptiveLayout.READABLE_MAX_WIDTH_DP.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focus)
        )
        // 質問の読み取りは日本語にだけ対応している
        if (isJapaneseText()) AskEntry(query.trim(), onAsk, Modifier.align(Alignment.CenterHorizontally))
        when {
            searched && results.places.isEmpty() -> StatsEmpty(
                icon = Icons.Default.SearchOff,
                text = txt(R.string.no_places_match_you_can_search_by_part, query.trim())
            )
            !searching && suggestions.isEmpty() -> StatsEmpty(
                icon = Icons.Default.Search,
                text = txt(R.string.search_places_you_have_visited_by_part)
            )
        }
        ReadableLazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            if (searching && !searched) {
                item(key = "waiting") {
                    Text(txt(R.string.searching_2), modifier = Modifier.padding(16.dp))
                }
            } else if (searched) {
                if (results.places.isNotEmpty()) {
                    item(key = "results-title") {
                        StatsSectionHeader(
                            txt(R.string.split_count, results.places.size),
                            subtitle = txt(R.string.most_recently_visited_first),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
                items(results.places, key = { "result-${it.place.placeId}" }) { result ->
                    SearchPlaceRow(place = result.place, stats = result.stats, clock = clock, onClick = { onOpenPlace(result.place.placeId) })
                }
            } else if (suggestions.isNotEmpty()) {
                item(key = "suggestions-title") {
                    StatsSectionHeader(
                        txt(R.string.places_you_go_often),
                        subtitle = txt(R.string.longest_stays_in_the_last_days, SearchViewModel.SUGGESTION_WINDOW_DAYS),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                items(suggestions, key = { "suggestion-${it.place.placeId}" }) { frequent ->
                    SearchPlaceRow(place = frequent.place, stats = frequent.stats, clock = clock, onClick = { onOpenPlace(frequent.place.placeId) })
                }
            }
        }
    }
}

/** 「履歴に聞く」への入口（場所の名前では探せないことを、ふだんの言葉で聞ける） */
@Composable
private fun AskEntry(query: String, onAsk: (String) -> Unit, modifier: Modifier) {
    ListItem(
        headlineContent = { Text(txt(R.string.ask_your_history)) },
        supportingContent = {
            Text(
                if (query.isEmpty()) txt(R.string.for_example_when_did_i_last_go_to_the) else txt(R.string.ask_as_a_question, query),
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        },
        leadingContent = { TintedIcon(Icons.Default.AutoAwesome) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
        modifier = modifier.widthIn(max = AdaptiveLayout.READABLE_MAX_WIDTH_DP.dp).clickable(role = Role.Button) { onAsk(query) }
    )
}

/** 検索の行の補足（例: 最後に来た日 昨日・12回・渋谷区神南。訪問のない場所は「訪問の記録なし」） */
internal fun searchPlaceSupporting(place: PlaceEntity, stats: PlaceVisitStats?, clock: AppClock): String =
    listOfNotNull(
        stats?.let { txtCount(R.plurals.last_visit_visits, it.visitCount, relativeDay(it.lastVisitAt, clock), it.visitCount) } ?: txt(R.string.no_visits),
        place.addressShort
    ).joinToString(txt(R.string.dot_separator))

/**
 * 場所の1行（候補と結果で共通）: 種別のアイコン・名前・最後に来た日と回数・住所。行全体で1つの項目として読む
 */
@Composable
private fun SearchPlaceRow(place: PlaceEntity, stats: PlaceVisitStats?, clock: AppClock, onClick: () -> Unit) {
    val supporting = searchPlaceSupporting(place, stats, clock)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = txt(R.string.open_place_details), role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = txt(R.string.name_and_summary, place.displayName, supporting) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlaceThumbnail(place)
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                place.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                supporting,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}
