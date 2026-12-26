package com.harugon.trode.tracker

import android.location.Location
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 測位の高さを海面からの高さにする処理（MslAltitudeResolver）のテスト
 *
 * 楕円体からの高さと海面からの高さは Location の別々の値なので、どちらか一方だけの測位も確かめる。
 */
@RunWith(RobolectricTestRunner::class)
class MslAltitudeResolverTest {

    private val resolver = MslAltitudeResolver(ApplicationProvider.getApplicationContext())

    private fun location() = Location("gps").apply {
        latitude = 35.68
        longitude = 139.76
        time = 1_700_000_000_000L
    }

    @Test
    fun 楕円体からの高さがなく海面からの高さだけの測位も使う() {
        val location = location().apply {
            mslAltitudeMeters = 12.5
            mslAltitudeAccuracyMeters = 3f
        }

        val msl = resolver.resolve(location)

        assertEquals(12.5, msl!!.meters, 0.001)
        assertEquals(3f, msl.accuracy!!, 0.001f)
    }

    @Test
    fun 両方の高さがあれば海面からの高さをそのまま使う() {
        val location = location().apply {
            altitude = 50.0
            mslAltitudeMeters = 12.5
        }

        val msl = resolver.resolve(location)

        assertEquals(12.5, msl!!.meters, 0.001)
        assertNull(msl.accuracy)
    }

    @Test
    fun どちらの高さもなければ使わない() {
        assertNull(resolver.resolve(location()))
    }
}
