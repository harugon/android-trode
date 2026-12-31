package com.harugon.trode.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Commute
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Train
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.components.MapCursorIcon
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 移動のグラフで選んだ時刻にいた地点の、地図の印
 */
class MapCursorTest {

    private val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)

    private fun point(time: Long, lat: Double, lng: Double) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = lat, longitude = lng, provider = "GPS"
    )

    private val trip = TimelineItem(
        kind = TimelineItem.Kind.TRIP,
        startTime = 0,
        endTime = 20_000,
        locations = listOf(point(0, 35.0, 139.0), point(20_000, 35.002, 139.004)),
        mode = MovementMode.WALKING
    )

    @Test
    fun `印は選んだ時刻にいた地点に、経路と同じ色で置く`() {
        val cursor = buildMapCursor(trip, 5_000, colors)!!
        assertEquals(35.0005, cursor.position.latitude, 1e-9)
        assertEquals(139.001, cursor.position.longitude, 1e-9)
        // 経路（buildMapRoutes）と同じ色
        assertEquals(buildMapRoutes(listOf(trip), colors).single().colorHex, cursor.colorHex)
    }

    @Test
    fun `時刻を選んでいない・移動でない・点がなければ印はない`() {
        assertNull(buildMapCursor(trip, null, colors))
        assertNull(buildMapCursor(null, 5_000, colors))
        assertNull(buildMapCursor(trip.copy(locations = emptyList()), 5_000, colors))
        val visit = TimelineItem(kind = TimelineItem.Kind.VISIT, startTime = 0, endTime = 20_000, locations = trip.locations)
        assertNull(buildMapCursor(visit, 5_000, colors))
    }

    @Test
    fun `印には移動手段のアイコンを入れる（電車は地図で見分けたときだけ、速い移動は飛行機）`() {
        assertEquals(MapCursorIcon.WALK, buildMapCursor(trip, 5_000, colors)!!.icon)
        assertEquals(MapCursorIcon.RUN, cursorIcon(trip.copy(mode = MovementMode.RUNNING)))
        assertEquals(MapCursorIcon.BICYCLE, cursorIcon(trip.copy(mode = MovementMode.BICYCLE)))
        // 車か電車か決めきれない・推定の移動は「乗り物」
        assertEquals(MapCursorIcon.VEHICLE, cursorIcon(trip.copy(mode = MovementMode.VEHICLE)))
        assertEquals(MapCursorIcon.VEHICLE, cursorIcon(trip.copy(mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.TRAIN, inferenceLabel = "乗り物（推定）")))
        assertEquals(MapCursorIcon.CAR, cursorIcon(trip.copy(mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.ROAD_VEHICLE)))
        assertEquals(MapCursorIcon.TRAIN, cursorIcon(trip.copy(mode = MovementMode.VEHICLE, vehicleKind = VehicleKind.TRAIN)))
        assertEquals(MapCursorIcon.PLANE, cursorIcon(trip.copy(mode = MovementMode.VEHICLE, averageSpeedKmh = 700.0, distanceMeters = 700_000.0)))
        // 手段が分からない移動・滞在は丸い点のまま
        assertNull(cursorIcon(trip.copy(mode = null)))
        assertNull(cursorIcon(trip.copy(kind = TimelineItem.Kind.VISIT)))
    }

    @Test
    fun `飛行機だけ進む方角に向け、ほかの手段は回さない`() {
        // 東京から真東へ飛ぶ（点は始めと終わりだけ）
        val flight = TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 3_600_000,
            locations = listOf(point(0, 35.0, 139.0), point(3_600_000, 35.0, 145.0)),
            mode = MovementMode.VEHICLE, averageSpeedKmh = 550.0, distanceMeters = 550_000.0
        )
        val cursor = buildMapCursor(flight, 1_800_000, colors)!!
        assertEquals(MapCursorIcon.PLANE, cursor.icon)
        // 大圏航路なので真東（90°）から少しずれる
        assertEquals(90.0, cursor.bearing!!, 2.0)
        // 南へ戻る便
        val south = flight.copy(locations = listOf(point(0, 40.0, 139.0), point(3_600_000, 33.0, 139.0)))
        assertEquals(180.0, buildMapCursor(south, 0, colors)!!.bearing!!, 0.5)
        // 歩きは回さない
        assertNull(buildMapCursor(trip, 5_000, colors)!!.bearing)
    }

    @Test
    fun `アイコンのある印は、回さない手段でも進む方角を持つ`() {
        // 西へ歩く（横向きの絵を反転するのに使う）
        val west = trip.copy(locations = listOf(point(0, 35.0, 139.004), point(20_000, 35.0, 139.0)))
        val cursor = buildMapCursor(west, 5_000, colors)!!
        assertNull(cursor.bearing)
        assertEquals(270.0, cursor.heading!!, 0.5)
        // 手段が分からない（アイコンのない）印は持たない
        assertNull(buildMapCursor(west.copy(mode = null), 5_000, colors)!!.heading)
    }

    @Test
    fun `リプレイの印は、手段が分からなくても進む方角を持つ`() {
        // ナビの矢印を向けるのに使う
        val west = trip.copy(mode = null, locations = listOf(point(0, 35.0, 139.004), point(20_000, 35.0, 139.0)))
        val replay = DayReplay.of(listOf(west), ReplaySpeed.X10)!!
        val cursor = buildReplayCursor(replay.frameAt(5_000), colors)!!
        assertNull(cursor.icon)
        assertEquals(270.0, cursor.heading!!, 0.5)
    }

    @Test
    fun `横向きの絵は人と自転車、車と電車は正面、飛行機は上向き`() {
        assertEquals(MapCursorIcon.Facing.RIGHT, MapCursorIcon.WALK.facing)
        assertEquals(MapCursorIcon.Facing.RIGHT, MapCursorIcon.RUN.facing)
        assertEquals(MapCursorIcon.Facing.RIGHT, MapCursorIcon.BICYCLE.facing)
        assertEquals(MapCursorIcon.Facing.FRONT, MapCursorIcon.CAR.facing)
        assertEquals(MapCursorIcon.Facing.FRONT, MapCursorIcon.TRAIN.facing)
        assertEquals(MapCursorIcon.Facing.FRONT, MapCursorIcon.VEHICLE.facing)
        assertEquals(MapCursorIcon.Facing.UP, MapCursorIcon.PLANE.facing)
    }

    @Test
    fun `タイムラインのアイコンも、決めきれない乗り物は「乗り物」`() {
        val vehicle = trip.copy(mode = MovementMode.VEHICLE)
        assertEquals(Icons.Default.Commute, tripStyle(vehicle, colors).icon)
        assertEquals(Icons.Default.Train, tripStyle(vehicle.copy(vehicleKind = VehicleKind.TRAIN), colors).icon)
        assertEquals(Icons.Default.DirectionsCar, tripStyle(vehicle.copy(vehicleKind = VehicleKind.ROAD_VEHICLE), colors).icon)
        assertEquals(Icons.Default.Commute, tripStyle(vehicle.copy(vehicleKind = VehicleKind.ROAD_VEHICLE, inferenceLabel = "乗り物（推定）"), colors).icon)
    }

    @Test
    fun `車・電車・決めきれない乗り物は色を分け、地図の線もタイムラインと同じ色にする`() {
        val vehicle = trip.copy(mode = MovementMode.VEHICLE)
        val car = vehicle.copy(vehicleKind = VehicleKind.ROAD_VEHICLE)
        val train = vehicle.copy(vehicleKind = VehicleKind.TRAIN)
        assertEquals(colors.vehicle.color, tripStyle(car, colors).color)
        assertEquals(colors.train.color, tripStyle(train, colors).color)
        assertEquals(colors.unknownVehicle.color, tripStyle(vehicle, colors).color)
        // 推定の移動は、種類が分かっていても決めきれない色
        assertEquals(colors.unknownVehicle.color, tripStyle(train.copy(inferenceLabel = "乗り物（推定）"), colors).color)
        // 飛行機・ロープウェイなど、取り込み元の種類が分かっているものは淡くしない
        listOf(ImportedTripTypes.Detail.AIRPLANE, ImportedTripTypes.Detail.ROPEWAY).forEach {
            assertEquals(colors.vehicle.color, tripStyle(vehicle.copy(importedDetail = it), colors).color)
        }
        listOf(car, train, vehicle).forEach {
            assertEquals(tripStyle(it, colors).color.toHex(), buildMapRoutes(listOf(it), colors).first().colorHex)
        }
    }

    @Test
    fun `短い往復でも、帰り道では帰る向きを向く`() {
        // 東へ5分歩いて、西へ5分戻る（1分ごとの点。片道 約180m）
        val outAndBack = trip.copy(
            startTime = 0, endTime = 600_000,
            locations = (0..10).map { i -> point(i * 60_000L, 35.0, 139.0 + 0.0004 * (if (i <= 5) i else 10 - i)) }
        )
        assertEquals(90.0, buildMapCursor(outAndBack, 120_000, colors)!!.heading!!, 1.0)
        assertEquals(270.0, buildMapCursor(outAndBack, 480_000, colors)!!.heading!!, 1.0)
    }

    @Test
    fun `止まっている間は向きを決めない（リプレイの印は直前の向きのまま）`() {
        val still = trip.copy(
            startTime = 0, endTime = 600_000,
            locations = (0..10).map { i -> point(i * 60_000L, 35.0, 139.0 + 0.0000001 * i) }
        )
        assertNull(buildMapCursor(still, 300_000, colors)!!.heading)
    }
}
