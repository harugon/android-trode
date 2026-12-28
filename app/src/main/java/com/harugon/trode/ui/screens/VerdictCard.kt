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
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.ui.PlaceCheck
import com.harugon.trode.ui.TimelineItem

/** 自動で決めた場所・路線に「正しい」「正しくない」を付ける操作 */
internal class VerdictActions(
    val onPlaceCorrect: (TimelineItem) -> Unit = {},
    /** 正しくない（本当の場所を選ぶ） */
    val onPlaceWrong: (TimelineItem) -> Unit = {},
    val onPlaceRestore: (TimelineItem, PlaceCheck.Denied) -> Unit = { _, _ -> },
    val onRailCorrect: (RailCheck) -> Unit = {},
    /** 正しくない・決めきれない（本当に乗った路線を選ぶ） */
    val onRailFix: (RailCheck) -> Unit = {},
    val onRailReset: (RailCheck) -> Unit = {}
)

/** 滞在の場所の「正しい」「正しくない」（ユーザーが選んだ場所には出さない） */
@Composable
internal fun PlaceVerdict(item: TimelineItem, check: PlaceCheck, actions: VerdictActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (item.placeId != null && !item.isPlaceChosen) {
            if (check.confirmed || check.named) VerdictCard(if (check.named) "手動で決めた場所です" else "正しいと確かめた場所です") {
                TextButton(onClick = { actions.onPlaceWrong(item) }) { Text("正しくないに変える") }
            } else VerdictCard("自動で決めた場所です。合っていますか？", check.reasons) {
                AnswerButtons(onCorrect = { actions.onPlaceCorrect(item) }, onWrong = { actions.onPlaceWrong(item) })
            }
        }
        if (!item.isPlaceChosen) check.denied.forEach { denied ->
            VerdictCard("「${denied.name}」は正しくないとしました") {
                TextButton(onClick = { actions.onPlaceRestore(item, denied) }) { Text("取り消す") }
            }
        }
    }
}

/** 移動の路線の「正しい」「正しくない」 */
@Composable
internal fun RailVerdictCard(check: RailCheck, actions: VerdictActions) {
    val current = check.current
    when {
        current != null && check.confirmed -> VerdictCard("「$current」に乗ったと確かめました") {
            TextButton(onClick = { actions.onRailFix(check) }) { Text("正しくないに変える") }
            TextButton(onClick = { actions.onRailReset(check) }) { Text("自動に戻す") }
        }
        current != null -> VerdictCard("「$current」と自動で決めました。合っていますか？", check.reasons) {
            AnswerButtons(onCorrect = { actions.onRailCorrect(check) }, onWrong = { actions.onRailFix(check) })
        }
        check.removed -> VerdictCard("この移動には、鉄道の路線を付けていません") {
            TextButton(onClick = { actions.onRailReset(check) }) { Text("取り消す") }
        }
        else -> VerdictCard(if (check.wrong) "どの路線に乗ったか分かれば選べます" else "どの路線に乗ったか決めきれませんでした") {
            OutlinedButton(onClick = { actions.onRailFix(check) }) { Text("路線を選ぶ") }
            if (check.wrong) TextButton(onClick = { actions.onRailReset(check) }) { Text("取り消す") }
        }
    }
}

/** 自動で決めたものに答えるボタン（タイムラインの詳細と「記録の品質」で同じものを使う。[spoken] は、読み上げでどれの答えか分かるようにする言葉） */
@Composable
internal fun AnswerButtons(spoken: String? = null, onCorrect: () -> Unit, onWrong: () -> Unit) {
    listOf("正しい" to onCorrect, "正しくない" to onWrong).forEach { (label, onClick) ->
        OutlinedButton(onClick = onClick, modifier = if (spoken == null) Modifier else Modifier.semantics { contentDescription = "$spoken、$label" }) { Text(label) }
    }
}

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VerdictCard(text: String, reasons: List<String> = emptyList(), buttons: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (reasons.isNotEmpty()) ReasonLines(reasons, Modifier.padding(top = 6.dp, bottom = 2.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
    }
}
