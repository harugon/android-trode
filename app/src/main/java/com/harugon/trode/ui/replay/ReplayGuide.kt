package com.harugon.trode.ui.replay

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.ReplayFrame
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * ナビの案内（次の曲がり角か、着く場所までの距離）
 *
 * 記録した経路の形だけから作る。道路の名前や交差点は記録にないので出さない。
 *
 * @property distance 表示する距離（細かく変わり続けないよう丸めたもの）
 * @property placeName 着く場所の名前（曲がり角の案内・名前の分からない場所では null）
 */
data class ReplayGuidance(val kind: Kind, val distance: String, val placeName: String? = null) {
    enum class Kind { LEFT, RIGHT, U_TURN, ARRIVE }

    /** 画面に出す文 */
    val text: String
        get() = when (kind) {
            Kind.LEFT -> txt(R.string.left_in, distance)
            Kind.RIGHT -> txt(R.string.right_in, distance)
            Kind.U_TURN -> txt(R.string.u_turn_in, distance)
            Kind.ARRIVE -> txt(R.string.in_text, placeName ?: txt(R.string.arrival), distance)
        }
}

/** 1日の移動の案内（移動ごとの曲がり角は、初めて使うときに1度だけ求める） */
class ReplayGuide(private val items: List<TimelineItem>) {
    private class Trip(val track: ReplayTrack, val turns: List<ReplayTrack.Turn>, val destination: String?)

    private val trips = IdentityHashMap<TimelineItem, Trip>()

    /** 今の瞬間の案内（移動中でなければ null） */
    fun at(frame: ReplayFrame): ReplayGuidance? {
        val item = frame.item
        if (item.kind != TimelineItem.Kind.TRIP || frame.position == null) return null
        val trip = trips.getOrPut(item) { tripOf(item) }
        if (trip.track.length < ReplayCameraPolicy.MIN_HEADING_DISTANCE_M) return null
        val here = trip.track.distanceAt(frame.time)
        val turn = trip.turns.firstOrNull { it.distanceM > here }?.takeIf { it.distanceM - here <= TURN_NOTICE_M }
        if (turn != null) {
            val kind = when {
                abs(turn.degrees) >= U_TURN_DEG -> ReplayGuidance.Kind.U_TURN
                turn.degrees < 0 -> ReplayGuidance.Kind.LEFT
                else -> ReplayGuidance.Kind.RIGHT
            }
            return ReplayGuidance(kind, distanceText(turn.distanceM - here))
        }
        // 日付で切った移動は点が終わりの時刻より先まであるので、終わりの時刻の距離で測る
        val end = trip.track.distanceAt(item.endTime)
        return ReplayGuidance(ReplayGuidance.Kind.ARRIVE, distanceText((end - here).coerceAtLeast(0.0)), trip.destination)
    }

    private fun tripOf(item: TimelineItem): Trip {
        val track = ReplayTrack.of(item)
        val profile = ReplayMotionProfile.of(item)
        // 電車と飛行機は、線路や航路に沿うだけなので曲がり角を案内しない
        val turns = if (profile == ReplayMotionProfile.TRAIN || profile == ReplayMotionProfile.FLIGHT || profile == ReplayMotionProfile.SHIP) emptyList()
        else track.turns(TURN_SPAN_M)
        val next = items.firstOrNull { it.startTime >= item.endTime }
        return Trip(track, turns, next?.takeIf { it.kind == TimelineItem.Kind.VISIT }?.placeName)
    }

    companion object {
        /** 曲がり角を案内し始める距離 */
        const val TURN_NOTICE_M = 500.0
        const val U_TURN_DEG = 150.0

        /** 曲がり角を探す範囲（前後それぞれ、この2倍） */
        const val TURN_SPAN_M = 15.0

        /** 距離（近いほど細かく丸める） */
        internal fun distanceText(meters: Double): String = when {
            meters < 100 -> UiFormats.meters((meters / 10).roundToInt() * 10)
            meters < 975 -> UiFormats.meters((meters / 50).roundToInt() * 50)
            else -> UiFormats.kilometers(meters / 1000)
        }
    }
}
