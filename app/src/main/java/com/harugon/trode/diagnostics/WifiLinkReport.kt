package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.timeline.GeoMath
import kotlin.math.abs

/**
 * つないだ Wi-Fi が、滞在の分断を防ぐのと出発に気づくのに使えそうかの集計
 *
 * @property events 残した変化の数
 * @property connections つながった回数（番号を読めたもの。機器の切り替えは続きとみなす）
 * @property unreadable つながっていたのに番号を読めなかった回数（多ければ、この端末では使えない）
 * @property stays つないだ Wi-Fi のある滞在の数
 * @property split つないだままなのに分かれた滞在の組（分断を防げそうなもの）
 * @property drops 滞在の途中で切れた回数（切れただけで出発とみなすと、間違える回数）
 * @property rejoined [drops] のうち、[REJOIN_MS] 以内につなぎ直した回数
 * @property leaveDelays 滞在の終わりから切れるまでの時間（ミリ秒。負なら、滞在の終わりより先に切れた）
 */
data class WifiLinkReport(
    val events: Int = 0,
    val connections: Int = 0,
    val unreadable: Int = 0,
    val stays: Int = 0,
    val split: List<Pair<WifiStay, WifiStay>> = emptyList(),
    val drops: Int = 0,
    val rejoined: Int = 0,
    val leaveDelays: List<Long> = emptyList()
) {
    /** 滞在の終わりから切れるまでの時間の中央値 */
    val leaveSummary: String
        get() {
            if (leaveDelays.isEmpty()) return "なし"
            val seconds = leaveDelays.sorted()[leaveDelays.size / 2] / 1000
            val length = abs(seconds).let { if (it < 60) "${it}秒" else "${it / 60}分" }
            return "$length${if (seconds < 0) "前" else "後"}（${leaveDelays.size}件）"
        }

    /** 切れずにつながっていた間（[lost] は切れて終わったか。記録が止まった・番号を読めなくなって終わったものは false） */
    private data class Session(val start: Long, val end: Long, val lost: Boolean)

    companion object {
        const val REJOIN_MS = 2 * 60_000L

        /** 滞在の終わりのこれより前に切れたら、滞在の途中とみなす */
        private const val LEAVE_BEFORE_MS = 3 * 60_000L

        /** 滞在の終わりからこれより後に切れたものは、出発と関係ないとみなす */
        private const val LEAVE_AFTER_MS = 10 * 60_000L

        /** つないだままこれより離れたら、持ち歩くルーターか乗り物の Wi-Fi とみなす */
        private const val PORTABLE_M = 1_000.0

        /** [events] は時刻の順 */
        fun of(events: List<WifiLinkEntity>, visits: List<WifiStay>): WifiLinkReport {
            val sessions = sessions(events)
            val ordered = visits.sortedBy { it.start }
            val used = sessions.associateWith { s -> ordered.filter { it.start < s.end && it.end > s.start } }
                .filterValues { inside -> inside.indices.none { i -> inside.drop(i + 1).any { distance(inside[i], it) > PORTABLE_M } } }
            val lost = used.keys.filter { it.lost }
            val drops = lost.filter { s -> ordered.any { s.end >= it.start && s.end < it.end - LEAVE_BEFORE_MS } }
            return WifiLinkReport(
                events = events.size,
                connections = sessions.size,
                unreadable = events.count { it.event == WifiLinkEntity.UNREADABLE },
                stays = used.values.flatten().distinct().size,
                split = used.values.flatMap { it.zipWithNext() },
                drops = drops.size,
                rejoined = drops.count { s -> events.any { it.event == WifiLinkEntity.CONNECTED && it.time in s.end..s.end + REJOIN_MS } },
                leaveDelays = ordered.mapNotNull { visit ->
                    lost.firstOrNull { it.start < visit.end - LEAVE_BEFORE_MS && it.end in visit.end - LEAVE_BEFORE_MS..visit.end + LEAVE_AFTER_MS }
                        ?.let { it.end - visit.end }
                }
            )
        }

        private fun sessions(events: List<WifiLinkEntity>): List<Session> {
            val found = mutableListOf<Session>()
            var start: Long? = null
            for (e in events) {
                val from = start
                if (e.event == WifiLinkEntity.CONNECTED) {
                    if (from == null) start = e.time
                    continue
                }
                // 記録を始めた印の前は、アプリが落ちていた間に何があったか分からないので、最後に分かっている時刻で終わりにする
                if (from != null) found += Session(from, if (e.event == WifiLinkEntity.START) from else e.time, e.event == WifiLinkEntity.LOST)
                start = null
            }
            // まだつながっているもの
            start?.let { found += Session(it, events.last().time, false) }
            return found
        }

        private fun distance(a: WifiStay, b: WifiStay) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    }
}
