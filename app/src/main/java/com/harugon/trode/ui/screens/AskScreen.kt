package com.harugon.trode.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.Method
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryField
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryRank
import com.harugon.trode.ask.HistorySuggestion
import com.harugon.trode.ask.QuestionModelStatus
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.AskLayout
import com.harugon.trode.ui.AskResult
import com.harugon.trode.ui.AskTexts
import com.harugon.trode.ui.AskUiState
import com.harugon.trode.ui.AskViewModel
import com.harugon.trode.ui.AskedQuestion
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.TimelineTarget
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.SingleLinePlaceholder
import com.harugon.trode.ui.components.TintedIcon
import com.harugon.trode.ui.theme.LocalActivityColors
import java.time.LocalDate

/**
 * 履歴に聞く（ふだんの言葉で聞くと、記録から答える）
 *
 * 上に質問と答えのカード（調べた条件の札つき。札から直せる）、その下に数えた記録、いちばん下に入力欄。
 * 初めて開いたときだけ、Gemini Nano を使うこと（利用状況の統計が Google に送られること）を先に伝える。
 *
 * @param onOpenDay 行をタップした日を開いた（この画面の上に、その日を重ねる）
 */
@Composable
fun AskScreen(
    onBack: () -> Unit,
    onOpenDay: (TimelineTarget) -> Unit,
    onOpenPlace: (placeId: Long) -> Unit,
    viewModel: AskViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // 質問に答えられているか（質問ごとに 1 回。質問の文と答えは渡さない）
    val track = LocalAnalytics.current
    var tracked by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.asked, state.result) {
        val asked = state.asked?.takeIf { it.query != null && it.text != tracked } ?: return@LaunchedEffect
        val result = when (val r = state.result) {
            is AskResult.Done -> if (r.answer.hits.isEmpty()) UseResult.NOT_FOUND else UseResult.OK
            AskResult.Failed -> UseResult.FAILED
            AskResult.Searching -> return@LaunchedEffect
        }
        tracked = asked.text
        track(FeatureUse(Feature.ASK, result, if (asked.byModel) Method.ON_DEVICE else Method.RULES))
    }
    AskContent(
        state = state,
        onBack = onBack,
        onAsk = viewModel::ask,
        onQuery = viewModel::setQuery,
        onRetry = viewModel::retry,
        onDownload = viewModel::downloadModel,
        onOpenHit = { viewModel.openHit(it, onOpenDay) },
        onOpenRank = { rank -> rank.place?.let { onOpenPlace(it.placeId) } ?: viewModel.openDay(rank, onOpenDay) },
        onOpenPlace = onOpenPlace
    )
    if (!state.noticeRead) AskNoticeDialog(onAccept = viewModel::acceptNotice, onBack = onBack)
}

/** 初めて開いたときの断り（送られるものと送られないものを分けて伝え、使わないなら前の画面に戻る） */
@Composable
internal fun AskNoticeDialog(onAccept: () -> Unit, onBack: () -> Unit) {
    AlertDialog(
        onDismissRequest = onBack,
        icon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
        title = { Text("Gemini Nanoを使います") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("質問の文は、端末の中で動くGoogleのAI「Gemini Nano」が読みます。合う場所が見つからないときは、記録にある場所の名前も読みます。質問の文と記録は、端末の外に送りません。")
                Text("機種・処理にかかった時間・文字の量などの利用状況は、Googleに送られます。")
            }
        },
        confirmButton = { TextButton(onClick = onAccept) { Text("OK") } },
        dismissButton = { TextButton(onClick = onBack) { Text("使わない") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskContent(
    state: AskUiState,
    onBack: () -> Unit,
    onAsk: (String) -> Unit,
    onQuery: (HistoryQuery) -> Unit,
    onRetry: () -> Unit,
    onDownload: () -> Unit,
    onOpenHit: (HistoryHit) -> Unit,
    onOpenRank: (HistoryRank) -> Unit,
    onOpenPlace: (placeId: Long) -> Unit = {},
    map: AskMap = AskPlacesMap
) {
    val asked = state.asked
    val list = rememberLazyListState()
    // 一覧の下まで見てから次を聞いたとき、新しい答えが見える位置に戻す
    LaunchedEffect(asked?.text, asked?.query) { list.scrollToItem(0) }
    var limit by rememberSaveable(asked?.text, asked?.query.toString()) { mutableIntStateOf(PAGE) }
    // 開いたかどうか（まだ押していなければ、質問に合わせる）
    var listOpen by rememberSaveable(asked?.text, asked?.query.toString()) { mutableStateOf<Boolean?>(null) }
    var editing by rememberSaveable { mutableStateOf<HistoryField?>(null) }
    var viewing by remember { mutableStateOf<ViewedPhotos?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("履歴に聞く") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") } }
            )
        },
        bottomBar = { AskBar(asked, onAsk) }
    ) { padding ->
        ReadableLazyColumn(Modifier.fillMaxSize().padding(padding), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
            modelNotice(state.model, asked, onDownload)
            if (asked == null) {
                item(key = "empty") {
                    StatsEmpty(Icons.Default.AutoAwesome, "ふだんの言葉で、これまでの記録について聞けます")
                }
                return@ReadableLazyColumn
            }
            item(key = "question") { QuestionBubble(asked.text) }
            val query = asked.query
            val result = state.result
            if (query == null || result is AskResult.Searching) {
                item(key = "waiting") {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 32.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppLoadingIndicator()
                        Text(
                            if (query == null) "質問を読んでいます" else "記録を調べています",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else if (result is AskResult.Done) {
                val layout = AskLayout.of(result.answer)
                val open = listOpen ?: layout.listOpen
                item(key = "answer") {
                    AnswerCard(asked, query, result.answer, state.model, state.suggesting, layout, onEdit = { editing = it }, onQuery = onQuery) {
                        // 一覧を開いて出すときは、写真を各行に出す（答えと一覧の間が空かないように）
                        if (!layout.listOpen) AnswerPhotos(layout, state.photos) { viewing = it }
                        if (layout.pins.isNotEmpty()) map(
                            layout.pins, onOpenPlace, Modifier.padding(top = 12.dp).fillMaxWidth().height(if (layout.listOpen) LIST_MAP_HEIGHT else MAP_HEIGHT).clip(MaterialTheme.shapes.large)
                        )
                        layout.answered?.let { hit -> TextButton(onClick = { onOpenHit(hit) }) { Text("この日を開く") } }
                    }
                }
                records(
                    result.answer, limit, open, foldable = !layout.listOpen, state.photos,
                    onToggle = { listOpen = !open }, onMore = { limit += PAGE }, onOpenHit, onOpenRank, onView = { viewing = it }
                )
            } else {
                item(key = "failed") {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        StatsEmpty(Icons.Default.SearchOff, "記録を調べられませんでした")
                        OutlinedButton(onClick = onRetry) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                            Text("もう一度")
                        }
                    }
                }
            }
        }
    }
    viewing?.let { PhotoViewerDialog(it.photos, it.start, it.title, onDismiss = { viewing = null }, onRemove = null) }
    val field = editing
    if (field != null && asked?.query != null) {
        AskConditionSheet(
            query = asked.query,
            field = field,
            tags = state.tags,
            onDismiss = { editing = null },
            onApply = {
                editing = null
                onQuery(it)
            }
        )
    }
}

/** 全画面で見ている写真 */
private class ViewedPhotos(val photos: List<LinkedPhoto>, val start: LinkedPhoto, val title: String?)

/** 答えの訪問のときに撮った写真（新しい訪問から。めくると残りも見られる） */
@Composable
private fun AnswerPhotos(layout: AskLayout, photos: Map<Long, List<LinkedPhoto>>, onView: (ViewedPhotos) -> Unit) {
    val hits = layout.photoHits.filter { it.start in photos }
    val all = hits.flatMap { photos.getValue(it.start) }.distinctBy { it.uri }
    // 場所の違う写真が混ざるときは、どれか1つの名前を題にしない
    val title = hits.map { it.place?.displayName }.distinct().singleOrNull()
    PhotoStrip(all) { onView(ViewedPhotos(all, it, title)) }
}

/** 答えの地図の高さ（一覧を開いて出すときは、一覧の頭が見えるように低くする） */
private val MAP_HEIGHT = 200.dp
private val LIST_MAP_HEIGHT = 160.dp

/** 一度に出す行の数（全期間の移動は何万件にもなる） */
private const val PAGE = 50

private val examples = listOf("先週末どれくらい歩いた？", "今月の外食は？", "最後に歯医者へ行ったのはいつ？", "今年いちばんよく行った場所は？", "昨日は何してた？")

/** 質問の例・入力欄・処理する場所の断り */
@Composable
private fun AskBar(asked: AskedQuestion?, onAsk: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val send = {
        if (text.isNotBlank()) {
            keyboard?.hide()
            onAsk(text)
            text = ""
        }
    }
    Box(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(Modifier.widthIn(max = AdaptiveLayout.READABLE_MAX_WIDTH_DP.dp).fillMaxWidth().padding(bottom = 8.dp)) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                examples.filter { it != asked?.text }.forEach { example ->
                    SuggestionChip(onClick = { keyboard?.hide(); onAsk(example) }, label = { Text(example) })
                }
            }
            TextField(
                value = text,
                onValueChange = { text = it.take(MAX_QUESTION) },
                placeholder = { SingleLinePlaceholder("記録について聞く") },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                trailingIcon = {
                    IconButton(onClick = send, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "聞く") }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
            )
            Text(
                "質問も記録も、この端末の中だけで処理します",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }
    }
}

private const val MAX_QUESTION = 200

/** Gemini Nano を使えないとき・まだ端末に入っていないときの案内 */
private fun androidx.compose.foundation.lazy.LazyListScope.modelNotice(status: QuestionModelStatus, asked: AskedQuestion?, onDownload: () -> Unit) {
    val text = when (status) {
        is QuestionModelStatus.Downloadable ->
            if (status.failed) "Gemini Nanoをダウンロードできませんでした。通信と空き容量を確かめてください" else "Gemini Nanoをダウンロードすると、自由な言い方で聞けます"
        is QuestionModelStatus.Downloading ->
            "Gemini Nanoをダウンロードしています" + status.bytes?.let { "（${it / 1_000_000}MB）" }.orEmpty()
        QuestionModelStatus.Unsupported -> "この端末ではGemini Nanoを使えないため、決まった言い方だけを読み取ります".takeIf { asked == null }
        else -> null
    } ?: return
    item(key = "model") {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (status is QuestionModelStatus.Downloadable) Button(onClick = onDownload) { Text(if (status.failed) "もう一度" else "ダウンロード") }
                if (status is QuestionModelStatus.Downloading) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun QuestionBubble(text: String) {
    Box(Modifier.fillMaxWidth().padding(start = 56.dp, end = 14.dp, top = 8.dp, bottom = 14.dp), contentAlignment = Alignment.CenterEnd) {
        Surface(
            // 話した側（右下）の角だけを小さくする
            shape = MaterialTheme.shapes.extraLarge.copy(bottomEnd = MaterialTheme.shapes.extraSmall.bottomEnd),
            color = MaterialTheme.colorScheme.primary
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

/** 答えのカード（答え・断り・[visual] の写真と地図・調べた条件の札） */
@Composable
private fun AnswerCard(
    asked: AskedQuestion,
    query: HistoryQuery,
    answer: HistoryAnswer,
    model: QuestionModelStatus,
    suggesting: Boolean,
    layout: AskLayout,
    onEdit: (HistoryField) -> Unit,
    onQuery: (HistoryQuery) -> Unit,
    visual: @Composable () -> Unit
) {
    val text = AskTexts.answer(answer, LocalAppClock.current.zone())
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 26.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 16.dp)) {
            Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                Text(text.caption, style = MaterialTheme.typography.bodySmall, color = quiet)
                Text(
                    text.headline,
                    // 時間や距離だけを聞かれたら、数字だけを大きく出す
                    style = if (layout.numberOnly && answer.hits.isNotEmpty()) MaterialTheme.typography.displayMedium else MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                text.detail?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                text.notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(top = 4.dp)) }
            }
            visual()
            if (answer.hits.isEmpty()) Suggestions(asked.suggestions, suggesting, onQuery)
            if (answer.relax.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                    answer.relax.forEach { relax ->
                        AssistChip(onClick = { onQuery(relax.part.without) }, label = { Text("「${relax.part.label}」を外すと${relax.count}件") })
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("この条件で調べました（直せます）", style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.weight(1f))
                IconButton(onClick = { onEdit(HistoryField.SUBJECT) }) { Icon(Icons.Default.Add, contentDescription = "条件を足す", tint = quiet) }
            }
            ConditionChips(query, onEdit)
            if (!asked.edited) {
                val doubts = listOfNotNull(
                    asked.unread.takeIf { it.isNotEmpty() }?.joinToString("") { "「$it」" }?.let { "${it}は読み取れなかったため、条件に入れていません" },
                    // 使えるはずなのに答えがなかった（混み合っている・使用量の上限など）
                    "Gemini Nanoが答えなかったため、決まった言い方だけで読み取りました".takeIf { !asked.byModel && model == QuestionModelStatus.Ready }
                )
                doubts.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(top = 2.dp)) }
            }
        }
    }
}

/** 合う場所がなかったとき、Gemini Nano が名前から選んだ似た場所（違うこともあるので答えにはせず、押したら調べる） */
@Composable
private fun Suggestions(suggestions: List<HistorySuggestion>, suggesting: Boolean, onQuery: (HistoryQuery) -> Unit) {
    if (!suggesting && suggestions.isEmpty()) return
    Column(Modifier.padding(top = 10.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(if (suggesting) "似た名前の場所を探しています" else "もしかして、この場所ですか？", style = MaterialTheme.typography.bodyMedium)
        if (!suggesting) {
            Text(
                "Gemini Nanoが名前から選びました。違うこともあります",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                suggestions.forEach { AssistChip(onClick = { onQuery(it.query) }, label = { Text("「${it.name}」なら${it.count}件") }) }
            }
        }
    }
}

@Composable
private fun ConditionChips(query: HistoryQuery, onEdit: (HistoryField) -> Unit) {
    @Composable
    fun Chip(label: String, field: HistoryField) = AssistChip(
        onClick = { onEdit(field) },
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.surface, labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        // 3つの条件が1段に収まる幅にする
        contentPadding = PaddingValues(horizontal = 4.dp)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        query.parts().forEach { Chip("${it.field.label}: ${it.label}", it.field) }
        if (query.ask != HistoryAsk.TOP_COUNT && query.ask != HistoryAsk.TOP_DURATION && query.ask != HistoryAsk.TOP_DAY) {
            Chip(query.order.label, HistoryField.ORDER)
        }
    }
}

/** 数えた記録の一覧（順位を聞かれたときは、場所ごと・日ごと。[foldable] なら、見出しのボタンで開く） */
private fun androidx.compose.foundation.lazy.LazyListScope.records(
    answer: HistoryAnswer,
    limit: Int,
    open: Boolean,
    foldable: Boolean,
    photos: Map<Long, List<LinkedPhoto>>,
    onToggle: () -> Unit,
    onMore: () -> Unit,
    onOpenHit: (HistoryHit) -> Unit,
    onOpenRank: (HistoryRank) -> Unit,
    onView: (ViewedPhotos) -> Unit
) {
    val size = if (answer.ranks.isEmpty()) answer.hits.size else answer.ranks.size
    if (size == 0) return
    if (foldable) item(key = "records-title") {
        TextButton(onClick = onToggle, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(if (open) "${AskTexts.listTitle(answer.query)}を閉じる" else "${AskTexts.listTitle(answer.query)}を見る（${size}件）")
            Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
    } else item(key = "records-title") {
        Text(
            AskTexts.listTitle(answer.query),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp).semantics { heading() }
        )
    }
    if (!open) return
    if (answer.ranks.isNotEmpty()) {
        itemsIndexed(answer.ranks.take(limit), key = { _, it -> "rank-${it.place?.placeId ?: "none"}-${it.date}" }) { i, rank -> RankRow(i + 1, rank, answer, onOpenRank) }
    } else {
        // 取り込んだ移動には始まりも行き先も同じものがありうるので、記録の中身を鍵にしない（鍵が重なると落ちる）
        items(answer.hits.take(limit)) { HitRow(it, answer.today, photos[it.start].orEmpty(), onOpenHit, onView) }
    }
    if (size > limit) item(key = "more") {
        TextButton(onClick = onMore, modifier = Modifier.fillMaxWidth().padding(8.dp)) { Text("さらに表示（残り${size - limit}件）") }
    }
}

@Composable
private fun HitRow(hit: HistoryHit, today: LocalDate, photos: List<LinkedPhoto>, onOpen: (HistoryHit) -> Unit, onView: (ViewedPhotos) -> Unit) {
    val colors = LocalActivityColors.current
    val zone = LocalAppClock.current.zone()
    val trip = hit.trip
    val style = if (trip == null) placeStyle(PlaceLook.of(hit.place), colors) else vehicleStyle(trip.name.mode, trip.name.vehicleKind, trip.name.detail, colors)
    AskRow(
        leading = {
            val photo = photos.firstOrNull()
            if (photo != null) HitPhoto(photo) { onView(ViewedPhotos(photos, photo, hit.place?.displayName)) }
            else TintedIcon(
                if (hit.note != null) Icons.Default.EditNote else style.icon,
                tint = if (hit.note != null) MaterialTheme.colorScheme.tertiary else style.color
            )
        },
        title = AskTexts.date(hit.date, today),
        subtitle = AskTexts.title(hit) + if (hit.note == null) "・${AskTexts.times(hit, zone)}" else "",
        badge = AskTexts.badge(hit)?.let { { TintedLabel(it, style.color, style.contentColor()) } },
        onClickLabel = "この日を開く",
        onClick = { onOpen(hit) }
    )
}

@Composable
private fun RankRow(number: Int, rank: HistoryRank, answer: HistoryAnswer, onOpen: (HistoryRank) -> Unit) {
    val place = rank.place
    val style = placeStyle(PlaceLook.of(place))
    AskRow(
        leading = { RankNumber(number, style.containerColor(), style.contentColor()) },
        bar = { RankBar(AskTexts.rankShare(rank, answer), style.color, Modifier.padding(top = 6.dp)) },
        title = rank.date?.let { AskTexts.date(it, answer.today) } ?: AskTexts.name(rank),
        subtitle = AskTexts.rankDetail(rank, answer.query),
        badge = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        onClickLabel = if (place != null) "場所の詳細を開く" else "この日を開く",
        onClick = { onOpen(rank) }
    )
}

@Composable
private fun AskRow(
    leading: @Composable () -> Unit,
    title: String,
    subtitle: String,
    badge: (@Composable () -> Unit)?,
    onClickLabel: String,
    onClick: () -> Unit,
    bar: (@Composable () -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = onClickLabel, onClick = onClick)
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            bar?.invoke()
        }
        badge?.invoke()
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHighest)
}
