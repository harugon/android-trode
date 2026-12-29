package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.LocationEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GnssDiagnosticsTest {

    private val date = LocalDate.of(2026, 12, 14)

    private fun point(
        accuracy: Float,
        used: Int? = null,
        cn0: Float? = null,
        l5: Int? = null,
        adopted: Boolean = true,
        qzss: Int? = null,
        elevation: Float? = null
    ) = LocationEntity(
        fixTime = 0, receivedAt = 0, savedAt = 0, latitude = 35.0, longitude = 139.0, accuracy = accuracy,
        provider = LocationEntity.PROVIDER_FUSED, gnssUsed = used, gnssVisible = used?.let { it + 5 },
        gnssCn0 = cn0, gnssL5Used = l5, isAdopted = adopted, gnssQzssUsed = qzss, gnssElevation = elevation
    )

    @Test
    fun `電波の強さの帯に分ける`() {
        assertEquals(GnssBand.NO_STATUS, GnssBand.of(point(30f)))
        assertEquals(GnssBand.NO_FIX, GnssBand.of(point(30f, used = 0)))
        assertEquals(GnssBand.WEAK, GnssBand.of(point(30f, used = 5, cn0 = 22f)))
        assertEquals(GnssBand.FAIR, GnssBand.of(point(10f, used = 8, cn0 = 25f)))
        assertEquals(GnssBand.STRONG, GnssBand.of(point(4f, used = 12, cn0 = 35f)))
    }

    @Test
    fun `帯ごとに精度の中央値と却下を数える`() {
        val points = listOf(
            point(40f),
            point(25f, used = 5, cn0 = 20f, adopted = false),
            point(15f, used = 6, cn0 = 22f),
            point(5f, used = 12, cn0 = 40f, l5 = 3),
            point(3f, used = 14, cn0 = 42f, l5 = 4),
            point(4f, used = 10, cn0 = 38f)
        )
        val d = GnssDiagnostics.of(date, points)
        assertEquals(6, d.total)
        assertEquals(5, d.withStatus)
        assertEquals(10, d.medianUsed)
        assertEquals(38f, d.medianCn0!!, 1e-6f)
        assertEquals(2, d.withL5)
        assertEquals(listOf(GnssBand.NO_STATUS, GnssBand.WEAK, GnssBand.STRONG), d.bands.map { it.band })
        val weak = d.bands.single { it.band == GnssBand.WEAK }
        assertEquals(2, weak.count)
        assertEquals(20f, weak.medianAccuracy!!, 1e-6f)
        assertEquals(1, weak.rejected)
        assertEquals(4f, d.bands.single { it.band == GnssBand.STRONG }.medianAccuracy!!, 1e-6f)
    }

    @Test
    fun `みちびきを使った点と衛星の高さをまとめる`() {
        val d = GnssDiagnostics.of(
            date,
            listOf(point(5f, 12, 40f, qzss = 2, elevation = 60f), point(9f, 8, 40f, qzss = 0, elevation = 40f), point(20f, 5, 20f, elevation = 20f), point(30f))
        )
        assertEquals(1, d.withQzss)
        assertEquals(40f, d.medianElevation!!, 1e-6f)
        assertEquals(50f, d.bands.single { it.band == GnssBand.STRONG }.medianElevation!!, 1e-6f)
        assertEquals(null, d.bands.single { it.band == GnssBand.NO_STATUS }.medianElevation)
    }

    @Test
    fun `衛星の状態がない日`() {
        val d = GnssDiagnostics.of(date, listOf(point(20f), point(30f)))
        assertEquals(0, d.withStatus)
        assertEquals("衛星で測れなかった点の 0 だけでは、L5 を受けられる端末か分からない", null, GnssDiagnostics.of(date, listOf(point(20f, used = 0, l5 = 0), point(5f, used = 9, cn0 = 40f))).withL5)
        assertEquals("L5 を受けなかった", 0, GnssDiagnostics.of(date, listOf(point(5f, used = 9, cn0 = 40f, l5 = 0))).withL5)
        assertEquals(null, d.medianCn0)
        assertTrue(d.bands.all { it.band == GnssBand.NO_STATUS })
    }
}
