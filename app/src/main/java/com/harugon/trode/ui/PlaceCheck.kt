package com.harugon.trode.ui

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.timeline.PlaceFeedback
import com.harugon.trode.timeline.PlaceLookup

/**
 * 滞在の場所に付けた「合っている」「現在の候補ではない」
 *
 * @property confirmed 今の場所で「合っている」とした（1日まとめての確認も含む。「今回は保留する」は含まない）
 * @property named この滞在でできた場所に、ユーザーが名前（店）を付けた（自動で当てはめた場所とは扱わず、正しいかを聞かない）
 * @property reasons 今の場所を自動で選んだ理由（短い文）
 * @property lookup 場所の名前が分からないときの、施設名の調べ具合（名前が分かっているか、まだ読めていなければ null）
 * @property denied この滞在について「現在の候補ではない」とした場所（元に戻せるように残す。あとで選び直した今の場所は入れない）
 */
data class PlaceCheck(
    val confirmed: Boolean = false, val named: Boolean = false, val denied: List<Denied> = emptyList(), val reasons: List<String> = emptyList(),
    val lookup: PlaceLookup? = null
) {

    /** @property markIds 「現在の候補ではない」の印（消すと元に戻る） */
    data class Denied(val name: String, val markIds: List<Long>)

    companion object {
        /** @param nameOf 場所の名前（消された場所は null） */
        suspend fun of(
            item: TimelineItem, marks: List<ConfirmationEntity>, named: Boolean, reasons: List<String>, nameOf: suspend (Long) -> String?
        ): PlaceCheck {
            val own = marks.filter { it.placeId != null && PlaceFeedback.covers(it, item.startTime, item.endTime) }
            return PlaceCheck(
                confirmed = own.any { (it.target == ConfirmationEntity.VISIT || it.target == ConfirmationEntity.DAY_VISIT) && it.placeId == item.placeId },
                named = named,
                reasons = reasons,
                denied = own.filter { it.target == ConfirmationEntity.VISIT_NOT && it.placeId != item.placeId }.groupBy { it.placeId!! }
                    .mapNotNull { (id, found) -> nameOf(id)?.let { name -> Denied(name, found.map { it.confirmationId }) } }
            )
        }
    }
}
