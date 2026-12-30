package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.i18n.txt
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.ceil

/** 市区町村の塗りの濃さ（薄い順。どれでもなければ「まだ」） */
enum class MunicipalityLevel(@param:StringRes private val labelRes: Int) {
    PASSED(R.string.passed_through),
    STAYED(R.string.visited),
    SLEPT(R.string.stayed_overnight);

    val label: String get() = txt(labelRes)
}

/**
 * ある日に、市区町村へ来たこと
 *
 * @property date 来た日（泊まったときは、その夜が始まった日）
 * @property start もとになった滞在か移動の始まり
 * @property placeId 滞在した場所（通過した移動なら null）
 */
data class MunicipalityEvent(
    val code: Int,
    val level: MunicipalityLevel,
    val date: LocalDate,
    val start: Long,
    val end: Long,
    val placeId: Long? = null
)

/**
 * 市区町村の塗り分け
 *
 * @property levels 塗った市区町村の、いちばん濃い段階
 * @property painted 新しく塗った（段階が上がった）こと（新しい順）
 */
data class MunicipalityRecords(
    val levels: Map<Int, MunicipalityLevel> = emptyMap(),
    val painted: List<MunicipalityEvent> = emptyList()
) {
    /** [municipalities] のうち、[level] の数（null なら「まだ」の数） */
    fun count(municipalities: List<Municipality>, level: MunicipalityLevel?): Int =
        municipalities.count { it.counted && levels[it.code] == level }
}

/**
 * 訪れた市区町村を、泊まった・立ち寄った・通過した の3段階で調べる
 *
 * - 立ち寄った: 滞在した場所がその市区町村にある
 * - 泊まった: 滞在が 0〜5時に3時間以上かかる（日付をまたぐ滞在はつなげてから見る）
 * - 通過した: 移動の経路がその市区町村を [MIN_PASS_METERS] 以上通った。
 *   上空を通っただけの飛行機は除き、境目をかすめただけ・測位の揺れで隣にはみ出しただけの分も数えない
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object MunicipalityVisits {
    /** 滞在した場所が海の上に出たとき、近い市区町村とみなす距離 */
    const val SHORE_METERS = 1_000.0

    /** 経路を調べる間隔 */
    private const val STEP_METERS = 100.0

    /** 国の境界は約500m の誤差で間引いてあるので、国境のそばを通っただけの分を数えないよう、粗く見る */
    private const val COUNTRY_STEP_METERS = 1_000.0
    private const val MIN_COUNTRY_PASS_METERS = 5_000.0

    /** この長さ以上通ったら、通過したとみなす */
    const val MIN_PASS_METERS = 300.0

    private const val NIGHT_END_HOUR = 5L
    private const val MIN_SLEEP_MS = 3 * 60 * 60 * 1000L

    /**
     * 滞在から分かること（場所が消えた訪問・[map] の外の訪問は除く）
     *
     * @param shore 海の上に出た場所を、近い所とみなす距離（国は [CountryMap.COAST_M]）
     */
    fun stays(visits: List<VisitEntity>, places: List<PlaceEntity>, map: MunicipalityMap, zone: ZoneId, shore: Double = SHORE_METERS): List<MunicipalityEvent> {
        val codes = places.associate { it.placeId to map.near(it.latitude, it.longitude, shore)?.code }
        return visits.groupBy { it.placeId }.flatMap { (placeId, own) ->
            val code = codes[placeId] ?: return@flatMap emptyList()
            PlaceHistories.join(own).flatMap { visit ->
                listOfNotNull(
                    MunicipalityEvent(code, MunicipalityLevel.STAYED, dateOf(visit.startTime, zone), visit.startTime, visit.endTime, placeId),
                    firstNight(visit.startTime, visit.endTime, zone)?.let {
                        MunicipalityEvent(code, MunicipalityLevel.SLEPT, it, visit.startTime, visit.endTime, placeId)
                    }
                )
            }
        }
    }

    /** 1日分の経路が通った市区町村 */
    fun passes(day: MovementLines.Day, map: MunicipalityMap, zone: ZoneId): List<MunicipalityEvent> =
        passes(day, map, zone, STEP_METERS, MIN_PASS_METERS)

    /** 1日分の経路が通った国 */
    fun countryPasses(day: MovementLines.Day, world: MunicipalityMap, zone: ZoneId): List<MunicipalityEvent> =
        passes(day, world, zone, COUNTRY_STEP_METERS, MIN_COUNTRY_PASS_METERS)

    private fun passes(day: MovementLines.Day, map: MunicipalityMap, zone: ZoneId, step: Double, minimum: Double): List<MunicipalityEvent> =
        day.paths.filter { !it.airborne }.groupBy { it.startTime }.values.flatMap { paths ->
            val meters = HashMap<Int, Double>()
            paths.forEach { measure(it, map, meters, step) }
            val trip = paths.first()
            meters.filterValues { it >= minimum }.keys.map { code ->
                MunicipalityEvent(code, MunicipalityLevel.PASSED, dateOf(trip.startTime, zone), trip.startTime, trip.endTime)
            }
        }

    /** 来たことを、市区町村ごとの濃さと「新しく塗った」にまとめる */
    fun records(events: List<MunicipalityEvent>): MunicipalityRecords {
        val levels = HashMap<Int, MunicipalityLevel>()
        val painted = mutableListOf<MunicipalityEvent>()
        for ((code, own) in events.groupBy { it.code }) {
            // 段階ごとに初めての1件。より濃い段階が同じ日か先に来ていれば、塗りは変わらないので並べない
            val firsts = own.groupBy { it.level }.mapValues { (_, list) -> list.minWith(compareBy({ it.date }, { it.start })) }
            levels[code] = firsts.keys.max()
            painted += firsts.values.filter { event -> firsts.values.none { it.level > event.level && it.date <= event.date } }
        }
        return MunicipalityRecords(levels, painted.sortedWith(compareByDescending<MunicipalityEvent> { it.date }.thenByDescending { it.start }.thenBy { it.code }))
    }

    /**
     * 初めに出す都道府県（立ち寄った市区町村のいちばん多い所。なければ通過した所、それもなければ東京都）
     *
     * 通過した数を足さないのは、通過を調べ終えたときに、見ている都道府県が入れ替わらないようにするため。
     */
    fun homePrefecture(records: MunicipalityRecords): Int {
        fun most(level: (MunicipalityLevel) -> Boolean) =
            records.levels.entries.filter { level(it.value) }.groupingBy { it.key / 1000 }.eachCount()
                .maxWithOrNull(compareBy({ it.value }, { -it.key }))?.key
        return most { it >= MunicipalityLevel.STAYED } ?: most { true } ?: 13
    }

    /** 滞在の中の、初めて泊まった夜（その夜が始まった日。日付が変わってから着いたときは着いた日） */
    internal fun firstNight(start: Long, end: Long, zone: ZoneId): LocalDate? {
        val first = dateOf(start, zone)
        var date = first
        while (true) {
            val midnight = date.atStartOfDay(zone)
            val from = midnight.toInstant().toEpochMilli()
            if (from >= end) return null
            val to = midnight.plusHours(NIGHT_END_HOUR).toInstant().toEpochMilli()
            if (minOf(to, end) - maxOf(from, start) >= MIN_SLEEP_MS) return maxOf(date.minusDays(1), first)
            date = date.plusDays(1)
        }
    }

    /** 経路を [step] メートルごとに調べ、市区町村ごとに通った長さを足す */
    private fun measure(path: MovementPath, map: MunicipalityMap, meters: HashMap<Int, Double>, step: Double) {
        for (i in 1 until path.size) {
            val lat1 = path.latitude(i - 1)
            val lon1 = path.longitude(i - 1)
            val lat2 = path.latitude(i)
            val lon2 = path.longitude(i)
            val length = GeoMath.distance(lat1, lon1, lat2, lon2)
            if (length <= 0) continue
            val steps = ceil(length / step).toInt()
            for (s in 0 until steps) {
                val t = (s + 0.5) / steps
                val code = map.at(lat1 + (lat2 - lat1) * t, GeoMath.interpolateLongitude(lon1, lon2, t))?.code ?: continue
                meters[code] = (meters[code] ?: 0.0) + length / steps
            }
        }
    }

    private fun dateOf(time: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
}
