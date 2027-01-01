package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisitCorrectionsTest {

    private val minute = 60_000L
    private val dayEnd = 24 * 60 * minute

    /** 1分ごとの点（[lat] の場所） */
    private fun points(startMin: Long, endMin: Long, lat: Double) = (startMin..endMin).map { m ->
        val t = m * minute
        LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 10f, provider = "GPS")
    }

    private fun visit(startMin: Long, endMin: Long, lat: Double, ongoing: Boolean = false) =
        VisitSegment(startMin * minute, endMin * minute, lat, 139.0, 30.0, points(startMin, endMin, lat), isOngoing = ongoing)

    private fun trip(startMin: Long, endMin: Long, fromLat: Double, toLat: Double) = TripSegment(
        startTime = startMin * minute,
        endTime = endMin * minute,
        mode = MovementMode.WALKING,
        points = (startMin..endMin).map { m ->
            val t = m * minute
            val lat = fromLat + (toLat - fromLat) * (m - startMin) / (endMin - startMin)
            LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, provider = "GPS")
        },
        distanceMeters = 1000.0,
        medianSpeedMps = 1.0,
        maxSpeedMps = 1.5
    )

    private fun correction(startMin: Long, endMin: Long, placeId: Long? = null, openEnd: Boolean = false) =
        VisitCorrectionEntity(startTime = startMin * minute, endTime = endMin * minute, placeId = placeId, openEnd = openEnd, createdAt = 0)

    private fun apply(segments: List<TimelineSegment>, vararg c: VisitCorrectionEntity) =
        VisitCorrections.apply(segments, c.toList(), 0, dayEnd)

    private fun List<TimelineSegment>.shape() = joinToString(" ") {
        val kind = when (it) {
            is VisitSegment -> "V"
            is TripSegment -> "T"
            is GapSegment -> "G"
        }
        "$kind${it.startTime / minute}-${it.endTime / minute}"
    }

    @Test
    fun `間の滞在を移動の一部にしても、船と電車は1つにまとめない`() {
        fun ride(startMin: Long, endMin: Long, kind: VehicleKind) =
            TimelineEntry(trip(startMin, endMin, 35.7, 35.8).copy(mode = MovementMode.VEHICLE, isCorrected = true, correctedKind = kind))
        val stay = correction(30, 40).copy(asTrip = true)
        val mixed = VisitCorrections.finishTrips(listOf(ride(0, 35, VehicleKind.SHIP), ride(35, 80, VehicleKind.TRAIN)), listOf(stay))
        assertEquals(listOf(VehicleKind.SHIP, VehicleKind.TRAIN), mixed.map { (it.segment as TripSegment).correctedKind })
        assertEquals(1, VisitCorrections.finishTrips(listOf(ride(0, 35, VehicleKind.TRAIN), ride(35, 80, VehicleKind.TRAIN)), listOf(stay)).size)
    }

    @Test
    fun `間の滞在を移動の一部にしても、車とバスは1つにまとめない`() {
        val kinds = listOf(
            VehicleKindCorrectionEntity(startTime = 0, endTime = 35 * minute, kind = "ROAD_VEHICLE", createdAt = 0),
            VehicleKindCorrectionEntity(startTime = 35 * minute, endTime = 80 * minute, kind = "BUS", createdAt = 0)
        )
        val rides = listOf(trip(0, 35, 35.7, 35.8), trip(35, 80, 35.8, 35.9)).map { TimelineEntry(it.copy(mode = MovementMode.VEHICLE)) }
        val stay = listOf(correction(30, 40).copy(asTrip = true))
        assertEquals(2, VisitCorrections.finishTrips(ModeCorrections.apply(rides, emptyList(), kinds), stay).size)
        val cars = kinds.map { it.copy(kind = "ROAD_VEHICLE") }
        assertEquals(1, VisitCorrections.finishTrips(ModeCorrections.apply(rides, emptyList(), cars), stay).size)
    }

    private val home = 35.70
    private val cafe = 35.71
    private val shop = 35.72

    @Test
    fun `修正がなければそのまま`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 120, cafe))
        assertEquals(segments, apply(segments))
    }

    @Test
    fun `滞在を分けると2つの滞在になり、それぞれの中心は自分の点から求める`() {
        val segments = listOf(visit(0, 120, home))
        val result = apply(segments, correction(0, 60), correction(60, 120))

        assertEquals("V0-60 V60-120", result.shape())
        assertTrue(result.all { (it as VisitSegment).isCorrected })
        assertEquals(home, (result[0] as VisitSegment).latitude, 1e-9)
    }

    @Test
    fun `2つの滞在をつなげると間の移動が消え、中心は滞在の点から求める`() {
        val segments = listOf(visit(0, 60, home), trip(60, 70, home, cafe), visit(70, 120, home + 0.0005))
        val result = apply(segments, correction(0, 120, placeId = 7))

        assertEquals("V0-120", result.shape())
        val v = result.single() as VisitSegment
        assertEquals(7L, v.placeId)
        // 移動の点（cafe 寄り）は中心に入れない
        assertTrue(v.latitude < home + 0.001)
    }

    @Test
    fun `到着を遅らせると、はみ出した分は前の移動に含まれる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 180, cafe))
        val result = apply(segments, correction(90, 180))

        assertEquals("V0-60 T60-90 V90-180", result.shape())
    }

    @Test
    fun `到着を早めると、前の移動が短くなる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 180, cafe))
        val result = apply(segments, correction(70, 180))

        assertEquals("V0-60 T60-70 V70-180", result.shape())
        val trip = result[1] as TripSegment
        assertTrue("移動の距離は残った経路で測り直す", trip.distanceMeters < 1000.0)
    }

    @Test
    fun `出発を早めると、はみ出した分は次の移動に含まれる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 180, cafe))
        val result = apply(segments, correction(0, 50))

        assertEquals("V0-50 T50-80 V80-180", result.shape())
    }

    @Test
    fun `滞在の終わりを次の滞在まで延ばすと、次の滞在の始まりが遅れる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 70, home, cafe), visit(70, 180, cafe))
        val result = apply(segments, correction(0, 90))

        assertEquals("V0-90 V90-180", result.shape())
    }

    @Test
    fun `前後に移動がない切れ端は記録なしになる`() {
        val segments = listOf(visit(0, 120, home))
        val result = apply(segments, correction(30, 120))

        assertEquals("G0-30 V30-120", result.shape())
    }

    @Test
    fun `進行中の滞在の修正は、滞在が続いている分だけ伸びる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 200, cafe, ongoing = true))
        // 100分の時点で到着を 90 分に直した
        val result = apply(segments, correction(90, 100, openEnd = true))

        assertEquals("V0-60 T60-90 V90-200", result.shape())
        assertTrue((result.last() as VisitSegment).isOngoing)
    }

    @Test
    fun `後ろに移動のない進行中の滞在を後半寄りで分けても、後半は位置と進行中の印を保つ`() {
        // 今いる滞在（最後の区間）を、真ん中より後ろで分ける
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 200, cafe, ongoing = true))
        val result = apply(segments, correction(80, 170), correction(170, 200, openEnd = true))

        assertEquals("V0-60 T60-80 V80-170 V170-200", result.shape())
        val second = result.last() as VisitSegment
        assertEquals("後半の中心は滞在の点から求める", cafe, second.latitude, 1e-9)
        assertTrue("後半は進行中のまま", second.isOngoing)
    }

    @Test
    fun `日の終わりまで続く滞在を後半寄りで分けても、後半は位置を保つ`() {
        val segments = listOf(visit(0, 600, home), trip(600, 620, home, cafe), visit(620, 1439, cafe))
        val result = apply(segments, correction(620, 1300), correction(1300, 1439))

        assertEquals("V0-600 T600-620 V620-1300 V1300-1439", result.shape())
        assertEquals(cafe, (result.last() as VisitSegment).latitude, 1e-9)
    }

    @Test
    fun `日の範囲の外にはみ出した修正は切り詰める`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, shop), visit(80, 24 * 60, shop))
        val result = VisitCorrections.apply(segments, listOf(correction(-60, 60)), 0, dayEnd)

        assertEquals(0L, result.first().startTime)
    }

    @Test
    fun `保存した日では、修正の範囲に重なる滞在に印だけ付ける`() {
        val entries = listOf(TimelineEntry(visit(0, 60, home)), TimelineEntry(visit(60, 120, cafe)))
        val result = VisitCorrections.flag(entries, listOf(correction(0, 60)))

        assertTrue((result[0].segment as VisitSegment).isCorrected)
        assertEquals(false, (result[1].segment as VisitSegment).isCorrected)
    }

    @Test
    fun `新しい修正と重なる既存の修正は範囲の外に切り詰める`() {
        val existing = listOf(correction(0, 100).copy(correctionId = 1), correction(150, 200).copy(correctionId = 2))
        val (removed, kept) = EditHistory.trimOutside(existing, TimeRange(60 * minute, 160 * minute))

        assertEquals(listOf(1L, 2L), removed.map { it.correctionId })
        assertEquals(listOf(0L to 60L, 160L to 200L), kept.map { it.startTime / minute to it.endTime / minute })
    }

    // ---- 移動の一部にする ----

    private fun asTrip(startMin: Long, endMin: Long) = correction(startMin, endMin).copy(asTrip = true)

    /** 修正を重ねて、画面に出す形（同じ手段の移動をまとめる）にする */
    private fun shown(segments: List<TimelineSegment>, vararg c: VisitCorrectionEntity) =
        VisitCorrections.finishTrips(apply(segments, *c).map { TimelineEntry(it) }, c.toList()).map { it.segment }

    private fun List<TimelineSegment>.modes() = filterIsInstance<TripSegment>().map { it.mode }

    @Test
    fun `徒歩の途中で並んだ滞在をやめると、前後の徒歩と1つの移動になる`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 100, cafe), trip(100, 120, cafe, shop), visit(120, 180, shop))
        val c = asTrip(80, 100)

        assertEquals("保存する判定では、手段の修正を別々に当てられるように分けておく", "V0-60 T60-100 T100-120 V120-180", apply(segments, c).shape())
        val result = shown(segments, c)
        assertEquals("V0-60 T60-120 V120-180", result.shape())
        val trip = result[1] as TripSegment
        assertTrue(trip.hasFormerStay)
        assertEquals("止まっていた間の揺れは距離に足さない", 2000.0, trip.distanceMeters, 1.0)
        assertEquals("経路の点は時刻順で重ならない", (60L..120L).toList(), trip.points.map { it.fixTime / minute })
        assertTrue("ほかの滞在には印を付けない", result.filterIsInstance<VisitSegment>().none { it.isCorrected })
    }

    @Test
    fun `電車を待った滞在は、乗り物でない方の移動に含める`() {
        val ride = trip(100, 120, cafe, shop).copy(mode = MovementMode.VEHICLE)
        val before = shown(listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 100, cafe), ride, visit(120, 180, shop)), asTrip(80, 100))
        assertEquals("V0-60 T60-100 T100-120 V120-180", before.shape())
        assertEquals(listOf(MovementMode.WALKING, MovementMode.VEHICLE), before.modes())

        val arrive = trip(60, 80, home, cafe).copy(mode = MovementMode.VEHICLE)
        val after = shown(listOf(visit(0, 60, home), arrive, visit(80, 100, cafe), trip(100, 120, cafe, shop), visit(120, 180, shop)), asTrip(80, 100))
        assertEquals("V0-60 T60-80 T80-120 V120-180", after.shape())
        assertEquals(listOf(MovementMode.VEHICLE, MovementMode.WALKING), after.modes())
        assertEquals("移動が混ざらない側には印を付けない", listOf(false, true), after.filterIsInstance<TripSegment>().map { it.hasFormerStay })
    }

    @Test
    fun `隣が推定した移動や滞在や記録なしだけなら、1つの徒歩の移動にする`() {
        val guessed = trip(60, 80, home, cafe).copy(mode = MovementMode.VEHICLE, inference = TripInference.UNDERGROUND)
        val underground = shown(listOf(visit(0, 60, home), guessed, visit(80, 100, cafe), visit(100, 180, shop)), asTrip(80, 100))
        assertEquals("V0-60 T60-80 T80-100 V100-180", underground.shape())
        assertEquals(TripInference.UNDERGROUND to null, underground.filterIsInstance<TripSegment>().let { it[0].inference to it[1].inference })

        val alone = shown(listOf(GapSegment(0, 80 * minute), visit(80, 100, cafe), visit(100, 180, shop)), asTrip(80, 100))
        assertEquals("G0-80 T80-100 V100-180", alone.shape())
        assertEquals(listOf(MovementMode.WALKING), alone.modes())

        // 位置が1つもない滞在（取り込んだ記録など）でも落ちない
        val empty = shown(listOf(visit(80, 100, cafe).copy(points = emptyList())), asTrip(80, 100)).single() as TripSegment
        assertEquals(0.0, empty.distanceMeters, 0.0)
    }

    @Test
    fun `判定し直して境目がずれても滞在の切れ端を残さず、長い滞在に含まれたら範囲だけを移動にする`() {
        val shifted = listOf(visit(0, 60, home), trip(60, 78, home, cafe), visit(78, 104, cafe), trip(104, 120, cafe, shop), visit(120, 180, shop))
        assertEquals("V0-60 T60-120 V120-180", shown(shifted, asTrip(80, 100)).shape())
        assertEquals("V0-80 T80-100 V100-180", shown(listOf(visit(0, 180, home)), asTrip(80, 100)).shape())
    }

    @Test
    fun `続いている滞在は、今いる場所が分からなくならないように残す`() {
        val live = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 130, cafe, ongoing = true))
        assertEquals("範囲の終わりまで続いていれば、滞在のまま", live, apply(live, asTrip(80, 130)))
        // 出発したと思ったあとで、判定が変わって滞在が続いていた
        val result = shown(live, asTrip(80, 100))
        assertEquals("V0-60 T60-100 V100-130", result.shape())
        assertTrue((result.last() as VisitSegment).isOngoing)
    }

    @Test
    fun `分けた滞在の片方だけを移動にし、もう片方の修正はそのまま残す`() {
        val segments = listOf(visit(0, 60, home), trip(60, 80, home, cafe), visit(80, 140, cafe), visit(140, 180, shop))
        assertEquals("V0-60 T60-100 V100-140 V140-180", shown(segments, asTrip(80, 100), correction(100, 140, placeId = 7)).shape())
        val second = shown(segments, correction(80, 100, placeId = 7), asTrip(100, 140))
        assertEquals("V0-60 T60-80 V80-100 T100-140 V140-180", second.shape())
        assertEquals(7L, (second[2] as VisitSegment).placeId)
    }

    @Test
    fun `手段を片方だけ直した移動は、直した手段が違えばまとめず、同じになればまとめる`() {
        val segments = listOf(trip(60, 80, home, cafe), visit(80, 100, cafe), trip(100, 120, cafe, shop))
        val c = asTrip(80, 100)
        fun with(vararg modes: Pair<LongRange, MovementMode>): List<TimelineSegment> {
            val fixes = modes.mapIndexed { i, (range, mode) ->
                com.harugon.trode.data.local.ModeCorrectionEntity(
                    correctionId = i + 1L, startTime = range.first * minute, endTime = range.last * minute, mode = mode.name, createdAt = 0
                )
            }
            return VisitCorrections.finishTrips(ModeCorrections.apply(apply(segments, c).map { TimelineEntry(it) }, fixes), listOf(c)).map { it.segment }
        }
        assertEquals("T60-100 T100-120", with(100L..120L to MovementMode.RUNNING).shape())
        assertEquals("T60-120", with(100L..120L to MovementMode.RUNNING, 60L..100L to MovementMode.RUNNING).shape())
    }

    @Test
    fun `離れた場所の、同じ手段の移動はまとめない`() {
        // 60〜80 と 80〜100 の境目には、やめた滞在がない（手段の判定が分かれたわけがある）
        val segments = listOf(trip(60, 80, home, cafe), trip(80, 100, cafe, shop), visit(100, 110, shop), trip(110, 130, shop, home))
        assertEquals("T60-80 T80-130", shown(segments, asTrip(100, 110)).shape())
    }

    @Test
    fun `保存した日では、移動の一部にする修正で滞在に印を付けない`() {
        val entries = listOf(TimelineEntry(visit(80, 100, cafe)))
        assertEquals(entries, VisitCorrections.flag(entries, listOf(asTrip(80, 100))))
    }

    @Test
    fun `止まっていた間に GPS が揺れても距離には足さず、進んだ分だけを足す`() {
        // 毎分100mほど行ったり来たりして見えるが、列は50mほどしか進んでいない
        val queue = (80L..100L).map { m ->
            val t = m * minute
            val lat = cafe + 0.00045 * (m - 80) / 20 + if (m % 2 == 1L) 0.0009 else 0.0
            LocationEntity(fixTime = t, receivedAt = t, savedAt = t, latitude = lat, longitude = 139.0, accuracy = 10f, provider = "GPS")
        }
        val segments = listOf(trip(60, 80, home, cafe), visit(80, 100, cafe).copy(points = queue), trip(100, 120, cafe, shop))
        val trip = shown(segments, asTrip(80, 100)).single() as TripSegment
        assertEquals(2050.0, trip.distanceMeters, 2.0)
        assertEquals("経路には記録した点をそのまま残す", 61, trip.points.size)
    }
}
