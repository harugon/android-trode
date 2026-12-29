package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.QualityFix
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.service.filter.RejectReason
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripRoutes
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlin.math.roundToInt

/**
 * @property summary タイムラインで件数を添えて出す短い言い方（何を確かめるのかが、開く前に分かるように）
 * @property isJudgement アプリの判定（滞在・移動手段）で、合っているかを答えられるもの。途切れや測位の問題は起きたことの知らせなので、
 *                       一覧に出すだけで、確認は求めない（印も付けない）
 */
enum class QualityKind(val label: String, val summary: String = label, val isJudgement: Boolean = false) {
    GAP("記録の途切れ"), MODE("移動手段の確認", "確認したい移動", isJudgement = true), ACCURACY("測位精度の低下"),
    JUMP("位置の急変"), VISIT("滞在の確認", "確認したい滞在", isJudgement = true),

    /** 自動で当てはめた場所を、取り違えているかもしれない */
    PLACE("場所の確認", "確認したい場所", isJudgement = true),

    /** 電車か車かを決めきれなかった（「正しい」と答えるものがないので、選んでもらう） */
    VEHICLE("電車か車かの確認", "電車か車か分からない移動", isJudgement = true),

    /** 電車の路線を決めきれなかった（同じく選んでもらう） */
    RAIL("路線の確認", "路線が分からない移動", isJudgement = true);

    /** 自動で決めた答えがあり、「正しい」「正しくない」を付けられるか */
    val hasAnswer: Boolean get() = this == MODE || this == VISIT || this == PLACE
}

data class QualityIssue(
    val kind: QualityKind,
    val start: Long,
    val end: Long,
    val reason: String,
    val placeId: Long? = null,
    /** 移動の候補の、判定した移動手段（MovementMode の名前） */
    val mode: String? = null,
    /** 自動で決めたもの（場所の名前・移動手段など。画面の見出しにする） */
    val title: String? = null,
    /** そう判定した理由（短い文。[reason] は確かめてほしいわけ） */
    val reasons: List<String> = emptyList(),
    /** 滞在の位置（場所を選び直すのに使う） */
    val position: Pair<Double, Double>? = null,
    /** 選べる路線（路線の確認だけ） */
    val rail: RailCheck? = null,
    /** 場所を特定できず、住所などしか出せていない（場所の確認だけ。合っているかは答えられないので、どこにいたかを選んでもらう） */
    val isPlaceUnknown: Boolean = false
) {
    /** 自動で決めた答えがあり、「合っている」と答えられるか */
    val hasAnswer: Boolean get() = kind.hasAnswer && !isPlaceUnknown
}

/** 確認の手がかりだけを作る。判定・観測・手直しには書き込まない。 */
object RecordingQuality {
    private const val MINUTE = 60_000L

    /** 単発の誤差や長い空白を連続した問題として扱わない。入力は測位時刻順。 */
    fun fixIssues(fixes: List<QualityFix>): List<QualityIssue> = buildList {
        var i = 0
        while (i < fixes.size) {
            val first = fixes[i++]
            val reason = first.rejectReason
            if (reason != RejectReason.POOR_ACCURACY.name && reason != RejectReason.WARP.name) continue
            val limit = if (reason == RejectReason.WARP.name) MINUTE else 2 * MINUTE
            var last = first.fixTime
            var count = 1
            while (i < fixes.size && fixes[i].rejectReason == reason && fixes[i].fixTime - last <= limit) {
                last = fixes[i++].fixTime
                count++
            }
            if (reason == RejectReason.POOR_ACCURACY.name && count >= 3 && last - first.fixTime >= 3 * MINUTE) {
                add(QualityIssue(QualityKind.ACCURACY, first.fixTime, last, "精度不足で${count}回続けて位置を採用できませんでした"))
            }
            if (reason == RejectReason.WARP.name && count >= 2) {
                add(QualityIssue(QualityKind.JUMP, first.fixTime, last, "位置が急に飛んだため、${count}回続けて測位点を除外しました"))
            }
        }
    }

    fun check(
        entries: List<TimelineEntry>,
        gaps: List<RecordingGap>,
        steps: DaySteps,
        fixes: List<QualityIssue>,
        vehicleCorrections: List<VehicleKindCorrectionEntity>
    ): List<QualityIssue> {
        val issues = mutableListOf<QualityIssue>()
        val excluded = gaps.filterNot { it.reason.isProblem }.map { it.start..it.end }.toMutableList()
        gaps.filter { it.reason.isProblem }.forEach {
            issues += QualityIssue(QualityKind.GAP, it.start, it.end, it.reason.label)
        }
        for (entry in entries) {
            val s = entry.segment
            val corrected = when (s) {
                is VisitSegment -> s.isCorrected
                is TripSegment -> s.isCorrected || TripRoutes.correctedKind(vehicleCorrections, s.startTime, s.endTime) != null
                else -> false
            }
            if (corrected) {
                excluded += s.startTime..s.endTime
                continue
            }
            if (s.durationMs < 3 * MINUTE || steps.intervals.isEmpty()) continue
            val start = s.startTime
            val end = s.endTime
            val count = TripSteps.of(steps, start, end)?.takeUnless { it.partial } ?: continue
            val cadence = count.steps.toDouble() * MINUTE / s.durationMs
            // 乗り物の振動・屋内での短い歩行を拾いすぎないよう、歩数だけでは候補にしない。
            if (cadence < 70) continue
            when (s) {
                is TripSegment -> if ((s.mode == MovementMode.VEHICLE || s.mode == MovementMode.BICYCLE) &&
                    s.inference == null && s.medianSpeedMps in 0.5..2.5 && s.averageSpeedKmh <= 10
                ) {
                    issues += QualityIssue(QualityKind.MODE, start, end,
                        "歩いていたかもしれません（1分に${cadence.roundToInt()}歩・平均時速${s.averageSpeedKmh.roundToInt()}km）", mode = s.mode.name)
                }
                is VisitSegment -> {
                    val points = s.points.filter {
                        it.fixTime in start..end && it.isAdopted && (it.accuracy ?: Float.MAX_VALUE) <= 30f
                    }
                    if (points.size < 3) continue
                    val a = points.first()
                    val b = points.last()
                    if (b.fixTime - a.fixTime < 2 * MINUTE) continue
                    val distance = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
                    if (distance >= 100 && (0..2).all { part ->
                            val from = start + s.durationMs * part / 3
                            val to = start + s.durationMs * (part + 1) / 3
                            StepCounts.counted(steps.intervals, from, to) >= 50.0 * (to - from) / MINUTE
                        }) {
                        issues += QualityIssue(QualityKind.VISIT, start, end,
                            "歩いていたかもしれません（1分に${cadence.roundToInt()}歩・約${distance.roundToInt()}m移動）", entry.place?.placeId)
                    }
                }
                else -> Unit
            }
        }
        return (issues + fixes).filterNot { issue ->
            excluded.any { issue.start < it.last && issue.end > it.first }
        }.sortedByDescending { it.start }
    }
}
