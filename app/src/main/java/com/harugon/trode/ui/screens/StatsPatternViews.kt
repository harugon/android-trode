package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.PeriodKind
import com.harugon.trode.timeline.WeekActivity
import com.harugon.trode.timeline.WeekPattern
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.icon
import com.harugon.trode.ui.look
import com.harugon.trode.ui.theme.LocalActivityColors

/** 1週間の過ごし方のマスの並び（読み上げではまとめて1つの項目にする） */
internal const val WEEK_PATTERN_GRID_TAG = "week_pattern_grid"

private val DAY_LABELS by localized { listOf(txt(R.string.weekday_mon), txt(R.string.weekday_tue), txt(R.string.weekday_wed), txt(R.string.weekday_thu), txt(R.string.weekday_fri), txt(R.string.weekday_sat), txt(R.string.weekday_sun)) }

/**
 * マスの色（自宅と職場は場所の種類の色、移動は歩行の色。ほかの滞在は、テーマの色から見分けやすいものを選ぶ）
 */
@Composable
@ReadOnlyComposable
internal fun weekActivityColor(activity: WeekActivity?): Color {
    val colors = LocalActivityColors.current
    val scheme = MaterialTheme.colorScheme
    return when (activity) {
        WeekActivity.HOME -> colors.visit.color
        WeekActivity.WORK -> colors.place(PlaceLook.WORK).color
        WeekActivity.OTHER -> scheme.tertiary
        WeekActivity.MOVE -> colors.walking.color
        null -> scheme.surfaceContainerHighest
    }
}

/**
 * 1週間の過ごし方（曜日×時刻のマス。統計の月・年）
 *
 * マスは、その曜日・その時刻にいちばん長かったもの（自宅・職場・ほかの滞在・移動）の色で塗る。
 * 色だけで伝えないよう、凡例と傾向の一言を文字で添える。読み上げでは、マスの並びを1つの項目にして
 * 傾向の一言と曜日ごとの要約（例: 月曜: 移動 8時、職場 9〜18時）を読む（UI の基準の「グラフは1つの項目として読む」）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeekPatternCard(pattern: WeekPattern, modifier: Modifier = Modifier) {
    val description = listOfNotNull(txt(R.string.how_you_spend_your_week), pattern.summary).plus(pattern.dayDescriptions).joinToString(txt(R.string.sentence_separator))
    // 曜日の列の幅（文字を大きくしても「月」が切れないよう、文字の大きさから決める）
    val labelWidth = with(LocalDensity.current) { MaterialTheme.typography.labelSmall.fontSize.toDp() } * 1.8f
    StatsCard(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(WEEK_PATTERN_GRID_TAG)
                    .clearAndSetSemantics { contentDescription = description }
            ) {
                // 時刻の目盛り（0・6・12・18時）
                Row(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.width(labelWidth))
                    listOf(0, 6, 12, 18).forEach { h ->
                        Text(
                            txt(R.string.n00_2, h),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.weight(6f)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                DAY_LABELS.forEachIndexed { day, label ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.width(labelWidth)
                        )
                        pattern.cells[day].forEach { activity ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(14.dp)
                                    .padding(horizontal = 1.dp)
                                    // マスの形そのものが意味を持つ細い部品なので、角は段階を使わない（UI の基準の例外）
                                    .background(weekActivityColor(activity), RoundedCornerShape(2.dp))
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            // 凡例（色の意味を文字で伝える）
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                WeekActivity.entries.forEach { activity ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .background(weekActivityColor(activity), CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(activity.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            pattern.summary?.let {
                Spacer(modifier = Modifier.height(8.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * 場所の種類ごとの滞在（統計の週・月・年。例: 飲食 6時間・12回）
 *
 * 種類は施設名を自動で取得した場所の施設の種類から決める（自宅・職場は含めない）。
 */
@Composable
fun PlaceKindsCard(kinds: List<PeriodKind>, modifier: Modifier = Modifier) {
    StatsCard(modifier = modifier) {
        if (kinds.isEmpty()) {
            StatsEmpty(
                icon = Icons.Default.Category,
                text = txt(R.string.there_are_no_stays_at_places_with_a)
            )
            return@StatsCard
        }
        val longest = kinds.maxOf { it.durationMs }.coerceAtLeast(1L)
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            kinds.forEach { kind -> PlaceKindRow(kind = kind, share = kind.durationMs.toFloat() / longest) }
        }
    }
}

/** 場所の種類の1行（アイコン・種類・回数と場所の数・割合のメーター・時間）。行全体を1つの項目として読む */
@Composable
private fun PlaceKindRow(kind: PeriodKind, share: Float) {
    val style = placeStyle(kind.kind.look)
    val supporting = txt(R.string.visits_places, kind.visits, kind.places)
    val trailing = UiFormats.duration(kind.durationMs)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = txt(R.string.date_range_duration, kind.kind.label, supporting, trailing) },
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlaceIcon(kind.kind.look, size = 32.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                kind.kind.label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                supporting,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(6.dp))
            ShareMeter(share = share, color = style.color, track = style.containerColor())
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(trailing, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}
