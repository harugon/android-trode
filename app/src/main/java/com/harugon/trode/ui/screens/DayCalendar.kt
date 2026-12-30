package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.DayRecord
import com.harugon.trode.timeline.DayRecords
import com.harugon.trode.ui.UiFormats
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

/** カレンダーの日のマスのタグ（`day_calendar_2026-12-03` の形） */
internal fun dayCalendarTag(date: LocalDate) = "day_calendar_$date"

/**
 * 濃淡の段階ごとに、地の色へ primary を混ぜる割合（段階 1〜4）
 *
 * どちらのテーマでも、[readableOn] で選んだ文字の色が 4.5:1 以上になる値にしてある（DayCalendarColorTest）。
 * 中ほど（0.5 前後）は明るさが白・黒の文字のどちらとも近くなり読みにくいので、3段目を 0.8 まで濃くしている。
 */
internal val RECORD_LEVEL_FRACTIONS = listOf(0.15f, 0.35f, 0.8f, 1f)

/** 濃淡の段階 [level] の塗り（0 = 記録なしは地の色のまま） */
internal fun recordLevelFill(level: Int, base: Color, primary: Color): Color =
    if (level <= 0) base else lerp(base, primary, RECORD_LEVEL_FRACTIONS[level.coerceAtMost(DayRecords.LEVELS) - 1])

/** [fill] の上で読みやすい方の文字の色（ダイナミックカラーでも読めるよう、明るさの比で選ぶ） */
internal fun readableOn(fill: Color, first: Color, second: Color): Color =
    if (contrastRatio(first, fill) >= contrastRatio(second, fill)) first else second

internal fun contrastRatio(a: Color, b: Color): Float {
    val la = a.luminance()
    val lb = b.luminance()
    return (maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f)
}

private val monthTitleFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.mmmm_yyyy), textLocale()) }
private val dayLabelFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }

/** TalkBack で読む日の説明（「12月3日(水)、12.4 km、今日、表示中」の形） */
internal fun dayRecordDescription(
    date: LocalDate,
    record: DayRecord?,
    today: LocalDate,
    firstRecordedDate: LocalDate?,
    selected: Boolean
): String = buildList {
    add(dayLabelFormat.format(date))
    add(
        when {
            date.isAfter(today) -> txt(R.string.future_day)
            firstRecordedDate != null && date.isBefore(firstRecordedDate) -> txt(R.string.before_recording_started)
            record == null -> txt(R.string.loading)
            !record.recorded -> txt(R.string.no_records)
            else -> txt(R.string.traveled, UiFormats.distance(record.distanceMeters))
        }
    )
    if (date == today) add(txt(R.string.today))
    if (selected) add(txt(R.string.showing))
}.joinToString(txt(R.string.list_separator))

/**
 * 日を選ぶカレンダー（日ごとに、移動した距離で濃淡をつける）
 *
 * - 日をタップするとその日を開いて閉じる（「選択」をもう1回押す必要はない）
 * - 今日より先の日と、記録を始める前の日は選べない
 * - 濃さだけに頼らないよう、マスに距離（km）も小さく書く
 *
 * @param observeRecords 期間の日ごとの記録の量（[com.harugon.trode.ui.MainViewModel.observeDayRecords]）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayCalendarDialog(
    selectedDate: LocalDate,
    today: LocalDate,
    firstRecordedDate: LocalDate?,
    observeRecords: (LocalDate, LocalDate) -> Flow<Map<LocalDate, DayRecord>>,
    onSelect: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    var month by rememberSaveable { mutableStateOf(YearMonth.from(selectedDate)) }
    val records by remember(month) { observeRecords(month.atDay(1), month.atEndOfMonth()) }
        .collectAsState(initial = null)

    BasicAlertDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation
        ) {
            DayCalendar(
                month = month,
                onMonthChange = { month = it },
                records = records,
                selectedDate = selectedDate,
                today = today,
                firstRecordedDate = firstRecordedDate,
                onSelect = {
                    onSelect(it)
                    onDismiss()
                },
                onToday = {
                    onSelect(today)
                    onDismiss()
                },
                onDismiss = onDismiss
            )
        }
    }
}

/**
 * カレンダーの中身（ダイアログの外でテストできるよう分けてある）
 *
 * @param records 月の日ごとの記録の量（読み込み中は null）
 */
@Composable
internal fun DayCalendar(
    month: YearMonth,
    onMonthChange: (YearMonth) -> Unit,
    records: Map<LocalDate, DayRecord>?,
    selectedDate: LocalDate,
    today: LocalDate,
    firstRecordedDate: LocalDate?,
    onSelect: (LocalDate) -> Unit,
    onToday: () -> Unit,
    onDismiss: () -> Unit
) {
    val firstMonth = firstRecordedDate?.let(YearMonth::from)
    val thisMonth = YearMonth.from(today)
    var choosingYear by rememberSaveable { mutableStateOf(false) }

    Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 12.dp)) {
        // 月の切り替え（月の名前をタップすると年を選ぶ）
        val large = LocalDensity.current.fontScale > 1.25f
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { choosingYear = !choosingYear },
                modifier = (if (large) Modifier.fillMaxWidth() else Modifier.weight(1f)).semantics { heading() }
            ) {
                Text(
                    text = monthTitleFormat.format(month),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(
                    imageVector = if (choosingYear) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
                    contentDescription = if (choosingYear) txt(R.string.close_the_list_of_years) else txt(R.string.choose_a_year)
                )
            }
            IconButton(
                onClick = { onMonthChange(month.minusMonths(1)) },
                enabled = firstMonth == null || month > firstMonth
            ) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = txt(R.string.previous_month))
            }
            IconButton(onClick = { onMonthChange(month.plusMonths(1)) }, enabled = month < thisMonth) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = txt(R.string.next_month))
            }
        }

        // 月のマス・見本・年の一覧は、高さが足りなければスクロールする（横向きのスマートフォン・分割画面でも
        // すべての日を選べるように。月の切り替えと下のボタンはスクロールせずに見せたままにする）
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
        ) {
            if (choosingYear) {
                val firstYear = firstMonth?.year ?: today.year
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
                ) {
                    (today.year downTo minOf(firstYear, today.year)).forEach { year ->
                        FilterChip(
                            selected = year == month.year,
                            onClick = {
                                var target = YearMonth.of(year, month.monthValue)
                                if (target > thisMonth) target = thisMonth
                                if (firstMonth != null && target < firstMonth) target = firstMonth
                                onMonthChange(target)
                                choosingYear = false
                            },
                            label = { Text(txt(R.string.year_number, year)) }
                        )
                    }
                }
            } else {
                MonthGrid(
                    month = month,
                    records = records,
                    selectedDate = selectedDate,
                    today = today,
                    firstRecordedDate = firstRecordedDate,
                    onSelect = onSelect
                )
                CalendarLegend()
                // 大きな文字のときは、7列の丸に収まらない距離を日別の一覧に出す。
                if (large) {
                    records.orEmpty().toSortedMap().forEach { (date, record) ->
                        if (record.recorded && YearMonth.from(date) == month && date <= today &&
                            (firstRecordedDate == null || date >= firstRecordedDate)
                        ) {
                            TextButton(onClick = { onSelect(date) }, modifier = Modifier.fillMaxWidth()) {
                                Text(dayLabelFormat.format(date) + "　" + UiFormats.distance(record.distanceMeters))
                            }
                        }
                    }
                }
                DayRecords.busiest(records?.values.orEmpty())?.let { busiest ->
                    Text(
                        text = txt(R.string.most_traveled_day_this_month, dayLabelFormat.format(busiest.date), UiFormats.distance(busiest.distanceMeters)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onToday, enabled = selectedDate != today) { Text(txt(R.string.today)) }
            TextButton(onClick = onDismiss) { Text(txt(R.string.close)) }
        }
    }
}

/** 月のマス（月曜はじまり） */
@Composable
private fun MonthGrid(
    month: YearMonth,
    records: Map<LocalDate, DayRecord>?,
    selectedDate: LocalDate,
    today: LocalDate,
    firstRecordedDate: LocalDate?,
    onSelect: (LocalDate) -> Unit
) {
    // 曜日の見出し（TalkBack では各日の説明に曜日が入るので読まない）
    Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp).clearAndSetSemantics {}) {
        DayRecords.weekOf(month.atDay(1)).forEach { day ->
            Text(
                text = day.dayOfWeek.getDisplayName(TextStyle.NARROW, textLocale()),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
        }
    }
    DayRecords.monthCells(month).chunked(7).forEach { week ->
        Row(modifier = Modifier.fillMaxWidth()) {
            week.forEach { date ->
                if (date == null) {
                    Spacer(modifier = Modifier.weight(1f))
                } else {
                    CalendarDay(
                        date = date,
                        record = records?.get(date),
                        enabled = !date.isAfter(today) && (firstRecordedDate == null || !date.isBefore(firstRecordedDate)),
                        selected = date == selectedDate,
                        description = dayRecordDescription(date, records?.get(date), today, firstRecordedDate, date == selectedDate),
                        isToday = date == today,
                        onClick = { onSelect(date) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/** 日のマス（丸の濃さが移動した距離。日付の下に km を小さく書く） */
@Composable
private fun CalendarDay(
    date: LocalDate,
    record: DayRecord?,
    enabled: Boolean,
    selected: Boolean,
    description: String,
    isToday: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val base = AlertDialogDefaults.containerColor
    val level = if (enabled) DayRecords.levelOf(record) else 0
    val fill = recordLevelFill(level, base, colors.primary)
    val content = when {
        // 選べない日は outline（文字を alpha で薄くしない。無効の部品はコントラストの基準の外）
        !enabled -> colors.outline
        level == 0 -> colors.onSurfaceVariant
        else -> readableOn(fill, colors.onSurface, colors.onPrimary)
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .height(52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = txt(R.string.open_this_day), onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }
            .testTag(dayCalendarTag(date))
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(fill)
                .then(
                    when {
                        // 表示中の日は太い輪、今日は細い輪（色だけで分けず、輪の太さでも分ける）
                        selected -> Modifier.border(3.dp, colors.onSurface, CircleShape)
                        isToday -> Modifier.border(1.dp, colors.primary, CircleShape)
                        else -> Modifier
                    }
                )
                .clearAndSetSemantics {}
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected || isToday) FontWeight.Bold else null,
                color = content
            )
            if (enabled && LocalDensity.current.fontScale <= 1.25f) {
                record?.takeIf { it.recorded }?.let { DayRecords.shortDistance(it.distanceMeters) }?.let { km ->
                    Text(text = km, style = MaterialTheme.typography.labelSmall, color = content)
                }
            }
        }
    }
}

/** 濃淡の見本（段階ごとの距離） */
@Composable
private fun CalendarLegend() {
    val colors = MaterialTheme.colorScheme
    val base = AlertDialogDefaults.containerColor
    val labels = listOf(txt(R.string.under_2_km), txt(R.string.under_6_km), txt(R.string.under_10_km), txt(R.string.n10_km_or_more))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .semantics(mergeDescendants = true) {}
    ) {
        Text(txt(R.string.distance_traveled_numbers_are_km), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        labels.forEachIndexed { i, label ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(recordLevelFill(i + 1, base, colors.primary))
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}
