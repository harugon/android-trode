package com.harugon.trode.ui

import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.screens.TripModeChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
            TripCorrection(MovementMode.VEHICLE, changeMode = false, VehicleKind.TRAIN, changeKind = true),
            TripModeChoice.correctionFor(trip(), train)
        )
    }

    @Test
    fun `推定した移動を電車に直すときは、移動手段も直して推定を外す`() {
        assertEquals(
            TripCorrection(MovementMode.VEHICLE, changeMode = true, VehicleKind.TRAIN, changeKind = true),
            TripModeChoice.correctionFor(trip(inferenceLabel = "乗り物（推定）"), train)
        )
    }

    @Test
    fun `飛行機とみなした移動は「飛行機」が選ばれていて、そのまま保存しても判定が外れない`() {
        val flight = trip(inferenceLabel = "飛行機（推定）").copy(isFlightInferred = true)
        val plane = TripModeChoice(MovementMode.VEHICLE, VehicleKind.PLANE)
        assertEquals(plane, TripModeChoice.of(flight))
        assertEquals(TripCorrection(MovementMode.VEHICLE, changeMode = false, VehicleKind.PLANE, changeKind = true), TripModeChoice.correctionFor(flight, plane))
        assertEquals(TripCorrection(MovementMode.VEHICLE, changeMode = true, VehicleKind.TRAIN, changeKind = true), TripModeChoice.correctionFor(flight, train))
    }

    @Test
    fun `歩行と判定された移動を車に直すときは、移動手段も直す`() {
        assertEquals(
            TripCorrection(MovementMode.VEHICLE, changeMode = true, VehicleKind.ROAD_VEHICLE, changeKind = true),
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
