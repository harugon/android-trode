package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.diagnostics.Confirmations.DayState
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.DayReview
import com.harugon.trode.ui.QualityState
import com.harugon.trode.ui.QualityViewModel
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.components.AppLoadingIndicator
import kotlinx.coroutines.flow.collectLatest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.harugon.trode.ui.components.ReadableLazyColumn

private val qualityDate = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
private val qualityTime = DateTimeFormatter.ofPattern("H:mm", Locale.JAPANESE)
private val periods = listOf(1, 7, 30)

/**
 * 確認の操作
 *
 * @property confirm 候補を「正しい」と確かめる
 * @property later 画面を閉じるまで隠す
 * @property restore 確かめた候補を、候補に戻す
 * @property confirmDay 1日をまとめて確かめる
 * @property clearDay その日の確認をすべて取り消す
 */
internal class QualityActions(
    val confirm: (LocalDate, QualityIssue) -> Unit = { _, _ -> },
    val later: (QualityIssue) -> Unit = {},
    val showLater: () -> Unit = {},
    val showConfirmed: (Boolean) -> Unit = {},
    val restore: (QualityIssue) -> Unit = {},
    val confirmDay: (LocalDate) -> Unit = {},
    val clearDay: (LocalDate) -> Unit = {}
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QualityScreen(onBack: () -> Unit, onOpenDay: () -> Unit, viewModel: QualityViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.messages.collectLatest { message ->
            val result = snackbar.showSnackbar(
                message.text, actionLabel = "元に戻す".takeIf { message.undoIds.isNotEmpty() }, duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undo(message)
        }
    }
    val actions = remember(viewModel) {
        QualityActions(
            confirm = { date, issue -> viewModel.confirm(date, issue) },
            later = { viewModel.later(it) },
            showLater = { viewModel.showLater() },
            showConfirmed = { viewModel.setShowConfirmed(it) },
            restore = { viewModel.restore(it) },
            confirmDay = { viewModel.confirmDay(it) },
            clearDay = { viewModel.clearDay(it) }
        )
    }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = {
        TopAppBar(
            title = { Text("記録の品質") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "戻る") }
            },
            actions = {
                IconButton(onClick = viewModel::reload) { Icon(Icons.Default.Refresh, "再チェック") }
            }
        )
    }) { padding ->
        QualityContent(state, viewModel::setDays, viewModel::reload, Modifier.padding(padding), actions) { date, issue ->
            viewModel.open(date, issue)
            onOpenDay()
        }
    }
}

@Composable
internal fun QualityContent(
    state: QualityState,
    onDays: (Int) -> Unit,
    retry: () -> Unit,
    modifier: Modifier = Modifier,
    actions: QualityActions = QualityActions(),
    open: (LocalDate, QualityIssue) -> Unit
) {
    val zone = LocalAppClock.current.zone()
    val issues = state.issues
    val counts = remember(issues) { issues?.values?.flatten()?.groupingBy { it.kind }?.eachCount().orEmpty() }
    ReadableLazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            ChoiceButtons(
                listOf(if (state.today) "今日" else "1日", "7日間", "30日間"),
                periods.indexOf(state.days), { onDays(periods[it]) }
            )
        }
        state.end?.let { end ->
            item {
                val first = end.minusDays(state.days - 1L)
                StatsSectionHeader(
                    if (first == end) qualityDate.format(end) else "${qualityDate.format(first)}〜${qualityDate.format(end)}",
                    subtitle = "確認の手がかりです。記録は自動で変更されません。"
                )
            }
        }
        when {
            state.failed -> item {
                Text("記録を読み込めませんでした")
                TextButton(onClick = retry) { Text("もう一度試す") }
            }
            issues == null -> item { AppLoadingIndicator() }
            else -> {
                if (issues.isEmpty()) {
                    item {
                        StatsEmpty(
                            Icons.AutoMirrored.Filled.FactCheck,
                            if (state.confirmed.isEmpty() && state.later == 0) "この期間に確認候補はありません"
                            else "この期間に残っている確認候補はありません"
                        )
                    }
                } else {
                    item {
                        StatsCard {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("確認候補　${counts.values.sum()}件", style = MaterialTheme.typography.titleMedium)
                                QualityKind.entries.forEach { kind ->
                                    val count = counts[kind] ?: return@forEach
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(kind.label, Modifier.weight(1f))
                                        Text("${count}件")
                                    }
                                }
                            }
                        }
                    }
                }
                val confirmedCount = state.confirmed.values.sumOf { it.size }
                if (confirmedCount > 0 || state.later > 0) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (confirmedCount > 0) {
                                TextButton(onClick = { actions.showConfirmed(!state.showConfirmed) }) {
                                    Text(if (state.showConfirmed) "確認済みを隠す" else "確認済みの${confirmedCount}件も表示")
                                }
                            }
                            if (state.later > 0) {
                                TextButton(onClick = actions.showLater) { Text("「あとで」の${state.later}件を戻す") }
                            }
                        }
                    }
                }
                // 期間で並べるときは、候補のある日と、確かめたあとに変わった日だけを出す（1日だけのときは、候補がなくてもまとめて確かめられる）
                val dates = buildSet<LocalDate> {
                    addAll(issues.keys)
                    if (state.showConfirmed) addAll(state.confirmed.keys)
                    addAll(state.reviews.filterValues { state.days == 1 || it.state == DayState.CHANGED }.keys)
                }.sortedDescending()
                dates.forEach { date ->
                    item { StatsSectionHeader(qualityDate.format(date)) }
                    items(issues[date].orEmpty()) { issue ->
                        IssueCard(issue, zone, onOpen = { open(date, issue) }) { spoken ->
                            TextButton(
                                onClick = { actions.later(issue) },
                                modifier = Modifier.semantics { contentDescription = "$spoken、あとで" }
                            ) { Text("あとで") }
                            TextButton(
                                onClick = { actions.confirm(date, issue) },
                                modifier = Modifier.semantics { contentDescription = "$spoken、正しい" }
                            ) { Text("正しい") }
                        }
                    }
                    if (state.showConfirmed) {
                        items(state.confirmed[date].orEmpty()) { issue ->
                            IssueCard(issue, zone, onOpen = { open(date, issue) }, confirmed = true) { spoken ->
                                TextButton(
                                    onClick = { actions.restore(issue) },
                                    modifier = Modifier.semantics { contentDescription = "$spoken、候補に戻す" }
                                ) { Text("候補に戻す") }
                            }
                        }
                    }
                    state.reviews[date]?.let { review ->
                        item { DayReviewCard(review, { actions.confirmDay(date) }, { actions.clearDay(date) }) }
                    }
                }
            }
        }
    }
}

/**
 * 確認候補の1件（上をタップするとタイムラインで開く。下に操作を並べる）
 *
 * @param buttons 操作のボタン（引数は、読み上げでどの候補の操作か分かるようにする言葉）
 */
@Composable
private fun IssueCard(
    issue: QualityIssue,
    zone: ZoneId,
    onOpen: () -> Unit,
    confirmed: Boolean = false,
    buttons: @Composable RowScope.(String) -> Unit
) {
    val start = qualityTime.format(Instant.ofEpochMilli(issue.start).atZone(zone))
    val end = qualityTime.format(Instant.ofEpochMilli(issue.end).atZone(zone))
    val duration = UiFormats.duration(issue.end - issue.start)
    StatsCard {
        ListItem(
            modifier = Modifier.clickable(onClickLabel = "タイムラインで確認", onClick = onOpen),
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            overlineContent = { Text(if (confirmed) "$start〜$end ・ $duration ・ 確認済み" else "$start〜$end ・ $duration") },
            supportingContent = { Text(issue.reason) },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) }
        ) { Text(issue.kind.label) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            buttons("$start〜$end の${issue.kind.label}")
        }
    }
}

/** 1日まとめての確認（終わった日の、滞在・移動と残りの候補に「正しい」の印を付ける） */
@Composable
private fun DayReviewCard(review: DayReview, onConfirm: () -> Unit, onClear: () -> Unit) {
    StatsCard {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (review.state == DayState.CONFIRMED) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Text(
                    when (review.state) {
                        DayState.NONE -> "1日まとめて確認"
                        DayState.CONFIRMED -> "この日は確認済みです"
                        DayState.CHANGED -> "確認したあとに変わったところがあります"
                    },
                    style = MaterialTheme.typography.titleSmall
                )
            }
            val contents = listOfNotNull(
                "滞在${review.visits}件".takeIf { review.visits > 0 },
                "移動${review.trips}件".takeIf { review.trips > 0 },
                "確認候補${review.candidates}件".takeIf { review.candidates > 0 }
            ).joinToString("・")
            Text(
                if (review.state == DayState.CONFIRMED) "$contents。滞在や移動が変わったら、ここで知らせます"
                else "タイムラインを見て合っていれば、${contents}に「正しい」の印を付けます。記録は変わりません",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp)
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (review.state != DayState.NONE) TextButton(onClick = onClear) { Text("確認を取り消す") }
                if (review.state != DayState.CONFIRMED) {
                    TextButton(onClick = onConfirm) {
                        Text(if (review.state == DayState.CHANGED) "もう一度まとめて確認" else "この日をまとめて確認")
                    }
                }
            }
        }
    }
}
