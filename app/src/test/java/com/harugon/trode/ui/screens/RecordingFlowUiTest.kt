package com.harugon.trode.ui.screens

import android.Manifest
import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.onboarding.OnboardingStore
import com.harugon.trode.onboarding.SetupStep
import com.harugon.trode.region.RegionFixture
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.FakeClock
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.ui.OnboardingViewModel
import com.harugon.trode.ui.theme.TrodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.util.ReflectionHelpers
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
class RecordingFlowUiTest {
    @get:Rule val compose = createComposeRule()

    /** 施設名の取得をオフにして、施設データの手順を出さない */
    private val regions = RegionFixture(ApplicationProvider.getApplicationContext(), lookup = false)

    @Test
    fun おおよその位置と身体活動を許可した後も記録せず案内を終えられる() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = OnboardingStore(app)
        val manager = ServiceStateManager(app, TrackerStateStore(app), FakeClock.at(LocalDateTime.of(2026, 1, 1, 12, 0)))
        val vm = OnboardingViewModel(app, store, manager, regions.advisor, regions.packs)
        var finished = false
        compose.setContent { TrodeTheme(false) { OnboardingScreen({ finished = true }, vm) } }
        compose.onNodeWithText("次へ").assertDoesNotExist()
        compose.onNodeWithText("はじめる").performClick()
        // 位置情報の許可を求める前に、閉じているときも取得することを説明する（Google Play の決まり）
        compose.onNodeWithText(RecordingPermissions.LOCATION_DISCLOSURE).assertExists()
        compose.onNodeWithText("許可する").assertExists()
        compose.onNodeWithText("あとで").performClick()
        compose.onNodeWithText("あとで始める").assertExists()
        // 位置は正確・おおよそを同時に求め、バックグラウンドの位置は混ぜない（別の手順で求める）
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACTIVITY_RECOGNITION),
            RecordingPermissions.requestForMissing(app).toList()
        )
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        assertEquals(listOf(Manifest.permission.ACTIVITY_RECOGNITION), RecordingPermissions.requestForMissing(app).toList())
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        assertTrue(RecordingPermissions.requestForMissing(app).isEmpty())
        compose.runOnIdle { vm.refresh() }
        compose.onNodeWithText("記録せずに進む").performClick()
        assertTrue(finished && store.done.value)
        assertFalse(manager.isServiceEnabled.value)
    }

    @Test
    fun タイムラインで権限と開始は別の操作() {
        val granted = mutableStateOf(false)
        var starts = 0
        compose.setContent {
            TrodeTheme(false) {
                PermissionCard(true, granted.value, false, { granted.value = true }, { starts++ })
            }
        }
        compose.onNodeWithText("記録には身体活動の許可が必要です。").assertExists()
        compose.onNodeWithText("権限を確認").performClick()
        assertEquals(0, starts)
        compose.onNodeWithText("記録を始める").performClick()
        assertEquals(1, starts)
    }

    @Test
    fun 案内を飛ばしてもタイムラインで位置の許可を求める前に説明する() {
        val location = mutableStateOf(false)
        compose.setContent { TrodeTheme(false) { PermissionCard(location.value, false, false, {}, {}) } }
        compose.onNodeWithText(RecordingPermissions.LOCATION_DISCLOSURE).assertExists()
        compose.onNodeWithText("権限を確認").assertExists()
        // 位置を許可したあと（身体活動だけが足りないとき）は出さない
        compose.runOnIdle { location.value = true }
        compose.onNodeWithText(RecordingPermissions.LOCATION_DISCLOSURE).assertDoesNotExist()
    }

    @Test
    fun 常に許可を求める前に説明する() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val manager = ServiceStateManager(app, TrackerStateStore(app), FakeClock.at(LocalDateTime.of(2026, 1, 1, 12, 0)))
        val vm = OnboardingViewModel(app, OnboardingStore(app), manager, regions.advisor, regions.packs)
        compose.setContent { TrodeTheme(false) { OnboardingScreen({}, vm) } }
        compose.runOnIdle { vm.goTo(SetupStep.BACKGROUND) }
        compose.onNodeWithText(RecordingPermissions.LOCATION_DISCLOSURE).assertExists()
        compose.onNodeWithText("設定する").assertExists()
    }

    private fun onboarding(app: Application): OnboardingViewModel {
        val manager = ServiceStateManager(app, TrackerStateStore(app), FakeClock.at(LocalDateTime.of(2026, 1, 1, 12, 0)))
        return OnboardingViewModel(app, OnboardingStore(app), manager, regions.advisor, regions.packs)
    }

    @Test
    fun 確認できないGalaxyの設定は開いたあと設定したと答えて進める() {
        ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", "samsung")
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = onboarding(app)
        compose.setContent { TrodeTheme(false) { OnboardingScreen({}, vm) } }
        compose.runOnIdle { vm.goTo(SetupStep.MAKER) }
        compose.onNodeWithText("設定を開く").performClick()
        // 戻ってきても「あとで」だけにならず、答えると先へ進んで済みになる
        compose.onNodeWithText("設定した").performClick()
        compose.runOnIdle {
            assertEquals(SetupStep.START, vm.step.value)
            assertTrue(vm.state.value.isDone(SetupStep.MAKER))
            assertTrue("開き直しても覚えている", onboarding(app).state.value.isDone(SetupStep.MAKER))
        }
        compose.runOnIdle { vm.goTo(SetupStep.MAKER) }
        compose.onNodeWithText("設定した").assertDoesNotExist()
        compose.onNodeWithText("次へ").assertExists()
    }

    @Test
    fun 設定を開いて戻っても確認できないときは次へ進める() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = onboarding(app)
        compose.setContent { TrodeTheme(false) { OnboardingScreen({}, vm) } }
        compose.runOnIdle { vm.goTo(SetupStep.BATTERY) }
        compose.onNodeWithText("あとで").assertExists()
        compose.onNodeWithText("設定する").performClick()
        compose.onNodeWithText("もう一度設定する").assertExists()
        compose.onNodeWithText("次へ").performClick()
        compose.runOnIdle { assertEquals(SetupStep.START, vm.step.value) }
    }

    @Test
    fun 読み込み失敗を再試行でき処理中は連打できない() {
        val refreshing = mutableStateOf(false)
        compose.setContent { TrodeTheme(false) { TimelineLoadFailed(refreshing.value) { refreshing.value = true } } }
        compose.onNodeWithText("もう一度読み込む").performClick()
        compose.onNodeWithText("読み込み中…").assertIsNotEnabled()
    }

    @Test
    fun 記録を始める前に施設データを勧め_待たずに先へ進める() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val regions = RegionFixture(app)
        val manager = ServiceStateManager(app, TrackerStateStore(app), FakeClock.at(LocalDateTime.of(2026, 1, 1, 12, 0)))
        val vm = OnboardingViewModel(app, OnboardingStore(app), manager, regions.advisor, regions.packs)
        compose.setContent { TrodeTheme(false) { OnboardingScreen({}, vm) } }
        compose.waitUntil(10_000) {
            shadowOf(Looper.getMainLooper()).idle()
            vm.region.value != null
        }
        compose.runOnIdle { vm.goTo(SetupStep.BATTERY) }
        compose.onNodeWithText("あとで").performClick()
        compose.onNodeWithText("ダウンロードは 147MB です。", substring = true).assertExists()
        assertTrue("選ぶまで受け取らない", regions.source.requests.isEmpty())
        compose.onNodeWithText("ダウンロード").performClick()
        compose.runOnIdle {
            assertEquals(listOf("jp" to false), regions.source.requests)
            assertEquals(SetupStep.START, vm.step.value)
            assertTrue(vm.state.value.isDone(SetupStep.REGION))
        }
    }
}
