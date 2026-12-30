package com.harugon.trode.ui.movie

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import com.harugon.trode.timeline.MunicipalityMap
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.sin

/** 架空の1年（岐阜に住んで名古屋へ通い、ときどき旅行する） */
internal object MovieSample {
    val first: LocalDate = LocalDate.of(2026, 1, 1)
    val last: LocalDate = LocalDate.of(2026, 12, 30)
    private const val HOUR = 3_600_000L

    private val gifu = 136.756 to 35.409
    private val nagoya = 136.882 to 35.171
    private val tokyo = listOf(nagoya, 137.40 to 34.77, 138.39 to 34.97, 139.07 to 35.10, 139.62 to 35.51, 139.767 to 35.681)
    private val osaka = listOf(gifu, 136.29 to 35.31, 135.76 to 34.985, 135.50 to 34.733)
    private val fukuoka = osaka.drop(3) + listOf(134.69 to 34.83, 133.92 to 34.67, 132.475 to 34.398, 131.40 to 34.09, 130.42 to 33.59)
    private val kanazawa = listOf(gifu, 136.29 to 35.31, 136.22 to 36.06, 136.648 to 36.578)
    private val nagano = listOf(nagoya, 137.45 to 35.49, 137.97 to 36.23, 138.19 to 36.64)
    private val hokkaido = listOf(141.68 to 42.78, 141.35 to 43.07, 142.36 to 43.76)

    fun millis(month: Int, day: Int, hour: Int) = LocalDate.of(2026, month, day).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + hour * HOUR

    /** 線らしく見えるように、間を細かく分けて揺らす */
    private fun path(points: List<Pair<Double, Double>>, start: Long, hours: Double, mode: MovementMode = MovementMode.VEHICLE): MovementPath {
        val out = mutableListOf<Double>()
        for ((a, b) in points.zipWithNext()) for (i in 0 until 24) {
            val t = i / 24.0
            val sway = sin(t * Math.PI) * sin(t * 19 + a.first * 7) * 0.03
            out += a.first + (b.first - a.first) * t + sway
            out += a.second + (b.second - a.second) * t + sway * 0.6
        }
        out += points.last().first
        out += points.last().second
        return MovementPath(mode, out.toDoubleArray(), start, start + (hours * HOUR).toLong())
    }

    val paths: List<MovementPath> = buildList {
        val trips = listOf(Triple(2, 14, osaka), Triple(3, 21, tokyo), Triple(5, 3, osaka + fukuoka.drop(1)), Triple(6, 20, kanazawa),
            Triple(9, 19, nagano), Triple(11, 21, tokyo))
        val away = trips.flatMap { (m, d, _) -> (0L..2L).map { LocalDate.of(2026, m, d).plusDays(it) } } + (10L..14L).map { LocalDate.of(2026, 8, it.toInt()) }
        var day = first
        while (day <= last) {
            if (day.dayOfWeek.value <= 5 && day !in away) {
                add(path(listOf(gifu, nagoya), millis(day.monthValue, day.dayOfMonth, 8), 0.8))
                add(path(listOf(nagoya, gifu), millis(day.monthValue, day.dayOfMonth, 18), 0.8))
            } else if (day.dayOfWeek.value == 7 && day !in away) {
                add(path(listOf(gifu, 136.78 to 35.45, 136.92 to 35.49), millis(day.monthValue, day.dayOfMonth, 10), 1.5, MovementMode.BICYCLE))
            }
            day = day.plusDays(1)
        }
        for ((m, d, route) in trips) {
            add(path(route, millis(m, d, 7), 4.0))
            add(path(listOf(route.last(), route.last().let { it.first + 0.05 to it.second + 0.03 }), millis(m, d + 1, 10), 2.0, MovementMode.WALKING))
            add(path(route.reversed(), millis(m, d + 2, 16), 4.0))
        }
        add(path(hokkaido, millis(8, 11, 12), 5.0))
        add(path(hokkaido.reversed(), millis(8, 13, 12), 5.0))
    }

    val visits = MovieVisits.count(
        listOf("大阪府" to 2, "京都府" to 2, "東京都" to 3, "福岡県" to 5, "広島県" to 5, "石川県" to 6, "北海道" to 8, "長野県" to 9, "東京都" to 11, "大阪府" to 5)
            .flatMap { (region, month) ->
                listOf(MovieStay(region, millis(month, 21, 9), millis(month, 21, 18)), MovieStay("岐阜県", millis(month, 25, 0), millis(month, 26, 0)))
            }, "岐阜県"
    )

    fun track(japan: MunicipalityMap) = MovieTrack.build(paths, ZoneOffset.UTC, first, last) { lat, lon ->
        japan.at(lat, lon)?.let { MovieArea(it.name, japan.prefectureName(it.prefecture)) }
    }!!
}
