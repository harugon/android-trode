package com.harugon.trode.diagnostics

import kotlin.math.roundToLong

/**
 * 移動の間に歩いた歩数（移動の詳細に出す）
 *
 * @property steps いつ歩いたかが分かる歩数（移動の時間帯と重なる割合で按分したものを丸める）
 * @property partial 移動の間に、歩数を数えていない時間がある（センサーを登録していなかった・端末を再起動した・
 *   異常な値で数えなかった。その間の歩数は入っていないので、実際はもっと多いかもしれない）
 */
data class TripStepCount(val steps: Long, val partial: Boolean)

/**
 * 1日の歩数の区間と、歩数を数えていないかもしれない時間帯（StepCounts）
 *
 * 区間は増えた歩数しか持たないので、増えたかどうか分からない途切れ（記録をやめた・再起動した）は別に持つ。
 */
data class DaySteps(val intervals: List<StepInterval>, val uncounted: List<UncountedSpan>) {
    companion object {
        val NONE = DaySteps(emptyList(), emptyList())
    }
}

/**
 * 移動の時間帯の歩数を、歩数センサーの区間（StepCounts）から求める
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object TripSteps {

    /**
     * 移動の端だけに重なる途切れを、途切れとみなさない長さ
     *
     * 歩き終わりの値は歩き終えた直後に残るので、移動の終わり（到着を判定した時刻）はそれより少し後になる。
     * そのあと記録が途切れた（アプリが終了された・再起動した）ときの途切れは最後の値から始まるので、
     * 移動の終わりの数十秒だけが重なって、歩き終えた移動まで「途切れた」と出ないようにする。
     * 移動の中に収まる途切れ（歩いている途中の再起動など）は、短くても途切れとする。
     */
    const val EDGE_TOLERANCE_MS = 2 * 60 * 1000L

    /**
     * [start]〜[end] の移動の歩数（数えた歩数が1歩もなければ null）
     *
     * 0歩のときは出さない: 乗り物・自転車の移動では歩数が増えず、歩数を記録していなかった時間とも
     * 見分けられないため（「0歩」と出すと、記録していなかった移動まで歩いていないように見える）。
     */
    fun of(steps: DaySteps, start: Long, end: Long): TripStepCount? {
        if (end <= start) return null
        val counted = StepCounts.counted(steps.intervals, start, end).roundToLong()
        if (counted <= 0) return null
        return TripStepCount(counted, partial = steps.uncounted.any { missedDuring(it, start, end) })
    }

    /** 移動の間に数えていない時間があったか（移動の中に収まる途切れか、[EDGE_TOLERANCE_MS] 以上重なる途切れ） */
    private fun missedDuring(span: UncountedSpan, start: Long, end: Long): Boolean {
        val overlap = minOf(span.end, end) - maxOf(span.start, start)
        if (overlap <= 0) return false
        val inside = span.start >= start && span.end <= end
        return inside || overlap >= EDGE_TOLERANCE_MS
    }
}
