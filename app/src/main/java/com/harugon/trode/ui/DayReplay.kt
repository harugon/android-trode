package com.harugon.trode.ui

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.ui.replay.ReplayPacing

/**
 * 1日のリプレイの速さ
 *
 * @property key 設定に保存する値（名前を変えても保存した値は変えない）
 * @property rate 移動を再生するときの倍率（実際の時間 ÷ 再生する時間）
 * @property zoomOffset 自動ズームで縮尺をずらす量（速いほど広く見せる。印がすぐ画面の外へ出ないように）
 */
enum class ReplaySpeed(val key: String, val rate: Double, val zoomOffset: Double) {
    X1("x1", 1.0, 0.0),
    X3("x3", 3.0, 0.0),
    X5("x5", 5.0, 0.0),
    X10("x10", 10.0, 0.0),
    X30("x30", 30.0, 0.0),
    X60("x60", 60.0, 0.0),
    X150("x150", 150.0, -0.25),
    X300("x300", 300.0, -0.5),
    X600("x600", 600.0, -1.0),
    X1200("x1200", 1200.0, -1.5);

    /** 速さの切り替えに出す名前 */
    val label: String get() = txt(R.string.playback_speed, rate.toInt())

    companion object {
        /** 初めて再生するときの速さ（300倍は街の中の移動が一瞬で終わって速すぎたので、60倍にする） */
        val DEFAULT = X60

        /** ナビで初めて再生するときの速さ（道を進んで見える速さ。時速50kmで1秒に140mほど） */
        val NAVIGATION_DEFAULT = X10

        /** ナビで選べる速さ（遅い速さもすべて） */
        val NAVIGATION_CHOICES: List<ReplaySpeed> = entries

        /** ナビ以外で選べる速さ（1日を振り返るので、10倍から） */
        val CHOICES: List<ReplaySpeed> = entries.filter { it.rate >= X10.rate }

        /** 保存した値から戻す（知らない値・未保存なら [default]） */
        fun fromKey(key: String?, default: ReplaySpeed = DEFAULT): ReplaySpeed = entries.firstOrNull { it.key == key } ?: default
    }
}

/** リプレイで、ある時刻にいた地点 */
data class ReplayPosition(val latitude: Double, val longitude: Double)

/**
 * リプレイのある瞬間
 *
 * @property time その瞬間の実際の時刻
 * @property item その時刻を含む区間
 * @property position その時刻にいた地点（記録なしの区間・点のない移動なら null）
 */
data class ReplayFrame(val time: Long, val item: TimelineItem, val position: ReplayPosition?)

/**
 * 1日のリプレイ（再生した時間と実際の時刻の対応）
 *
 * 移動は [ReplaySpeed.rate] の倍率で、実際の時間に比例して再生する。滞在と記録なしは長くても
 * [MAX_VISIT_PLAY_MS]・[MAX_GAP_PLAY_MS] に詰める（8時間の睡眠をそのまま倍率で流すと、移動を見る前に飽きてしまう）。
 * 区間の中では、再生した時間と実際の時刻を比例させる。ただしナビでは、移動の中の曲がり角と出発・到着をゆっくり進める
 * （[ReplayPacing]）。
 *
 * 再生の位置は「再生を始めてからのミリ秒」（progress、Double）で持ち、画面は実際の時刻で持つ。
 * 速さを変えたり、記録が増えて作り直したりしても、実際の時刻から再生の位置を求め直せば同じ瞬間から続けられる。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class DayReplay private constructor(private val steps: List<Step>) {

    /**
     * @property playStart この区間の再生を始める位置（ms）
     * @property playMs この区間を再生する長さ（ms）
     * @property cruiseRate 速さを変えないところの倍率（実際の時間 ÷ 再生する時間）
     * @property played 等間隔の時刻ごとの、区間の始めからの再生した時間（比例させるだけなら null）
     */
    private class Step(
        val item: TimelineItem,
        val playStart: Double,
        val playMs: Double,
        val cruiseRate: Double,
        private val played: DoubleArray?
    ) {
        val start: Long get() = item.startTime
        val end: Long get() = item.endTime
        val playEnd: Double get() = playStart + playMs

        /** 区間の始めから [elapsed] ms 再生したときの、実際の時間の割合 */
        fun realFraction(elapsed: Double): Double {
            val p = played ?: return (elapsed / playMs).coerceIn(0.0, 1.0)
            var low = 0
            var high = p.lastIndex - 1
            while (low < high) {
                val mid = (low + high + 1) ushr 1
                if (p[mid] <= elapsed) low = mid else high = mid - 1
            }
            val f = ((elapsed - p[low]) / (p[low + 1] - p[low])).coerceIn(0.0, 1.0)
            return (low + f) / p.lastIndex
        }

        /** 実際の時間の割合 [f] までに再生した時間 */
        fun playedAt(f: Double): Double {
            val p = played ?: return playMs * f
            val x = f * p.lastIndex
            val i = x.toInt().coerceAtMost(p.lastIndex - 1)
            return p[i] + (p[i + 1] - p[i]) * (x - i)
        }

        /** 実際の時間の割合 [f] での倍率 */
        fun rateAt(f: Double): Double {
            val p = played ?: return cruiseRate
            val i = (f * p.lastIndex).toInt().coerceIn(0, p.lastIndex - 1)
            return (end - start).toDouble() / p.lastIndex / (p[i + 1] - p[i])
        }
    }

    /** 再生する区間（時刻順。長さのない区間は除いたもの） */
    val items: List<TimelineItem> = steps.map { it.item }

    /** 再生する長さ（ms） */
    val totalPlayMs: Double = steps.last().playEnd

    /** 最初の区間の開始時刻 */
    val startTime: Long = steps.first().start

    /** 最後の区間の終了時刻 */
    val endTime: Long = steps.last().end

    /** 再生の位置 [progress]（ms）にあたる実際の時刻 */
    fun timeAt(progress: Double): Long {
        val step = stepAtProgress(progress)
        val f = step.realFraction(progress - step.playStart)
        return step.start + Math.round((step.end - step.start) * f)
    }

    /** 実際の時刻 [time] にあたる再生の位置（ms）。1日の範囲の外は、最初か最後にする */
    fun progressOf(time: Long): Double {
        if (time <= startTime) return 0.0
        if (time >= endTime) return totalPlayMs
        val step = stepAtTime(time)
        return step.playStart + step.playedAt(fractionAt(step, time))
    }

    /** 時刻 [time] を含む区間の、速さを変えないところの倍率（実際の時間 ÷ 再生する時間） */
    fun cruiseRateAt(time: Long): Double = stepAtTime(time.coerceIn(startTime, endTime)).cruiseRate

    /** 時刻 [time] での倍率（ナビの曲がり角・出発・到着では [cruiseRateAt] より遅い） */
    fun rateAt(time: Long): Double {
        val step = stepAtTime(time.coerceIn(startTime, endTime))
        return step.rateAt(fractionAt(step, time))
    }

    private fun fractionAt(step: Step, time: Long): Double {
        val length = step.end - step.start
        return if (length <= 0) 0.0 else ((time - step.start).toDouble() / length).coerceIn(0.0, 1.0)
    }

    /** 実際の時刻 [time] のリプレイの瞬間（その時刻を含む区間と、いた地点） */
    fun frameAt(time: Long): ReplayFrame {
        val clamped = time.coerceIn(startTime, endTime)
        val item = stepAtTime(clamped).item
        return ReplayFrame(clamped, item, positionOf(item, clamped))
    }

    /** 時刻を [from] から [to] へ動かしたとき、別の区間に移ったか（シークで区間をまたいだら手応えを返す） */
    fun crossesItem(from: Long?, to: Long): Boolean {
        if (from == null) return false
        return stepAtTime(from.coerceIn(startTime, endTime)) !== stepAtTime(to.coerceIn(startTime, endTime))
    }

    /** 再生の位置を含む区間（区間の境目は後の区間にする） */
    private fun stepAtProgress(progress: Double): Step {
        var low = 0
        var high = steps.lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (steps[mid].playStart <= progress) low = mid else high = mid - 1
        }
        return steps[low]
    }

    /** 時刻を含む区間（区間の境目は後の区間にする。区間の間の隙間は、前の区間にする） */
    private fun stepAtTime(time: Long): Step {
        var low = 0
        var high = steps.lastIndex
        while (low < high) {
            val mid = (low + high + 1) ushr 1
            if (steps[mid].start <= time) low = mid else high = mid - 1
        }
        return steps[low]
    }

    companion object {
        /** 滞在を再生する最長の長さ */
        const val MAX_VISIT_PLAY_MS = 1_200.0

        /** 短い滞在でも、場所が分かるよう少しは止まって見せる長さ */
        const val MIN_VISIT_PLAY_MS = 400.0

        /** 記録なしを再生する最長の長さ */
        const val MAX_GAP_PLAY_MS = 600.0

        /** 短い移動でも、動いたことが分かるよう再生する最短の長さ */
        const val MIN_TRIP_PLAY_MS = 1_500.0

        /**
         * 1日のタイムラインからリプレイを作る
         *
         * 並び順は問わない（画面の一覧は新しい順）。長さのない区間は使わない。
         * 地点の分かる区間（滞在の中心・点のある移動）が1つもなければ、再生するものがないので null。
         *
         * @param paced 移動の曲がり角と出発・到着をゆっくり進めるか（ナビ。[ReplayPacing]）
         */
        fun of(items: List<TimelineItem>, speed: ReplaySpeed, paced: Boolean = false): DayReplay? {
            val sorted = items.filter { it.endTime > it.startTime }.sortedBy { it.startTime }
            if (sorted.none { positionOf(it, it.startTime) != null }) return null
            var playStart = 0.0
            val steps = sorted.map { item ->
                val base = playLength(item, speed)
                val played = if (paced && item.kind == TimelineItem.Kind.TRIP && item.locations.size >= 2) ReplayPacing.of(item, base) else null
                val playMs = played?.last() ?: base
                Step(item, playStart, playMs, (item.endTime - item.startTime) / base, played).also { playStart += playMs }
            }
            return DayReplay(steps)
        }

        /** 区間を再生する長さ（ms） */
        internal fun playLength(item: TimelineItem, speed: ReplaySpeed): Double {
            val scaled = (item.endTime - item.startTime) / speed.rate
            return when (item.kind) {
                TimelineItem.Kind.TRIP -> maxOf(scaled, MIN_TRIP_PLAY_MS)
                TimelineItem.Kind.VISIT -> scaled.coerceIn(MIN_VISIT_PLAY_MS, MAX_VISIT_PLAY_MS)
                TimelineItem.Kind.GAP -> minOf(scaled, MAX_GAP_PLAY_MS)
            }.coerceAtLeast(1.0)
        }

        /** 区間の中で、時刻 [time] にいた地点 */
        private fun positionOf(item: TimelineItem, time: Long): ReplayPosition? = when (item.kind) {
            TimelineItem.Kind.TRIP -> TripProfiles.positionAt(item.locations, time)?.let { ReplayPosition(it.latitude, it.longitude) }
            TimelineItem.Kind.VISIT -> {
                val lat = item.centerLatitude
                val lng = item.centerLongitude
                if (lat != null && lng != null) ReplayPosition(lat, lng)
                else item.locations.takeIf { it.isNotEmpty() }?.let { points ->
                    ReplayPosition(points.map { it.latitude }.average(), GeoMath.meanLongitude(points.map { it.longitude }))
                }
            }
            TimelineItem.Kind.GAP -> null
        }
    }
}
