package com.harugon.trode.ui

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind

/**
 * 滞在・移動の詳細で確かめてほしいこと（「記録の品質」の候補と同じもの）
 *
 * @property confirmed 「正しい」と答えた
 * @property skipped 「今は設定しない」とした（ここでは、まだ答えられる）
 */
data class DetailQuestion(val issue: QualityIssue, val confirmed: Boolean = false, val skipped: Boolean = false) {
    val isOpen: Boolean get() = !confirmed && !skipped

    companion object {
        private val VISIT = setOf(QualityKind.VISIT, QualityKind.PLACE)
        private val TRIP = setOf(QualityKind.MODE, QualityKind.VEHICLE, QualityKind.RAIL)

        /** [issues] のうち [item] に聞くもの（まだ答えていないものを先に。なければ null） */
        fun of(item: TimelineItem, issues: List<QualityIssue>, marks: List<ConfirmationEntity>): DetailQuestion? {
            val kinds = if (item.isVisit) VISIT else TRIP
            return Confirmations.inOrder(issues, marks)
                .filter { it.kind in kinds && it.start == item.startTime && it.end == item.endTime }
                .map { DetailQuestion(it, Confirmations.isConfirmed(it, marks), Confirmations.isSkipped(it, marks)) }
                .let { found -> found.firstOrNull { it.isOpen } ?: found.firstOrNull() }
        }
    }
}
