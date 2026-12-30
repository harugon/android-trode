package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.diagnostics.AnswerCheck
import com.harugon.trode.diagnostics.AnswerCheckReader
import com.harugon.trode.diagnostics.AnswerCheckReport
import com.harugon.trode.diagnostics.AnswerScore
import com.harugon.trode.diagnostics.JudgementChange
import com.harugon.trode.diagnostics.JudgementVariant
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.AnswerCheckState
import com.harugon.trode.ui.screens.settings.SettingsCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val changeDay by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d), textLocale()) }
private val changeTime by localized { DateTimeFormatter.ofPattern("H:mm", textLocale()) }

/** 変わった移動を、はじめに出す件数 */
private const val CHANGES_SHOWN = 5

/**
 * 答え合わせ: 自分の手直しと「合っている」の答えで、判定がどれだけ合うかを数える
 *
 * 何日分も判定し直すので、押したときだけ始める。記録・判定・手直しは変えず、何も送らない。
 */
@Composable
internal fun AnswerCheckCard(state: AnswerCheckState, onCheck: () -> Unit) {
    SettingsCard {
        when (state) {
            AnswerCheckState.Idle -> {
                DiagnosticsMessage(txt(R.string.treats_your_edits_and_correct_answers_as, AnswerCheckReader.DAYS))
                Button(onClick = onCheck, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) { Text(txt(R.string.check_against_my_answers)) }
            }
            is AnswerCheckState.Running -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)
            ) {
                Text(txt(R.string.recalculating_days, state.done, state.total), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
            }
            AnswerCheckState.Failed -> {
                DiagnosticsMessage(txt(R.string.couldnt_check_the_answers))
                OutlinedButton(onClick = onCheck, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) { Text(txt(R.string.again)) }
            }
            is AnswerCheckState.Done -> AnswerCheckResult(state.report, onCheck)
        }
    }
}

@Composable
private fun AnswerCheckResult(report: AnswerCheckReport, onCheck: () -> Unit) {
    if (report.days == 0) {
        DiagnosticsMessage(txt(R.string.no_records_to_compare_in_the_last_days, AnswerCheckReader.DAYS))
        return
    }
    DiagnosticsRow(txt(R.string.days_compared), txtCount(R.plurals.days_2, report.days, report.days), txt(R.string.days_with_answers_answers, report.answeredDays, report.answers))
    if (report.answers < AnswerCheck.FEW_ANSWERS) {
        DiagnosticsMessage(txt(R.string.there_are_still_few_answers_so_treat_the))
    }
    if (report.answers > 0) {
        val variants = JudgementVariant.entries.filter { it != JudgementVariant.DRIFT || report.driftPlaces }
        val scores = variants.map { report.scores.getValue(it) }
        ScoreHeader(variants)
        ScoreRow(txt(R.string.stay_3), variants, scores) { ratio(it.visitsFound.toLong(), it.visits.toLong()) }
        ScoreRow(txt(R.string.extra_trips), variants, scores) { txt(R.string.split_count, it.splits) }
        if (scores.first().notVisits > 0) ScoreRow(txt(R.string.extra_stays), variants, scores) { txt(R.string.split_count, it.wrongVisits) }
        ScoreRow(txt(R.string.missing_trips), variants, scores) { txt(R.string.split_count, it.trips - it.tripsFound) }
        ScoreRow(txt(R.string.arrival_error), variants, scores) { shift(it.startErrorsMs) }
        ScoreRow(txt(R.string.departure_error), variants, scores) { shift(it.endErrorsMs) }
        ScoreRow(txt(R.string.travel_mode), variants, scores) { ratio(it.rightModeMs, it.tripMs) }
    }
    Changes(txt(R.string.trips_changed_by_keeping_walks), report.walks)
    if (report.driftPlaces) Changes(txt(R.string.trips_that_change_when_drift_is), report.drift)
    else DiagnosticsRow(txt(R.string.drift_by_place), txt(R.string.not_known_yet), txt(R.string.can_be_compared_once_drift_in_the_same))
    TextButton(onClick = onCheck, modifier = Modifier.padding(horizontal = 4.dp)) { Text(txt(R.string.count_again)) }
    DiagnosticsHelp(
        txt(R.string.stay_and_travel_mode_are_the_share_that)
    )
}

@Composable
private fun ScoreHeader(variants: List<JudgementVariant>) {
    // 読み上げでは、行ごとに判定の名前を読むので、見出しは読まない
    Row(
        horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {}.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
    ) {
        Text("", Modifier.weight(LABEL_WEIGHT))
        variants.forEach {
            Text(
                it.label, Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun ScoreRow(label: String, variants: List<JudgementVariant>, scores: List<AnswerScore>, value: (AnswerScore) -> String) {
    val texts = scores.map(value)
    Row(
        horizontalArrangement = Arrangement.spacedBy(COLUMN_GAP),
        modifier = Modifier.fillMaxWidth()
            .clearAndSetSemantics { contentDescription = label + txt(R.string.sentence_separator) + variants.zip(texts).joinToString(txt(R.string.list_separator)) { (v, t) -> "${v.label} $t" } }
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(label, Modifier.weight(LABEL_WEIGHT).alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
        variants.zip(texts).forEach { (variant, text) ->
            Text(
                text, Modifier.weight(1f).alignByBaseline(), textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (variant == JudgementVariant.CURRENT) FontWeight.Bold else null
            )
        }
    }
}

@Composable
private fun Changes(title: String, changes: List<JudgementChange>) {
    var all by rememberSaveable { mutableStateOf(false) }
    val zone = LocalAppClock.current.zone()
    DiagnosticsSubheader(title)
    if (changes.isEmpty()) {
        DiagnosticsRow(txt(R.string.no_change_2), txt(R.string.n0))
        return
    }
    (if (all) changes else changes.take(CHANGES_SHOWN)).forEach { change ->
        DiagnosticsRow(
            txt(R.string.mode_time_range, changeDay.format(change.date), time(change.trip.start, zone), time(change.trip.end, zone)),
            txt(R.string.mode_changed, change.trip.mode?.label.orEmpty(), if (change.added) txt(R.string.added) else txt(R.string.removed))
        )
    }
    if (changes.size > CHANGES_SHOWN) {
        TextButton(onClick = { all = !all }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(if (all) txt(R.string.close) else txt(R.string.show_more, changes.size - CHANGES_SHOWN))
        }
    }
}

private const val LABEL_WEIGHT = 1.2f
private val COLUMN_GAP = 8.dp

private fun time(ms: Long, zone: ZoneId) = changeTime.format(Instant.ofEpochMilli(ms).atZone(zone))

private fun ratio(part: Long, whole: Long): String = if (whole == 0L) "—" else "${part * 100 / whole}%"

/** ずれの中央値（時刻を直した滞在がなければ「—」） */
private fun shift(errors: List<Long>): String {
    if (errors.isEmpty()) return "—"
    val seconds = (GeoMath.median(errors.map { it.toDouble() }) / 1000).toLong()
    return if (seconds < 60) txt(R.string.s, seconds) else txt(R.string.min_2, seconds / 60, (seconds % 60).takeIf { it > 0 }?.let { txt(R.string.s, it) }.orEmpty())
}
