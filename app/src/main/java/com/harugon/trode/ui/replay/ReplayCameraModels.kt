package com.harugon.trode.ui.replay

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed

/**
 * リプレイのカメラが向ける先
 *
 * @property zoom 地図の縮尺（MapLibre の zoom）
 * @property bearing 画面の上にする方角（度。0 が北、時計回り）
 * @property tilt 傾き（度。0 が真上から）
 * @property anchor 印を置く高さ（地図の見えている範囲の上端を 0、下端を 1 とした割合）
 */
data class ReplayCameraPose(
    val latitude: Double,
    val longitude: Double,
    val zoom: Double,
    val bearing: Double,
    val tilt: Double,
    val anchor: Double
)

/**
 * 地図に重なって隠れる幅（dp）。再生専用画面の上の見出しと下の操作カードの高さを測って渡す
 */
data class ReplayInsets(
    val top: Double = 0.0,
    val bottom: Double = 0.0,
    val start: Double = 0.0,
    val end: Double = 0.0
)

/**
 * 地図の大きさ（dp）と、そのうち隠れる幅
 */
data class ReplayViewport(val widthDp: Double, val heightDp: Double, val insets: ReplayInsets = ReplayInsets()) {
    /** 見えている範囲の幅 */
    val visibleWidth: Double get() = (widthDp - insets.start - insets.end).coerceAtLeast(0.0)

    /** 見えている範囲の高さ */
    val visibleHeight: Double get() = (heightDp - insets.top - insets.bottom).coerceAtLeast(0.0)
}

/** カメラの余白（dp。CameraPosition の padding に、画面の密度を掛けて渡す） */
data class ReplayPadding(val left: Double, val top: Double, val right: Double, val bottom: Double)

/** 緯度・経度の範囲（全体表示で収める範囲） */
data class ReplayBounds(val south: Double, val west: Double, val north: Double, val east: Double) {
    companion object {
        /** 点の並びを囲む範囲（点がなければ null） */
        fun of(latitudes: List<Double>, longitudes: List<Double>): ReplayBounds? {
            if (latitudes.isEmpty() || longitudes.isEmpty()) return null
            val span = GeoMath.longitudeSpan(longitudes)
            return ReplayBounds(latitudes.min(), span.start, latitudes.max(), span.endInclusive)
        }
    }
}

/**
 * カメラを決めるのに使う、リプレイの今の状態（毎フレーム作る）
 *
 * @property following 印を追っているか（地図を指で動かしたら false。「追尾に戻る」で true）
 * @property autoZoom 縮尺を自動で変えるか（設定がオンで、指で縮尺を変えていないとき）
 * @property requestId 見せ方を変えた・追尾に戻ったなど、カメラを向け直す操作のたびに増える
 * @property sessionId 再生を始めるたびに増える（前の再生の続きの値を使わない）
 * @property reduceMotion 端末でアニメーションを止めているか（シネマのゆっくり回す・向け直す動きを控え、切り替えにする）
 */
data class ReplayCameraInput(
    val replay: DayReplay,
    val time: Long,
    val playing: Boolean,
    val seeking: Boolean,
    val speed: ReplaySpeed,
    val viewMode: ReplayViewMode,
    val following: Boolean,
    val autoZoom: Boolean,
    val requestId: Int,
    val sessionId: Int,
    val reduceMotion: Boolean = false
) {
    /** 最後まで再生して止まっているか */
    val ended: Boolean get() = !playing && !seeking && time >= replay.endTime
}
