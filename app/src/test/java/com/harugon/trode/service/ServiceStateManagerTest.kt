package com.harugon.trode.service

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.SystemAppClock
import com.harugon.trode.tracker.PendingRecords
import com.harugon.trode.tracker.TrackerStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * 記録サービスの状態（ServiceStateManager）を確かめる
 */
@RunWith(RobolectricTestRunner::class)
class ServiceStateManagerTest {

    private val clock = SystemAppClock

    private lateinit var context: Context
    private lateinit var trackerStateStore: TrackerStateStore

    private val minute = 60 * 1000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        trackerStateStore = TrackerStateStore(context)
    }

    private fun recordingEnabled() {
        context.getSharedPreferences("service_state_prefs", Context.MODE_PRIVATE)
            .edit().putBoolean("service_enabled", true).commit()
    }

    private fun locationAdoptedAt(receivedAt: Long) {
        trackerStateStore.saveLastLocation(
            fixTime = receivedAt,
            latitude = 35.0,
            longitude = 139.0,
            accuracy = 10f,
            provider = "FUSED",
            receivedAt = receivedAt,
            eventId = null
        )
    }

    private fun locationEnabled(enabled: Boolean) {
        shadowOf(context.getSystemService(LocationManager::class.java)).setLocationEnabled(enabled)
    }

    private fun grantRecordingPermissions() {
        shadowOf(context as Application).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACTIVITY_RECOGNITION
        )
    }

    @Test
    fun `保存できない状態が続いていれば、位置が届いていないとは伝えない`() {
        grantRecordingPermissions()
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis())
        val pending = PendingRecords()
        val manager = ServiceStateManager(context, trackerStateStore, clock, pending)
        assertEquals(RecordingStatus.RECORDING, manager.currentStatus().status)

        pending.onFailed(clock.millis(), storageFull = true)
        manager.checkLocationStatus()
        assertEquals(RecordingStatus.SAVE_FAILED, manager.currentStatus().status)
        assertNull(manager.locationWarning.value)

        pending.onSaved()
        assertEquals(RecordingStatus.RECORDING, manager.currentStatus().status)
    }

    @Test
    fun `最後に位置を記録した時刻は記録側の保存から読む`() {
        val at = System.currentTimeMillis() - 3 * minute
        locationAdoptedAt(at)

        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertEquals(at, manager.lastLocationTime.value)
    }

    @Test
    fun `記録中に10分以上位置が届かなければ警告し、届くようになれば消す`() {
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - 20 * minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        manager.checkLocationStatus()
        assertEquals(WarningType.NO_LOCATION_UPDATE, manager.locationWarning.value?.type)

        locationAdoptedAt(System.currentTimeMillis())
        manager.checkLocationStatus()
        assertNull(manager.locationWarning.value)
    }

    @Test
    fun `記録に必要な権限がなければ開始せず、権限の警告にする`() {
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertFalse(manager.startService())

        assertFalse(manager.isServiceEnabled.value)
        assertEquals(WarningType.PERMISSION_DENIED, manager.locationWarning.value?.type)
    }

    @Test
    fun `通知の権限がなくても、位置情報と身体活動の権限があれば開始する`() {
        grantRecordingPermissions()
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertTrue(manager.startService())

        assertTrue(manager.isServiceEnabled.value)
        assertNull(manager.locationWarning.value)
    }

    // --- 記録の状態（アプリ・ウィジェット・通知で共通） ---

    @Test
    fun `記録をオンにし直した直後は、前回の古い位置で警告せず、初めての位置を待っている状態にする`() {
        grantRecordingPermissions()
        locationEnabled(true)
        locationAdoptedAt(System.currentTimeMillis() - 3 * 24 * 60 * minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertTrue(manager.startService())
        manager.checkLocationStatus()

        assertNull(manager.locationWarning.value)
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, manager.recordingStatus.value.status)
    }

    @Test
    fun `開始を頼んだ直後は、サービスが動き出す前でも要復旧にしない`() {
        grantRecordingPermissions()
        locationEnabled(true)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        manager.startService()

        assertEquals(RecordingStatus.WAITING_FIRST_FIX, manager.currentStatus().status)
        assertTrue(manager.isServiceInstanceRunning())
    }

    @Test
    fun `最近の位置があってもサービスが動いていなければ起動時に復旧する`() {
        grantRecordingPermissions()
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertTrue(manager.checkServiceRunning())
        assertFalse(manager.isServiceInstanceRunning())
        manager.onAppStart()

        assertTrue(manager.isServiceInstanceRunning())
        assertNull(manager.locationWarning.value)
    }

    @Test
    fun `記録がオフなら起動時にサービスを復旧しない`() {
        grantRecordingPermissions()
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        manager.onAppStart()

        assertFalse(manager.isServiceEnabled.value)
        assertFalse(manager.isServiceInstanceRunning())
    }

    @Test
    fun `起動時の復旧ではサービスを停止しない`() {
        grantRecordingPermissions()
        recordingEnabled()
        var stopRequested = false
        val observingContext = object : ContextWrapper(context) {
            override fun stopService(service: Intent): Boolean {
                stopRequested = true
                return super.stopService(service)
            }
        }
        val manager = ServiceStateManager(observingContext, trackerStateStore, clock)

        manager.onAppStart()

        assertFalse(stopRequested)
        assertTrue(manager.isServiceInstanceRunning())
    }

    @Test
    fun `警告のバナーを後で閉じても、問題が続いていれば状態は変わらない`() {
        grantRecordingPermissions()
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - 20 * minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        manager.checkServiceRunning()
        manager.checkLocationStatus()
        assertEquals(RecordingStatus.NEEDS_RECOVERY, manager.recordingStatus.value.status)
        assertTrue(manager.locationWarning.value != null)

        manager.clearLocationWarning()
        assertNull(manager.locationWarning.value)
        assertEquals(RecordingStatus.NEEDS_RECOVERY, manager.recordingStatus.value.status)
    }

    @Test
    fun `サービスを開始し直した直後は、前回の古い位置で警告のバナーを出さない`() {
        grantRecordingPermissions()
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - 15 * minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        manager.tryRecoverService()
        manager.checkLocationStatus()

        assertNull(manager.locationWarning.value)
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, manager.recordingStatus.value.status)
    }

    @Test
    fun `オンなのにサービスが動いておらず位置も届いていなければ要復旧`() {
        grantRecordingPermissions()
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - 20 * minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertEquals(RecordingStatus.NEEDS_RECOVERY, manager.currentStatus().status)
    }

    @Test
    fun `オンのまま権限が取り消されたら、警告がなくても権限がない状態にする`() {
        locationEnabled(true)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertEquals(RecordingStatus.NO_PERMISSION, manager.currentStatus().status)
    }

    @Test
    fun `端末の位置情報がオフなら、位置情報オフの状態にする`() {
        grantRecordingPermissions()
        locationEnabled(false)
        recordingEnabled()
        locationAdoptedAt(System.currentTimeMillis() - minute)
        val manager = ServiceStateManager(context, trackerStateStore, clock)

        assertEquals(RecordingStatus.LOCATION_OFF, manager.currentStatus().status)
    }

    @Test
    fun `止めれば、ほかの問題があっても停止中`() {
        grantRecordingPermissions()
        locationEnabled(false)
        val manager = ServiceStateManager(context, trackerStateStore, clock)
        manager.startService()

        manager.stopService()

        assertEquals(RecordingStatus.STOPPED, manager.recordingStatus.value.status)
    }
}
