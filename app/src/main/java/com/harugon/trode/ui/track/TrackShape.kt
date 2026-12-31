package com.harugon.trode.ui.track

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import kotlin.math.floor
import kotlin.math.roundToInt

/** 1つの移動の跡を行ごとに分けて描くときの、どの部分か（刻みの間と左右を、行の境でそろえるため） */
enum class TrackPart {
    /** 滞在のアイコンから、移動の行との境まで */
    START,

    /** 移動の行の端から端まで */
    MIDDLE,

    /** 移動の行との境から、滞在のアイコンまで */
    END
}

/**
 * 移動手段ごとの、跡の形
 *
 * 地図の線・タイムラインの縦の線・1日の距離の帯・ウィジェットの図で、同じ形を使う。
 * 色が見分けにくい人にも、形だけで手段が伝わるようにする。
 *
 * - 歩き・走り: 左右に分かれた靴底の刻み（走りは歩幅が広い）
 * - 自転車: 1本のわだち
 * - 車: 太い1本の線（2本に分けると、同じ道を往復したときに線がからまる）
 * - 電車: 線路（1本の線と枕木）
 * - 車か電車か決めきれない乗り物: 車より少し細い1本の線（色も淡くして見分ける）
 * - 飛行機: 点の並び（空の上に道はなく、位置も取れないことが多い。記録なしとは色で見分ける。地図では、測れた区間だけを1本の線にする）
 * - 記録なし: 点の並び
 *
 * 大きさの単位は、描く側が決める倍率を掛ける前の値（地図では縮尺 14 の px、画面では dp）。
 *
 * @property lines 端から端まで通る線
 * @property stamp 線に沿って並べる刻み（なければ null）
 */
enum class TrackShape(val lines: List<Line>, val stamp: Stamp?) {
    WALK(emptyList(), Stamp(pitch = 7.6f, length = 8.6f, width = 4f, offset = 2.7f, slant = 0.7f)),
    RUN(emptyList(), Stamp(pitch = 12.5f, length = 12f, width = 3.8f, offset = 2.7f, slant = 0.7f)),
    BICYCLE(listOf(Line(0f, 4f)), null),
    ROAD(listOf(Line(0f, 7.4f)), null),
    RAIL(listOf(Line(0f, 3.2f)), Stamp(pitch = 8f, length = 3f, width = 10f)),
    VEHICLE(listOf(Line(0f, 6f)), null),
    GAP(emptyList(), Stamp(pitch = 7f, length = 2.6f, width = 2.6f, round = true));

    /** 進む向きに沿った線（[offset] は中心からのずれ。進む向きの右が正） */
    data class Line(val offset: Float, val width: Float)

    /**
     * 線に沿って並べる刻み
     *
     * @property pitch 刻みの中心どうしの間
     * @property length 進む向きの長さ
     * @property width 進む向きに直角な幅
     * @property offset 中心からのずれ（0 でなければ、左右交互に並べる）
     * @property slant 刻みの両端の傾き（左右で向きが逆になる）
     * @property round 丸い点か
     */
    data class Stamp(
        val pitch: Float,
        val length: Float,
        val width: Float,
        val offset: Float = 0f,
        val slant: Float = 0f,
        val round: Boolean = false
    ) {
        /** [index] 番目の刻みの4つの角（進む向きを x、右を y とした、刻みの中心からの位置。x, y の順に並べる） */
        fun corners(index: Int): FloatArray {
            val side = if (index % 2 == 0) -1f else 1f
            val s = if (offset == 0f) 0f else slant * side
            val y = offset * side
            return floatArrayOf(
                -length / 2 - s, y - width / 2,
                length / 2 - s, y - width / 2,
                length / 2 + s, y + width / 2,
                -length / 2 + s, y + width / 2
            )
        }

        /** 長さ [total] に並ぶ刻みの中心の位置（余りは両端に等分する。1つも入らない短さでも、真ん中に1つ置く） */
        fun centers(total: Float): FloatArray {
            if (total <= 0f) return FloatArray(0)
            val count = floor(total / pitch).toInt()
            if (count == 0) return floatArrayOf(total / 2)
            val pad = (total - count * pitch) / 2
            return FloatArray(count) { pad + (it + 0.5f) * pitch }
        }

        /**
         * 長さ [total] に、余りが出ないよう間を少し伸び縮みさせて並べた刻みの中心の位置
         *
         * 両端が間の半分ずつになるので、続けて描く跡（[TrackPart]）との境でも間がそろう。
         * 左右交互の刻みは、[even] なら偶数個にする（どの跡も左で始まり右で終わり、続きの跡と左右が交互になる）。
         */
        fun fittedCenters(total: Float, even: Boolean): FloatArray {
            if (total <= 0f) return FloatArray(0)
            val count = if (even && offset != 0f) (total / pitch / 2).roundToInt().coerceAtLeast(1) * 2
            else (total / pitch).roundToInt().coerceAtLeast(1)
            return FloatArray(count) { (it + 0.5f) * total / count }
        }
    }

    companion object {
        /** 縁取りの太さ（どの形もこの中に収まる） */
        const val CASING_WIDTH = 14f

        /** 移動手段と、分かっていれば乗り物の種類から決める形 */
        fun of(mode: MovementMode?, vehicleKind: VehicleKind? = null): TrackShape = when (mode) {
            MovementMode.WALKING -> WALK
            MovementMode.RUNNING -> RUN
            MovementMode.BICYCLE -> BICYCLE
            MovementMode.VEHICLE, null -> when (vehicleKind) {
                VehicleKind.TRAIN -> RAIL
                VehicleKind.ROAD_VEHICLE -> ROAD
                VehicleKind.PLANE -> GAP
                VehicleKind.SHIP, null -> VEHICLE
            }
        }
    }
}
