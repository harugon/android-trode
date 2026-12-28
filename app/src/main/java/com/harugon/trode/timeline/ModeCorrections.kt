package com.harugon.trode.timeline

import com.harugon.trode.data.local.ModeCorrectionEntity
import kotlin.math.max
import kotlin.math.min

/**
 * ユーザーによる移動手段の修正をタイムラインに重ねる
 *
 * 修正は時刻の範囲で持つ（ModeCorrectionEntity）。今日のタイムラインは記録が増えるたびに組み直され、
 * 移動が伸びたり、境目がずれたり、徒歩 → 電車のように分かれたりするので、
 * 修正の範囲と十分に重なる移動（短い方の長さの半分以上）をすべて修正する。
 *
 * 隣り合う移動は、次のどちらかなら1つにまとめて表示する。
 * - 同じ修正が当たった（組み直しで1つの移動が分かれた）
 * - どちらも手で直した移動で、直した手段が同じで、時刻が途切れずにつながっている
 *   （徒歩 → 自転車 と分かれた移動を、別々に「車/電車」に直したとき）
 *
 * まとめるのは表示だけで、修正の記録（ModeCorrectionEntity）は別々のまま残す。まとめたカードを「自動判定に戻す」・
 * 別の手段に直すと、カードの範囲に重なる修正をまとめて消して（直して）、その前の修正を編集の記録に残すので、
 * 取り消すと元の別々の修正に戻る。
 *
 * 手で直していない移動とは、手段が同じでもまとめない（自動判定で分かれた理由がある移動。推定した移動の表示を消さない）。
 * 間に滞在・記録なしがある移動や、時刻が空いた移動もまとめない（位置のない時間を、つながった移動に見せない）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object ModeCorrections {

    /** 修正を当てはめるのに必要な重なり（移動と修正の、短い方の長さに対する割合） */
    const val MIN_OVERLAP_RATIO = 0.5

    /** 手で直した移動どうしを、つながっているとみなす時刻の空き（境目の点の時刻のずれだけを許す） */
    const val MAX_JOIN_GAP_MS = 1_000L

    fun apply(entries: List<TimelineEntry>, corrections: List<ModeCorrectionEntity>): List<TimelineEntry> {
        if (corrections.isEmpty()) return entries

        val result = mutableListOf<TimelineEntry>()
        // 直前の要素に当てはめた修正（移動が続いている間だけ）
        var previous: ModeCorrectionEntity? = null
        for (entry in entries) {
            val trip = entry.segment as? TripSegment
            val correction = trip?.let { bestMatch(it, corrections) }
            val mode = correction?.let { runCatching { MovementMode.valueOf(it.mode) }.getOrNull() }
            if (trip == null || correction == null || mode == null) {
                result += entry
                previous = null
                continue
            }

            val corrected = trip.copy(mode = mode, inference = null, isCorrected = true)
            // 直前の要素が、手で直した移動のときだけまとめる（previous は直前が直した移動のときだけ入っている）
            val last = (result.lastOrNull()?.segment as? TripSegment)?.takeIf { previous != null }
            if (last != null && (previous?.correctionId == correction.correctionId || canJoin(last, corrected))) {
                result[result.lastIndex] = TimelineEntry(merge(last, corrected))
            } else {
                result += TimelineEntry(corrected)
            }
            previous = correction
        }
        return result
    }

    /** 別々の修正で直した、隣り合う移動をまとめてよいか（同じ手段で、時刻がつながっている） */
    private fun canJoin(a: TripSegment, b: TripSegment): Boolean =
        a.isCorrected && b.isCorrected && a.mode == b.mode && b.startTime - a.endTime in 0..MAX_JOIN_GAP_MS

    private fun bestMatch(trip: TripSegment, corrections: List<ModeCorrectionEntity>): ModeCorrectionEntity? =
        corrections
            .map { it to overlap(trip.startTime, trip.endTime, it.startTime, it.endTime) }
            .filter { (c, overlap) ->
                val shorter = min(trip.durationMs, c.endTime - c.startTime)
                if (shorter <= 0) {
                    // 長さのない移動（始まったばかり）は、修正の範囲に入っていれば当てはめる
                    trip.startTime in c.startTime..c.endTime
                } else {
                    overlap >= shorter * MIN_OVERLAP_RATIO
                }
            }
            .maxByOrNull { it.second }
            ?.first

    private fun overlap(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Long =
        max(0L, min(aEnd, bEnd) - max(aStart, bStart))

    /** 隣り合う移動を1つにする（経路は境目の重なる点を除いてつなぎ、距離は足し、速さは全体の長さで求め直す） */
    internal fun merge(a: TripSegment, b: TripSegment): TripSegment {
        val lastTime = a.points.lastOrNull()?.fixTime ?: Long.MIN_VALUE
        val distance = a.distanceMeters + b.distanceMeters
        val durationSec = (b.endTime - a.startTime) / 1000.0
        return b.copy(
            startTime = a.startTime,
            points = a.points + b.points.filter { it.fixTime > lastTime },
            distanceMeters = distance,
            medianSpeedMps = if (durationSec > 0) distance / durationSec else b.medianSpeedMps,
            maxSpeedMps = max(a.maxSpeedMps, b.maxSpeedMps)
        )
    }
}
