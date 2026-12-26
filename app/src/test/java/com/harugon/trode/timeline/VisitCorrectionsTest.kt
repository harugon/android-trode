package com.harugon.trode.timeline

import com.harugon.trode.data.local.LocationEntity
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
}
