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
import com.harugon.trode.R
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.i18n.txt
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
    EditorScaffold(title = txt(R.string.check_stay), subtitle = null, onClose = onClose, save = save, onReload = onReload) {
        // 場所と時刻は、すぐ下のこのまとまりに出す（見出しには重ねない）
        item(key = "visit") { VisitHeader(item, zone) }
        if (loading) {
            item(key = "loading") { LoadingRow(txt(R.string.checking_what_to_confirm)) }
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
            item(key = "correct") { EditorItem(0, 1, Icons.Default.Check, txt(R.string.correct), txt(R.string.marks_it_as_checked_with_the_same_place), actions.correct) }
        }
        editorSection(txt(R.string.fix_what_is_wrong), txt(R.string.you_can_check_on_the_next_screen_before))
        fixes(
            listOf(
                Fix(Icons.Default.AddLocationAlt, txt(R.string.i_was_at_another_place), txt(R.string.choose_the_place_again), actions.assignPlace),
                Fix(
                    Icons.Default.AccessTime, txt(R.string.the_time_is_wrong),
                    if (item.isOngoing) txt(R.string.you_are_still_here_so_only_the_arrival_2) else txt(R.string.change_the_arrival_and_departure_times), actions.retime
                ),
                if (VisitEdits.splitRange(item.span) == null) Fix(Icons.AutoMirrored.Filled.CallSplit, txt(R.string.i_moved_to_another_place_partway), txt(R.string.stays_shorter_than_2_minutes_cant_be), null)
                else Fix(Icons.AutoMirrored.Filled.CallSplit, txt(R.string.i_moved_to_another_place_partway), txt(R.string.split_into_two_at_the_time_you_moved), actions.split),
                if (sides.isEmpty()) Fix(Icons.Default.JoinFull, txt(R.string.it_was_part_of_the_stay_before_or_after), txt(R.string.there_are_no_stays_to_join_before_or_2), null)
                else Fix(Icons.Default.JoinFull, txt(R.string.it_was_part_of_the_stay_before_or_after), txt(R.string.join_with, sides.joinToString(txt(R.string.or)) { txt(R.string.quoted, detailTitle(it)) }), actions.join),
                // 並んだ・待った時間を滞在と呼ぶかは人によって違うので、わけは聞かずに、記録をどうするかだけを選んでもらう
                Fix(
                    Icons.AutoMirrored.Filled.DirectionsWalk, txt(R.string.i_was_on_the_way),
                    if (item.isOngoing) txt(R.string.cant_be_changed_during_the_stay_you_can) else txt(R.string.remove_the_stay_and_add_it_to_the_trips),
                    actions.makeTrip.takeUnless { item.isOngoing }
                )
            )
        )
        if (issue != null) {
            editorSection(txt(R.string.if_you_cant_decide))
            item(key = "hold") { EditorItem(0, 1, Icons.Default.Schedule, txt(R.string.put_off_for_now), txt(R.string.records_arent_changed_you_can_check_it), actions.hold) }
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
