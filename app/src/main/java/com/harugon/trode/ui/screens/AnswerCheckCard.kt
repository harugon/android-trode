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
import com.harugon.trode.diagnostics.AnswerCheck
import com.harugon.trode.diagnostics.AnswerCheckReader
import com.harugon.trode.diagnostics.AnswerCheckReport
import com.harugon.trode.diagnostics.AnswerScore
import com.harugon.trode.diagnostics.JudgementChange
import com.harugon.trode.diagnostics.JudgementVariant
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.AnswerCheckState
import com.harugon.trode.ui.screens.settings.SettingsCard
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val changeDay = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPANESE)
private val changeTime = DateTimeFormatter.ofPattern("H:mm", Locale.JAPANESE)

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
                DiagnosticsMessage("あなたの手直しと「合っている」の答えを正解にして、直近${AnswerCheckReader.DAYS}日の判定がどれだけ合うかを数えます。端末の中だけで計算し、記録は変えません。")
                Button(onClick = onCheck, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) { Text("答え合わせをする") }
            }
            is AnswerCheckState.Running -> Column(
                verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)
            ) {
                Text("判定し直しています（${state.done}/${state.total}日）", style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { state.done.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
            }
            AnswerCheckState.Failed -> {
                DiagnosticsMessage("答え合わせができませんでした")
                OutlinedButton(onClick = onCheck, modifier = Modifier.padding(start = 16.dp, bottom = 16.dp)) { Text("もう一度") }
            }
            is AnswerCheckState.Done -> AnswerCheckResult(state.report, onCheck)
        }
    }
}

@Composable
private fun AnswerCheckResult(report: AnswerCheckReport, onCheck: () -> Unit) {
    if (report.days == 0) {
        DiagnosticsMessage("直近${AnswerCheckReader.DAYS}日に、比べられる記録がありません")
        return
    }
    DiagnosticsRow("比べた日", "${report.days}日", "答えのある日 ${report.answeredDays}日・答え ${report.answers}件")
    if (report.answers < AnswerCheck.FEW_ANSWERS) {
        DiagnosticsMessage("答えがまだ少ないので、数字は参考程度に見てください。「記録の確認」で答えるほど確かになります。")
    }
    if (report.answers > 0) {
        val variants = JudgementVariant.entries.filter { it != JudgementVariant.DRIFT || report.driftPlaces }
        val scores = variants.map { report.scores.getValue(it) }
        ScoreHeader(variants)
        ScoreRow("滞在", variants, scores) { ratio(it.visitsFound.toLong(), it.visits.toLong()) }
        ScoreRow("余計な移動", variants, scores) { "${it.splits}件" }
        if (scores.first().notVisits > 0) ScoreRow("余計な滞在", variants, scores) { "${it.wrongVisits}件" }
        ScoreRow("消えた移動", variants, scores) { "${it.trips - it.tripsFound}件" }
        ScoreRow("到着のずれ", variants, scores) { shift(it.startErrorsMs) }
        ScoreRow("出発のずれ", variants, scores) { shift(it.endErrorsMs) }
        ScoreRow("移動手段", variants, scores) { ratio(it.rightModeMs, it.tripMs) }
    }
    Changes("散歩を残すようにして変わった移動", report.walks)
    if (report.driftPlaces) Changes("ずれも考慮すると変わる移動", report.drift)
    else DiagnosticsRow("場所ごとのずれ", "まだ分かりません", "同じ場所の2回以上の滞在で、同じ方向へのずれが見つかると比べられます")
    TextButton(onClick = onCheck, modifier = Modifier.padding(horizontal = 4.dp)) { Text("もう一度数える") }
    DiagnosticsHelp(
        "「滞在」と「移動手段」は、答えと合った割合です。「余計な移動」は、いたと答えた滞在の中に出た移動です。\n\n" +
                "前の判定は、近所の散歩を滞在に含めていたころの判定です。「ずれも考慮」は、場所ごとの位置のずれの癖を使った判定で、試しに比べているだけです。タイムラインには使っていません。\n\n" +
                "出発と到着のずれは、自分で時刻を直した滞在だけで数えた中央値です。「合っている」と答えた滞在の時刻は、そのときの判定の時刻なので使いません。\n\n" +
                "散歩を含む滞在に「合っている」と答えていると、散歩を残した判定では「余計な移動」に数えます。下の一覧で、本当に歩いたかを確かめてください。\n\n" +
                "判定には手直しを見せていません。取り込んだ日は比べません。"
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
            .clearAndSetSemantics { contentDescription = label + "。" + variants.zip(texts).joinToString("、") { (v, t) -> "${v.label} $t" } }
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
        DiagnosticsRow("変わりません", "0件")
        return
    }
    (if (all) changes else changes.take(CHANGES_SHOWN)).forEach { change ->
        DiagnosticsRow(
            "${changeDay.format(change.date)} ${time(change.trip.start, zone)}〜${time(change.trip.end, zone)}",
            "${change.trip.mode?.label.orEmpty()}が${if (change.added) "増えた" else "消えた"}"
        )
    }
    if (changes.size > CHANGES_SHOWN) {
        TextButton(onClick = { all = !all }, modifier = Modifier.padding(horizontal = 4.dp)) {
            Text(if (all) "閉じる" else "ほか ${changes.size - CHANGES_SHOWN}件を見る")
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
    return if (seconds < 60) "${seconds}秒" else "${seconds / 60}分${(seconds % 60).takeIf { it > 0 }?.let { "${it}秒" }.orEmpty()}"
}
