package com.harugon.trode.timeline

import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.diagnostics.Judgements
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId

/** 駅ビルの上の店と、その下の駅での待ち時間（位置はほとんど同じ）を見分ける */
@RunWith(RobolectricTestRunner::class)
class PlaceContextTest {
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val zone = ZoneId.of("Asia/Tokyo")

    private fun place(id: Long, name: String?, meters: Double = 0.0, category: String = PlaceEntity.CATEGORY_NONE) = PlaceEntity(
        placeId = id, latitude = 35.0 + meters / 111_320, longitude = 139.0, radiusMeters = 50.0, name = name, category = category, createdAt = 0, updatedAt = 0
    )

    private val shop = place(1, "駅ビルの上の店")

    /** 待っていただけの滞在を「新しい場所」に直してできた場所 */
    private val spot = place(2, null, 17.0)

    private fun visit(n: Int, minutes: Int, placeId: Long = 1) =
        VisitEntity(placeId = placeId, startTime = n * day, endTime = n * day + minutes * minute, latitude = 35.0, longitude = 139.0)

    private fun chosen(visit: VisitEntity) =
        VisitCorrectionEntity(startTime = visit.startTime, endTime = visit.endTime, placeId = visit.placeId, createdAt = 0)

    private fun stay(minutes: Int, ongoing: Boolean = false) =
        VisitSegment(100 * day, 100 * day + minutes * minute, 35.0, 139.0, 30.0, emptyList(), isOngoing = ongoing)

    private fun priors(visits: List<VisitEntity>, chosen: List<VisitEntity> = emptyList(), marks: List<ConfirmationEntity> = emptyList()) =
        PlacePriors(visits, zone, PlaceFeedback(marks, chosen.map(::chosen), visits))

    private fun find(stay: VisitSegment, context: PlaceContext, priors: PlacePriors, places: List<PlaceEntity> = listOf(shop, spot)): Long? =
        PlaceMatcher.findPlace(
            stay.latitude, stay.longitude, places, stay.radiusMeters, stay.startTime, priors, TimeRange(stay.startTime, stay.endTime), context, stay.isOngoing
        )?.placeId

    private fun crowded(stay: VisitSegment) = PlaceContext(crowded = setOf(stay.startTime))

    @Test
    fun `前に選んだ高さと違えば、上の店にしない`() {
        val lunch = visit(1, 104)
        val waiting = stay(100)
        val context = PlaceContext(mapOf(waiting.startTime to 0.2), mapOf(waiting.startTime to mapOf(1L to listOf(-7.9))))
        assertNull(find(waiting, context, priors(listOf(lunch), listOf(lunch)), listOf(shop)))
        assertEquals(PlaceHold.HEIGHT, context.hold(shop, TimeRange(waiting.startTime, waiting.endTime), false, priors(listOf(lunch), listOf(lunch))))
        // 自宅は、階が違っても外さない
        assertEquals(1L, find(waiting, context, priors(listOf(lunch), listOf(lunch)), listOf(shop.copy(category = PlaceEntity.CATEGORY_HOME))))
    }

    @Test
    fun `同じ高さなら、近くの名前のない場所より優先する`() {
        val lunch = visit(1, 104)
        val waits = (2..6).map { visit(it, 95, 2) }
        val again = stay(90)
        val priors = priors(waits + lunch, listOf(lunch))
        val context = PlaceContext(mapOf(again.startTime to -8.1), mapOf(again.startTime to mapOf(1L to listOf(-7.9))), setOf(again.startTime))
        assertEquals(1L, find(again, context, priors))
        assertEquals("高さが分からなければ、手がかりは1回だけなので決めない", 2L, find(again, crowded(again), priors))
    }

    @Test
    fun `店の集まる場所では、同じくらいの長さで2回選ぶか3回訪れるまで店に決めない`() {
        val waits = listOf(visit(1, 11), visit(2, 15))
        val lunches = listOf(visit(3, 104), visit(4, 80))
        val wait = stay(12)
        assertNull("待ち時間の訪問が2回あるだけ", find(wait, crowded(wait), priors(waits), listOf(shop)))
        assertNull("食事で選んだ回数は、短い待ち時間の手がかりにしない", find(wait, crowded(wait), priors(lunches, lunches), listOf(shop)))
        val lunch = stay(90)
        assertNull(find(lunch, crowded(lunch), priors(lunches.take(1), lunches.take(1)), listOf(shop)))
        assertEquals(1L, find(lunch, crowded(lunch), priors(lunches, lunches), listOf(shop)))
        assertEquals("よく行く店は、選んだことがなくても今までどおり", 1L, find(lunch, crowded(lunch), priors(lunches + visit(5, 100)), listOf(shop)))
        assertEquals("駅そのものは店とみなさない", 1L, find(wait, crowded(wait), priors(waits), listOf(shop.copy(name = "中央駅"))))
        assertEquals("店の集まっていない場所では今までどおり", 1L, find(wait, PlaceContext(), priors(waits), listOf(shop)))
    }

    @Test
    fun `続いている滞在は、まだ短くても店のまま`() {
        val lunches = listOf(visit(3, 104), visit(4, 80))
        val now = stay(6, ongoing = true)
        assertEquals(1L, find(now, crowded(now), priors(lunches, lunches), listOf(shop)))
    }

    @Test
    fun `待ち時間を直して作った場所は、長さの違う来店を店から奪わない`() {
        val wait = visit(1, 11, 2)
        val lunch = stay(104)
        val priors = priors(listOf(wait, visit(2, 15)), listOf(wait))
        // 直した場所のほうが、店より滞在の位置に近い
        val nearer = listOf(place(1, "駅ビルの上の店", 30.0), place(2, null))
        assertEquals(1L, find(lunch, PlaceContext(), priors, nearer))
        assertEquals("同じような待ち時間なら、直した場所にする", 2L, find(stay(10), PlaceContext(), priors, nearer))
        assertEquals("ほかに候補がなければ、名前のない場所にする", 2L, find(lunch, crowded(lunch), priors, nearer))
    }

    @Test
    fun `その滞在に正しいと答えてあれば、手がかりが足りなくても変えない`() {
        val lunch = stay(104)
        val visits = listOf(visit(100, 104))
        val mark = ConfirmationEntity(target = ConfirmationEntity.VISIT, localDate = 0, startTime = lunch.startTime, endTime = lunch.endTime, placeId = 1, createdAt = 0)
        assertEquals(1L, find(lunch, crowded(lunch), priors(visits, marks = listOf(mark))))
    }

    @Test
    fun `見送った店と、前に決めた店の手がかり不足を知らせる`() {
        val wait = stay(12)
        val waits = listOf(visit(1, 11), visit(2, 15))
        val shown = PlaceMatcher.compare(wait, spot, listOf(shop, spot), priors(waits), crowded(wait))
        assertTrue(Judgements.placeDoubt(wait, shown, null)!!.contains("「駅ビルの上の店」がありますが"))
        val old = PlaceMatcher.compare(wait, shop, listOf(shop), priors(waits), crowded(wait))
        assertTrue(Judgements.placeDoubt(wait, old, null)!!.contains("手がかりが足りません"))
        val answered = visit(3, 10, 2)
        val again = PlaceMatcher.compare(wait, spot, listOf(shop, spot), priors(waits + answered, listOf(answered)), crowded(wait))
        assertNull("名前のない場所だと答えてあれば、聞き直さない", Judgements.placeDoubt(wait, again, null))
    }

    private fun samples(vararg levels: Triple<Int, Int, Double>, session: Long = 1) = levels.flatMap { (from, to, pressure) ->
        (from until to).map { PressureSampleEntity(time = it * minute, elapsedMs = 0, receivedAt = 0, pressure = pressure.toFloat(), sampleCount = 1, sessionId = session) }
    }

    @Test
    fun `高さは前後の気圧との差で求め、比べられないときは決めない`() {
        // 地上 → 少し下で待つ → 上の店（天気でゆっくり下がる） → 地上
        val high = PressureEvidence(samples(Triple(0, 20, 1018.0), Triple(20, 25, 1017.8), Triple(25, 95, 1010.0), Triple(95, 120, 1017.8)))
        assertEquals(-7.9, high.heightDuring(20 * minute, 100 * minute)!!, 0.2)
        assertEquals("続いている滞在は、前の高さだけで比べる", -8.0, PressureEvidence(samples(Triple(0, 20, 1018.0), Triple(20, 60, 1010.0))).heightDuring(20 * minute, 60 * minute)!!, 0.01)
        assertNull("前と後で高さが違う", PressureEvidence(samples(Triple(0, 20, 1018.0), Triple(20, 60, 1010.0), Triple(60, 80, 1010.0))).heightDuring(20 * minute, 60 * minute))
        assertNull("途中で気圧が途切れた", PressureEvidence(samples(Triple(0, 25, 1018.0), Triple(55, 80, 1018.0))).heightDuring(20 * minute, 60 * minute))
        assertNull("長すぎる", PressureEvidence(samples(Triple(0, 400, 1018.0))).heightDuring(20 * minute, 380 * minute))
    }

    @Test
    fun `駅の位置を引ける`() = runBlocking {
        val stations = StationIndex()
        assertTrue(stations.isNear(35.6812, 139.7671, 200.0)) // 東京駅
        assertFalse(stations.isNear(35.6852, 139.7528, 200.0)) // 皇居
    }

    @Test
    fun `飲食店と小売店が80m以内に20件あれば、店の集まる場所とみなす`() {
        fun row(i: Int, category: String?, meters: Double = 10.0) = FsqOsPlaces.Row("id$i", "店$i", 35.0 + meters / 111_320, 139.0, category)
        val shops = (1..20).map { row(it, if (it % 2 == 0) "Retail > Bookstore" else "Dining and Drinking > Café") }
        assertTrue(ShopDensity.isCrowded(shops, 35.0, 139.0))
        assertFalse("1件足りない", ShopDensity.isCrowded(shops.drop(1), 35.0, 139.0))
        assertFalse("四角の隅にあって80mより遠い", ShopDensity.isCrowded(shops.drop(1) + row(0, "Retail", 90.0), 35.0, 139.0))
        assertFalse("会社や分類のない施設は数えない", ShopDensity.isCrowded(shops.drop(1) + row(0, "Business and Professional Services > Office") + row(21, null), 35.0, 139.0))
    }

    @Test
    fun `同じ日に同じ店の近くに2回いても、自分の高さを自分の手がかりにしない`() = runBlocking {
        CommuteFixture().use { f ->
            // 上の店（10:20〜11:10）→ 地上 → 下で待つ（12:00〜12:30）
            fun at(minutes: Int) = f.at(f.date(12), 10) + minutes * minute
            for (m in 0..160) {
                val pressure = if (m in 20..70) 1002f else 1010f
                f.db.pressureSampleDao().insert(PressureSampleEntity(time = at(m), elapsedMs = at(m) - at(0) + day, receivedAt = at(m), pressure = pressure, sampleCount = 10, sessionId = 1))
            }
            fun stay(from: Int, to: Int) = VisitSegment(at(from), at(to), 35.0, 139.0, 30.0, emptyList())
            val lunch = stay(20, 70)
            val waiting = stay(120, 150)
            val visit = VisitEntity(placeId = 1, startTime = lunch.startTime, endTime = lunch.endTime, latitude = 35.0, longitude = 139.0)
            val context = placeMatching(f.db, f.clock, f.wifi).context(listOf(lunch, waiting), listOf(shop), priors(listOf(visit), listOf(visit)))
            assertNull(context.heightGap(1, TimeRange(lunch.startTime, lunch.endTime)))
            assertEquals(8.0, context.heightGap(1, TimeRange(waiting.startTime, waiting.endTime))!!, 0.5)
        }
    }
}
