package com.harugon.trode.service.health

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.gms.common.api.Api
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.ApiKey
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.LocationSettingsResponse
import com.google.android.gms.location.LocationSettingsResult
import com.google.android.gms.location.LocationSettingsStatusCodes
import com.google.android.gms.location.SettingsClient
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.tracker.TrackerStateStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * 「Google 位置情報の精度」がオフのときだけ、オンにする Google のダイアログを出すか
 */
@RunWith(RobolectricTestRunner::class)
class LocationAccuracyCheckerTest {

    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_000 * day

    private lateinit var context: Context
    private lateinit var dialog: PendingIntent

    /** Google Play 開発者サービスの代わり（設定の状態と、確かめた結果を決めておく） */
    private class FakeSettingsClient : SettingsClient {
        var accuracyEnabled: Task<Boolean> = Tasks.forResult(true)
        var settingsResult: Task<LocationSettingsResponse> =
            Tasks.forResult(LocationSettingsResponse(LocationSettingsResult(Status(CommonStatusCodes.SUCCESS), null)))
        var checkedSettings = 0

        override fun isGoogleLocationAccuracyEnabled(): Task<Boolean> = accuracyEnabled

        override fun checkLocationSettings(request: LocationSettingsRequest): Task<LocationSettingsResponse> {
            checkedSettings++
            return settingsResult
        }

        override fun getApiKey(): ApiKey<Api.ApiOptions.NoOptions> = throw UnsupportedOperationException()
    }

    private val settings = FakeSettingsClient()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dialog = PendingIntent.getActivity(context, 0, Intent("dialog"), PendingIntent.FLAG_IMMUTABLE)
        recordingEnabled(true)
        shadowOf(context as Application).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        locationEnabled(true)
    }

    private fun recordingEnabled(enabled: Boolean) {
        context.getSharedPreferences("service_state_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("service_enabled", enabled).commit()
    }

    private fun locationEnabled(enabled: Boolean) {
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(enabled)
    }

    /** オフで、Google のダイアログでオンにできる状態 */
    private fun accuracyOff() {
        settings.accuracyEnabled = Tasks.forResult(false)
        settings.settingsResult = Tasks.forException(
            ResolvableApiException(Status(CommonStatusCodes.RESOLUTION_REQUIRED, null, dialog))
        )
    }

    /** 記録の状態は作ったときに読むので、記録のオン/オフを決めてから作る */
    private fun checker() = LocationAccuracyChecker(
        context,
        settings,
        ServiceStateManager(context, TrackerStateStore(context), SystemAppClock),
        SystemAppClock
    )

    @Test
    fun `オフなら、オンにする Google のダイアログを出す`() = runBlocking {
        accuracyOff()

        assertSame(dialog, checker().promptToShow(now))
    }

    @Test
    fun `オンなら何も出さない`() = runBlocking {
        settings.accuracyEnabled = Tasks.forResult(true)

        assertNull(checker().promptToShow(now))
        assertEquals("オンならダイアログを用意しない", 0, settings.checkedSettings)
    }

    @Test
    fun `断られたら1週間は勧めず、過ぎたらまた勧める`() = runBlocking {
        accuracyOff()
        val checker = checker()
        checker.onPromptResult(turnedOn = false, now = now)

        assertNull(checker.promptToShow(now + 6 * day))
        assertEquals(0, settings.checkedSettings)
        assertSame(dialog, checker.promptToShow(now + 7 * day))
    }

    @Test
    fun `オンにしたら断った記録を消す`() = runBlocking {
        accuracyOff()
        val checker = checker()
        checker.onPromptResult(turnedOn = false, now = now)
        checker.onPromptResult(turnedOn = true, now = now + 1)

        // あとで誰かがまたオフにしたら、1週間を待たずに勧める
        assertSame(dialog, checker.promptToShow(now + 2))
    }

    @Test
    fun `記録していない・位置情報がオフのときは確かめない`() = runBlocking {
        accuracyOff()
        recordingEnabled(false)
        assertNull(checker().promptToShow(now))

        recordingEnabled(true)
        locationEnabled(false)
        assertNull(checker().promptToShow(now))
        assertEquals(0, settings.checkedSettings)
    }

    @Test
    fun `ダイアログを出せない・確かめられないときは何も出さない`() = runBlocking {
        settings.accuracyEnabled = Tasks.forResult(false)

        // オフなのに要求を満たしていると返った
        assertNull(checker().promptToShow(now))

        // 設定を変えられない端末
        settings.settingsResult = Tasks.forException(
            ApiException(Status(LocationSettingsStatusCodes.SETTINGS_CHANGE_UNAVAILABLE))
        )
        assertNull(checker().promptToShow(now))

        // Google Play 開発者サービスが古く、設定を読めない
        settings.accuracyEnabled = Tasks.forException(ApiException(Status(CommonStatusCodes.API_NOT_CONNECTED)))
        assertNull(checker().promptToShow(now))
    }
}
