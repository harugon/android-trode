package com.harugon.trode.update

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppUpdatesTest {

    @Test
    fun googleServicesがないビルドではアプリ内更新が入らない() {
        val updates = AppUpdateSinks.create(ApplicationProvider.getApplicationContext())
        assertFalse(updates.available)
        var result: UpdateCheckResult? = null
        updates.checkNow { result = it }
        assertEquals(UpdateCheckResult.UNAVAILABLE, result)
        updates.checkOnLaunch()
    }
}
