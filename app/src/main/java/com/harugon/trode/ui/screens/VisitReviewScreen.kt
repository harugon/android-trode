package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.JoinFull
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.VisitEdits
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.VisitNeighbors
import com.harugon.trode.ui.VisitSave
import com.harugon.trode.ui.span

/** 滞在の確認から選ぶ答え（[correct]・[hold] はその場で保存し、ほかは直す画面を開く） */
internal class VisitReviewActions(
    val correct: () -> Unit = {},
    val assignPlace: () -> Unit = {},
    val retime: () -> Unit = {},
    val split: () -> Unit = {},
    val join: () -> Unit = {},
    val makeTrip: () -> Unit = {},
    val hold: () -> Unit = {}
)

/**
 * 滞在の確認（「ここに滞在していましたか？」）
 *
 * 場所が違うことと、滞在の時刻や区切りが違うことは別なので、違うところを先に選んでから、それに合う編集画面を開く。
 *
 * @param issue まだ答えていない確認（確かめたあとで直すときは null。「合っている」「今回は保留する」は出さない）
 * @param loading [issue] があるかを、まだ調べているか（質問が出ると下の項目が動いて押し間違えるので、調べ終えるまで何も選ばせない）
 */
@Composable
internal fun VisitReviewScreen(
    item: TimelineItem,
    neighbors: VisitNeighbors,
    issue: QualityIssue?,
    actions: VisitReviewActions,
    onClose: () -> Unit,
    save: VisitSave = VisitSave.Idle,
    onReload: () -> Unit = {},
    loading: Boolean = false
) {
    val zone = LocalAppClock.current.zone()
    val sides = listOfNotNull(neighbors.previous, neighbors.next)
    EditorScaffold(title = "滞在の確認", subtitle = null, onClose = onClose, save = save, onReload = onReload) {
        // 場所と時刻は、すぐ下のこのまとまりに出す（見出しには重ねない）
        item(key = "visit") { VisitHeader(item, zone) }
        if (loading) {
            item(key = "loading") { LoadingRow("確かめることを調べています…") }
            return@EditorScaffold
        }
        if (issue != null) {
            editorSection(questionText(QualityKind.VISIT))
            if (issue.reason.isNotEmpty() || issue.reasons.isNotEmpty()) item(key = "reason") {
                Column {
                    if (issue.reason.isNotEmpty()) EditorNote(issue.reason)
                    if (issue.reasons.isNotEmpty()) ReasonLines(issue.reasons, Modifier.padding(start = 4.dp, bottom = 8.dp))
                }
            }
            item(key = "correct") { EditorItem(0, 1, Icons.Default.Check, "合っている", "場所も時刻も、このままで確認済みにします", actions.correct) }
        }
        editorSection("違うところを直す", "次の画面で確かめてから保存します")
        fixes(
            listOf(
                Fix(Icons.Default.AddLocationAlt, "別の場所にいた", "滞在先を選び直します", actions.assignPlace),
                Fix(
                    Icons.Default.AccessTime, "滞在時間が違う",
                    if (item.isOngoing) "滞在中なので、到着の時刻だけ直せます" else "到着と出発の時刻を直します", actions.retime
                ),
                if (VisitEdits.splitRange(item.span) == null) Fix(Icons.AutoMirrored.Filled.CallSplit, "途中で別の場所へ移った", "2分に満たない滞在は分割できません", null)
                else Fix(Icons.AutoMirrored.Filled.CallSplit, "途中で別の場所へ移った", "移った時刻で2件に分け、後半の滞在先を選びます", actions.split),
                if (sides.isEmpty()) Fix(Icons.Default.JoinFull, "前後の滞在の続きだった", "この日の前後に、結合できる滞在がありません", null)
                else Fix(Icons.Default.JoinFull, "前後の滞在の続きだった", "${sides.joinToString("か") { "「${detailTitle(it)}」" }}とまとめます", actions.join),
                // 並んだ・待った時間を滞在と呼ぶかは人によって違うので、わけは聞かずに、記録をどうするかだけを選んでもらう
                Fix(
                    Icons.AutoMirrored.Filled.DirectionsWalk, "移動の途中だった",
                    if (item.isOngoing) "滞在中は変更できません。出発してから選べます" else "滞在をやめて、前後の移動に含めます",
                    actions.makeTrip.takeUnless { item.isOngoing }
                )
            )
        )
        if (issue != null) {
            editorSection("決められないとき")
            item(key = "hold") { EditorItem(0, 1, Icons.Default.Schedule, "今回は保留する", "記録は変えません。「保留」からいつでも確かめられます", actions.hold) }
        }
    }
}

/** 違うところの1つと、その直し方（[onClick] が null なら直せない項目で、[detail] にそのわけを書く） */
private class Fix(val icon: ImageVector, val title: String, val detail: String, val onClick: (() -> Unit)?)

private fun LazyListScope.fixes(fixes: List<Fix>) = fixes.forEachIndexed { i, fix ->
    item(key = fix.title) {
        EditorItem(i, fixes.size, fix.icon, fix.title, fix.detail, fix.onClick, trailing = fix.onClick?.let {
            { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) }
        })
    }
}
