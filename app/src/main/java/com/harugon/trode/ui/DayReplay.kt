package com.harugon.trode.ui

/**
 * 1日のリプレイの速さ
 *
 * @property key 設定に保存する値（名前を変えても保存した値は変えない）
 * @property rate 移動を再生するときの倍率（実際の時間 ÷ 再生する時間）
 * @property zoomOffset 自動ズームで縮尺をずらす量（速いほど広く見せる。印がすぐ画面の外へ出ないように）
 */
enum class ReplaySpeed(val key: String, val rate: Double, val zoomOffset: Double) {
    X10("x10", 10.0, 0.0),
    X30("x30", 30.0, 0.0),
    X60("x60", 60.0, 0.0),
    X150("x150", 150.0, -0.25),
    X300("x300", 300.0, -0.5),
    X600("x600", 600.0, -1.0),
    X1200("x1200", 1200.0, -1.5);

    /** 速さの切り替えに出す名前 */
    val label: String get() = "${rate.toInt()}倍"

    companion object {
        /** 初めて再生するときの速さ（300倍は街の中の移動が一瞬で終わって速すぎたので、60倍にする） */
        val DEFAULT = X60

        /** 保存した値から戻す（知らない値・未保存なら [DEFAULT]） */
        fun fromKey(key: String?): ReplaySpeed = entries.firstOrNull { it.key == key } ?: DEFAULT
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
 * 区間の中では、再生した時間と実際の時刻を比例させる。
 *
 * 再生の位置は「再生を始めてからのミリ秒」（progress、Double）で持ち、画面は実際の時刻で持つ。
 * 速さを変えたり、記録が増えて作り直したりしても、実際の時刻から再生の位置を求め直せば同じ瞬間から続けられる。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class DayReplay private constructor(private val steps: List<Step>) {

    /**
     * @property playStart この区間の再生を始める位置（ms）
     * @property playMs この区間を再生する長さ（ms）
     */
    private class Step(val item: TimelineItem, val playStart: Double, val playMs: Double) {
        val start: Long get() = item.startTime
        val end: Long get() = item.endTime
        val playEnd: Double get() = playStart + playMs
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
        val f = ((progress - step.playStart) / step.playMs).coerceIn(0.0, 1.0)
        return step.start + Math.round((step.end - step.start) * f)
    }

    /** 実際の時刻 [time] にあたる再生の位置（ms）。1日の範囲の外は、最初か最後にする */
    fun progressOf(time: Long): Double {
        if (time <= startTime) return 0.0
        if (time >= endTime) return totalPlayMs
        val step = stepAtTime(time)
        val length = step.end - step.start
        val f = if (length <= 0) 0.0 else ((time - step.start).toDouble() / length).coerceIn(0.0, 1.0)
        return step.playStart + step.playMs * f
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
         */
        fun of(items: List<TimelineItem>, speed: ReplaySpeed): DayReplay? {
            val sorted = items.filter { it.endTime > it.startTime }.sortedBy { it.startTime }
            if (sorted.none { positionOf(it, it.startTime) != null }) return null
            var playStart = 0.0
            val steps = sorted.map { item ->
                val playMs = playLength(item, speed)
                Step(item, playStart, playMs).also { playStart += playMs }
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
                    ReplayPosition(points.map { it.latitude }.average(), points.map { it.longitude }.average())
                }
            }
            TimelineItem.Kind.GAP -> null
        }
    }
}
