package com.harugon.trode.update

import com.harugon.trode.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppUpdatesTest {

    @Test
    fun 何も渡さないビルドでは更新サーバーに繋がない() {
        assertEquals("", BuildConfig.UPDATE_BASE_URL)
        assertEquals("trode", BuildConfig.UPDATE_APP_ID)
        assertFalse("配信先がなければ自動アップデートは始まらない", AppUpdates.isAvailable)
    }
}
