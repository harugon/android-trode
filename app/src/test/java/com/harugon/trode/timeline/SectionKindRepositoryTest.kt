package com.harugon.trode.timeline

import com.harugon.trode.data.local.TripRouteEntity
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

/**
 * 根拠を本物の DB から読む: 手直し・取り消し・照合・設定の変更が、そのまま推定に届く（推定だけが古いまま残らない）
 */
@RunWith(RobolectricTestRunner::class)
class SectionKindRepositoryTest {
    private val f = CommuteFixture()

    @After
    fun tearDown() = f.close()

    private suspend fun SectionKinds.on(day: Int): SectionEstimate? =
        estimates(f.timeline.daysForStats(f.date(day), f.date(day)).single().second)[f.morning(day)]

    @Test
    fun `画面で開いた日の結果が、開かなかった日にも付く`() = runBlocking {
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        val sections = f.sections.load()
        for (day in 6..10) {
            val estimate = sections.on(day)!!
            assertEquals(VehicleKind.TRAIN, estimate.kind)
            assertEquals(f.morning(11), estimate.evidenceStart)
        }
        // その移動そのものは、じかに調べた結果を使うので推定しない
        assertNull(sections.on(11))
        // 推定しても、保存した記録は増えない（推定が次の推定の根拠にならない）
        assertEquals(1, f.db.tripRouteDao().getAllNames().size)
        assertTrue(f.db.vehicleKindCorrectionDao().getAll().isEmpty())
    }

    @Test
    fun `手直しも取り消しも、流れている推定にすぐ届く`() = runBlocking<Unit> {
        f.db.tripRouteDao().insert(f.route(9, VehicleKind.TRAIN))
        val live = f.sections.observe().stateIn(f.scope, SharingStarted.Eagerly, null)
        suspend fun until(kind: VehicleKind?) = withTimeout(10_000) { live.first { it != null && it.on(10)?.kind == kind } }
        until(VehicleKind.TRAIN)

        val edit = f.timeline.correctTrip(
            f.morning(9), f.at(f.date(9), 8, 20), TripCorrection(MovementMode.VEHICLE, changeMode = false, VehicleKind.ROAD_VEHICLE, changeKind = true)
        )
        until(VehicleKind.ROAD_VEHICLE)
        assertEquals(1, live.value!!.on(10)!!.corrected)

        f.timeline.undo(edit)
        until(VehicleKind.TRAIN)

        // 調べた結果を消せば、推定も消える
        f.db.tripRouteDao().deleteAll()
        until(null)
    }

    @Test
    fun `自動判別をオフにしている間は推定しない`() = runBlocking {
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        f.settings.setRouteLookupEnabled(false)
        assertTrue(f.sections.load().isEmpty)
        // 「根拠がない」とは区別する
        assertNull(f.sections.observe().first())
        f.settings.setRouteLookupEnabled(true)
        assertEquals(VehicleKind.TRAIN, f.sections.load().on(10)!!.kind)
    }

    @Test
    fun `調べ直して決めきれなかった移動の、前の結果を根拠に使わない`() = runBlocking {
        fun checked(from: Int, kind: VehicleKind?, at: Long) = TripRouteEntity(
            startTime = f.morning(9) + from * 60_000L, endTime = f.morning(9) + (from + 20) * 60_000L, kind = kind?.name, names = "", checkedAt = at
        )
        // 記録の組み直しで境目がずれ、どちらも 8:00〜8:20 の移動に8割重なる。画面では、新しい方（決めきれない）を使う
        f.db.tripRouteDao().insert(checked(-4, VehicleKind.TRAIN, at = 1))
        assertEquals(VehicleKind.TRAIN, f.sections.load().on(10)!!.kind)
        f.db.tripRouteDao().insert(checked(4, null, at = 2))
        assertNull(f.sections.load().on(10))
    }

    @Test
    fun `離れた時期の根拠も読めるが、間の日には広げない`() = runBlocking {
        f.saveCommute(LocalDate.of(2025, 1, 10))
        val old = LocalDate.of(2025, 1, 10)
        f.db.tripRouteDao().insert(TripRouteEntity(startTime = f.at(old, 8), endTime = f.at(old, 8, 20), kind = "ROAD_VEHICLE", names = "", checkedAt = 0))
        assertNull(f.sections.load().on(10))
        f.db.tripRouteDao().insert(f.route(11, VehicleKind.TRAIN))
        assertEquals(VehicleKind.TRAIN, f.sections.load().on(10)!!.kind)
    }
}
