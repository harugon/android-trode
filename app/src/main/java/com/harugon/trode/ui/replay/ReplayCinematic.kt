package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplayFrame
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import kotlin.math.max
import kotlin.math.min

/**
 * シネマ（[ReplayViewMode.CINEMATIC]）のカメラの狙い
 *
 * ナビは「次に進む先」を見せるが、シネマは「移動の流れ」を見せる。地図の SDK に依存しない計算だけを置く
 * （JVM ユニットテストで確かめる）。値は初期値で、実機でナビと比べて調整する。
 *
 * - **画角**: 今の前後 [COURSE_WINDOW_PLAY_MS] の再生ぶん（実際の時間では倍率を掛けた長さ。少なくとも [MIN_FRAME_WINDOW_MS]）に
 *   通る経路が収まる縮尺にする。
 *   手段ごとの寄りと引きの範囲（[Framing]）に収め、速い倍率で地図が [MAX_SCROLL_DP_PER_S] より速く流れるなら、範囲を超えて引く
 *   （速く地図が流れるときは、街並みより全体の流れを見せる）
 * - **向き**: 進む向きを真上にせず、前後の範囲（少なくとも [MIN_COURSE_WINDOW_MS]）の両端を結ぶ進路から
 *   [DIAGONAL_OFFSET_DEG] ずらした斜めの構図にする。
 *   前後の範囲で測るので、小さな曲がり・測位の揺れ・Uターン（両端が近づくので向きを決めない）で回らない。
 *   滞在の間は、次の移動の出だしの進路へ向けておく（走り出してから大きく回らない）
 * - **傾き・印の高さ**: 動いているほど寝かせる（電車・飛行機は浅く）。印はほぼ真ん中（通った経路と進む先の両方を見せる）
 * - **到着**: 移動の最後の [ARRIVAL_PLAY_MS] に、着く場所が収まるよう寄せ、傾きを緩める。
 *   再生が [MIN_PLAY_FOR_ARRIVAL_MS] より短い移動では寄せない（短い移動が続くときに寄ったり引いたりしない）
 * - **記録なし・3分より長く空いた点の間**: 経路を作らず、向きも決めない（直前のカメラを保ち、離れた先へはカメラが切り替える）
 *
 * 時刻の進み方（[DayReplay]）は変えない。演出のために再生を止めたり遅くしたりしない。
 */
object ReplayCinematic {

    /**
     * 手段ごとの寄りと引き
     *
     * @property closestZoom 寄る限度
     * @property farthestZoom 引く限度（速い倍率で地図が流れすぎるときは、これを超えて引く）
     * @property movingTilt 動いているときの傾き（度）
     */
    data class Framing(val closestZoom: Double, val farthestZoom: Double, val movingTilt: Double)

    /** 手段ごとの寄りと引き（歩き・自転車は街路と建物、車は道の先、電車は広く、飛行機はほぼ真上から広く） */
    fun framing(profile: ReplayMotionProfile): Framing = when (profile) {
        ReplayMotionProfile.WALK, ReplayMotionProfile.RUN -> Framing(18.0, 15.5, 50.0)
        ReplayMotionProfile.BICYCLE -> Framing(17.5, 15.5, 48.0)
        ReplayMotionProfile.ROAD, ReplayMotionProfile.VEHICLE -> Framing(16.0, 13.0, 45.0)
        ReplayMotionProfile.TRAIN -> Framing(14.0, 10.0, 35.0)
        ReplayMotionProfile.FLIGHT -> Framing(9.0, 4.0, 15.0)
        ReplayMotionProfile.SHIP -> Framing(12.0, 6.0, 25.0)
        ReplayMotionProfile.UNKNOWN -> Framing(17.0, 14.0, 42.0)
    }

    /** 止まっている・滞在しているときの傾き（緩めて周りを見せる） */
    const val STOPPED_TILT = 30.0

    /** 着くときの傾き */
    const val ARRIVAL_TILT = 30.0

    /** 動いているとき・止まっているときの、印を置く高さ（ほぼ真ん中。通った経路も見せる） */
    const val MOVING_ANCHOR = 0.56
    const val STOPPED_ANCHOR = 0.5

    /** 滞在の縮尺（再生の速さで少し引く） */
    const val VISIT_ZOOM = 17.0

    /** 画角と向きを決める範囲（今の前後それぞれ、再生でこれだけの時間ぶん） */
    const val COURSE_WINDOW_PLAY_MS = 2_500.0

    /**
     * 範囲の実際の時間の下限（前後それぞれ。向きは測位の揺れで振られないよう長く、画角は遅い倍率で引きすぎないよう短く）と上限
     */
    const val MIN_COURSE_WINDOW_MS = 60_000L
    const val MIN_FRAME_WINDOW_MS = 15_000L
    const val MAX_COURSE_WINDOW_MS = 30 * 60_000L

    /** 範囲の経路を、見えている範囲のどこまでに収めるか */
    const val FRAME_FRACTION = 0.85

    /** 地図が流れる速さの上限（dp/秒。ナビより遅く、落ち着いて見せる） */
    const val MAX_SCROLL_DP_PER_S = 240.0

    /** 着く前に寄せ始める、残りの再生時間 */
    const val ARRIVAL_PLAY_MS = 1_200.0

    /** これより再生の短い移動では、着く前に寄せない */
    const val MIN_PLAY_FOR_ARRIVAL_MS = 2_500.0

    /** 着く場所を、見えている範囲のどこまでに収めるか（1.4 なら、着く場所の先にも少し余白） */
    const val ARRIVAL_MARGIN = 1.4

    /** 進路から斜めにずらす角度（度。経路が画面を斜めに横切るようにする） */
    const val DIAGONAL_OFFSET_DEG = 25.0

    /** 進路を決めるのに、前後の範囲の両端が少なくともこれだけ離れていること（Uターン・止まっている間は決めない） */
    const val MIN_COURSE_M = 30.0

    /**
     * このフレームのカメラの狙い
     */
    fun shot(replay: DayReplay, frame: ReplayFrame, speed: ReplaySpeed, viewport: ReplayViewport, maxZoom: Double): ReplayShot {
        val tiltLimit = ReplayCameraPolicy.tiltFor(ReplayViewMode.CINEMATIC, viewport)
        val item = frame.item
        val position = frame.position
        if (item.kind != TimelineItem.Kind.TRIP || position == null) {
            // 滞在は寄って起こす（記録なしは縮尺を決めない）
            val zoom = if (item.kind == TimelineItem.Kind.VISIT && position != null) {
                ReplayCameraPolicy.clampZoom(VISIT_ZOOM + speed.zoomOffset, maxZoom)
            } else {
                null
            }
            return ReplayShot(zoom, min(STOPPED_TILT, tiltLimit), STOPPED_ANCHOR, ReplayMotionProfile.WALK.minHeadingM, 0.0)
        }
        val profile = ReplayMotionProfile.of(item)
        val framing = framing(profile)
        val rate = ReplayNavigation.playRate(replay, item, speed)
        val mps = ReplayNavigation.groundSpeedMps(item, frame.time, ReplayNavigation.speedWindowMs(rate))
            ?: item.averageSpeedKmh?.let { it / 3.6 } ?: 0.0
        val motion = smoothstep((mps / profile.cruiseMps).coerceIn(0.0, 1.0))
        var tilt = lerp(STOPPED_TILT, framing.movingTilt, motion)
        var anchor = lerp(STOPPED_ANCHOR, MOVING_ANCHOR, motion)

        // 前後の範囲に通る経路が収まる縮尺（向きがどちらでも収まるよう、印から近い方の端までの幅に収める）
        val room = min(viewport.visibleWidth / 2, viewport.visibleHeight * min(anchor, 1 - anchor)) * FRAME_FRACTION
        val latitude = position.latitude
        val radius = max(profile.minAheadM, windowRadiusM(item, frame, rate))
        var zoom = if (room > 1.0) {
            ReplayCameraPolicy.zoomFor(latitude, radius, room).coerceIn(framing.farthestZoom, framing.closestZoom)
        } else {
            framing.closestZoom
        }

        // 着く前は、着く場所が収まるよう寄せて、傾きを緩める
        arrivalFraction(replay, item, frame.time, rate)?.let { f ->
            item.locations.lastOrNull()?.let { end ->
                val meters = GeoMath.distance(latitude, position.longitude, end.latitude, end.longitude)
                if (room > 1.0) {
                    val arrival = ReplayCameraPolicy.zoomFor(latitude, max(profile.minAheadM, meters * ARRIVAL_MARGIN), room)
                        .coerceIn(framing.farthestZoom, framing.closestZoom)
                    zoom = lerp(zoom, max(zoom, arrival), f)
                }
            }
            tilt = lerp(tilt, ARRIVAL_TILT, f)
            anchor = lerp(anchor, STOPPED_ANCHOR, f)
        }

        // 速い倍率では、地図が速く流れすぎないよう引く（手段の引く限度を超えてもよい）
        val scrollMps = mps * rate
        if (scrollMps > 0.0) zoom = min(zoom, ReplayCameraPolicy.zoomFor(latitude, scrollMps, MAX_SCROLL_DP_PER_S))
        zoom = ReplayCameraPolicy.clampZoom(zoom, maxZoom)
        return ReplayShot(
            zoom = zoom,
            tilt = min(tilt, tiltLimit),
            anchor = anchor,
            headingSpanM = profile.minHeadingM,
            motion = motion
        )
    }

    /**
     * 画面の上にする方角（度。決められなければ null で、直前の向きを保つ）
     *
     * 移動では、前後の範囲の両端を結ぶ進路から [DIAGONAL_OFFSET_DEG] ずらす。滞在では、次の移動の出だしの進路に向けておく。
     */
    fun bearing(replay: DayReplay, frame: ReplayFrame, speed: ReplaySpeed): Double? {
        val item = frame.item
        val course = when (item.kind) {
            TimelineItem.Kind.TRIP -> courseAt(item, frame.time, ReplayNavigation.playRate(replay, item, speed))
            TimelineItem.Kind.VISIT -> nextTrip(replay, item)?.let { next ->
                courseAt(next, next.startTime, ReplayNavigation.playRate(replay, next, speed))
            }
            TimelineItem.Kind.GAP -> null
        } ?: return null
        return ReplayCameraPolicy.normalizeAngle(course + DIAGONAL_OFFSET_DEG)
    }

    /**
     * 移動の時刻 [time] の進路（度。前後の範囲の両端を結ぶ方角。範囲は3分より長く空いた点の間をまたがない）
     *
     * 両端が [MIN_COURSE_M] より近い（止まっている・Uターン・周回）・点の間が長く空いているところでは null。
     */
    fun courseAt(item: TimelineItem, time: Long, rate: Double): Double? {
        val points = item.locations
        if (item.kind != TimelineItem.Kind.TRIP || points.size < 2) return null
        if (ReplayCameraPolicy.isSparseAt(item, time)) return null
        val (from, to) = window(item, time, rate) ?: return null
        val a = TripProfiles.positionAt(points, from) ?: return null
        val b = TripProfiles.positionAt(points, to) ?: return null
        val minimum = max(MIN_COURSE_M, ReplayMotionProfile.of(item).minHeadingM * 2)
        if (GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) < minimum) return null
        return ReplayCameraPolicy.bearing(a.latitude, a.longitude, b.latitude, b.longitude)
    }

    /**
     * 前後の範囲（実際の時刻）。今の時刻を挟んで、それぞれ [COURSE_WINDOW_PLAY_MS] の再生ぶん。
     * 移動の始まりと終わり、3分より長く空いた点の間で切る（記録のない間をまたいで画角や向きを決めない）
     */
    internal fun window(item: TimelineItem, time: Long, rate: Double, minHalfMs: Long = MIN_COURSE_WINDOW_MS): Pair<Long, Long>? {
        val points = item.locations
        if (points.size < 2) return null
        val half = (rate * COURSE_WINDOW_PLAY_MS).toLong().coerceIn(minHalfMs, MAX_COURSE_WINDOW_MS)
        val next = ReplayCameraPolicy.indexAfter(points, time).coerceIn(1, points.lastIndex)
        var from = max(points.first().fixTime, time - half)
        var to = min(points.last().fixTime, time + half)
        // 前へ: 範囲の中で長く空いたところがあれば、そこで切る
        var i = next - 1
        while (i > 0 && points[i].fixTime > from) {
            if (points[i].fixTime - points[i - 1].fixTime > TripProfiles.MAX_GAP_MS) {
                from = points[i].fixTime
                break
            }
            i--
        }
        i = next
        while (i < points.size && points[i - 1].fixTime < to) {
            if (points[i].fixTime - points[i - 1].fixTime > TripProfiles.MAX_GAP_MS) {
                to = points[i - 1].fixTime
                break
            }
            i++
        }
        if (to <= from) return null
        return from to to
    }

    /** 前後の範囲に通る経路の、今の位置からいちばん遠い点までの距離（m） */
    internal fun windowRadiusM(item: TimelineItem, frame: ReplayFrame, rate: Double): Double {
        val position = frame.position ?: return 0.0
        val (from, to) = window(item, frame.time, rate, MIN_FRAME_WINDOW_MS) ?: return 0.0
        val points = item.locations
        var radius = 0.0
        fun reach(lat: Double, lng: Double) {
            radius = max(radius, GeoMath.distance(position.latitude, position.longitude, lat, lng))
        }
        TripProfiles.positionAt(points, from)?.let { reach(it.latitude, it.longitude) }
        TripProfiles.positionAt(points, to)?.let { reach(it.latitude, it.longitude) }
        var i = ReplayCameraPolicy.indexAfter(points, from)
        while (i < points.size && points[i].fixTime < to) {
            reach(points[i].latitude, points[i].longitude)
            i++
        }
        return radius
    }

    /** 着く前に寄せる度合い（0〜1。寄せる前・短い移動なら null） */
    internal fun arrivalFraction(replay: DayReplay, item: TimelineItem, time: Long, rate: Double): Double? {
        val tripPlayMs = replay.progressOf(item.endTime) - replay.progressOf(item.startTime)
        if (tripPlayMs < MIN_PLAY_FOR_ARRIVAL_MS) return null
        val remaining = (item.endTime - time) / rate
        if (remaining >= ARRIVAL_PLAY_MS) return null
        return smoothstep((1.0 - remaining / ARRIVAL_PLAY_MS).coerceIn(0.0, 1.0))
    }

    /** 滞在のすぐあとの移動（間に記録なしがあれば null。記録のない先へ向けない） */
    private fun nextTrip(replay: DayReplay, item: TimelineItem): TimelineItem? {
        val items = replay.items
        val index = items.indexOfFirst { it === item }
        if (index < 0) return null
        return items.getOrNull(index + 1)?.takeIf { it.kind == TimelineItem.Kind.TRIP }
    }

    private fun lerp(a: Double, b: Double, f: Double): Double = a + (b - a) * f

    private fun smoothstep(f: Double): Double = f * f * (3 - 2 * f)
}
