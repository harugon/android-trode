package com.harugon.trode.ui

import com.harugon.trode.timeline.VisitSpan

/** 編集画面の保存の状態（閉じる・もう一度保存する・読み直す、を決める） */
sealed interface VisitSave {
    /** 操作を受け付けないか（保存した後は、画面が閉じるか次の画面へ移るのを待っている） */
    val isBusy: Boolean get() = this == Saving || this is Saved

    data object Idle : VisitSave

    /** 保存中（続けて押しても1回だけ保存する） */
    data object Saving : VisitSave

    /** 保存できなかった（入力は残し、同じ内容でもう一度保存できる） */
    data class Failed(val message: String) : VisitSave

    /** 開いている間に対象の記録が変わった（古い範囲で上書きしないよう、読み直してから確かめてもらう） */
    data object Stale : VisitSave

    /** 保存した（[next] は、続けて滞在先を選ぶ滞在の始まり。なければ編集を閉じる） */
    data class Saved(val next: Long? = null) : VisitSave
}

/** 編集の計算に渡す、滞在の範囲と場所 */
internal val TimelineItem.span: VisitSpan get() = VisitSpan(startTime, endTime, placeId, isOngoing)

/**
 * 編集を始めたときの区間 [targets]（時刻順に続くもの）が、今の一覧 [now] でも同じなら、今のものを返す（変わっていれば null）
 *
 * 進行中の区間は終わりが伸び続けるので、続いている間は同じものとみなす。初めての場所の滞在には、後から場所が付くことがある。
 */
internal fun unchanged(targets: List<TimelineItem>, now: List<TimelineItem>): List<TimelineItem>? {
    if (targets.isEmpty()) return targets
    val found = now.filter { it.startTime < targets.last().endTime && it.endTime > targets.first().startTime }.sortedBy { it.startTime }
    return found.takeIf {
        found.size == targets.size && targets.zip(found).all { (old, new) ->
            old.kind == new.kind && old.startTime == new.startTime &&
                    (old.placeId == null || old.placeId == new.placeId) &&
                    if (old.isOngoing) new.isOngoing else old.endTime == new.endTime
        }
    }
}
