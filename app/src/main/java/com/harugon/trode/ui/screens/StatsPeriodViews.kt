package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.RecordSource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ToggleButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.PeriodSummary
import com.harugon.trode.timeline.StatsPeriod
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.UiFormats
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val shortDate by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_mmm_d), textLocale()) }
private val monthDay by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }

/**
 * 日・週・月・年の切り替え（Material 3 Expressive のつながったボタンの組）
 *
 * 選んだボタンは角が丸く膨らみ、押している間は形が縮む。読み上げでは一つだけ選べる項目（ラジオボタン）として扱う
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StatsPeriodSelector(selected: StatsPeriod, onSelect: (StatsPeriod) -> Unit) {
    val periods = StatsPeriod.entries
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        periods.forEachIndexed { index, period ->
            ToggleButton(
                checked = period == selected,
                onCheckedChange = { checked -> if (checked) onSelect(period) },
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    periods.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            ) { Text(period.label, maxLines = 1) }
        }
    }
}

/** Trode の記録と取り込んだ記録の両方がある期間で、どちらを見るかの切り替え（足し合わせた数字は出さない） */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RecordSourceSelector(selected: RecordSource, onSelect: (RecordSource) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        RecordSource.entries.forEach { source ->
            ToggleButton(
                checked = source == selected,
                onCheckedChange = { checked -> if (checked) onSelect(source) },
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
                shapes = if (source == RecordSource.entries.first()) ButtonGroupDefaults.connectedLeadingButtonShapes()
                else ButtonGroupDefaults.connectedTrailingButtonShapes()
            ) {
                Text(
                    when (source) {
                        RecordSource.TRODE -> txt(R.string.recorded_by_trode)
                        RecordSource.GOOGLE_TIMELINE -> txt(R.string.google_timeline)
                    },
                    maxLines = 1
                )
            }
        }
    }
}

/** 見ているのが Google タイムラインから取り込んだ記録だと知らせる1行（タイムラインの1日・統計で使う） */
@Composable
internal fun ImportedRecordsNote(modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(Icons.Default.History, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(txt(R.string.records_imported_from_google_timeline), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** 期間の見出し（例: 2026年12月8日(火)、2026年 12月7日(月)〜12月13日(日)、2026年12月、2026年） */
internal fun periodTitle(period: StatsPeriod, first: LocalDate, last: LocalDate): String = when (period) {
    StatsPeriod.DAY -> DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()).format(first)
    StatsPeriod.WEEK -> txt(R.string.week_range, first.year, monthDay.format(first), monthDay.format(last))
    StatsPeriod.MONTH -> txt(R.string.year_month, first.year, monthText(first.monthValue))
    StatsPeriod.YEAR -> txt(R.string.year_number, first.year)
}

/** 今日を含む期間の呼び方（「今日に戻る」などのボタン） */
internal val StatsPeriod.currentLabel: String
    get() = when (this) {
        StatsPeriod.DAY -> txt(R.string.today)
        StatsPeriod.WEEK -> txt(R.string.this_week)
        StatsPeriod.MONTH -> txt(R.string.this_month)
        StatsPeriod.YEAR -> txt(R.string.this_year)
    }

/**
 * 期間の見出し（前・次の期間へ。日の統計も前後の日へ移れる）
 *
 * 今日を含む期間より先へは進めない。今の期間でないときは、右に「今日」「今週」などのボタンを出して1回で戻れるようにする
 * （タイムラインの日付の切り替えと同じ）。
 *
 * @param onCurrent 今日を含む期間に戻る（null ならボタンを出さない）
 */
@Composable
fun StatsPeriodHeader(
    period: StatsPeriod,
    first: LocalDate,
    last: LocalDate,
    onShift: (Long) -> Unit,
    today: LocalDate = LocalAppClock.current.today(),
    onCurrent: (() -> Unit)? = null
) {
    val isCurrent = !last.isBefore(today)
    val large = LocalDensity.current.fontScale > 1.25f
    val stacked = large || period == StatsPeriod.WEEK
    val title = if (period == StatsPeriod.WEEK && first.year == last.year) {
        txt(if (large) R.string.week_heading_two_lines else R.string.week_heading, first.year, shortDate.format(first), shortDate.format(last))
    } else if (period == StatsPeriod.WEEK) {
        first.toString() + txt(R.string.newline_range_separator) + last.toString()
    } else periodTitle(period, first, last)

    @Composable
    fun Heading(modifier: Modifier) {
        Column(modifier) {
            if (isCurrent) {
                Text(period.currentLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Text(
                text = title,
                style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
    Column {
        if (stacked) Heading(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onShift(-1) }) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = txt(R.string.previous) + period.label)
            }
            if (!stacked) Heading(Modifier.weight(1f))
            if (!isCurrent && onCurrent != null) {
                TextButton(onClick = onCurrent) { Text(period.currentLabel) }
            }
            IconButton(onClick = { onShift(1) }, enabled = !isCurrent) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = txt(R.string.next_2) + period.label)
            }
        }
    }
}

/**
 * 期間の移動距離のグラフ（週・月は日ごと、年は月ごと）
 */
@Composable
fun PeriodDistanceChart(summary: PeriodSummary) {
    val max = summary.buckets.maxOfOrNull { it.summary.distanceMeters }?.takeIf { it > 0 } ?: 1.0
    val best = summary.buckets.maxByOrNull { it.summary.distanceMeters }?.takeIf { it.summary.distanceMeters > 0 }
    StatsCard {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                txt(R.string.distance_traveled_days_with_records, summary.recordedDays),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().height(120.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                summary.buckets.forEach { bucket ->
                    val ratio = (bucket.summary.distanceMeters / max).toFloat()
                    Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(ratio.coerceAtLeast(if (bucket.summary.distanceMeters > 0) 0.03f else 0.01f))
                                .background(
                                    when {
                                        // いちばん動いた日（月）は強調の色にし、下の一言と結びつける
                                        bucket == best -> MaterialTheme.colorScheme.tertiary
                                        bucket.summary.distanceMeters > 0 -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.outlineVariant
                                    },
                                    RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
                                )
                        )
                    }
                }
            }
            // 目盛り（多いときは間引く）
            val step = when {
                summary.buckets.size <= 12 -> 1
                else -> 5
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                summary.buckets.forEachIndexed { i, bucket ->
                    Text(
                        if (i % step == 0 || step == 1) bucket.label else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            best?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(MaterialTheme.colorScheme.tertiary, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        txt(R.string.most_active, bestBucketUnit(summary), it.label, UiFormats.distance(it.summary.distanceMeters)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * 期間によく滞在した場所
 */
@Composable
fun PeriodPlacesCard(summary: PeriodSummary, onOpenPlace: (Long) -> Unit) {
    StatsCard {
        if (summary.places.isEmpty()) {
            StatsEmpty(icon = Icons.Default.LocationOff, text = txt(R.string.no_stays_in_this_period))
            return@StatsCard
        }
        val longest = summary.places.maxOf { it.durationMs }.coerceAtLeast(1L)
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            summary.places.forEachIndexed { index, p ->
                StatsPlaceRow(
                    rank = index + 1,
                    name = p.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME,
                    share = p.durationMs.toFloat() / longest,
                    supporting = placeSupporting(p.place, p.visits),
                    look = PlaceLook.of(p.place),
                    trailing = UiFormats.duration(p.durationMs),
                    onClick = p.place?.let { place -> { onOpenPlace(place.placeId) } }
                )
            }
        }
    }
}

/** グラフの棒1本の単位（年は月ごと、週・月は日ごと） */
internal fun bestBucketUnit(summary: PeriodSummary): String =
    if (ChronoUnit.DAYS.between(summary.first, summary.last) > 31) txt(R.string.unit_month) else txt(R.string.unit_day)
