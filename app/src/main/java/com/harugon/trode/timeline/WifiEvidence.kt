package com.harugon.trode.timeline

import com.harugon.trode.data.local.AccessPoint
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.diagnostics.WifiStay
import com.harugon.trode.diagnostics.WifiTrialReport
import com.harugon.trode.diagnostics.WifiTrialStore
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.WifiTrialSettings
import javax.inject.Inject

/**
 * 置いてあると確かめられた Wi-Fi の機器につながっていた間（同じ場所にとどまっていた証拠）
 *
 * 位置が跳んでも、置いてある機器につながったままなら、その電波の届く範囲から出ていない。補助の証拠で、これだけで滞在は作らない。
 * 分からない時間帯では null を返し、呼ぶ側は今までの判定のままにする。
 *
 * 置いてあるとみなすのは、ほかの日の [MIN_VISITS] 回以上の滞在でつなぎ、つないでいた時間の [MIN_SHARE] 以上が同じ所だった機器だけ
 * （持ち歩くルーター・乗り物の Wi-Fi・初めての場所では何もしない）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class WifiEvidence internal constructor(private val spans: List<Span>) {

    /**
     * 機器の置いてある所
     *
     * @property isCertain ほかの所でつないだことが一度もないか
     */
    data class Anchor(val latitude: Double, val longitude: Double, val isCertain: Boolean)

    /** 1つの機器につながっていた間（[link] が同じなら、切れずに機器を切り替えた続き） */
    internal data class Span(val start: Long, val end: Long, val link: Int, val anchor: Anchor)

    /** 時刻 [time] につながっていた機器の所（つながっていない・置いてあるか分からなければ null） */
    fun anchorAt(time: Long): Anchor? = spanAt(time)?.anchor

    /** [start] から [end] まで切れずに、同じ所の機器につながっていたか */
    fun isHeld(start: Long, end: Long): Boolean {
        val from = spanAt(start) ?: return false
        var covered = from.end
        for (span in spans) {
            if (covered >= end) break
            if (span.start < from.start || span === from) continue
            // 間に、切れた・置いてあるか分からない機器につながった時間がある
            if (span.link != from.link || span.start > covered || distance(span.anchor, from.anchor) > HELD_M) return false
            covered = span.end
        }
        return covered >= end
    }

    private fun spanAt(time: Long): Span? = spans.lastOrNull { time in it.start..it.end }

    companion object {
        /** 機器の所から、つないだまま離れられるとみなす距離（メートル。電波の届く範囲と、滞在の中心のずれ） */
        const val HELD_M = 200.0

        /** これより離れた位置は、測位の跳びとみなす */
        const val FAR_M = 250.0

        /** 切れる前のこの間は、もう離れ始めているかもしれないので使わない */
        const val LINGER_MS = 3 * 60_000L

        private const val MIN_VISITS = 2
        private const val MIN_SHARE = 0.9
        private const val MIN_CONNECTED_MS = 5 * 60_000L

        private class Raw(val start: Long, val end: Long, val lost: Boolean, val link: Int, val box: String)

        /**
         * @param events つないだ Wi-Fi の変化（時刻の順。判定する日より前の分も渡す）
         * @param visits ほかの日の滞在（判定する日の滞在は、それ自身を根拠にしないよう除いて渡す）
         * @param since これより前のつながりは、機器の所を知るのにだけ使う
         * @param until 分かっている終わり（まだつながっているものは、ここまでとする）
         */
        fun of(events: List<WifiLinkEntity>, visits: List<VisitEntity>, since: Long, until: Long): WifiEvidence? {
            val raw = connections(events, until)
            val anchors = raw.groupBy { it.box }.mapValues { (_, connected) -> anchorOf(connected, visits) }
            val spans = raw.mapNotNull { r ->
                val anchor = anchors[r.box] ?: return@mapNotNull null
                Span(r.start, r.end, r.link, anchor)
            }
            // 切れる前の時間は、機器を切り替えていても、つながりの全体の終わりから引く
            val lostAt = raw.filter { it.lost }.associate { it.link to it.end - LINGER_MS }
            return spans.map { it.copy(end = minOf(it.end, lostAt[it.link] ?: Long.MAX_VALUE)) }
                .filter { it.end > it.start && it.end >= since }.takeIf { it.isNotEmpty() }?.let(::WifiEvidence)
        }

        private fun connections(events: List<WifiLinkEntity>, until: Long): List<Raw> {
            val found = mutableListOf<Raw>()
            var open: WifiLinkEntity? = null
            var link = 0
            for (e in events) {
                val from = open
                val box = from?.bssid?.let(::boxOf)
                // 見はじめた印の前は、アプリが落ちていた間に何があったか分からない
                if (from != null && box != null && e.event != WifiLinkEntity.START) {
                    found += Raw(from.time, e.time, e.event == WifiLinkEntity.LOST, link, box)
                }
                if (e.event != WifiLinkEntity.CONNECTED) link++
                open = e.takeIf { it.event == WifiLinkEntity.CONNECTED }
            }
            val last = open
            val box = last?.bssid?.let(::boxOf)
            // まだつながっているものも、切れかけているかもしれないので、最後の少しは使わない
            if (last != null && box != null && until > last.time) found += Raw(last.time, until, true, link, box)
            return found
        }

        /** 帯（2.4GHz・5GHz）を切り替えても同じ機器とみなす番号 */
        private fun boxOf(bssid: String): String = AccessPoint(bssid, 0, 0).radio

        private fun anchorOf(connected: List<Raw>, visits: List<VisitEntity>): Anchor? {
            val stays = visits.mapNotNull { v ->
                val ms = connected.sumOf { maxOf(0L, minOf(it.end, v.endTime) - maxOf(it.start, v.startTime)) }
                if (ms >= MIN_CONNECTED_MS) v to ms else null
            }
            if (stays.size < MIN_VISITS) return null
            val latitude = GeoMath.median(stays.map { it.first.latitude })
            val longitude = GeoMath.medianLongitude(stays.map { it.first.longitude })
            val near = stays.filter { (v, _) -> GeoMath.distance(latitude, longitude, v.latitude, v.longitude) <= HELD_M }
            if (near.size < MIN_VISITS || near.sumOf { it.second } < stays.sumOf { it.second } * MIN_SHARE) return null
            return Anchor(latitude, longitude, isCertain = near.size == stays.size)
        }

        private fun distance(a: Anchor, b: Anchor) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    }
}

/** Wi-Fi の記録を、判定の手がかりとして読む（設定がオフなら何も返さない。読むだけで、何も送らない） */
class WifiEvidenceSource @Inject constructor(
    private val store: WifiTrialStore,
    private val settings: WifiTrialSettings,
    private val placeDao: PlaceDao,
    private val clock: AppClock
) {
    /** [day] の判定に使う、つないだ Wi-Fi の手がかり */
    suspend fun held(day: TimeRange): WifiEvidence? {
        if (!settings.enabled.value) return null
        val now = clock.millis()
        val since = minOf(now, day.start) - HISTORY_MS
        val events = store.getLinksBetween(since, now)
        if (events.isEmpty()) return null
        val visits = placeDao.getVisitsSince(since).filter { it.endTime <= day.start || it.startTime >= day.end }
        return WifiEvidence.of(events, visits, day.start - TimelineConfig.DAY_LOOKBACK_MS, now)
    }

    /**
     * 滞在 [stay] で見えた Wi-Fi と、場所ごとにユーザーが選んだ滞在 [chosen] で見えた Wi-Fi の似かた（0〜1。いちばん似た滞在の値）
     *
     * どちらかで見えた機器が [MIN_BOXES] 台に足りなければ、比べない。
     */
    suspend fun similarities(stay: VisitSegment, chosen: Map<PlaceEntity, List<TimeRange>>): Map<Long, Double> {
        if (!settings.enabled.value || chosen.values.all { it.isEmpty() }) return emptyMap()
        val here = store.getBetween(stay.startTime, stay.endTime)
        if (here.isEmpty()) return emptyMap()
        val scans = here.toMutableList()
        val stays = mutableListOf(WifiStay(stay.startTime, stay.endTime, THIS_STAY, stay.latitude, stay.longitude, false, 0, emptyMap()))
        for ((place, ranges) in chosen) for (range in ranges) {
            scans += store.getBetween(range.start, range.end)
            stays += WifiStay(range.start, range.end, place.placeId, place.latitude, place.longitude, true, 0, emptyMap())
        }
        val seen = WifiTrialReport.of(scans.distinctBy { it.scanId }, stays).stays.filter { it.levels.size >= MIN_BOXES }
        val current = seen.firstOrNull { it.placeId == THIS_STAY } ?: return emptyMap()
        return seen.filter { it !== current }.groupBy { it.placeId }
            .mapValues { (_, others) -> others.maxOf { WifiTrialReport.similarity(current.levels, it.levels) } }
    }

    private companion object {
        const val HISTORY_MS = 90L * 24 * 60 * 60 * 1000
        const val MIN_BOXES = 4
        const val THIS_STAY = -1L
    }
}
