package com.harugon.trode.ui.movie

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import com.harugon.trode.timeline.MunicipalityMap
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

class MovieTrackTest {
    private val hour = 3_600_000L
    private val day0 = LocalDate.of(1970, 1, 1)

    private fun path(start: Long, vararg points: Double, end: Long = start + hour, airborne: Boolean = false) =
        MovementPath(MovementMode.WALKING, points, start, end, airborne)

    private fun build(paths: List<MovementPath>, days: Long = 2, zone: ZoneId = ZoneOffset.UTC, locate: (Double, Double) -> MovieArea? = { _, _ -> null }) =
        MovieTrack.build(paths, zone, day0, day0.plusDays(days - 1), locate)

    private fun MovieTrack.kmAcross(view: MovieView, format: MovieFormat) =
        40_075 * Math.cos(Math.toRadians(mercatorLatitude(view.y))) * minOf(format.width, format.height) / (TILE * Math.pow(2.0, view.zoom))

    @Test fun `動かない経路だけなら、ムービーにしない`() {
        assertNull(build(emptyList()))
        assertNull(build(listOf(path(0, 0.0, 0.0, 0.0, 0.0))))
    }

    @Test fun `日付順に並べ、記録のない所は距離に入れない`() {
        val track = build(listOf(path(24 * hour, 10.0, 0.0, 10.02, 0.0), path(0, 0.0, 0.0, 0.01, 0.0)))!!
        assertEquals(0.0, track.at(0.0).km, 0.0)
        assertEquals(3.336, track.at(track.total).km, 0.001)
        assertEquals(2, track.at(track.total).done)
        assertEquals(day0, track.dateAt(track.at(0.0).time))
        assertEquals(day0.plusDays(1), track.dateAt(track.at(track.total).time))
        assertTrue(track.moves[0].x.last() < track.moves[1].x.first())
        // 1つ目の終わりから2つ目の始まりへ、時刻も位置も戻らずに進む
        val moments = (0..600).map { track.at(track.total * it / 600) }
        for ((a, b) in moments.zipWithNext()) {
            assertTrue(a.time <= b.time)
            assertTrue(a.x <= b.x + 1e-12)
            assertTrue(a.km <= b.km + 1e-12)
        }
    }

    @Test fun `途中で切れた移動は、道のりの割合で時刻を分ける`() {
        val track = build(listOf(path(0, 0.0, 0.0, 0.03, 0.0, end = 4 * hour), path(0, 0.04, 0.0, 0.05, 0.0, end = 4 * hour)))!!
        assertEquals(listOf(0L to 3 * hour, 3 * hour to 4 * hour), track.moves.map { it.start to it.end })
    }

    @Test fun `日付変更線をまたぐ経路は、つながった位置に置く`() {
        for (sign in listOf(1.0, -1.0)) {
            val track = build(listOf(path(0, sign * 179.9, 0.0, sign * 180, 0.0), path(hour, -sign * 180, 0.0, -sign * 179.8, 0.0)))!!
            assertEquals(track.moves[0].x.last(), track.moves[1].x.first(), 1e-9)
            assertEquals(0.3 / 360, track.east - track.west, 1e-9)
        }
    }

    @Test fun `家や職場の円を横切る線は、両端が外にあっても切る`() {
        val home = PlaceEntity(latitude = 0.0, longitude = 0.0, radiusMeters = 20.0, createdAt = 0, updatedAt = 0)
        val line = path(0, -0.03, 0.0, -0.01, 0.0, 0.01, 0.0, 0.03, 0.0)
        val split = visiblePaths(listOf(line), listOf(home), 500)
        assertEquals(2, split.size)
        assertEquals(-0.01, split.first().longitude(1), 0.0)
        assertEquals(0.01, split.last().longitude(0), 0.0)
        assertEquals(4.4478, build(split)!!.let { it.at(it.total).km }, 0.0002)
        assertTrue(visiblePaths(listOf(line), listOf(home), 2000).isEmpty())
        val crossing = path(0, -179.99, 0.0, -179.999, 0.0)
        assertTrue(visiblePaths(listOf(crossing), listOf(home.copy(longitude = 179.999)), 500).isEmpty())
    }

    @Test fun `通勤の繰り返しは早送りし、初めて行く旅に時間を使う`() {
        val track = MovieTrack.build(MovieSample.paths, ZoneOffset.UTC, MovieSample.first, MovieSample.last)!!
        assertEquals(60.0, track.body, 0.0)
        fun seconds(match: (MovieMove) -> Boolean) = track.moves.indices.filter { match(track.moves[it]) }
            .map { track.secondsAt(it, 1.0) - track.secondsAt(it, 0.0) }
        val trip = seconds { it.start == MovieSample.millis(5, 3, 7) }.single()
        val commutes = seconds { it.km < 60 && it.start >= MovieSample.millis(4, 1, 0) && it.start < MovieSample.millis(5, 1, 0) }
        assertTrue("旅 $trip 秒", trip > 1.0)
        assertTrue("通勤 ${commutes.max()} 秒", commutes.max() < trip / 10)
        // 着いた先では、少し止まって見せる
        val arrival = track.moves.indexOfFirst { it.start == MovieSample.millis(5, 3, 7) }
        assertTrue(track.secondsAt(arrival + 1, 0.0) - track.secondsAt(arrival, 1.0) >= 0.4)
    }

    @Test fun `どの画面比でも現在地を画面に収め、県ひとつより近くへは寄らない`() {
        val walk = build(listOf(path(0, 136.71, 35.40, 136.72, 35.41)), 1)!!
        val year = MovieTrack.build(MovieSample.paths, ZoneOffset.UTC, MovieSample.first, MovieSample.last)!!
        for (format in MovieFormat.entries) for (track in listOf(walk, year)) {
            val camera = MovieCamera(track, format, true)
            var closest = Double.MAX_VALUE
            var before = camera.at(0.0)
            for (i in 0..1000) {
                val t = track.total * i / 1000
                val view = camera.at(t)
                val now = track.at(t)
                val scale = TILE * Math.pow(2.0, view.zoom)
                // 1コマごとの動きがなめらかで、どこかで飛ばない
                assertTrue("$format $t", Math.abs(view.zoom - before.zoom) < 0.25)
                assertTrue("$format $t", Math.abs(view.x - before.x) * scale < format.width * 0.12)
                before = view
                closest = minOf(closest, track.kmAcross(view, format))
                assertTrue("$format $t", Math.abs(now.x - view.x) * scale <= format.width * 0.47)
                assertTrue("$format $t", Math.abs(now.y - view.y) * scale <= format.height * 0.45)
            }
            assertEquals(MovieCamera.SPAN_KM, closest, 3.0)
        }
        // 初めは全国を見せ、旅先では寄る
        val camera = MovieCamera(year, MovieFormat.SQUARE, false)
        assertTrue(year.kmAcross(camera.at(0.0), MovieFormat.SQUARE) > 1_500)
        for (x in listOf(year.west, year.east)) assertTrue(Math.abs(x - camera.at(0.0).x) * TILE * Math.pow(2.0, camera.at(0.0).zoom) < 360)
    }

    @Test fun `長い期間は県名だけ、短い期間は市区町村まで出し、ちらつかせない`() {
        val area = MovieArea("岐阜市", "岐阜県")
        assertEquals("岐阜県岐阜市", area.label(false))
        assertEquals("岐阜県", area.label(true))
        assertEquals("フランス", MovieArea("フランス", "フランス").label(false))
        assertEquals("岐阜県岐阜市", build(listOf(path(0, 136.7, 35.4, 136.8, 35.4))) { _, _ -> area }!!.labelAt(3.0))
        assertEquals("岐阜県", build(listOf(path(0, 136.7, 35.4, 136.8, 35.4)), 32) { _, _ -> area }!!.labelAt(3.0))

        val year = MovieSample.track(MunicipalityMap.load())
        val labels = (0..(year.total * 30).toInt()).map { year.labelAt(it / 30.0) }
        val runs = mutableListOf(0 to labels.first())
        for ((i, label) in labels.withIndex()) if (label != runs.last().second) runs += i to label
        assertTrue(runs.zipWithNext().all { (a, b) -> b.first - a.first >= 10 })
        assertTrue(runs.map { it.second }.containsAll(listOf("岐阜県", "東京都", "福岡県", "石川県", "北海道")))
        // 旅の帰り道は、半分まで戻った所でも、まだ旅先の県のまま
        val back = year.moves.indexOfFirst { it.start == MovieSample.millis(5, 5, 16) }
        assertNotEquals("岐阜県", year.labelAt(year.secondsAt(back, 0.5)))
        assertFalse("記録のない所を越える間は、通ったか分からない県を出さない", "新潟県" in labels || "青森県" in labels)
    }

    @Test fun `下の帯は、期間の長さに合わせて日・月・年で刻む`() {
        fun cells(first: LocalDate, last: LocalDate) =
            MovieTrack.build(listOf(path(0, 0.0, 0.0, 0.1, 0.0)), ZoneOffset.UTC, first, last)!!.cells
        assertEquals(7 to ChronoUnit.DAYS, cells(day0, day0.plusDays(6)).let { it.size to it[0].unit })
        assertEquals(12 to ChronoUnit.MONTHS, cells(day0, LocalDate.of(1970, 12, 30)).let { it.size to it[0].unit })
        assertEquals(3 to ChronoUnit.YEARS, cells(day0, LocalDate.of(1972, 2, 1)).let { it.size to it[0].unit })
    }

    @Test fun `初めは今年を開き、1月のうちは去年を開く`() {
        assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 30), defaultPeriod(LocalDate.of(2026, 12, 30)))
        assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 12, 31), defaultPeriod(LocalDate.of(2027, 1, 3)))
    }

    @Test fun `訪れた県は、家を出て戻るまでを1回と数える`() {
        fun stay(region: String, start: Int, hours: Int) = MovieStay(region, start * hour, (start + hours) * hour)
        val stays = listOf(stay("岐阜県", 0, 10), stay("東京都", 12, 5), stay("千葉県", 18, 2), stay("東京都", 21, 8),
            MovieStay("愛知県", 30 * hour, 30 * hour + 600_000), stay("岐阜県", 32, 40), stay("東京都", 80, 3))
        assertEquals(listOf("東京都" to 2, "千葉県" to 1), MovieVisits.count(stays, "岐阜県").regions)
        assertEquals("家が分からなければ、いちばん長くいた所を除く", listOf("東京都" to 2, "千葉県" to 1), MovieVisits.count(stays, null).regions)
        assertFalse(MovieVisits.count(stays, null).abroad)
        assertTrue(MovieVisits.count(stays + MovieStay("フランス", 90 * hour, 95 * hour, true), "岐阜県").abroad)
    }

    @Test fun `地図の1枚は世界の内側だけを頼み、切り出す所がずれない`() {
        for (id in listOf(TileId(0, 0, 0), TileId(3, 7, 0), TileId(3, 2, 7), TileId(8, 225, 100))) {
            val window = TileWindow(id)
            val world = TILE_PIXELS.toDouble() * (1 shl id.z)
            val top = mercatorY(window.latitude) * world - window.height / 2.0
            assertTrue(top >= -0.01 && top + window.height <= world + 0.01)
            assertEquals(id.y.toDouble() * TILE_PIXELS, top + window.top, 0.01)
            assertTrue(window.top + TILE_PIXELS <= window.height)
        }
    }

    @Test fun `縮尺が変わるときは2段を重ね、画面をすき間なく覆う`() {
        fun levels(zoom: Double) = MovieTiles.levels(MovieView(0.5, 0.5, zoom)).map { it.first }
        assertEquals(listOf(5), levels(5.2))
        assertEquals(listOf(5, 6), levels(5.5))
        assertEquals(listOf(6), levels(5.8))
        for (format in MovieFormat.entries) for (zoom in listOf(4.41, 5.0, 7.59)) {
            val used = levels(zoom).flatMap { MovieTiles.visible(MovieView(0.88, 0.39, zoom), format, it) }
            assertTrue("${used.size}", used.size <= MovieTiles.CAPACITY / 2)
        }
    }
}
