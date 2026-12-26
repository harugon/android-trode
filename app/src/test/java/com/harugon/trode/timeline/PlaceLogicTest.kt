package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PlaceLogicTest {

    private val tokyo = TimeZone.getTimeZone("Asia/Tokyo")
    private val home = 1L
    private val office = 2L
    private val cafe = 3L

    /** 2026-10-05(月) を起点に day 日目の hour 時 */
    private fun at(day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance(tokyo).apply {
            clear()
            set(2026, Calendar.OCTOBER, 5, hour, minute)
            add(Calendar.DAY_OF_YEAR, day)
        }.timeInMillis

    private fun visit(placeId: Long, start: Long, end: Long) =
        VisitEntity(placeId = placeId, startTime = start, endTime = end, latitude = 0.0, longitude = 0.0)

    @Test
    fun 夜間に重なる時間は22時から翌6時の範囲だけを数える() {
        val hour = 60 * 60 * 1000L
        // 19時〜翌8時 → 22時〜6時の8時間
        assertEquals(8 * hour, PlaceInference.nightOverlapMs(at(0, 19), at(1, 8), tokyo))
        // 日付で分けて保存された夜の滞在（0時〜7時）→ 0時〜6時の6時間
        assertEquals(6 * hour, PlaceInference.nightOverlapMs(at(1, 0), at(1, 7), tokyo))
        // 21時〜23時半 → 1.5時間
        assertEquals(90 * 60 * 1000L, PlaceInference.nightOverlapMs(at(0, 21), at(0, 23, 30), tokyo))
        // 日中だけ → 0
        assertEquals(0L, PlaceInference.nightOverlapMs(at(0, 9), at(0, 18), tokyo))
        // 2晩にまたがる → 16時間
        assertEquals(16 * hour, PlaceInference.nightOverlapMs(at(0, 20), at(2, 7), tokyo))
    }

    @Test
    fun 夜を過ごす場所は自宅_平日日中の場所は職場と推定される() {
        val visits = (0 until 5).flatMap { day ->
            listOf(
                visit(home, at(day - 1, 19), at(day, 8)),
                visit(office, at(day, 9), at(day, 18)),
                visit(cafe, at(day, 18, 15), at(day, 18, 50))
            )
        }
        val result = PlaceInference.infer(visits, tokyo)
        assertEquals(home, result.homePlaceId)
        assertEquals(office, result.workPlaceId)
    }

    @Test
    fun 手動で設定した自宅は推定より優先され_職場の候補からも外れる() {
        val visits = (0 until 5).flatMap { day ->
            listOf(
                visit(home, at(day - 1, 19), at(day, 8)),
                visit(office, at(day, 9), at(day, 18))
            )
        }
        // 本当の自宅とは別の場所を、ユーザーが手動で自宅にした
        val result = PlaceInference.infer(visits, tokyo, fixedHomeId = office)
        assertEquals(office, result.homePlaceId)
        // 手動の自宅は職場に推定されない（夜の場所 home も職場条件を満たさない）
        assertNull(result.workPlaceId)
    }

    @Test
    fun 手動で設定した職場は自宅に推定されない() {
        val visits = (0 until 5).map { day -> visit(home, at(day - 1, 19), at(day, 8)) }
        val result = PlaceInference.infer(visits, tokyo, fixedWorkId = home)
        assertEquals(home, result.workPlaceId)
        assertNull(result.homePlaceId)
    }

    @Test
    fun 一晩だけの外泊は自宅にならない() {
        val visits = listOf(visit(cafe, at(0, 21), at(1, 9)))
        val result = PlaceInference.infer(visits, tokyo)
        assertNull(result.homePlaceId)
    }

    @Test
    fun 週末だけ行く場所は職場にならない() {
        // 2026-10-10(土), 10-11(日)
        val visits = listOf(
            visit(cafe, at(5, 9), at(5, 18)),
            visit(cafe, at(6, 9), at(6, 18))
        )
        val result = PlaceInference.infer(visits, tokyo)
        assertNull(result.workPlaceId)
    }

    @Test
    fun 半径内の最も近い場所に割り当てられる() {
        val places = listOf(
            place(1, 35.0, 139.0),
            place(2, 35.0005, 139.0) // 約55m北
        )
        val matched = PlaceMatcher.findPlace(35.0004, 139.0, places)
        assertEquals(2L, matched?.placeId)
        assertNull(PlaceMatcher.findPlace(35.01, 139.0, places))
    }

    @Test
    fun 表示名はユーザー命名_種別_住所の順に優先される() {
        val base = place(1, 35.0, 139.0).copy(addressShort = "千代田区丸の内1丁目")
        assertEquals("千代田区丸の内1丁目", base.displayName)
        assertEquals("自宅", base.copy(autoCategory = PlaceEntity.CATEGORY_HOME).displayName)
        assertEquals(
            "職場",
            base.copy(autoCategory = PlaceEntity.CATEGORY_HOME, category = PlaceEntity.CATEGORY_WORK).displayName
        )
        assertEquals("実家", base.copy(name = "実家", autoCategory = PlaceEntity.CATEGORY_HOME).displayName)
    }

    private fun place(id: Long, lat: Double, lon: Double) = PlaceEntity(
        placeId = id,
        latitude = lat,
        longitude = lon,
        radiusMeters = 50.0,
        createdAt = 0L,
        updatedAt = 0L
    )

    // ---------------------------------------------------------------- 場所の割り当て（確率）

    private val baseLat = 35.681236
    private val baseLon = 139.767125

    /** 基準点から北へ [northM] m の場所 */
    private fun placeAt(id: Long, northM: Double, radius: Double) = PlaceEntity(
        placeId = id, latitude = baseLat + northM / 111_320.0, longitude = baseLon,
        radiusMeters = radius, createdAt = 0, updatedAt = 0
    )

    private fun priorsOf(visits: List<VisitEntity>) = PlacePriors(visits, java.time.ZoneId.of("Asia/Tokyo"))

    @Test
    fun 履歴がなければ半径の内側で最も近い場所を選ぶ() {
        val near = placeAt(cafe, 30.0, 80.0)
        val far = placeAt(home, 60.0, 120.0)
        assertEquals(cafe, PlaceMatcher.findPlace(baseLat, baseLon, listOf(far, near))?.placeId)
        assertEquals(cafe, PlaceMatcher.findPlace(baseLat, baseLon, listOf(far, near), priors = priorsOf(emptyList()))?.placeId)
        // 半径の外の場所は、履歴があっても選ばない
        val outside = placeAt(office, 300.0, 100.0)
        val many = (0 until 50).map { visit(office, at(it, 9), at(it, 18)) }
        assertNull(PlaceMatcher.findPlace(baseLat, baseLon, listOf(outside), priors = priorsOf(many)))
    }

    @Test
    fun 距離がほぼ同じなら_よく訪れる場所とその時間帯を選ぶ() {
        // 同じ建物の2つの場所（中心は 35m と 30m 離れている）。滞在の中心は両者のほぼ中間で、わずかに店に近い
        val gym = placeAt(office, 35.0, 80.0)
        val shop = placeAt(cafe, -30.0, 80.0)
        // ジムは平日の夜によく行き、店は休日の昼に1回だけ
        val visits = (0 until 20).map { day -> visit(office, at(day * 7 / 5, 19), at(day * 7 / 5, 21)) } +
                listOf(visit(cafe, at(5, 13), at(5, 14)))
        val priors = priorsOf(visits)
        val weekdayEvening = at(14, 20)
        assertEquals(
            office,
            PlaceMatcher.findPlace(baseLat, baseLon, listOf(gym, shop), visitRadius = 60.0, time = weekdayEvening, priors = priors)?.placeId
        )
        // 履歴を使わなければ近い方（店）
        assertEquals(cafe, PlaceMatcher.findPlace(baseLat, baseLon, listOf(gym, shop))?.placeId)
        // 距離の差がはっきりしていれば、履歴より近さを優先する
        val shopNear = placeAt(cafe, -5.0, 80.0)
        val gymFar = placeAt(office, 70.0, 80.0)
        assertEquals(
            cafe,
            PlaceMatcher.findPlace(baseLat, baseLon, listOf(gymFar, shopNear), visitRadius = 60.0, time = weekdayEvening, priors = priors)?.placeId
        )
    }

    @Test
    fun よく訪れる場所でも_はっきり近い隣の場所を吸い込まない() {
        // 自宅（半径120m・100回）の中心から 60m の所に、1回だけ行ったカフェ（中心から 5m）
        val homePlace = placeAt(home, 60.0, 120.0)
        val cafePlace = placeAt(cafe, 5.0, 50.0)
        val visits = (0 until 100).map { visit(home, at(it - 1, 19), at(it, 8)) } + listOf(visit(cafe, at(3, 15), at(3, 16)))
        assertEquals(
            cafe,
            PlaceMatcher.findPlace(baseLat, baseLon, listOf(homePlace, cafePlace), visitRadius = 40.0, time = at(120, 15), priors = priorsOf(visits))?.placeId
        )
    }

    @Test
    fun 時間帯の項は訪れた時刻の枠ほど大きい() {
        val visits = (0 until 10).map { visit(office, at(it, 9), at(it, 10)) }
        val priors = priorsOf(visits)
        assert(priors.timeOfWeekLogRatio(office, at(20, 9, 30)) > 0.0)
        assert(priors.timeOfWeekLogRatio(office, at(20, 3)) < 0.0)
        assertEquals(0.0, priors.timeOfWeekLogRatio(home, at(20, 9)), 0.0)
        assertEquals(10, priors.visitCount(office))
        assertEquals(0, priors.visitCount(home))
    }

    @Test
    fun 候補のどれにも履歴がなければ_半径が違っても最も近い場所を選ぶ() {
        // 中心がぴったりの大きい場所（半径120m）と、20m 離れた小さい場所（半径80m）。距離の尤度だけなら小さい方が高い
        val big = placeAt(home, 0.0, 120.0)
        val small = placeAt(cafe, 20.0, 80.0)
        // 候補でない場所の履歴だけがある
        val priors = priorsOf((0 until 10).map { visit(office, at(it, 9), at(it, 18)) })
        assertEquals(
            home,
            PlaceMatcher.findPlace(baseLat, baseLon, listOf(small, big), visitRadius = 60.0, time = at(20, 12), priors = priors)?.placeId
        )
        assertEquals(
            home,
            PlaceMatcher.findPlace(baseLat, baseLon, listOf(small, big), visitRadius = 60.0, time = at(20, 12), priors = priorsOf(emptyList()))?.placeId
        )
    }

    @Test
    fun 時間帯の枠は現地の正時で区切り_滞在がかかる枠をすべて数える() {
        fun counted(priors: PlacePriors, time: Long) = priors.timeOfWeekLogRatio(cafe, time) > 0.0

        // 9:50〜10:40 は 9時台と10時台の両方（始まりから1時間ずつ進めると10時台が抜けていた）
        val crossing = priorsOf(listOf(visit(cafe, at(0, 9, 50), at(0, 10, 40))))
        assert(counted(crossing, at(7, 9, 55)))
        assert(counted(crossing, at(7, 10, 15)))
        assert(!counted(crossing, at(7, 11, 0)))
        assert(!counted(crossing, at(7, 8, 30)))

        // 終わりがちょうど正時なら、その枠には滞在していない
        val onTheHour = priorsOf(listOf(visit(cafe, at(0, 9, 0), at(0, 11, 0))))
        assert(counted(onTheHour, at(7, 9, 30)))
        assert(counted(onTheHour, at(7, 10, 30)))
        assert(!counted(onTheHour, at(7, 11, 30)))

        // 金曜 23:30〜土曜 0:30 は、平日の23時台と休日の0時台
        val overnight = priorsOf(listOf(visit(cafe, at(4, 23, 30), at(5, 0, 30))))
        assert(counted(overnight, at(11, 23, 45)))  // 翌週の金曜 23時台（平日）
        assert(counted(overnight, at(12, 0, 15)))   // 翌週の土曜 0時台（休日）
        assert(!counted(overnight, at(10, 0, 15)))  // 木曜 0時台（平日）は数えない
        assert(!counted(overnight, at(12, 23, 45))) // 土曜 23時台（休日）は数えない
    }
}
