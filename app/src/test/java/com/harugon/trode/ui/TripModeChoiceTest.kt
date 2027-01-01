package com.harugon.trode.ui

import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.screens.TripModeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 移動手段のダイアログで選んだものを、どう保存するか（移動手段の修正と乗り物の手直し）
 */
class TripModeChoiceTest {

    private fun trip(
        mode: MovementMode = MovementMode.VEHICLE,
        isModeCorrected: Boolean = false,
        vehicleKind: VehicleKind? = null,
        isVehicleKindCorrected: Boolean = false,
        inferenceLabel: String? = null
    ) = TimelineItem(
        kind = TimelineItem.Kind.TRIP, startTime = 0, endTime = 1, mode = mode, isModeCorrected = isModeCorrected,
        vehicleKind = vehicleKind, isVehicleKindCorrected = isVehicleKindCorrected, inferenceLabel = inferenceLabel
    )

    private val train = TripModeChoice(MovementMode.VEHICLE, VehicleKind.TRAIN)

    @Test
    fun `車_電車の移動で電車だけを選んだときは、移動手段は直さず乗り物だけ直す`() {
        assertEquals(
            TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.TRAIN), changeKind = true),
            TripModeChoice.correctionFor(trip(), train)
        )
    }

    @Test
    fun `推定した移動を電車に直すときは、移動手段も直して推定を外す`() {
        assertEquals(
            TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle(VehicleKind.TRAIN), changeKind = true),
            TripModeChoice.correctionFor(trip(inferenceLabel = "乗り物（推定）"), train)
        )
    }

    @Test
    fun `飛行機とみなした移動は「飛行機」が選ばれていて、そのまま保存しても判定が外れない`() {
        val flight = trip(inferenceLabel = "飛行機（推定）").copy(isFlightInferred = true)
        val plane = TripModeChoice(MovementMode.VEHICLE, VehicleKind.PLANE)
        assertEquals(plane, TripModeChoice.of(flight))
        assertEquals(TripCorrection(MovementMode.VEHICLE, changeMode = false, ChosenVehicle(VehicleKind.PLANE), changeKind = true), TripModeChoice.correctionFor(flight, plane))
        assertEquals(TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle(VehicleKind.TRAIN), changeKind = true), TripModeChoice.correctionFor(flight, train))
    }

    @Test
    fun `取り込んだ移動は、取り込み元の乗り物が選ばれていて、そのまま保存しても種類が変わらない`() {
        for ((vehicle, detail) in listOf(
            ChosenVehicle(VehicleKind.SHIP) to ImportedTripTypes.Detail.SHIP, ChosenVehicle(VehicleKind.PLANE) to ImportedTripTypes.Detail.AIRPLANE,
            ChosenVehicle.BUS to ImportedTripTypes.Detail.BUS, ChosenVehicle(VehicleKind.ROAD_VEHICLE) to null, ChosenVehicle(VehicleKind.TRAIN) to null
        )) {
            val item = trip(vehicleKind = vehicle.kind).copy(isImported = true, tripDetail = detail)
            val chosen = TripModeChoice(MovementMode.VEHICLE, vehicle)
            assertEquals(chosen, TripModeChoice.of(item))
            assertEquals(item.tripTitle, chosen.label)
            assertEquals(TripCorrection(MovementMode.VEHICLE, changeMode = false, vehicle, changeKind = true), TripModeChoice.correctionFor(item, chosen))
        }
        // 選べる手段にない種類（ロープウェイ・タクシーなど）は、何も選ばれていない（選ぶまで保存できない）
        assertNull(TripModeChoice.of(trip(vehicleKind = VehicleKind.ROAD_VEHICLE).copy(isImported = true, tripDetail = ImportedTripTypes.Detail.TAXI)))
        assertNull(TripModeChoice.of(trip(vehicleKind = VehicleKind.TRAIN).copy(isImported = true, tripDetail = ImportedTripTypes.Detail.SUBWAY)))
        assertNull(TripModeChoice.of(trip().copy(isImported = true, tripDetail = ImportedTripTypes.Detail.ROPEWAY)))
        assertNull(TripModeChoice.of(trip(mode = MovementMode.WALKING).copy(isImported = true, tripDetail = ImportedTripTypes.Detail.WHEELCHAIR)))
    }

    @Test
    fun `一覧に出ている手段が選ばれていて、車か電車か決めきれなければ何も選ばれていない`() {
        assertEquals(train, TripModeChoice.of(trip(vehicleKind = VehicleKind.TRAIN)))
        assertEquals(TripModeChoice(MovementMode.WALKING), TripModeChoice.of(trip(mode = MovementMode.WALKING)))
        assertNull(TripModeChoice.of(trip()))
        assertNull(TripModeChoice.of(trip(inferenceLabel = "乗り物（推定）")))
        // 前の版で「車/電車」に直した移動も、乗り物が分からなければ選び直してもらう
        assertNull(TripModeChoice.of(trip(isModeCorrected = true)))
    }

    @Test
    fun `選べるのは乗った本人が答えられる手段だけで、車か電車かをまとめた選択肢は出さない`() {
        assertEquals(listOf("徒歩", "ランニング", "自転車", "車", "バス", "電車", "飛行機", "船"), TripModeChoice.all.map { it.label })
    }

    @Test
    fun `自動で見分けた手段は、同じものを選んで確かめられ、手で決めてあれば保存しても変わらない`() {
        assertFalse(TripModeChoice.isDecided(trip(vehicleKind = VehicleKind.TRAIN), train))
        assertTrue(TripModeChoice.isDecided(trip(vehicleKind = VehicleKind.TRAIN, isVehicleKindCorrected = true), train))
        // 移動手段だけを直してあり、電車は地図で見分けたものなら、電車だと確かめられる
        assertFalse(TripModeChoice.isDecided(trip(isModeCorrected = true, vehicleKind = VehicleKind.TRAIN), train))
        assertTrue(TripModeChoice.isDecided(trip(mode = MovementMode.WALKING, isModeCorrected = true), TripModeChoice(MovementMode.WALKING)))
        assertFalse(TripModeChoice.isDecided(trip(mode = MovementMode.WALKING, isModeCorrected = true), train))
    }

    @Test
    fun `車とバスは別の手段で、片方に決めてあっても、もう片方に直せる`() {
        val car = TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
        val bus = TripModeChoice(MovementMode.VEHICLE, ChosenVehicle.BUS)
        val chosenBus = trip(vehicleKind = VehicleKind.ROAD_VEHICLE, isVehicleKindCorrected = true).copy(tripDetail = ImportedTripTypes.Detail.BUS)
        assertTrue(TripModeChoice.isDecided(chosenBus, bus))
        assertFalse(TripModeChoice.isDecided(chosenBus, car))
        assertEquals(car, TripModeChoice.of(trip(vehicleKind = VehicleKind.ROAD_VEHICLE)))
        // 保存する名前から読み戻せる。知らない名前（新しい版で増えたもの）は、手直しがないのと同じにする
        for (vehicle in ChosenVehicle.CHOICES) assertEquals(vehicle, ChosenVehicle.of(vehicle.storedName))
        assertNull(ChosenVehicle.of("TRACTOR"))
    }

    @Test
    fun `歩行と判定された移動を車に直すときは、移動手段も直す`() {
        assertEquals(
            TripCorrection(MovementMode.VEHICLE, changeMode = true, ChosenVehicle(VehicleKind.ROAD_VEHICLE), changeKind = true),
            TripModeChoice.correctionFor(trip(mode = MovementMode.WALKING), TripModeChoice(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE))
        )
    }

    @Test
    fun `電車に直した移動を徒歩に直すと、電車の手直しも同じ編集で消す`() {
        assertEquals(
            TripCorrection(MovementMode.WALKING, changeMode = true, null, changeKind = true),
            TripModeChoice.correctionFor(
                trip(vehicleKind = VehicleKind.TRAIN, isVehicleKindCorrected = true),
                TripModeChoice(MovementMode.WALKING)
            )
        )
    }

    @Test
    fun `自動判定に戻すときは、直していたものだけを戻し、何も直していなければ何もしない`() {
        assertEquals(
            TripCorrection(null, changeMode = false, null, changeKind = true),
            TripModeChoice.correctionFor(trip(vehicleKind = VehicleKind.TRAIN, isVehicleKindCorrected = true), null)
        )
        assertEquals(
            TripCorrection(null, changeMode = true, null, changeKind = true),
            TripModeChoice.correctionFor(trip(isModeCorrected = true, vehicleKind = VehicleKind.TRAIN, isVehicleKindCorrected = true), null)
        )
        assertNull(TripModeChoice.correctionFor(trip(), null))
    }
}
