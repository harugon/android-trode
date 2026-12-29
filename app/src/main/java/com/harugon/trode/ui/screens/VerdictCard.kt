package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DetailQuestion
import com.harugon.trode.ui.PlaceCheck
import com.harugon.trode.ui.TimelineItem

/** 自動で決めた場所・移動手段・路線に「合っている」「修正する」と答える操作 */
internal class VerdictActions(
    val onPlaceCorrect: (TimelineItem) -> Unit = {},
    /** 修正する（本当の場所を選ぶ） */
    val onPlaceWrong: (TimelineItem) -> Unit = {},
    /** 修正する（場所・時刻・区切りのどこが違うかを選ぶ） */
    val onStayWrong: (TimelineItem) -> Unit = {},
    val onPlaceRestore: (TimelineItem, PlaceCheck.Denied) -> Unit = { _, _ -> },
    val onRailCorrect: (RailCheck) -> Unit = {},
    /** 修正する・決めきれない（本当に乗った路線を選ぶ） */
    val onRailFix: (RailCheck) -> Unit = {},
    val onRailReset: (RailCheck) -> Unit = {},
    /** 「記録の確認」でも聞いている判定（移動手段・場所を決めていない滞在など）で合っている */
    val onQuestionCorrect: (DetailQuestion) -> Unit = {},
    /** 修正する（本当の移動手段を選ぶ） */
    val onTripWrong: (TimelineItem) -> Unit = {},
    val onVehicle: (TimelineItem, VehicleKind) -> Unit = { _, _ -> },
    /** 今回は保留する */
    val onHold: (DetailQuestion) -> Unit = {}
)

/**
 * 滞在の場所の「合っている」「修正する」（ユーザーが選んだ場所には出さない）
 *
 * 場所を特定できていなければ、合っているかは聞かず、選べるようにだけする。
 * 滞在していたかを聞くとき（[QualityKind.VISIT]）は、「修正する」で場所だけでなく、時刻や区切りの直し方も選べる画面を開く。
 *
 * @param question 「記録の確認」でも聞いているもの（場所を決めていない滞在・自分で決めた場所の滞在でも、動きがおかしければ聞く）
 */
@Composable
internal fun PlaceVerdict(item: TimelineItem, check: PlaceCheck, actions: VerdictActions, question: DetailQuestion? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val placed = item.placeId != null && !item.isPlaceChosen
        val asksStay = question?.issue?.kind == QualityKind.VISIT
        val fix = { if (asksStay) actions.onStayWrong(item) else actions.onPlaceWrong(item) }
        @Composable
        fun Settled(text: String) = VerdictCard(text) {
            TextButton(onClick = fix) { Text("修正する") }
        }
        when {
            asksStay && !question.confirmed && !check.confirmed ->
                VerdictCard(questionText(QualityKind.VISIT), question.issue.reasons.ifEmpty { check.reasons }, question.issue.reason) {
                    AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = fix)
                    HoldButton(question, actions)
                }
            // 住所しか分かっていない場所には、合っているかを聞かない（候補があって確かめたいときだけ、決めないままにもできる）
            placed && !check.named && item.isPlaceUnknown ->
                VerdictCard(if (check.confirmed) "滞在先を決めずに、確認済みにしました" else UNKNOWN_PLACE, note = question?.issue?.reason.takeIf { !check.confirmed }) {
                    FilledTonalButton(onClick = fix) { Text(CHOOSE_PLACE) }
                    if (question != null && !check.confirmed) {
                        OutlinedButton(onClick = { actions.onPlaceCorrect(item) }) { Text(KEEP_UNKNOWN) }
                        HoldButton(question, actions)
                    }
                }
            placed && !check.named && !check.confirmed ->
                VerdictCard("自動で決めた場所です。合っていますか？", check.reasons, question?.issue?.reason) {
                    AnswerButtons(onCorrect = { actions.onPlaceCorrect(item) }, onFix = fix)
                    HoldButton(question, actions)
                }
            question?.confirmed == false && !check.confirmed -> VerdictCard("この滞在は合っていますか？", question.issue.reasons, question.issue.reason) {
                AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = fix)
                HoldButton(question, actions)
            }
            placed -> Settled(if (check.named) "手動で決めた場所です" else "合っていると確かめた場所です")
            question != null -> Settled("合っていると確かめた滞在です")
        }
        if (!item.isPlaceChosen) check.denied.forEach { denied ->
            VerdictCard("「${denied.name}」ではないと記録しました") {
                TextButton(onClick = { actions.onPlaceRestore(item, denied) }) { Text("取り消す") }
            }
        }
    }
}

/** 移動手段と、電車か車か（「記録の確認」でも聞いているときだけ出す。路線は [RailVerdictCard]） */
@Composable
internal fun TripVerdict(item: TimelineItem, question: DetailQuestion, actions: VerdictActions) {
    val issue = question.issue
    when (issue.kind) {
        QualityKind.MODE ->
            if (question.confirmed) VerdictCard("「${issue.title}」で合っていると確かめました") {
                TextButton(onClick = { actions.onTripWrong(item) }) { Text("修正する") }
            } else VerdictCard("「${issue.title}」と自動で決めました。合っていますか？", issue.reasons, issue.reason) {
                AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = { actions.onTripWrong(item) })
                HoldButton(question, actions)
            }
        QualityKind.VEHICLE -> VerdictCard("電車か車か決めきれませんでした", issue.reasons, issue.reason) {
            VehicleKind.entries.forEach { kind -> OutlinedButton(onClick = { actions.onVehicle(item, kind) }) { Text(kind.label) } }
            HoldButton(question, actions)
        }
        else -> Unit
    }
}

/** 移動の路線の「合っている」「修正する」（[question] は「記録の確認」でも聞いているもの） */
@Composable
internal fun RailVerdictCard(check: RailCheck, actions: VerdictActions, question: DetailQuestion? = null) {
    val current = check.current
    when {
        current != null && check.confirmed -> VerdictCard("「$current」に乗ったと確かめました") {
            TextButton(onClick = { actions.onRailFix(check) }) { Text("修正する") }
            TextButton(onClick = { actions.onRailReset(check) }) { Text("自動に戻す") }
        }
        current != null -> VerdictCard("「$current」と自動で決めました。合っていますか？", check.reasons) {
            AnswerButtons(onCorrect = { actions.onRailCorrect(check) }, onFix = { actions.onRailFix(check) })
        }
        check.removed -> VerdictCard("この移動には、鉄道の路線を付けていません") {
            TextButton(onClick = { actions.onRailReset(check) }) { Text("取り消す") }
        }
        else -> VerdictCard(
            if (check.wrong) "どの路線に乗ったか分かれば選べます" else "どの路線に乗ったか決めきれませんでした",
            note = question?.issue?.reason
        ) {
            OutlinedButton(onClick = { actions.onRailFix(check) }) { Text("路線を選ぶ") }
            HoldButton(question, actions)
            if (check.wrong) TextButton(onClick = { actions.onRailReset(check) }) { Text("取り消す") }
        }
    }
}

/** 自動で決めたものに答えるボタン（タイムラインの詳細と「記録の確認」で同じものを使う。[spoken] は、読み上げでどれの答えか分かるようにする言葉） */
@Composable
internal fun AnswerButtons(spoken: String? = null, onCorrect: () -> Unit, onFix: () -> Unit) {
    fun described(label: String) = if (spoken == null) Modifier else Modifier.semantics { contentDescription = "$spoken、$label" }
    FilledTonalButton(onClick = onCorrect, modifier = described(CORRECT)) { Text(CORRECT) }
    OutlinedButton(onClick = onFix, modifier = described(FIX)) { Text(FIX) }
}

/** 今回は答えずに、「記録の確認」の「保留」に移す */
@Composable
private fun HoldButton(question: DetailQuestion?, actions: VerdictActions) {
    if (question?.isOpen == true) TextButton(onClick = { actions.onHold(question) }) { Text("今回は保留する") }
}

/** 特定できていない場所の言い方（タイムラインの詳細・「記録の確認」・「滞在先を変更」で同じものを使う） */
internal const val UNKNOWN_PLACE = "滞在先を特定できていません"
internal const val CHOOSE_PLACE = "場所を選ぶ"
internal const val KEEP_UNKNOWN = "このままでよい"

private const val CORRECT = "合っている"
private const val FIX = "修正する"

/** 自動で決めた理由（1行に1つ） */
@Composable
internal fun ReasonLines(reasons: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        reasons.forEach { reason ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** @param note 確かめてほしいわけ */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VerdictCard(text: String, reasons: List<String> = emptyList(), note: String? = null, buttons: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (reasons.isNotEmpty()) ReasonLines(reasons, Modifier.padding(top = 6.dp, bottom = 2.dp))
            if (!note.isNullOrEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
    }
}
