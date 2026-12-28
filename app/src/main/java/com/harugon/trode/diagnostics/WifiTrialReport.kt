package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.GeoMath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** Wi-Fi を記録できた滞在（[chosen] はユーザーが滞在先を決めたか、[levels] は機器ごとの電波の強さの平均） */
data class WifiStay(
    val start: Long, val end: Long, val placeId: Long, val latitude: Double, val longitude: Double,
    val chosen: Boolean, val scans: Int, val levels: Map<String, Int>
)

/** 近くの2つの滞在の、見えた Wi-Fi の似かた（0〜1） */
data class WifiPair(val a: WifiStay, val b: WifiStay, val similarity: Double) {
    val samePlace: Boolean get() = a.placeId == b.placeId
}

/**
 * Wi-Fi で、同じ場所と隣の場所を見分けられそうかの集計
 *
 * @property scans 残した回数
 * @property stays Wi-Fi を記録できた滞在（確定した日のもの）
 * @property dropped 場所の手がかりにならないので外した機器の数（持ち歩く・複数台で番号を共有する・その場かぎり）
 * @property links つないだ Wi-Fi の集計
 * @property pairs [NEAR_M] 以内の滞在の組（離れた場所は、位置だけで見分けられるので比べない）
 */
data class WifiTrialReport(
    val scans: Int, val stays: List<WifiStay>, val pairs: List<WifiPair>, val dropped: Int = 0,
    val links: WifiLinkReport = WifiLinkReport()
) {
    val same: List<Double> get() = pairs.filter { it.samePlace }.map { it.similarity }
    val different: List<Double> get() = pairs.filterNot { it.samePlace }.map { it.similarity }

    val isEmpty: Boolean get() = scans == 0 && links.events == 0

    /** 不具合の報告に入れる文（時刻・場所の番号・似かただけで、アクセスポイントの番号は入れない） */
    fun text(zone: ZoneId): String = buildString {
        fun time(ms: Long) = TIME.format(Instant.ofEpochMilli(ms).atZone(zone))
        fun describe(stay: WifiStay) = "${time(stay.start)} 場所${stay.placeId}${if (stay.chosen) "（選んだ）" else ""}"
        appendLine("滞在中の Wi-Fi の記録（アクセスポイントの番号と名前は入れない）")
        appendLine("残した回数 $scans・記録できた滞在 ${stays.size}・外した機器 $dropped")
        appendLine("似かた（0〜1）: 同じ場所 ${summary(same)} / 別の場所 ${summary(different)}")
        appendLine("つないだ Wi-Fi: ${links.connections}回・番号を読めず ${links.unreadable}回・滞在 ${links.stays}")
        appendLine("  滞在の途中で切れた ${links.drops}回（うち2分以内につなぎ直した ${links.rejoined}回）・滞在の終わりから切れるまで ${links.leaveSummary}")
        appendLine("  つないだままなのに分かれた滞在 ${links.split.size}組")
        links.split.take(MAX_LINES).forEach { (a, b) -> appendLine("  ${describe(a)}〜${time(a.end)} → ${describe(b)}〜${time(b.end)}") }
        appendLine()
        stays.forEach { appendLine("${describe(it)} ${(it.end - it.start) / 60_000}分 ${it.scans}回 ${it.levels.size}台") }
        appendLine()
        pairs.sortedByDescending { it.a.chosen && it.b.chosen }.take(MAX_LINES).forEach {
            appendLine(String.format(Locale.ROOT, "%.2f %s %s × %s", it.similarity, if (it.samePlace) "同じ" else "別", describe(it.a), describe(it.b)))
        }
    }

    companion object {
        const val NEAR_M = 150.0

        /** これより離れた2か所で見えた機器は、持ち歩いているものとみなす */
        private const val PORTABLE_M = 1_000.0

        /**
         * これより離れた2か所のどちらでも強く（[STRONG_DBM] 以上）見えた機器は、1台ではないとみなす
         *
         * 建物じゅうの機器が同じ番号を出す方式（Fortinet の Virtual Cell など）と、近所だけで持ち歩くルーター。
         */
        private const val SHARED_M = 150.0
        private const val STRONG_DBM = -60

        /** 電波の強さを重みにするときの下限（dBm） */
        private const val FLOOR_DBM = -95
        private const val MAX_LINES = 500
        private val TIME = DateTimeFormatter.ofPattern("MM/dd HH:mm")

        fun summary(values: List<Double>): String =
            if (values.isEmpty()) "なし" else String.format(Locale.ROOT, "%.2f（%d組）", values.sorted()[values.size / 2], values.size)

        /** [visits]（[WifiStay.levels] は空でよい）に、その間の [scans] を割り当てて比べる */
        fun of(scans: List<WifiScanEntity>, visits: List<WifiStay>): WifiTrialReport {
            val fixed = HashSet<String>()
            val seen = visits.mapNotNull { visit ->
                val inside = scans.filter { it.time in visit.start..visit.end }.map { it.decode() }
                if (inside.isEmpty()) return@mapNotNull null
                inside.flatten().filterNot { it.isVirtual }.mapTo(fixed) { it.radio }
                val byRadio = inside.map { scan -> scan.groupBy { it.radio }.mapValues { (_, same) -> same.maxOf { it.level } } }
                // 1回だけ強く見えた電波に引きずられないよう、見えなかった回も下限の強さとして平均する
                val levels = byRadio.flatMap { it.keys }.distinct().associateWith { id -> byRadio.sumOf { it[id] ?: FLOOR_DBM } / inside.size }
                visit.copy(scans = inside.size, levels = levels)
            }
            val at = seen.flatMap { s -> s.levels.keys.map { it to s } }.groupBy({ it.first }, { it.second })
            // あとから決めた番号だけの機器は、別の滞在でも見えたときだけ使う（通りがかりのテザリングを除き、業務用の機器は残す）
            val dropped = at.filter { (radio, found) -> radio !in fixed && found.size < 2 || isSpread(radio, found) }.keys
            val stays = seen.map { it.copy(levels = it.levels - dropped) }
            val pairs = stays.flatMapIndexed { i, a ->
                stays.drop(i + 1).filter { distance(a, it) <= NEAR_M }.map { WifiPair(a, it, similarity(a.levels, it.levels)) }
            }
            return WifiTrialReport(scans.size, stays, pairs, dropped.size)
        }

        /** 電波の強さを重みにした、見えた機器の重なり（0〜1） */
        internal fun similarity(a: Map<String, Int>, b: Map<String, Int>): Double {
            fun weight(level: Int?) = maxOf(0, (level ?: FLOOR_DBM) - FLOOR_DBM)
            val ids = a.keys + b.keys
            val all = ids.sumOf { maxOf(weight(a[it]), weight(b[it])) }
            return if (all == 0) 0.0 else ids.sumOf { minOf(weight(a[it]), weight(b[it])) }.toDouble() / all
        }

        /** 1台が置いてあるだけでは見えない離れ方をしているか（場所ごとに、いちばん強く見えた滞在で比べる） */
        private fun isSpread(radio: String, found: List<WifiStay>): Boolean {
            fun level(stay: WifiStay) = stay.levels.getValue(radio)
            val places = found.groupBy { it.placeId }.values.map { stays -> stays.maxBy(::level) }
            return places.indices.any { i ->
                places.drop(i + 1).any { b ->
                    val meters = distance(places[i], b)
                    meters > PORTABLE_M || meters > SHARED_M && level(places[i]) >= STRONG_DBM && level(b) >= STRONG_DBM
                }
            }
        }

        private fun distance(a: WifiStay, b: WifiStay) = GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude)
    }
}

/** 残っている Wi-Fi の記録を、確定した滞在と合わせて集計する */
class WifiTrialReader @Inject constructor(
    private val store: WifiTrialStore,
    private val placeDao: PlaceDao,
    private val clock: AppClock
) {
    /** [start]〜[end] を集計する（滞在の組を総当たりで比べるので、初めから読むのは直近 [RECENT_DAYS] 日） */
    suspend fun load(start: Long = clock.millis() - RECENT_DAYS * 24 * 60 * 60 * 1000, end: Long = clock.millis()): WifiTrialReport {
        val scans = store.getBetween(start, end)
        val links = store.getLinksBetween(start, end)
        if (scans.isEmpty() && links.isEmpty()) return WifiTrialReport(0, emptyList(), emptyList())
        val corrections = placeDao.getPlaceCorrections(start)
        val visits = placeDao.getVisitsSince(start).filter { it.startTime <= end }.map { v ->
            val chosen = corrections.any { it.placeId == v.placeId && it.startTime < v.endTime && it.endTime > v.startTime }
            WifiStay(v.startTime, v.endTime, v.placeId, v.latitude, v.longitude, chosen, 0, emptyMap())
        }
        return WifiTrialReport.of(scans, visits).copy(links = WifiLinkReport.of(links, visits))
    }

    companion object {
        const val RECENT_DAYS = 90L
    }
}
