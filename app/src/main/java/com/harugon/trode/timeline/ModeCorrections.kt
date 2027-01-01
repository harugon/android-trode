package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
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
 * - どちらも手で直した移動で、直した手段と乗り物が同じで、時刻が途切れずにつながっている
 *   （徒歩 → 自転車 と分かれた移動を、別々に「バス」に直したとき）
 *
 * まとめるのは表示だけで、修正の記録（ModeCorrectionEntity）は別々のまま残す。まとめたカードを「アプリの判定に戻す」・
 * 別の手段に直すと、カードの範囲に重なる修正をまとめて消して（直して）、その前の修正を編集の記録に残すので、
 * 取り消すと元の別々の修正に戻る。
 *
 * 手で直していない移動とは、手段が同じでもまとめない（自動判定で分かれた理由がある移動。推定した移動の表示を消さない）。
 * 間に滞在・記録なしがある移動や、時刻が空いた移動もまとめない（位置のない時間を、つながった移動に見せない）。
 * 違う乗り物に直した移動もまとめない（車を降りてすぐ乗ったバスなど。まとめると、選んだ乗り物がどちらも消える）。
 *
 * 「記録なし」も、ユーザーがその区間そのものを直したときは移動にする（位置が一度も取れなかった船・飛行機など）。
 * 前後の移動を直した修正がたまたま重なっただけなら、記録なしのままにする。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object ModeCorrections {

    /** 修正を当てはめるのに必要な重なり（移動と修正の、短い方の長さに対する割合） */
    const val MIN_OVERLAP_RATIO = 0.5

    /** 手で直した移動どうしを、つながっているとみなす時刻の空き（境目の点の時刻のずれだけを許す） */
    const val MAX_JOIN_GAP_MS = 1_000L

    /** 「記録なし」を直した修正とみなすのに要る、重なり（記録なしの長さに対する割合） */
    private const val MIN_GAP_COVER = 0.9

    /** @param kinds 乗り物（電車・車・飛行機・船）の手直し */
    fun apply(
        entries: List<TimelineEntry>, corrections: List<ModeCorrectionEntity>, kinds: List<VehicleKindCorrectionEntity> = emptyList()
    ): List<TimelineEntry> {
        if (corrections.isEmpty() && kinds.isEmpty()) return entries
        return withKinds(applyModes(if (corrections.isEmpty()) entries else fillGaps(entries, corrections), corrections, kinds), kinds)
    }

    /** 手で直した乗り物を、移動に添える */
    private fun withKinds(entries: List<TimelineEntry>, kinds: List<VehicleKindCorrectionEntity>): List<TimelineEntry> =
        if (kinds.isEmpty()) entries else entries.map { entry ->
            val trip = entry.segment as? TripSegment ?: return@map entry
            val vehicle = TripRoutes.correctedVehicle(kinds, trip.startTime, trip.endTime)
            entry.copy(segment = trip.copy(correctedKind = vehicle?.kind, correctedDetail = vehicle?.detail))
        }

    /** ユーザーが移動に直した「記録なし」を、前後の位置を結んだ移動にする（手段は [applyModes] が当てる） */
    private fun fillGaps(entries: List<TimelineEntry>, corrections: List<ModeCorrectionEntity>): List<TimelineEntry> =
        entries.mapIndexed { i, entry ->
            val gap = (entry.segment as? GapSegment)?.takeIf { isMeant(it, corrections) } ?: return@mapIndexed entry
            val points = listOfNotNull(edge(entries.getOrNull(i - 1), last = true), edge(entries.getOrNull(i + 1), last = false))
            val meters = if (points.size < 2) 0.0
            else GeoMath.distance(points[0].latitude, points[0].longitude, points[1].latitude, points[1].longitude)
            val speed = meters / (gap.durationMs / 1000.0)
            TimelineEntry(TripSegment(gap.startTime, gap.endTime, MovementMode.VEHICLE, points, meters, speed, speed))
        }

    /** 「記録なし」[gap] そのものを、移動に直した修正があるか */
    private fun isMeant(gap: GapSegment, corrections: List<ModeCorrectionEntity>): Boolean = corrections.any {
        val shared = overlap(gap.startTime, gap.endTime, it.startTime, it.endTime)
        shared > 0 && shared >= gap.durationMs * MIN_GAP_COVER && shared * 2 >= it.endTime - it.startTime
    }

    /** [apply] で移動になる「記録なし」があるか（距離を前後の位置から求めるので、経路の点が要る） */
    fun fillsGap(entries: List<TimelineEntry>, corrections: List<ModeCorrectionEntity>): Boolean =
        entries.any { entry -> (entry.segment as? GapSegment)?.let { isMeant(it, corrections) } == true }

    private fun edge(entry: TimelineEntry?, last: Boolean): LocationEntity? {
        val points = when (val segment = entry?.segment) {
            is VisitSegment -> segment.points
            is TripSegment -> segment.points
            else -> return null
        }
        return if (last) points.lastOrNull() else points.firstOrNull()
    }

    private fun applyModes(
        entries: List<TimelineEntry>, corrections: List<ModeCorrectionEntity>, kinds: List<VehicleKindCorrectionEntity>
    ): List<TimelineEntry> {
        if (corrections.isEmpty()) return entries

        val result = mutableListOf<TimelineEntry>()
        // 直前の要素に当てはめた修正（移動が続いている間だけ）
        var previous: ModeCorrectionEntity? = null
        var previousVehicle: ChosenVehicle? = null
        for (entry in entries) {
            val trip = entry.segment as? TripSegment
            val correction = trip?.let { bestMatch(it, corrections) }
            val mode = correction?.let { runCatching { MovementMode.valueOf(it.mode) }.getOrNull() }
            if (trip == null || correction == null || mode == null) {
                result += entry
                previous = null
                continue
            }

            // 乗り物は [withKinds] が、まとめた後の範囲で添える
            val corrected = trip.copy(mode = mode, inference = null, isCorrected = true)
            // 組み直しで分かれた短い移動にも、分かれる前に直した乗り物が分かるように、修正の範囲でも探す
            val vehicle = if (mode != MovementMode.VEHICLE) null
            else TripRoutes.correctedVehicle(kinds, trip.startTime, trip.endTime)
                ?: TripRoutes.correctedVehicle(kinds, correction.startTime, correction.endTime)
            // 直前の要素が、手で直した移動のときだけまとめる（previous は直前が直した移動のときだけ入っている）
            val last = (result.lastOrNull()?.segment as? TripSegment)?.takeIf { previous != null }
            if (last != null && (previous?.correctionId == correction.correctionId || vehicle == previousVehicle && canJoin(last, corrected))) {
                result[result.lastIndex] = TimelineEntry(merge(last, corrected))
            } else {
                result += TimelineEntry(corrected)
            }
            previous = correction
            previousVehicle = vehicle
        }
        return result
    }

    /** 別々の修正で直した、隣り合う移動をまとめてよいか（同じ手段で、時刻がつながっている。乗り物が同じかは別に見る） */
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
