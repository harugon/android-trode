package com.harugon.trode.lock

import android.app.KeyguardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.time.FakeClock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
class AppLockTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 14, 12, 0))
    private val minute = 60_000L

    @Before
    fun secureDevice() = secure(true)

    private fun secure(secure: Boolean) =
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(secure)

    private fun away(lock: AppLock, ms: Long) {
        lock.onLeave()
        clock.advance(ms)
        lock.onEnter()
    }

    @Test
    fun `初めはオフで、どれだけ離れてもロックしない`() {
        val lock = AppLock(context, clock)
        lock.onEnter()
        away(lock, 60 * minute)
        assertFalse(lock.enabled.value)
        assertFalse(lock.locked.value)
    }

    @Test
    fun `オンにした直後は開いたまま。5分たつ前に戻ればそのまま、過ぎたらロックする`() {
        val lock = AppLock(context, clock)
        lock.onEnter()
        lock.setEnabled(true)
        assertFalse(lock.locked.value)
        away(lock, 5 * minute - 1)
        assertFalse(lock.locked.value)
        away(lock, 5 * minute)
        assertTrue(lock.locked.value)
        lock.unlock()
        assertFalse(lock.locked.value)
    }

    @Test
    fun `ロック中に離れてすぐ戻っても、ロックは外れない`() {
        val lock = AppLock(context, clock).apply { setEnabled(true) }
        away(lock, 5 * minute)
        away(lock, 1000)
        assertTrue(lock.locked.value)
    }

    @Test
    fun `アプリが終了した後に開いたら、時間にかかわらずロックから始める`() {
        AppLock(context, clock).setEnabled(true)
        val restarted = AppLock(context, clock)
        restarted.onEnter()
        assertTrue(restarted.locked.value)
    }

    @Test
    fun `端末の画面ロックをなくしたら確かめようがないので、閉め出さない`() {
        AppLock(context, clock).setEnabled(true)
        secure(false)
        val lock = AppLock(context, clock)
        lock.onEnter()
        assertFalse(lock.locked.value)
        // 画面ロックを設定し直したら、また効く
        secure(true)
        away(lock, 5 * minute)
        assertTrue(lock.locked.value)
    }
}
