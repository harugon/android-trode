package com.harugon.trode.timeline

import com.harugon.trode.data.local.AccessPoint
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.StepSampleEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.simulation.GpsSimulator
import com.harugon.trode.simulation.GpsSimulator.Env
import com.harugon.trode.simulation.GpsSimulator.LatLon
import com.harugon.trode.simulation.GpsSimulator.Leg
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Wi-Fi の手がかりで、滞在が分かれるのを防ぐ・近くの店を見分ける（本当の移動は消さない） */
@RunWith(RobolectricTestRunner::class)
class WifiEvidenceTest {
    private val minute = 60_000L
    private val day = 24 * 60 * minute

    /** 判定する日の始まり（前の日までに、自宅で2回つないでいる） */
    private val today = 10 * day
    private val home = LatLon(35.7110, 141.6330) // 架空の自宅
    private val box = "00:aa:00:00:00:01"

    private fun north(from: LatLon, meters: Double) = LatLon(from.lat + meters / 111_320, from.lon)

    private fun on(at: Long, bssid: String = box) = WifiLinkEntity(time = at, event = WifiLinkEntity.CONNECTED, bssid = bssid, mhz = 5180)
    private fun event(at: Long, event: String) = WifiLinkEntity(time = at, event = event)

    private fun visit(from: Long, at: LatLon = home, minutes: Long = 60) =
        VisitEntity(placeId = 1, startTime = from, endTime = from + minutes * minute, latitude = at.lat, longitude = at.lon)

    private val pastLinks = listOf(1, 2).flatMap { listOf(on(it * day), event(it * day + 60 * minute, WifiLinkEntity.LOST)) }
    private val pastVisits = listOf(visit(day), visit(2 * day))

    private fun evidence(links: List<WifiLinkEntity>, visits: List<VisitEntity> = pastVisits, until: Long = today + day) =
        WifiEvidence.of(pastLinks + links, visits, today - day, until)

    /** 朝から夜までつながったまま */
    private val allDay = evidence(listOf(on(today - 60 * minute)))

    @Test
    fun `ほかの日に2回つないだ、置いてある機器だけを使う`() {
        assertNotNull(allDay!!.anchorAt(today))
        assertTrue(allDay.anchorAt(today)!!.isCertain)
        assertNull("1回だけ", evidence(listOf(on(today)), pastVisits.take(1)))
        assertNull("持ち歩くルーター", evidence(listOf(on(today)), listOf(visit(day), visit(2 * day, north(home, 3_000.0)))))
        val almost = evidence(
            pastLinks + (3..9).flatMap { listOf(on(it * day), event(it * day + 60 * minute, WifiLinkEntity.LOST)) } + on(today),
            (1L..8L).map { visit(it * day) } + visit(9 * day, north(home, 400.0), 40)
        )
        assertFalse("ほかの所でつないだ滞在が少しだけある", almost!!.anchorAt(today + minute)!!.isCertain)
    }

    @Test
    fun `切れる前の3分・切れたあと・アプリが落ちていた間は使わない`() {
        val e = evidence(
            listOf(
                on(today), event(today + 60 * minute, WifiLinkEntity.LOST), on(today + 70 * minute),
                event(today + 100 * minute, WifiLinkEntity.START), on(today + 101 * minute)
            )
        )!!
        fun at(m: Long) = e.anchorAt(today + m * minute)
        assertNotNull(at(56))
        assertNull(at(58))
        assertNull(at(65))
        assertNull(at(85))
        assertNotNull(at(110))
        assertTrue(e.isHeld(today, today + 50 * minute))
        assertFalse("途中で切れた", e.isHeld(today + 50 * minute, today + 110 * minute))
    }

    @Test
    fun `同じ所の機器を切り替えても、つながったままとみなす`() {
        val other = "00:aa:00:00:55:01"
        val e = evidence(
            listOf(on(3 * day, other), event(3 * day + 60 * minute, WifiLinkEntity.LOST), on(4 * day, other), event(4 * day + 60 * minute, WifiLinkEntity.LOST),
                on(today), on(today + 20 * minute, other), on(today + 40 * minute)),
            pastVisits + visit(3 * day) + visit(4 * day)
        )!!
        assertTrue(e.isHeld(today + minute, today + 60 * minute))
        val unknown = evidence(listOf(on(today), on(today + 20 * minute, other), on(today + 40 * minute)))!!
        assertFalse("間に、どこにあるか分からない機器がある", unknown.isHeld(today + minute, today + 60 * minute))
    }

    // ============================================================
    // 位置の跳び・ずれ（正解の分かるシミュレーション）
    // ============================================================

    /** [from]〜[to] 分の測位だけを、北へ [meters] ずらす */
    private fun GpsSimulator.Result.shifted(from: Int, to: Int, meters: Double) = locations.map {
        val inside = it.fixTime in today + from * minute..today + to * minute
        if (inside) it.copy(latitude = it.latitude + meters / 111_320, isAdopted = true, rejectReason = null) else it
    }

    /** 1分ごとの歩数（[cadence] は、その時刻の1分あたりの歩数） */
    private fun steps(minutes: Int, cadence: (Int) -> Int): StepEvidence {
        var counted = 0L
        return StepEvidence((-2..minutes + 2).map { m ->
            counted += cadence(m)
            val time = today + m * minute
            StepSampleEntity(time = time, elapsedMs = time - today + day, receivedAt = time, steps = counted, sessionId = 1)
        }, recordedBefore = true)
    }

    private fun build(points: List<LocationEntity>, minutes: Int, wifi: WifiEvidence?, steps: StepEvidence?) =
        TimelineEngine.build(points, emptyList(), today, today + minutes * minute, Long.MAX_VALUE / 2, steps = steps, wifi = wifi)

    private fun homeDay(seed: Int) = GpsSimulator(seed).run(today, listOf(Leg.Stay("自宅", home, 180)))

    @Test
    fun `自宅で位置が遠くへ跳んでも1つの滞在のまま。つないでいなければ今までどおり`() {
        val still = steps(180) { 2 }
        var before = 0
        var after = 0
        for (seed in 1..40) {
            val points = homeDay(seed).shifted(60, 85, 500.0)
            val plain = build(points, 180, null, still)
            val held = build(points, 180, allDay, still)
            val noSteps = build(points, 180, allDay, null)
            before += plain.size - 1
            after += held.size - 1
            assertTrue("$seed 回目で増えた", held.size <= plain.size)
            assertEquals("歩数がなくても除く（$seed 回目）", held.size, noSteps.size)
            val main = held.filterIsInstance<VisitSegment>().maxBy { it.durationMs }
            assertTrue(GeoMath.distance(main.latitude, main.longitude, home.lat, home.lon) < 40)
        }
        assertTrue("今までの判定では余計な区間ができる: $before", before >= 40)
        assertEquals("Wi-Fi があれば余計な区間は残らない", 0, after)
    }

    @Test
    fun `位置がずれ続けて分かれた滞在をつなぎ、中心は長いほうに合わせる`() {
        val still = steps(180) { 1 }
        var before = 0
        var after = 0
        for (seed in 1..40) {
            val points = homeDay(seed).shifted(120, 180, 160.0)
            val plain = build(points, 180, null, still)
            val held = build(points, 180, allDay, still)
            before += plain.count { it is VisitSegment } - 1
            after += held.count { it is VisitSegment } - 1
            assertTrue("$seed 回目で増えた", held.size <= plain.size)
            if (held.size == 1) (held.single() as VisitSegment).let { assertTrue(GeoMath.distance(it.latitude, it.longitude, home.lat, home.lon) < 60) }
        }
        assertTrue("分かれた滞在 $before → $after", before >= 30 && after <= before / 10)
        val walked = steps(180) { if (it in 115..125) 100 else 1 }
        val points = homeDay(1).shifted(120, 180, 160.0)
        assertEquals("歩いて移ったのなら、同じ Wi-Fi でも分けたまま", build(points, 180, null, walked).map(::outline), build(points, 180, allDay, walked).map(::outline))
    }

    @Test
    fun `位置がずれていた短い滞在を合わせたあとで近くの滞在とつないでも、その時間を落とさない`() {
        // 0〜15分は位置が160m ずれ、20〜60分と75〜90分は自宅の位置
        val points = (0..90).map { m ->
            val at = if (m <= 15) north(home, 160.0) else home
            val time = today + m * minute
            LocationEntity(fixTime = time, receivedAt = time, savedAt = time, latitude = at.lat, longitude = at.lon, accuracy = 10f, provider = "fused", isAdopted = true)
        }
        fun stay(range: IntRange) = TimelineEngine.Stay(range.first, range.last, range.toList(), points[range.first].latitude, points[range.first].longitude, 50.0)
        val held = TimelineEngine.joinHeldStays(points, listOf(stay(0..15), stay(20..60), stay(75..90)), allDay!!, steps(90) { 1 })
        assertEquals(listOf(0 to 60, 75 to 90), held.map { it.startIdx to it.endIdx })
        val merged = TimelineEngine.mergeStays(points, held).single()
        assertEquals(0 to 90, merged.startIdx to merged.endIdx)
        assertTrue("中心は長いほうのまま", GeoMath.distance(merged.lat, merged.lon, home.lat, home.lon) < 1)
    }

    private fun outline(s: TimelineSegment) = Triple(s::class.simpleName, s.startTime, s.endTime)

    /** 自宅だけで使っていたルーターを、初めて持ち出してつないだまま出かけても、本当の移動・滞在を消さない */
    @Test
    fun `つながったままの本当の外出は、歩き・自転車・車のどれでも1つも変えない`() {
        val shop = north(home, 700.0)
        for (seed in 1..30) for ((mode, speed) in listOf("WALK" to 1.3, "BIKE" to 4.0, "CAR" to 9.0)) {
            val result = GpsSimulator(seed).run(
                today,
                listOf(
                    Leg.Stay("自宅", home, 40), Leg.Move(mode, listOf(home, shop), speed, Env.URBAN),
                    Leg.Stay("店", shop, 25), Leg.Move(mode, listOf(shop, home), speed, Env.URBAN), Leg.Stay("自宅", home, 40)
                )
            )
            val minutes = ((result.truth.last().first - today) / minute).toInt()
            val moving = result.legs.filter { it.first is Leg.Move }.map { it.second }
            val steps = steps(minutes) { m -> if (mode == "WALK" && moving.any { today + m * minute in it.first..it.last + minute }) 105 else 1 }
            for (s in listOf(steps, null)) {
                val plain = build(result.locations, minutes, null, s)
                assertTrue(plain.any { it is TripSegment })
                assertEquals("$mode $seed 歩数${s != null}", plain.map(::outline), build(result.locations, minutes, allDay, s).map(::outline))
            }
        }
    }

    // ============================================================
    // 近くの店を見分ける
    // ============================================================

    private fun place(id: Long, name: String?) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, createdAt = 0, updatedAt = 0)

    private val left = place(1, "左の店")
    private val right = place(2, "右の店").copy(latitude = 35.0 + 10.0 / 111_320)
    private val stay = VisitSegment(100 * day, 100 * day + 60 * minute, 35.0, 139.0, 30.0, emptyList())

    private fun find(similar: Map<Long, Double>, heights: PlaceContext? = null, places: List<PlaceEntity> = listOf(left, right)): Long? {
        val context = heights ?: PlaceContext(crowded = setOf(stay.startTime), wifi = mapOf(stay.startTime to similar))
        val priors = PlacePriors(emptyList(), java.time.ZoneOffset.UTC, PlaceFeedback(emptyList(), emptyList(), emptyList()))
        return PlaceMatcher.findPlace(35.0, 139.0, places, 30.0, stay.startTime, priors, TimeRange(stay.startTime, stay.endTime), context)?.placeId
    }

    @Test
    fun `前に選んだときと Wi-Fi がはっきり似ている店にし、違うだけでは外さずに聞く`() {
        assertNull("手がかりがなければ、店の集まる場所では決めない", find(emptyMap()))
        assertEquals("少し遠くても、似ているほう", 2L, find(mapOf(1L to 0.3, 2L to 0.8)))
        assertNull("どちらにも似ていれば決めない", find(mapOf(1L to 0.7, 2L to 0.8)))
        assertNull("似かたが中くらいなら決めない", find(mapOf(2L to 0.4)))
        val range = TimeRange(stay.startTime, stay.endTime)
        val priors = PlacePriors(emptyList(), java.time.ZoneOffset.UTC)
        fun context(similarity: Double, height: Double = 0.0) = PlaceContext(
            mapOf(stay.startTime to height), mapOf(stay.startTime to mapOf(1L to listOf(0.0))), wifi = mapOf(stay.startTime to mapOf(1L to similarity))
        )
        assertEquals(PlaceHold.WIFI, context(0.05).hold(left, range, false, priors))
        assertNull(context(0.3).hold(left, range, false, priors))
        assertEquals("階が違えば、Wi-Fi が似ていても店にしない", PlaceHold.HEIGHT, context(0.9, 5.0).hold(left, range, false, priors))
        assertNull("自宅は外さない", context(0.05).hold(left.copy(category = PlaceEntity.CATEGORY_HOME), range, false, priors))
        assertEquals("Wi-Fi が違うだけでは、店を外さない", listOf(left), context(0.05).narrow(listOf(left), range, false, priors))
        val decision = PlaceMatcher.compare(stay, right, listOf(left, right), priors, PlaceContext(wifi = mapOf(stay.startTime to mapOf(2L to 0.8))))
        assertTrue(com.harugon.trode.diagnostics.Judgements.placeReasons(decision).any { "Wi-Fi" in it })
    }

    @Test
    fun `残した記録から手がかりを読み、設定がオフなら使わない`() = runBlocking<Unit> {
        fun scan(at: Long, vararg last: Int) = WifiScanEntity(time = at, accessPoints = WifiScanEntity.encode(last.map { AccessPoint("00:aa:00:00:%02x:01".format(it), -50, 5180) }))
        for (enabled in listOf(true, false)) CommuteFixture(useWifi = enabled).use { f ->
            val source = placeMatching(f.db, f.clock, f.wifi).wifi
            val range = TimeRange(f.at(f.date(12), 0), f.at(f.date(13), 0))
            // 9〜11日の夜に自宅でつないだ
            f.db.placeDao().insertVisits((9..11).map { visit(f.at(f.date(it), 0), LatLon(35.1, 139.0), 8 * 60) })
            for (d in 9..11) {
                f.wifi.insert(on(f.at(f.date(d), 1)))
                f.wifi.insert(event(f.at(f.date(d), 7), WifiLinkEntity.LOST))
            }
            f.wifi.insert(on(range.start + minute))
            val wifi = source.held(range)
            assertEquals(enabled, wifi?.anchorAt(range.start + 60 * minute) != null)

            val now = VisitSegment(range.start, range.start + 60 * minute, 35.0, 139.0, 30.0, emptyList())
            val earlier = TimeRange(f.at(f.date(10), 12), f.at(f.date(10), 13))
            val other = TimeRange(f.at(f.date(10), 15), f.at(f.date(10), 16))
            f.wifi.insert(scan(earlier.start + minute, 1, 2, 3, 4, 5))
            f.wifi.insert(scan(other.start + minute, 11, 12, 13, 14, 15))
            f.wifi.insert(scan(now.startTime + 5 * minute, 1, 2, 3, 4, 6))
            val found = source.similarities(now, mapOf(left to listOf(earlier), right to listOf(other)))
            if (enabled) {
                assertTrue(found.toString(), found.getValue(1L) > 0.6 && found.getValue(2L) < 0.1)
            } else assertTrue(found.isEmpty())
        }
    }
}
