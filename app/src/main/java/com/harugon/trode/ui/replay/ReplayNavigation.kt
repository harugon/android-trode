package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplayFrame
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/**
 * リプレイの1フレームのカメラの狙い（なめらかにする前の値。[ReplayCameraTracker] がなめらかにして当てる）
 *
 * @property zoom 縮尺（記録なし・地点の分からない瞬間は null。直前の縮尺を保つ）
 * @property tilt 傾き（度）
 * @property anchor 印を置く高さ（見えている範囲の上端を 0、下端を 1 とした割合）
 * @property headingSpanM 進む向きを測る、前後それぞれの距離（ナビ）
 * @property headingLeadM カメラを回し始めるため、向きを先読みする距離（ナビ。矢印は先読みしない）
 * @property motion 動いている度合い（0 で止まっている、1 でその手段のふつうの速さ以上）
 */
data class ReplayShot(
    val zoom: Double?,
    val tilt: Double,
    val anchor: Double,
    val headingSpanM: Double,
    val motion: Double,
    val headingLeadM: Double = 0.0
)

/**
 * 移動手段ごとの、カメラの決め方
 *
 * @property aheadSeconds 進む先を、実際の何秒ぶん見せるか（速いほど先まで見せるので、縮尺が広がる）
 * @property minAheadM 止まっていても見せる、進む先の距離（寄りすぎない）
 * @property cruiseMps その手段のふつうの速さ（m/s。これで動いていれば傾きと印の高さをいっぱいにする）
 * @property movingTilt 動いているときの傾き（度。速い乗り物ほど寝かせて、先を遠くまで見せる）
 * @property closestZoom 寄る限度（止まっているとき）
 * @property farthestZoom 引く限度（実際の速さで引くとき。倍率で引くときはこれを超える）
 * @property minHeadingM 向きを測る経路の距離の目安
 * @property keepsStreetLevel ナビでふつうの倍率までは、街並み（建物）が見える縮尺 [ReplayNavigation.STREET_ZOOM] を保つか
 *   （地面を進む手段。電車は速く地図が流れすぎるので、飛行機は高いので保たない）
 */
enum class ReplayMotionProfile(
    val aheadSeconds: Double,
    val minAheadM: Double,
    val cruiseMps: Double,
    val movingTilt: Double,
    val closestZoom: Double,
    val farthestZoom: Double,
    val minHeadingM: Double,
    val keepsStreetLevel: Boolean = true
) {
    WALK(aheadSeconds = 50.0, minAheadM = 40.0, cruiseMps = 1.2, movingTilt = 50.0, closestZoom = 18.5, farthestZoom = 16.5, minHeadingM = 10.0),
    RUN(aheadSeconds = 40.0, minAheadM = 50.0, cruiseMps = 2.5, movingTilt = 52.0, closestZoom = 18.0, farthestZoom = 16.0, minHeadingM = 15.0),
    BICYCLE(aheadSeconds = 25.0, minAheadM = 60.0, cruiseMps = 4.0, movingTilt = 54.0, closestZoom = 18.0, farthestZoom = 15.5, minHeadingM = 20.0),
    ROAD(aheadSeconds = 20.0, minAheadM = 100.0, cruiseMps = 10.0, movingTilt = 58.0, closestZoom = 18.0, farthestZoom = 14.5, minHeadingM = 30.0),
    TRAIN(aheadSeconds = 45.0, minAheadM = 150.0, cruiseMps = 14.0, movingTilt = 55.0, closestZoom = 16.0, farthestZoom = 12.5, minHeadingM = 40.0, keepsStreetLevel = false),
    VEHICLE(aheadSeconds = 22.0, minAheadM = 100.0, cruiseMps = 10.0, movingTilt = 56.0, closestZoom = 17.5, farthestZoom = 14.0, minHeadingM = 30.0),
    FLIGHT(aheadSeconds = 120.0, minAheadM = 3_000.0, cruiseMps = 120.0, movingTilt = 40.0, closestZoom = 11.0, farthestZoom = 7.0, minHeadingM = 2_000.0, keepsStreetLevel = false),
    SHIP(aheadSeconds = 120.0, minAheadM = 500.0, cruiseMps = 9.0, movingTilt = 45.0, closestZoom = 14.0, farthestZoom = 10.0, minHeadingM = 200.0, keepsStreetLevel = false),
    UNKNOWN(aheadSeconds = 40.0, minAheadM = 60.0, cruiseMps = 3.0, movingTilt = 50.0, closestZoom = 17.5, farthestZoom = 14.5, minHeadingM = 20.0);

    companion object {
        /** 移動の手段から（表示用の文言ではなく、手段と乗り物で決める） */
        fun of(item: TimelineItem): ReplayMotionProfile {
            if (item.isFlight) return FLIGHT
            if (item.isShip) return SHIP
            return when (item.mode) {
                MovementMode.WALKING -> WALK
                MovementMode.RUNNING -> RUN
                MovementMode.BICYCLE -> BICYCLE
                MovementMode.VEHICLE -> when (item.vehicleKind) {
                    VehicleKind.TRAIN -> TRAIN
                    VehicleKind.ROAD_VEHICLE -> ROAD
                    VehicleKind.PLANE -> FLIGHT
                    VehicleKind.SHIP -> SHIP
                    null -> VEHICLE
                }
                null -> UNKNOWN
            }
        }
    }
}

/**
 * リプレイを、その道を進んでいるように見せるカメラの狙い（ナビ・2D で使う。シネマは [ReplayCinematic] に任せる）
 *
 * 地図の SDK に依存しない計算だけを置く（JVM ユニットテストで確かめる）。
 *
 * - **縮尺**: 実際の速さで、進む先を [ReplayMotionProfile.aheadSeconds] 秒ぶん見せる（速いほど引く）。
 *   再生の倍率では、地図が流れる速さを [MAX_SCROLL_DP_PER_S] までにする（速い倍率で目が追えなくならないよう引く）。
 *   ただしナビでふつうの倍率（[STREET_LEVEL_MAX_RATE] 倍）までは、地面を進む手段は [MAX_STREET_SCROLL_DP_PER_S] まで
 *   流れるのを許して、街並み（建物）の見える [STREET_ZOOM] を保つ（60倍で時速50kmなら、上限のままでは 14.6 まで引いて
 *   建物が見えなくなる）
 * - **傾き・印の高さ**: 動いているほど寝かせ、印を下へ置いて進む先を広く見せる。止まる・着くと起こして、周りを見せる
 * - **出発・到着**: 速さは前後の位置から測るので、走り出すと少しずつ引き、止まると寄る。着く前は、着く場所まで収まるよう寄せる
 * - **向き**: 今の位置の前後の経路から測る（[ReplayTrack]）。カメラと矢印は同じ測り方をし、カメラだけが、なめらかに回す
 *   遅れの分を先読みする（[HEADING_LEAD_PLAY_MS]）。まだ直進しているのに曲がった先を向くことはない
 */
object ReplayNavigation {
    /** 止まっているときの傾き（真上からに近づけて、周りを見せる） */
    const val STOPPED_TILT = 42.0

    /** 動いているとき・止まっているときの、印を置く高さ（下ほど進む先を広く見せる） */
    const val MOVING_ANCHOR = 0.78
    const val STOPPED_ANCHOR = 0.6

    /** 地図が流れる速さの上限（dp/秒） */
    const val MAX_SCROLL_DP_PER_S = 320.0

    /** ナビで街並みを見せる縮尺（建物 [ReplayBuildings] をいっぱいに立ち上げる縮尺） */
    const val STREET_ZOOM = 16.0

    /** 建物を立ち上げ始める縮尺（ここから [STREET_ZOOM] にかけて濃くする） */
    const val BUILDINGS_FADE_IN_ZOOM = 14.5

    /** 街並みを保つのは、この倍率まで（もっと速い倍率は、街並みより1日の流れを見せる） */
    val STREET_LEVEL_MAX_RATE: Double = ReplaySpeed.X60.rate

    /** 街並みを保つときに、地図が流れるのを許す速さ（dp/秒。これを超える速さでは、街並みを保たずに引く） */
    const val MAX_STREET_SCROLL_DP_PER_S = 900.0

    /** 進む先を、見えている幅のどこまでに収めるか */
    const val AHEAD_VISIBLE_FRACTION = 0.8

    /** 速さを測る、前後の実際の時間の幅の最小 */
    const val MIN_SPEED_WINDOW_MS = 20_000L

    /** 速さを測る幅を、再生でこれだけの時間にする（速い倍率で、信号で止まるたびに寄ったり引いたりしない） */
    const val SPEED_WINDOW_PLAY_MS = 1_500.0

    /** 着く前に寄せ始める、残りの再生時間 */
    const val ARRIVAL_PLAY_MS = 1_200.0

    /** 着く場所を、進む先のどこまでに収めるか（1.4 なら、着く場所の先にも少し余白） */
    const val ARRIVAL_MARGIN = 1.4

    /** ナビで速さを測る幅の最小（信号で止まる・走り出すたびに寄ったり引いたりしない） */
    const val NAVIGATION_SPEED_WINDOW_MS = 60_000L

    /** 向きを測る前後の距離の最小と、[ReplayMotionProfile.minHeadingM] に対する割合 */
    const val MIN_HEADING_SPAN_M = 10.0
    const val HEADING_SPAN_FRACTION = 0.7

    /** これより速い倍率では、向きを測る範囲を倍率に比例して広げる（小さな曲がりで振り回さない） */
    val HEADING_SPAN_RATE: Double = ReplaySpeed.X60.rate

    /** カメラの向きを先読みする、再生の時間（なめらかに回す遅れ [ReplayCameraTracker.NAVIGATION_MOTION] と同じくらい） */
    const val HEADING_LEAD_PLAY_MS = 250.0

    /**
     * このフレームのカメラの狙い
     *
     * @param mode 見せ方（2D は傾けない。シネマは [ReplayCinematic.shot]。全体では使わない）
     */
    fun shot(
        replay: DayReplay,
        frame: ReplayFrame,
        speed: ReplaySpeed,
        mode: ReplayViewMode,
        viewport: ReplayViewport,
        maxZoom: Double
    ): ReplayShot {
        // シネマは画角の決め方が違う（進む先ではなく、移動の流れを収める）
        if (mode.bearing == ReplayViewMode.Bearing.COURSE) return ReplayCinematic.shot(replay, frame, speed, viewport, maxZoom)
        // 進む向きを上にして傾ける見せ方（ナビ）か。2D は傾けず、印を真ん中に置く
        val navigation = mode.bearing == ReplayViewMode.Bearing.HEADING
        val tiltLimit = ReplayCameraPolicy.tiltFor(mode, viewport)
        val item = frame.item
        val position = frame.position
        if (item.kind != TimelineItem.Kind.TRIP || position == null) {
            // 滞在は寄って、起こして周りを見せる（記録なしは縮尺を決めない）
            val zoom = ReplayCameraPolicy.baseZoom(item)?.let { ReplayCameraPolicy.clampZoom(it + speed.zoomOffset, maxZoom) }
                ?.takeIf { position != null }
            return ReplayShot(
                zoom = zoom,
                tilt = min(STOPPED_TILT, tiltLimit),
                anchor = if (navigation) STOPPED_ANCHOR else ReplayCameraPolicy.CENTER_ANCHOR,
                headingSpanM = MIN_HEADING_SPAN_M,
                motion = 0.0
            )
        }
        val profile = ReplayMotionProfile.of(item)
        val rate = playRate(replay, item, speed)
        val window = speedWindowMs(rate).let { if (navigation) max(it, NAVIGATION_SPEED_WINDOW_MS) else it }
        val mps = groundSpeedMps(item, frame.time, window) ?: item.averageSpeedKmh?.let { it / 3.6 } ?: 0.0
        val motion = smoothstep((mps / profile.cruiseMps).coerceIn(0.0, 1.0))
        val tilt = if (navigation) min(lerp(STOPPED_TILT, profile.movingTilt, motion), tiltLimit) else 0.0
        val anchor = if (navigation) lerp(STOPPED_ANCHOR, MOVING_ANCHOR, motion) else ReplayCameraPolicy.CENTER_ANCHOR

        // 進む先に見えている幅。ナビは進む向きが上なので印から上端まで（傾けると、同じ高さに遠くまで写る）、
        // 2D は向きがどちらでも収まるよう短い辺の半分
        val ahead = if (navigation) viewport.visibleHeight * anchor else ReplayCameraPolicy.aheadDp(viewport, anchor)
        val room = ahead * AHEAD_VISIBLE_FRACTION * tiltStretch(tilt)
        var aheadM = max(profile.minAheadM, mps * profile.aheadSeconds)
        val arrival = arrivalAheadM(replay, frame)
        if (arrival != null) aheadM = min(aheadM, arrival)
        val latitude = position.latitude
        var zoom = if (room > 1.0) {
            ReplayCameraPolicy.zoomFor(latitude, aheadM, room).coerceIn(profile.farthestZoom, profile.closestZoom)
        } else {
            profile.closestZoom
        }
        // 速い倍率では地図が速く流れすぎないよう引く（手段の引く限度を超えてもよい）
        // 着く前は、ゆっくりにした倍率（[ReplayPacing]）で流れるので、その分寄せてよい（曲がり角では、寄り引きを繰り返さないよう変えない）
        val scrollMps = mps * if (arrival != null) min(rate, replay.rateAt(frame.time)) else rate
        if (scrollMps > 0.0) {
            var limit = ReplayCameraPolicy.zoomFor(latitude, scrollMps, MAX_SCROLL_DP_PER_S)
            // ナビのふつうの倍率では、流れるのを少し許して街並みを保つ（許す速さを超えるほど速ければ、そこまで引く）
            if (navigation && profile.keepsStreetLevel && rate <= STREET_LEVEL_MAX_RATE) {
                limit = max(limit, min(STREET_ZOOM, ReplayCameraPolicy.zoomFor(latitude, scrollMps, MAX_STREET_SCROLL_DP_PER_S)))
            }
            zoom = min(zoom, limit)
        }
        zoom = ReplayCameraPolicy.clampZoom(zoom, maxZoom)

        val span = headingSpanM(profile, rate)
        return ReplayShot(
            zoom = zoom,
            tilt = tilt,
            anchor = anchor,
            headingSpanM = span,
            motion = motion,
            headingLeadM = min(span, mps * replay.rateAt(frame.time) * HEADING_LEAD_PLAY_MS / 1000)
        )
    }

    /** 進む向きを測る、前後それぞれの距離 */
    fun headingSpanM(profile: ReplayMotionProfile, rate: Double): Double =
        max(MIN_HEADING_SPAN_M, profile.minHeadingM * HEADING_SPAN_FRACTION) * max(1.0, rate / HEADING_SPAN_RATE)

    /** ナビのカメラを向ける方角（度。滞在・記録なし・動いていない移動では null で、直前の向きを保つ） */
    fun cameraHeading(frame: ReplayFrame, shot: ReplayShot): Double? =
        if (frame.item.kind != TimelineItem.Kind.TRIP) null
        else ReplayTrack.of(frame.item).headingAt(frame.time, shot.headingSpanM, shot.headingLeadM)

    /**
     * ナビの矢印を向ける方角（度。決められなければ null）
     *
     * カメラと同じ測り方で、先読みだけをしない。滞在では、着いたときの向きのままにする。
     */
    fun arrowHeading(replay: DayReplay, frame: ReplayFrame): Double? {
        val item = when (frame.item.kind) {
            TimelineItem.Kind.TRIP -> frame.item
            TimelineItem.Kind.VISIT -> replay.items.lastOrNull { it.endTime <= frame.item.startTime }?.takeIf { it.kind == TimelineItem.Kind.TRIP }
            TimelineItem.Kind.GAP -> null
        } ?: return null
        val time = min(frame.time, item.endTime)
        return ReplayTrack.of(item).headingAt(time, headingSpanM(ReplayMotionProfile.of(item), replay.cruiseRateAt(item.startTime)))
    }

    /**
     * この移動を再生している倍率（実際の時間 ÷ 再生する時間）
     *
     * ふつうは [ReplaySpeed.rate] だが、短い移動は最短の長さまで延ばして再生するので、それより遅い。
     * ナビの曲がり角などで一時的に遅くする分は含めない（[DayReplay.rateAt]。含めると、曲がるたびに縮尺が変わる）。
     */
    fun playRate(replay: DayReplay, item: TimelineItem, speed: ReplaySpeed): Double {
        return replay.cruiseRateAt(item.startTime).coerceIn(1.0, speed.rate)
    }

    /** 速さを測る、前後の実際の時間の幅（再生で [SPEED_WINDOW_PLAY_MS] ぶん。短くても [MIN_SPEED_WINDOW_MS]） */
    fun speedWindowMs(rate: Double): Long = max(MIN_SPEED_WINDOW_MS, (rate * SPEED_WINDOW_PLAY_MS).toLong())

    /**
     * 時刻 [time] の前後 [windowMs] に、経路に沿って進んだ距離から測った速さ（m/s。測れなければ null）
     *
     * 点ごとの速さではなく、少し離れた時刻の間で測る（測位の揺れや、信号のたびの止まりで縮尺が揺れないように）。
     * 両端の直線距離ではなく経路に沿った距離で測る（交差点を曲がる・Uターン・周回で両端が近づいても、止まったことにしない）。
     * 進んだ距離は移動の距離と同じ数え方（[TimelineEngine.cumulativePathLength]。止まっている間の測位の揺れは足さない）。
     */
    fun groundSpeedMps(item: TimelineItem, time: Long, windowMs: Long): Double? {
        val points = item.locations
        if (points.size < 2) return null
        val first = points.first().fixTime
        val last = points.last().fixTime
        val from = (time - windowMs / 2).coerceIn(first, last)
        val to = (time + windowMs / 2).coerceIn(first, last)
        if (to - from < MIN_SPEED_SPAN_MS) return null
        val walked = cumulativeOf(item)
        return (walkedAt(points, walked, to) - walkedAt(points, walked, from)).coerceAtLeast(0.0) / ((to - from) / 1000.0)
    }

    /** 点ごとの進んだ距離（毎フレーム呼ぶので、同じ移動なら前に求めたものを使う） */
    private fun cumulativeOf(item: TimelineItem): DoubleArray {
        val cached = cumulative
        if (cached != null && cached.first === item.locations) return cached.second
        return TimelineEngine.cumulativePathLength(item.locations).also { cumulative = item.locations to it }
    }

    @Volatile
    private var cumulative: Pair<List<*>, DoubleArray>? = null

    /** 時刻 [time] までに進んだ距離（点の間は時刻の割合で補う） */
    private fun walkedAt(points: List<LocationEntity>, walked: DoubleArray, time: Long): Double {
        if (time <= points.first().fixTime) return 0.0
        if (time >= points.last().fixTime) return walked.last()
        val next = ReplayCameraPolicy.indexAfter(points, time)
        val a = points[next - 1]
        val b = points[next]
        val f = if (b.fixTime == a.fixTime) 0.0 else (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        return walked[next - 1] + (walked[next] - walked[next - 1]) * f
    }

    /**
     * 着く前に、着く場所まで収めるための進む先の距離（着く前でなければ null）
     *
     * 残りの再生時間が [ARRIVAL_PLAY_MS] より短くなったら、着く場所（移動の最後の点）までの距離に合わせて寄せていく。
     */
    fun arrivalAheadM(replay: DayReplay, frame: ReplayFrame): Double? {
        val item = frame.item
        val position = frame.position ?: return null
        if (item.kind != TimelineItem.Kind.TRIP) return null
        val remainingPlayMs = replay.progressOf(item.endTime) - replay.progressOf(frame.time)
        if (remainingPlayMs >= ARRIVAL_PLAY_MS) return null
        val end = item.locations.lastOrNull() ?: return null
        val meters = GeoMath.distance(position.latitude, position.longitude, end.latitude, end.longitude)
        return max(ReplayMotionProfile.of(item).minAheadM, meters * ARRIVAL_MARGIN)
    }

    /** 傾けたときに、見えている高さに写る地面の長さの倍率（真上からなら 1） */
    fun tiltStretch(tilt: Double): Double = 1.0 / cos(Math.toRadians(tilt.coerceIn(0.0, 60.0)))

    private fun lerp(a: Double, b: Double, f: Double): Double = a + (b - a) * f

    private fun smoothstep(f: Double): Double = f * f * (3 - 2 * f)

    /** 速さを測るのに、少なくともこれだけ離れた時刻の位置を使う */
    private const val MIN_SPEED_SPAN_MS = 5_000L
}
