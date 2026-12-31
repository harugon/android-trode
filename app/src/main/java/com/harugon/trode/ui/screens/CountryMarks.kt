package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.countryName
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.LocalPlace
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import java.time.Instant
import java.time.ZoneId

/**
 * 一覧に挟む、国の名前の行
 *
 * @property place その所の国とタイムゾーン
 * @property time 名前に添える日付と、時差を求める時刻
 */
internal data class CountryMark(val place: LocalPlace, val time: Long)

/** 区間の上下に挟む、国の名前の行（なければ null） */
internal data class CountryMarks(val above: CountryMark? = null, val below: CountryMark? = null)

/**
 * 1日の区間 [items]（新しい順）の、どこに国の名前を挟むか（挟む区間の番号ごと）
 *
 * - 国や時差の違う所へ移った区間（飛行機など）の、上に着いた所、下に出た所を出す。
 * - そういう区間のない日は、端末と違う国・時差の所にいた日だけ、いちばん上に出す（時刻が端末の時計と違うことが分かるように）。
 * - 端末と同じ国・時差の所だけにいた日は、何も出さない（区間に国が付いていない。LocalZones.ofDay）。
 */
internal fun countryMarks(items: List<TimelineItem>): Map<Int, CountryMarks> {
    fun differs(a: LocalPlace?, at: Long, b: LocalPlace?, bt: Long) =
        a != null && b != null && (a.country != b.country || a.offsetAt(at) != b.offsetAt(bt))

    val result = LinkedHashMap<Int, CountryMarks>()
    items.forEachIndexed { i, item ->
        if (item.changesPlace) {
            result[i] = CountryMarks(CountryMark(item.endPlace!!, item.endTime), CountryMark(item.startPlace!!, item.startTime))
            return@forEachIndexed
        }
        // 移動の記録がないまま国が変わっていたら（前の区間の終わりと、次の区間の始まりが違う）、境に両方を出す
        val later = items.getOrNull(i - 1)
        if (later != null && differs(later.startPlace, later.startTime, item.endPlace, item.endTime)) {
            val before = result[i - 1]
            if (before == null) result[i - 1] = CountryMarks(below = CountryMark(later.startPlace!!, later.startTime))
            result[i] = CountryMarks(above = CountryMark(item.endPlace!!, item.endTime))
        }
    }
    if (result.isEmpty()) items.firstOrNull()?.let { item -> item.endPlace?.let { result[0] = CountryMarks(above = CountryMark(it, item.endTime)) } }
    return result
}

/** 端末の時計との時差（例: 日本より17時間遅れ。同じなら null） */
internal fun timeDifference(mark: CountryMark, device: ZoneId, home: String?): String? {
    val seconds = mark.place.offsetAt(mark.time) - LocalPlace.offsetOf(device, mark.time)
    if (seconds == 0) return null
    val length = UiFormats.duration(kotlin.math.abs(seconds) * 1_000L)
    val name = home?.takeIf { it != mark.place.country }?.let { countryName(it, textLocale()) }
    return when {
        name != null -> txt(if (seconds < 0) R.string.time_behind else R.string.time_ahead, name, length)
        else -> txt(if (seconds < 0) R.string.time_behind_device else R.string.time_ahead_device, length)
    }
}

/** 国の名前の行（例: アメリカ合衆国　12月30日(水)・日本より17時間遅れ） */
@Composable
internal fun CountryMarkRow(mark: CountryMark, modifier: Modifier = Modifier) {
    val device = LocalAppClock.current.zone()
    val home = remember(device) { deviceCountry(device) }
    val name = mark.place.country?.let { countryName(it, textLocale()) } ?: txt(R.string.unknown_country)
    val date = dayFormat.format(Instant.ofEpochMilli(mark.time).atZone(mark.place.zone))
    val detail = listOfNotNull(date, timeDifference(mark, device, home)).joinToString(txt(R.string.dot_separator))
    Layout(
        content = {
            Column {
                Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(detail, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        },
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            // 読み上げでは「国の名前、日付、時差」を1つの見出しとして読む（見出しごとに移動できる）
            .semantics(mergeDescendants = true) { heading() }
    ) { (text, lead, rest), constraints ->
        // 文字に先に幅を使わせ、線は余った分だけにする（線と分け合うと、余裕があっても文字が折り返す）
        val space = 12.dp.roundToPx()
        val left = 16.dp.roundToPx()
        val words = text.measure(constraints.copy(minWidth = 0, minHeight = 0, maxWidth = (constraints.maxWidth - left - space).coerceAtLeast(0)))
        val first = lead.measure(Constraints(maxWidth = left))
        val start = left + space + words.width + space
        val line = if (start < constraints.maxWidth) rest.measure(Constraints(maxWidth = constraints.maxWidth - start)) else null
        layout(constraints.maxWidth, words.height) {
            first.placeRelative(0, (words.height - first.height) / 2)
            words.placeRelative(left + space, 0)
            line?.placeRelative(start, (words.height - line.height) / 2)
        }
    }
}

/** 端末のタイムゾーンの国（ISO の2文字。国に属さないタイムゾーンなら null） */
private fun deviceCountry(zone: ZoneId): String? =
    runCatching { android.icu.util.TimeZone.getRegion(zone.id) }.getOrNull()?.takeIf { it.length == 2 }

/** 区間の始まりの時刻を出すタイムゾーン（現地。端末と同じ所だけにいた日は [device]） */
internal fun TimelineItem.startZone(device: ZoneId): ZoneId = startPlace?.zone ?: device

/** 区間の終わりの時刻を出すタイムゾーン */
internal fun TimelineItem.endZone(device: ZoneId): ZoneId = endPlace?.zone ?: device

/**
 * [item] を直す・くわしく見る画面で、時刻を現地時間で出す（一覧に出した時刻とそろえる）
 *
 * 画面の部品は [LocalAppClock] のタイムゾーンで時刻を出し、選んだ時刻もそのタイムゾーンで読むので、時計ごと差し替える。
 */
@Composable
internal fun ItemClock(item: TimelineItem?, content: @Composable () -> Unit) {
    val clock = LocalAppClock.current
    val zone = item?.startPlace?.zone
    if (zone == null) return content()
    val local = remember(clock, zone) { object : AppClock by clock { override fun zone(): ZoneId = zone } }
    CompositionLocalProvider(LocalAppClock provides local, content = content)
}
