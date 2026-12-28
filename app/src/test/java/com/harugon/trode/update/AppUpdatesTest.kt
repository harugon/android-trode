package com.harugon.trode.update

import com.harugon.trode.BuildConfig
import com.harugon.updater.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppUpdatesTest {

    @Test
    fun 何も渡さないビルドでは更新サーバーに繋がない() {
        assertEquals("", BuildConfig.UPDATE_BASE_URL)
        assertEquals("trode", BuildConfig.UPDATE_APP_ID)
        assertNull("配信先がなければ自動アップデートは始まらない", Updater.getOrNull())
    }
}
