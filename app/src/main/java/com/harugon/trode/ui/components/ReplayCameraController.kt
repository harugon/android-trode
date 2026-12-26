package com.harugon.trode.ui.components

import android.os.SystemClock
import androidx.compose.runtime.Stable
import com.harugon.trode.ui.replay.ReplayBounds
import com.harugon.trode.ui.replay.ReplayCameraInput
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayCameraPolicy
import com.harugon.trode.ui.replay.ReplayCameraPose
import com.harugon.trode.ui.replay.ReplayCameraTracker
import com.harugon.trode.ui.replay.ReplayCinemaPlacesFrame
import com.harugon.trode.ui.replay.ReplayInsets
import com.harugon.trode.ui.replay.ReplayViewport
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.gestures.MoveGestureDetector
import org.maplibre.android.gestures.RotateGestureDetector
import org.maplibre.android.gestures.StandardScaleGestureDetector
import org.maplibre.android.maps.MapLibreMap

/**
 * 再生専用画面が地図に渡すもの（カメラの入力・隠れる幅・指の操作の知らせ先）
 *
 * 地図はフレームごとに [cameraInput] と [insets] を読む（呼び出し元を毎フレーム組み立て直さない）。
 */
@Stable
interface ReplayMapSource {
    /** リプレイの再生専用画面を出しているか（やめたら false。地図は普通の印とカメラに戻す） */
    fun isActive(): Boolean

    /** 今のフレームのカメラの入力（null ならカメラを動かさない） */
    fun cameraInput(): ReplayCameraInput?

    /** 地図に重なって隠れる幅（見出しと操作カード） */
    fun insets(): ReplayInsets

    /** 指で地図を動かした・回した */
    fun onUserPan()

    /** 指で縮尺を変えた */
    fun onUserZoom()

    /** 今の時刻で分けた経路（null なら経路の描き方を変えない） */
    fun routeProgress(): ReplayRouteProgress? = null

    /** 経路の描き方（これから進む先を明るく / 通った経路を描いていく） */
    fun routeStyle(): ReplayRouteStyle = ReplayRouteStyle.DEFAULT

    /**
     * シネマで出す滞在地点（シネマでなければ null）
     *
     * null でなければ、地図はふだんの滞在の印（アイコン・番号・名前）を隠し、これを小さな点と今いる場所の名前で描く。
     * 経路も、通った経路を明るく、これから進む経路を薄く描く（矢印は出さない）。
     */
    fun cinemaPlaces(): ReplayCinemaPlacesFrame? = null
}

/**
 * リプレイの今の時刻で分けた経路（これから進む経路と、通った経路）
 *
 * @property generation 経路の組の番号（記録が増えて経路を作り直したら変わる。違えば [key] が同じでも書き直す）
 * @property key 今の移動より前・後の移動の経路（[aheadLater]・[passedEarlier]）が変わったら変わる値（同じ組で同じなら地図に書き直さない）
 * @property aheadLater 今の移動より後の移動の経路
 * @property aheadCurrent 今の移動の、今いる位置から先の経路（毎フレーム変わる）
 * @property passedEarlier 今の移動より前の移動の経路
 * @property passedCurrent 今の移動の、今いる位置までの経路（毎フレーム変わる）
 */
class ReplayRouteProgress(
    val generation: Int,
    val key: Int,
    val aheadLater: List<MapRoute>,
    val aheadCurrent: List<MapRoute>,
    val passedEarlier: List<MapRoute>,
    val passedCurrent: List<MapRoute>
)

/**
 * 地図の指の操作を、リプレイの追尾に伝える
 *
 * - 動かす・回すを始めたら追うのをやめる。縮尺を変えたら自動の縮尺を止める
 * - 操作している間はカメラを書かない（指と取り合わない）
 * - ダブルタップの拡大は始まりの知らせがないので、動かす・回すの始まりが続かないカメラの動き出しを縮尺の操作とみなす
 *   （動かしたあとの慣性の動きは除く）
 */
internal class ReplayGestures(private val source: () -> ReplayMapSource?) {
    private var active = 0
    private var cameraMoves = 0
    private var panMove = -1
    private var lastPanEnd = 0L

    /** 指で操作している途中か */
    val inProgress: Boolean get() = active > 0

    private fun replay(): ReplayMapSource? = source()?.takeIf { it.isActive() }

    val move = object : MapLibreMap.OnMoveListener {
        override fun onMoveBegin(detector: MoveGestureDetector) {
            active++
            panMove = cameraMoves
            replay()?.onUserPan()
        }
        override fun onMove(detector: MoveGestureDetector) = Unit
        override fun onMoveEnd(detector: MoveGestureDetector) {
            active = (active - 1).coerceAtLeast(0)
            lastPanEnd = SystemClock.uptimeMillis()
        }
    }

    val rotate = object : MapLibreMap.OnRotateListener {
        override fun onRotateBegin(detector: RotateGestureDetector) {
            active++
            panMove = cameraMoves
            replay()?.onUserPan()
        }
        override fun onRotate(detector: RotateGestureDetector) = Unit
        override fun onRotateEnd(detector: RotateGestureDetector) {
            active = (active - 1).coerceAtLeast(0)
            lastPanEnd = SystemClock.uptimeMillis()
        }
    }

    val scale = object : MapLibreMap.OnScaleListener {
        override fun onScaleBegin(detector: StandardScaleGestureDetector) {
            active++
            replay()?.onUserZoom()
        }
        override fun onScale(detector: StandardScaleGestureDetector) = Unit
        override fun onScaleEnd(detector: StandardScaleGestureDetector) {
            active = (active - 1).coerceAtLeast(0)
        }
    }

    /**
     * 指の操作でカメラが動き出した（[post] で、同じ操作の始まりの知らせを待ってから見分ける）
     *
     * @return リプレイ中なら true（普通の地図の「動かしたら全体への追従をやめる」には回さない）
     */
    fun onGestureCameraMove(post: (Runnable) -> Unit): Boolean {
        if (replay() == null) return false
        val move = ++cameraMoves
        post(Runnable {
            val afterPan = SystemClock.uptimeMillis() - lastPanEnd < FLING_AFTER_PAN_MS
            if (panMove != move && !afterPan) replay()?.onUserZoom()
        })
        return true
    }

    private companion object {
        /** 動かし終えてから、これより早く始まった動きは慣性とみなす */
        const val FLING_AFTER_PAN_MS = 300L
    }
}

/**
 * リプレイのカメラを地図に当てる（[ReplayCameraTracker] が決めたものを moveCamera で当てるだけ）
 *
 * 始めたときのカメラを覚えておき、やめたら戻す（全体に追従していたなら全体に寄せ直す）。
 */
internal class ReplayCameraController {
    private val tracker = ReplayCameraTracker()

    /** 始める前のカメラと、そのとき全体に追従していたか */
    var saved: CameraPosition? = null
        private set
    var savedFollowAll: Boolean = true
        private set

    /** 始める前のカメラを覚える（1度だけ） */
    fun save(map: MapLibreMap, followAll: Boolean) {
        if (saved != null) return
        saved = map.cameraPosition
        savedFollowAll = followAll
    }

    /**
     * このフレームのカメラを当てる
     *
     * @param widthPx 地図の幅（px）
     * @param density 画面の密度（dp → px）
     */
    fun apply(
        map: MapLibreMap,
        input: ReplayCameraInput,
        nowMs: Long,
        widthPx: Int,
        heightPx: Int,
        density: Float,
        insets: ReplayInsets,
        bounds: ReplayBounds?,
        maxZoom: Double
    ) {
        if (widthPx <= 0 || heightPx <= 0 || density <= 0f) return
        val viewport = ReplayViewport(widthPx / density.toDouble(), heightPx / density.toDouble(), insets)
        val pose = tracker.step(input, nowMs, viewport, map.cameraPosition.toReplayPose(), bounds, maxZoom) ?: return
        val padding = ReplayCameraPolicy.padding(viewport, pose.anchor)
        val position = CameraPosition.Builder()
            .target(LatLng(pose.latitude, pose.longitude))
            .zoom(pose.zoom)
            .bearing(pose.bearing)
            .tilt(pose.tilt)
            .padding(padding.left * density, padding.top * density, padding.right * density, padding.bottom * density)
            .build()
        map.moveCamera(CameraUpdateFactory.newCameraPosition(position))
    }

    /**
     * 始める前のカメラに戻す（全体に追従していたら、向きと傾きと余白を戻してから [fit] で寄せ直す）
     */
    fun restore(map: MapLibreMap, followAll: Boolean, fit: (MapLibreMap) -> Unit) {
        val before = saved ?: return
        map.cancelTransitions()
        if (savedFollowAll && followAll) {
            val flat = CameraPosition.Builder(map.cameraPosition)
                .bearing(0.0)
                .tilt(0.0)
                .padding(0.0, 0.0, 0.0, 0.0)
                .build()
            map.moveCamera(CameraUpdateFactory.newCameraPosition(flat))
            fit(map)
        } else {
            map.moveCamera(CameraUpdateFactory.newCameraPosition(before))
        }
        saved = null
    }

    private fun CameraPosition.toReplayPose(): ReplayCameraPose = ReplayCameraPose(
        latitude = target?.latitude ?: 0.0,
        longitude = target?.longitude ?: 0.0,
        zoom = zoom,
        bearing = bearing,
        tilt = tilt,
        anchor = ReplayCameraPolicy.CENTER_ANCHOR
    )
}
