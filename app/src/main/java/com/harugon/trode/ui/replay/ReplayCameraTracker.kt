package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * リプレイのカメラを、フレームごとに決める
 *
 * 地図の SDK に依存しない（JVM ユニットテストで確かめる）。地図の側は毎フレーム [step] を呼び、
 * 返ったカメラだけを moveCamera で当てる（null なら何もしない）。長い animateCamera をフレームごとに
 * 始め直さず、ここで自前に補間する。
 *
 * - 追っていない（指で地図を動かした）・記録なしで地点がない間は書かない（直前のカメラを保つ）
 * - 見せ方を変えた・追尾に戻った・再生を始めたときは、今のカメラから [Motion.transitionMs] かけて向け直す
 *   （なめらかにする速さは見せ方ごと。[DEFAULT_MOTION]・シネマは [CINEMATIC_MOTION]）
 * - シーク中と、離れた地点へ飛んだ（記録なしの明け・遠くへのシーク）ときは、なめらかにせず置き直す
 * - 縮尺・傾き・印の高さの狙いは [ReplayNavigation]（シネマは [ReplayCinematic]）が手段・実際の速さ・倍率・出発や到着から決める
 * - 縮尺は [Motion.zoomDeadband] より小さい違いを無視し、引くときは早め・寄るときはゆっくり近づける
 *   （速くなったら先が見えなくならないうちに引き、止まってもすぐには寄らない）
 * - 傾きと印の高さは [Motion.poseTauMs] でゆっくり、向きは [Motion.bearingDeadband] 未満の揺れを無視して、
 *   1秒に [Motion.maxBearingDegPerS] 度までで回す（Uターンで振り回さない）
 * - 向きの決め方は見せ方の [ReplayViewMode.bearing]（北・進む向き・シネマの進路）。端末でアニメーションを止めているときの
 *   シネマは、向け直しを切り替えにし、向きは区間が変わるときだけ変える
 * - 最後まで再生して止まったら、追っていれば1度だけ全体を表示する
 */
class ReplayCameraTracker {

    /**
     * なめらかにする速さ（見せ方ごと）
     *
     * @property transitionMs 見せ方を変えた・追尾に戻った・再生を始めたときに向け直す時間（0 なら切り替える）
     * @property zoomDeadband これより小さい縮尺の違いは無視する
     * @property zoomOutTauMs 縮尺を目標に近づける速さ（時定数。引くとき）
     * @property zoomInTauMs 同じく、寄るとき
     * @property poseTauMs 傾きと印の高さを目標に近づける速さ（時定数）
     * @property bearingDeadband これより小さい向きの揺れは無視する（度）
     * @property bearingTauMs 向きを目標に近づける速さ（時定数）
     * @property fastBearingTauMs 同じく、600倍以上のとき
     * @property maxBearingDegPerS 動いているときに回す速さの上限（度/秒）
     * @property stoppedBearingDegPerS 止まっている（滞在）ときに回す速さの上限（度/秒。次の移動へ向け直す）
     * @property rotates 再生中に向きを少しずつ回すか（false なら、区間が変わるときだけ切り替える）
     */
    data class Motion(
        val transitionMs: Double,
        val zoomDeadband: Double,
        val zoomOutTauMs: Double,
        val zoomInTauMs: Double,
        val poseTauMs: Double,
        val bearingDeadband: Double,
        val bearingTauMs: Double,
        val fastBearingTauMs: Double,
        val maxBearingDegPerS: Double,
        val stoppedBearingDegPerS: Double,
        val rotates: Boolean = true
    )

    private class Transition(val from: ReplayCameraPose, val startMs: Long, val durationMs: Double)

    private var session: Int? = null
    private var request = 0
    private var mode: ReplayViewMode? = null
    private var lastNow: Long? = null
    private var zoomGoal: Double? = null
    private var smoothedZoom: Double? = null
    private var bearingGoal: Double? = null
    private var smoothedBearing: Double? = null
    private var smoothedTilt: Double? = null
    private var smoothedAnchor: Double? = null
    private var transition: Transition? = null
    private var last: ReplayCameraPose? = null
    private var lastViewport: ReplayViewport? = null
    private var placed = false
    private var lastItemStart: Long? = null

    /** 前の再生の続きの値を捨てる */
    fun reset() {
        session = null
        request = 0
        mode = null
        lastNow = null
        zoomGoal = null
        smoothedZoom = null
        bearingGoal = null
        smoothedBearing = null
        smoothedTilt = null
        smoothedAnchor = null
        transition = null
        last = null
        lastViewport = null
        placed = false
        lastItemStart = null
    }

    /**
     * このフレームで当てるカメラ（変える必要がなければ null）
     *
     * @param nowMs フレームの時刻（ms。単調に増える）
     * @param current 地図の今のカメラ（指で縮尺を変えているときは、その縮尺を使う）
     * @param bounds 全体表示で収める範囲
     * @param maxZoom 表示しているスタイルの縮尺の上限
     */
    fun step(
        input: ReplayCameraInput,
        nowMs: Long,
        viewport: ReplayViewport,
        current: ReplayCameraPose,
        bounds: ReplayBounds?,
        maxZoom: Double
    ): ReplayCameraPose? {
        val firstFrame = session != input.sessionId
        if (firstFrame) {
            reset()
            session = input.sessionId
            request = input.requestId
        }
        val dt = lastNow?.let { (nowMs - it).coerceIn(0L, MAX_STEP_MS) } ?: 0L
        lastNow = nowMs

        // 地図を作り直したばかり（画面の回転など）でまだ1度も置いていなければ、追っていなくても今の地点に置く
        // （作り直した地図は世界全体を見ていて、指で動かした範囲はもう残っていない）
        val placeOnce = !input.following && !placed
        if (!input.following && !placeOnce) {
            // 追っていない間は書かない。追尾に戻ったら、そのときのカメラから向け直す
            transition = null
            mode = null
            request = input.requestId
            last = null
            return null
        }
        val effective = if (input.ended) ReplayViewMode.OVERVIEW else input.viewMode
        val motion = motionFor(effective, input.reduceMotion)
        // 向け直す操作は、向ける先（地点・全体の範囲）が決まるまで取っておく（記録なしの間に押されても失わない）
        val requested = firstFrame || input.requestId != request || effective != mode

        val target: ReplayCameraPose
        if (effective == ReplayViewMode.OVERVIEW) {
            target = ReplayCameraPolicy.overviewPose(bounds, viewport, maxZoom) ?: return null
            if (input.seeking) transition = null
        } else {
            val frame = input.replay.frameAt(input.time)
            // 記録なし・地点の分からない瞬間は、直前のカメラを保つ
            val position = frame.position ?: return null
            val shot = ReplayNavigation.shot(input.replay, frame, input.speed, effective, viewport, maxZoom)
            val rawZoom = if (input.autoZoom) shot.zoom ?: smoothedZoom ?: current.zoom else current.zoom
            val heading = when (effective.bearing) {
                ReplayViewMode.Bearing.HEADING -> ReplayNavigation.cameraHeading(frame, shot)
                ReplayViewMode.Bearing.COURSE -> ReplayCinematic.bearing(input.replay, frame, input.speed)
                ReplayViewMode.Bearing.NORTH -> 0.0
            }
            // 区間が変わった（回さない設定では、ここでだけ向きを切り替える）
            val itemChanged = lastItemStart != null && lastItemStart != frame.item.startTime
            lastItemStart = frame.item.startTime
            val jumped = last?.let { previous ->
                val meters = GeoMath.distance(previous.latitude, previous.longitude, position.latitude, position.longitude)
                meters / ReplayCameraPolicy.metersPerDp(position.latitude, previous.zoom) > max(viewport.widthDp, viewport.heightDp)
            } ?: false
            val snap = input.seeking || jumped
            if (snap) transition = null
            if (snap || requested || smoothedZoom == null) {
                // なめらかにする履歴を捨てて、今の目標から始める
                zoomGoal = rawZoom
                smoothedZoom = rawZoom
                val bearing = if (effective.bearing == ReplayViewMode.Bearing.NORTH) 0.0 else heading ?: smoothedBearing ?: 0.0
                bearingGoal = bearing
                smoothedBearing = bearing
                smoothedTilt = shot.tilt
                smoothedAnchor = shot.anchor
            } else if (input.playing) {
                smoothZoom(rawZoom, input.autoZoom, ReplayCameraPolicy.isSparseAt(frame.item, frame.time), dt, motion)
                if (motion.rotates) {
                    smoothBearing(heading, input.speed, frame.item.kind == TimelineItem.Kind.VISIT, dt, motion)
                } else if (itemChanged && heading != null) {
                    // 回さない設定: 区間が変わったときだけ、新しい向きに切り替える
                    bearingGoal = heading
                    smoothedBearing = heading
                }
                val a = alpha(dt, motion.poseTauMs)
                smoothedTilt = (smoothedTilt ?: shot.tilt).let { it + (shot.tilt - it) * a }
                smoothedAnchor = (smoothedAnchor ?: shot.anchor).let { it + (shot.anchor - it) * a }
            } else if (!input.autoZoom) {
                // 一時停止中は縮尺も向きも動かさない。ただし指で変えた縮尺はそのまま使う（戻さない）
                zoomGoal = rawZoom
                smoothedZoom = rawZoom
            }
            // 地図が低くなって傾けられる上限が下がったら、すぐ従う（なめらかにする途中でも超えない）
            val tilt = min(smoothedTilt ?: shot.tilt, ReplayCameraPolicy.tiltFor(effective, viewport))
            val anchor = smoothedAnchor ?: shot.anchor
            target = ReplayCameraPose(
                latitude = position.latitude,
                longitude = position.longitude,
                zoom = ReplayCameraPolicy.clampZoom(smoothedZoom ?: rawZoom, maxZoom),
                bearing = smoothedBearing ?: 0.0,
                tilt = tilt,
                anchor = anchor
            )
        }

        request = input.requestId
        mode = effective
        // 今のカメラが遠い（地図を作り直したばかりで世界全体を見ているなど）ときは、飛んでいく動きを見せずに切り替える
        if (placeOnce) {
            transition = null
        } else if (requested && !input.seeking && motion.transitionMs > 0 && !isFar(current, target, viewport, effective)) {
            transition = Transition(current.copy(anchor = last?.anchor ?: current.anchor), nowMs, motion.transitionMs)
        } else if (requested) {
            transition = null
        }
        val pose = transition?.let { t ->
            val f = (nowMs - t.startMs).toDouble() / t.durationMs
            if (f >= 1.0) {
                transition = null
                target
            } else {
                interpolate(t.from, target, easeOut(f.coerceIn(0.0, 1.0)))
            }
        } ?: target

        if (placeOnce) {
            // 置いたら、また指で動かした範囲を保つ（追尾に戻ったら向け直す）
            placed = true
            mode = null
            last = null
            lastViewport = null
            return pose
        }
        placed = true
        // 余白（見出しと操作カードの高さ）や地図の大きさが変わったら、同じカメラでも当て直す（余白はここから決まる）
        val previous = last
        if (previous != null && same(previous, pose) && viewport == lastViewport) return null
        last = pose
        lastViewport = viewport
        return pose
    }

    private fun smoothZoom(raw: Double, auto: Boolean, sparse: Boolean, dt: Long, motion: Motion) {
        if (!auto) {
            // 指で縮尺を変えたあとは、その縮尺をそのまま使う
            zoomGoal = raw
            smoothedZoom = raw
            return
        }
        val goal = zoomGoal ?: raw
        // 点の間が長く空いたところでは寄せない（広げるのはよい）
        if (abs(raw - goal) > motion.zoomDeadband && !(sparse && raw > goal)) zoomGoal = raw
        val current = smoothedZoom ?: raw
        val target = zoomGoal ?: raw
        // 引くときは早め（先が見えなくならないうちに）、寄るときはゆっくり
        val tau = if (target < current) motion.zoomOutTauMs else motion.zoomInTauMs
        smoothedZoom = current + (target - current) * alpha(dt, tau)
    }

    private fun smoothBearing(heading: Double?, speed: ReplaySpeed, visiting: Boolean, dt: Long, motion: Motion) {
        val goal = bearingGoal ?: 0.0
        if (heading != null && abs(ReplayCameraPolicy.shortestDelta(goal, heading)) >= motion.bearingDeadband) bearingGoal = heading
        val current = smoothedBearing ?: goal
        // 速い倍率ではカーブが続けて来るので、さらにゆっくり回す
        val tau = if (speed.rate >= ReplaySpeed.X600.rate) motion.fastBearingTauMs else motion.bearingTauMs
        // 止まっているときは速めに回してよい（次の移動へ向け直す）。動いているときは上限まで
        val degPerS = if (visiting) motion.stoppedBearingDegPerS else motion.maxBearingDegPerS
        val maxStep = degPerS * dt / 1000.0
        val step = (ReplayCameraPolicy.shortestDelta(current, bearingGoal ?: current) * alpha(dt, tau)).coerceIn(-maxStep, maxStep)
        smoothedBearing = ReplayCameraPolicy.normalizeAngle(current + step)
    }

    companion object {
        /** 全体・2Dのなめらかにする速さ */
        val DEFAULT_MOTION = Motion(
            transitionMs = 300.0,
            zoomDeadband = 0.15,
            zoomOutTauMs = 500.0,
            zoomInTauMs = 1_200.0,
            poseTauMs = 900.0,
            bearingDeadband = 3.0,
            bearingTauMs = 200.0,
            fastBearingTauMs = 400.0,
            maxBearingDegPerS = 90.0,
            stoppedBearingDegPerS = 90.0
        )

        /**
         * ナビのなめらかにする速さ
         *
         * 縮尺は落ち着かせ（小さな違いでは寄り引きしない）、向きは小さな揺れだけを無視してすぐに回す。
         * 曲がる速さは再生の側で [ReplayPacing.TURN_DEG_PER_S] までに抑えるので、それより速く回せれば遅れない。
         */
        val NAVIGATION_MOTION = DEFAULT_MOTION.copy(
            zoomDeadband = 0.25,
            zoomOutTauMs = 900.0,
            zoomInTauMs = 2_000.0,
            bearingDeadband = 1.0,
            maxBearingDegPerS = 120.0
        )

        /**
         * シネマのなめらかにする速さ（落ち着いて動かす）
         *
         * 向け直しは [DEFAULT_MOTION] より長く（再生を始めたときに、その日の地図から今の地点へゆっくり寄る）、
         * 縮尺と傾きはゆっくり、向きは大きく変わるときだけゆっくり回す（動いている間は 1秒に 20度まで）。
         */
        val CINEMATIC_MOTION = Motion(
            transitionMs = 1_000.0,
            zoomDeadband = 0.3,
            zoomOutTauMs = 900.0,
            zoomInTauMs = 2_200.0,
            poseTauMs = 1_600.0,
            bearingDeadband = 10.0,
            bearingTauMs = 1_500.0,
            fastBearingTauMs = 2_500.0,
            maxBearingDegPerS = 20.0,
            stoppedBearingDegPerS = 60.0
        )

        /** 端末でアニメーションを止めているときのシネマ（向け直しは切り替え、向きは区間が変わるときだけ） */
        val CINEMATIC_REDUCED_MOTION = CINEMATIC_MOTION.copy(transitionMs = 0.0, rotates = false)

        /** 見せ方ごとのなめらかにする速さ */
        fun motionFor(mode: ReplayViewMode, reduceMotion: Boolean): Motion = when {
            mode == ReplayViewMode.NAVIGATION -> NAVIGATION_MOTION
            mode != ReplayViewMode.CINEMATIC -> DEFAULT_MOTION
            reduceMotion -> CINEMATIC_REDUCED_MOTION
            else -> CINEMATIC_MOTION
        }

        /** 1フレームで進める最長の時間（止まっていたあとに一気に動かさない） */
        const val MAX_STEP_MS = 100L

        /** これより縮尺が離れていたら、向け直す動きを見せずに切り替える */
        const val FAR_ZOOM_DIFF = 5.0

        /** これより（画面の長い辺の何倍）離れていたら、向け直す動きを見せずに切り替える */
        const val FAR_SCREENS = 2.0

        /** 前のフレームとこれより違わなければ、カメラを書かない */
        private const val SAME_POSITION = 1e-7
        private const val SAME_ZOOM = 1e-3
        private const val SAME_ANGLE = 0.05
        private const val SAME_ANCHOR = 1e-3

        private fun alpha(dt: Long, tau: Double): Double = if (dt <= 0) 0.0 else 1.0 - exp(-dt / tau)

        private fun easeOut(f: Double): Double = 1.0 - (1.0 - f) * (1.0 - f) * (1.0 - f)

        /** 2つのカメラの間（向きは近い方へ回る） */
        internal fun interpolate(from: ReplayCameraPose, to: ReplayCameraPose, f: Double): ReplayCameraPose = ReplayCameraPose(
            latitude = from.latitude + (to.latitude - from.latitude) * f,
            longitude = wrapLongitude(from.longitude + ReplayCameraPolicy.shortestDelta(from.longitude, to.longitude) * f),
            zoom = from.zoom + (to.zoom - from.zoom) * f,
            bearing = ReplayCameraPolicy.normalizeAngle(from.bearing + ReplayCameraPolicy.shortestDelta(from.bearing, to.bearing) * f),
            tilt = from.tilt + (to.tilt - from.tilt) * f,
            anchor = from.anchor + (to.anchor - from.anchor) * f
        )

        private fun wrapLongitude(longitude: Double): Double = ((longitude + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

        /**
         * 向け直す動きを見せずに切り替えるほど、今のカメラが目標から離れているか
         *
         * シネマは、今のカメラ（再生を始める前のその日の地図など）に向ける先が写っていれば、縮尺が大きく違っても
         * ゆっくり寄って導く（広い画角から今の地点へ）。写っていないほど遠ければ、飛んでいかずに切り替える。
         */
        internal fun isFar(
            current: ReplayCameraPose,
            target: ReplayCameraPose,
            viewport: ReplayViewport,
            mode: ReplayViewMode = ReplayViewMode.NAVIGATION
        ): Boolean {
            val meters = GeoMath.distance(current.latitude, current.longitude, target.latitude, target.longitude)
            val screen = max(viewport.widthDp, viewport.heightDp)
            if (mode == ReplayViewMode.CINEMATIC) {
                val wider = min(current.zoom, target.zoom)
                return meters / ReplayCameraPolicy.metersPerDp(target.latitude, wider) > screen / 2
            }
            if (abs(current.zoom - target.zoom) > FAR_ZOOM_DIFF) return true
            return meters / ReplayCameraPolicy.metersPerDp(target.latitude, target.zoom) > FAR_SCREENS * screen
        }

        private fun same(a: ReplayCameraPose, b: ReplayCameraPose): Boolean =
            abs(a.latitude - b.latitude) < SAME_POSITION &&
                abs(a.longitude - b.longitude) < SAME_POSITION &&
                abs(a.zoom - b.zoom) < SAME_ZOOM &&
                abs(ReplayCameraPolicy.shortestDelta(a.bearing, b.bearing)) < SAME_ANGLE &&
                abs(a.tilt - b.tilt) < SAME_ANGLE &&
                abs(a.anchor - b.anchor) < SAME_ANCHOR
    }
}
