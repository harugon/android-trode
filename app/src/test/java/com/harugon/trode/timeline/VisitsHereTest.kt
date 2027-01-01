package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** ここにいつ来た: 円の中の滞在と、通り過ぎた移動を日ごとにまとめる */
class VisitsHereTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val area = HereArea(35.3190, 139.5505, 500.0)

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun place(id: Long, name: String?, latitude: Double, longitude: Double) =
        PlaceEntity(placeId = id, name = name, latitude = latitude, longitude = longitude, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private fun visit(placeId: Long, from: String, to: String, latitude: Double = 0.0, longitude: Double = 0.0) = VisitEntity(
        placeId = placeId, startTime = at(from), endTime = at(to), latitude = latitude, longitude = longitude
    )

    private fun path(from: String, minutes: Long, vararg points: Pair<Double, Double>, mode: MovementMode = MovementMode.VEHICLE, airborne: Boolean = false) =
        MovementPath(mode, points.flatMap { listOf(it.second, it.first) }.toDoubleArray(), at(from), at(from) + minutes * 60_000, airborne)

    private val cafe = place(1, "小町通りのカフェ", 35.3205, 139.5510)
    private val station = place(2, "鎌倉駅", 35.3191, 139.5504)
    private val far = place(3, "藤沢駅", 35.3383, 139.4870)

    @Test
    fun 円の中の滞在を日ごとにまとめて新しい順に並べる() {
        val days = VisitsHere.stays(
            listOf(
                visit(2, "2025-12-24T10:00:00", "2025-12-24T10:18:00"),
                visit(2, "2026-11-22T11:00:00", "2026-11-22T11:20:00"),
                visit(1, "2026-11-22T12:00:00", "2026-11-22T13:45:00"),
                visit(3, "2026-11-23T12:00:00", "2026-11-23T13:45:00")
            ),
            listOf(cafe, station, far), area, zone
        )
        assertEquals(listOf(LocalDate.of(2026, 11, 22), LocalDate.of(2025, 12, 24)), days.map { it.date })
        assertEquals(125 * 60_000L, days[0].stayMs)
        assertEquals(listOf("小町通りのカフェ", "鎌倉駅"), days[0].places.map { it.displayName })
    }

    @Test
    fun 円を横切る線は点が円の外でも通過とみなす() {
        // 円の南北 5km ずつの2点だけの線（点はどちらも円の外）
        assertTrue(VisitsHere.crosses(path("2026-06-07T09:00:00", 10, 35.27 to 139.5510, 35.37 to 139.5510), area))
        // 約1km 東を並んで通る線
        assertFalse(VisitsHere.crosses(path("2026-06-07T09:00:00", 10, 35.27 to 139.5620, 35.37 to 139.5620), area))
        // 斜めに通り、円を囲む四角の角だけをかすめる線
        assertFalse(VisitsHere.crosses(path("2026-06-07T09:00:00", 10, 35.3190 to 139.5595, 35.3265 to 139.5505), area))
        // 円の手前で終わる線
        assertFalse(VisitsHere.crosses(path("2026-06-07T09:00:00", 10, 35.27 to 139.5510, 35.30 to 139.5510), area))
    }

    @Test
    fun 滞在した日の移動は通過に数えず通り過ぎただけの日を足す() {
        val stays = VisitsHere.stays(listOf(visit(2, "2026-11-22T11:00:00", "2026-11-22T11:20:00")), listOf(station), area, zone)
        val through = arrayOf(35.27 to 139.5510, 35.37 to 139.5510)
        val days = listOf(
            MovementLines.Day(listOf(path("2026-11-22T10:30:00", 20, *through))),
            // 同じ移動が途切れて2本に分かれていても1回と数える
            MovementLines.Day(listOf(
                path("2026-06-07T09:00:00", 30, *through),
                path("2026-06-07T09:00:00", 30, 35.37 to 139.5510, 35.40 to 139.5510),
                path("2026-06-07T18:00:00", 30, *through)
            )),
            // 上空を飛んだ日は、来たとはいえない
            MovementLines.Day(listOf(path("2026-05-01T09:00:00", 5, *through, airborne = true)))
        )
        val merged = VisitsHere.merge(stays, VisitsHere.passes(days, area), zone)
        assertEquals(listOf(LocalDate.of(2026, 11, 22), LocalDate.of(2026, 6, 7)), merged.map { it.date })
        assertTrue(merged[0].isStay && merged[0].passes.isEmpty())
        assertFalse(merged[1].isStay)
        assertEquals(2, merged[1].passes.size)
        assertEquals(2, merged[1].passes[0].paths.size)
    }

    @Test
    fun 円の名前は中心にいちばん近い名前のある場所から作る() {
        val unnamed = place(4, null, 35.3190, 139.5505)
        assertEquals("鎌倉駅のまわり", VisitsHere.label(listOf(cafe, station, far, unnamed), area))
        assertNull(VisitsHere.label(listOf(far), area))
    }

    @Test
    fun 地図には円のまわりの線だけを渡す() {
        val long = path("2026-06-07T09:00:00", 60, 34.0 to 139.55, 35.0 to 139.55, 35.31 to 139.55, 35.33 to 139.55, 36.0 to 139.55, 37.0 to 139.55)
        val near = VisitsHere.around(long, area).single()
        // 円のまわりに入る線分の端（外にある点）までを含み、その先の遠い点は含まない
        assertEquals(listOf(35.0, 35.31, 35.33, 36.0), List(near.size) { near.latitude(it) })
        assertEquals(emptyList<MovementPath>(), VisitsHere.around(path("2026-06-07T09:00:00", 60, 34.0 to 139.0, 34.1 to 139.0), area))
        // 出てからまた入ると、2本に分かれる
        val back = path("2026-06-07T09:00:00", 60, 35.31 to 139.55, 35.32 to 139.55, 36.0 to 139.55, 37.0 to 139.55, 36.0 to 139.55, 35.32 to 139.55)
        assertEquals(2, VisitsHere.around(back, area).size)
    }

    @Test
    fun 通過の手段は手直しと照合と取り込みの順に決める() {
        val start = at("2026-06-07T09:00:00")
        val end = start + 30 * 60_000
        val pass = HerePass(start, end, MovementMode.VEHICLE, emptyList())
        val route = TripRouteEntity(startTime = start, endTime = end, kind = "TRAIN", names = "横須賀線", checkedAt = 0)
        val transfer = route.copy(names = "横須賀線\n山手線")
        val car = VehicleKindCorrectionEntity(startTime = start, endTime = end, kind = "ROAD_VEHICLE", createdAt = 0)
        val bus = ImportedSegmentEntity(source = "GOOGLE_TIMELINE", kind = "TRIP", startTime = start, endTime = end, sourceType = "IN_BUS", importedAt = 0)

        assertEquals("横須賀線", PassNames(listOf(route), emptyList(), emptyList()).of(pass).title)
        // どちらの路線で通ったか分からないので、路線の名前は出さない
        assertEquals("電車", PassNames(listOf(transfer), emptyList(), emptyList()).of(pass).title)
        assertEquals("車", PassNames(listOf(route), listOf(car), emptyList()).of(pass).title)
        assertEquals("バス", PassNames(emptyList(), emptyList(), listOf(bus)).of(pass).title)
        // 手で選んだ車とバスは、取り込み元や地図の結果より優先する
        assertEquals("車", PassNames(emptyList(), listOf(car), listOf(bus)).of(pass).title)
        val byBus = PassNames(listOf(route), listOf(car.copy(kind = "BUS")), emptyList()).of(pass)
        assertEquals(PassName("バス", MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE, ImportedTripTypes.Detail.BUS), byBus)
        assertEquals("乗り物", PassNames(emptyList(), emptyList(), emptyList()).of(pass).title)
        assertEquals("徒歩", PassNames(listOf(route), emptyList(), emptyList()).of(pass.copy(mode = MovementMode.WALKING)).title)
    }

    @Test
    fun 同じ区間からの推定は_じかに分かることが何もないときだけ使い_推定と分かるように出す() {
        val start = at("2026-06-07T09:00:00")
        val end = start + 30 * 60_000
        val pass = HerePass(start, end, MovementMode.VEHICLE, emptyList())
        val estimates = mapOf(start to SectionEstimate(VehicleKind.TRAIN, start - 86_400_000, count = 1, corrected = 0, settled = false))
        val car = VehicleKindCorrectionEntity(startTime = start, endTime = end, kind = "ROAD_VEHICLE", createdAt = 0)
        val plane = ImportedSegmentEntity(source = "GOOGLE_TIMELINE", kind = "TRIP", startTime = start, endTime = end, sourceType = "FLYING", importedAt = 0)
        val undecided = TripRouteEntity(startTime = start, endTime = end, kind = null, names = "", checkedAt = 0)

        val estimated = PassNames(emptyList(), emptyList(), emptyList(), estimates).of(pass)
        assertEquals("電車（推定）", estimated.title)
        assertEquals(VehicleKind.TRAIN, estimated.vehicleKind)
        assertEquals("電車（推定）", PassNames(listOf(undecided), emptyList(), emptyList(), estimates).of(pass).title)
        assertEquals("車", PassNames(emptyList(), listOf(car), emptyList(), estimates).of(pass).title)
        // 取り込んだ飛行機などを、電車と言わない
        assertEquals(PassNames(emptyList(), emptyList(), listOf(plane)).of(pass), PassNames(emptyList(), emptyList(), listOf(plane), estimates).of(pass))
        assertEquals("徒歩", PassNames(emptyList(), emptyList(), emptyList(), estimates).of(pass.copy(mode = MovementMode.WALKING)).title)
    }

    @Test
    fun 取り込んだ移動を車_電車に直したら_取り込み元の種類を名前に使わない() {
        val start = at("2026-06-07T09:00:00")
        val points = (0..10).map {
            val time = start + it * 60_000L
            LocationEntity(fixTime = time, receivedAt = time, savedAt = time, provider = "GPS", latitude = 35.0, longitude = 139.0 + it * 0.005)
        }
        val trip = TripSegment(start, points.last().fixTime, MovementMode.VEHICLE, points, 4_560.0, 7.6, 7.6)
        for ((type, title) in listOf("IN_FERRY" to "船", "IN_BUS" to "バス", "IN_TRAIN" to "電車")) {
            val source = ImportedSegmentEntity(source = "GOOGLE_TIMELINE", kind = "TRIP", startTime = start, endTime = trip.endTime, sourceType = type, importedAt = 0)
            fun name(segment: TripSegment) = PassNames(emptyList(), emptyList(), listOf(source), mapOf(start to SectionEstimate(VehicleKind.TRAIN, 0, count = 1, corrected = 0, settled = false)))
                .of(VisitsHere.passes(listOf(MovementLines.day(listOf(TimelineEntry(segment)))), HereArea(35.0, 139.02, 500.0)).single())
            assertEquals(title, name(trip).title)
            // 画面と同じく、同じ区間からの推定もしない
            assertEquals("乗り物" to null, name(trip.copy(isCorrected = true)).let { it.title to it.vehicleKind })
        }
    }

    @Test
    fun 一日の通過を一行で表す() {
        val yokosuka = PassName("横須賀線", MovementMode.VEHICLE, VehicleKind.TRAIN)
        val car = PassName("車", MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        assertEquals("横須賀線で通過", PassNames.summary(listOf(yokosuka)))
        assertEquals("横須賀線で2回通過", PassNames.summary(listOf(yokosuka, yokosuka)))
        assertEquals("横須賀線ほかで2回通過", PassNames.summary(listOf(yokosuka, car)))
    }

    @Test
    fun 日付変更線を越える移動は反対側の子午線を通過しない() {
        val movement = path("2026-06-07T09:00:00", 10, 0.0 to 179.999, 0.0 to -179.999)
        assertTrue(VisitsHere.crosses(movement, HereArea(0.0, 180.0, 50.0)))
        assertTrue(VisitsHere.crosses(movement, HereArea(0.0, -180.0, 50.0)))
        assertFalse(VisitsHere.crosses(movement, HereArea(0.0, 0.0, 50.0)))
    }
}
