package com.harugon.trode.ui.replay

import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.replay.ReplayTestData.day
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 1日のリプレイの状態（見せ方・追尾・自動ズーム・再生の区切り）
 */
class DayReplayStateTest {

    private val replay = DayReplay.of(day, ReplaySpeed.X300)!!
    private val date = LocalDate.of(2026, 12, 1)

    @Test
    fun `始めるたびに再生の区切りを増やし、追尾と自動ズームを戻す`() {
        val state = DayReplayState(ReplayViewMode.FOLLOW_2D, initialAutoZoom = true)
        state.start(replay, date)
        val firstSession = state.sessionId
        state.onUserPan()
        state.onUserZoom()
        assertFalse(state.following)
        assertFalse(state.zoomsAutomatically)
        state.stop()
        state.start(replay, date)
        assertEquals(firstSession + 1, state.sessionId)
        assertTrue(state.following)
        assertTrue(state.zoomsAutomatically)
        assertEquals(ReplayViewMode.FOLLOW_2D, state.viewMode)
        assertEquals(date, state.sessionDate)
    }

    @Test
    fun `見せ方の切り替えと追尾に戻るは、カメラを向け直す`() {
        val state = DayReplayState()
        state.start(replay, date)
        state.onUserPan()
        val before = state.cameraRequest
        state.selectMode(ReplayViewMode.OVERVIEW)
        assertTrue(state.following)
        assertEquals(before + 1, state.cameraRequest)
        state.onUserPan()
        state.onUserZoom()
        state.returnToFollow()
        assertTrue(state.following)
        assertFalse(state.manualZoom)
        assertEquals(before + 2, state.cameraRequest)
    }

    @Test
    fun `自動ズームをオンにすると指で変えた縮尺もやめる`() {
        val state = DayReplayState(initialAutoZoom = false)
        state.start(replay, date)
        state.onUserZoom()
        state.updateAutoZoom(true)
        assertTrue(state.zoomsAutomatically)
        state.updateAutoZoom(false)
        assertFalse(state.zoomsAutomatically)
    }

    @Test
    fun `リプレイしていないときの指の操作は覚えない`() {
        val state = DayReplayState()
        state.onUserPan()
        state.onUserZoom()
        assertTrue(state.following)
        assertFalse(state.manualZoom)
        assertNull(state.cameraInput(replay))
    }

    @Test
    fun `最後まで再生していたら、最初から追尾し直す`() {
        val state = DayReplayState()
        state.start(replay, date)
        state.time = replay.endTime
        state.playing = false
        state.onUserPan()
        assertTrue(state.isEnded(replay))
        assertTrue(state.cameraInput(replay)!!.ended)
        state.toggle(replay)
        assertEquals(replay.startTime, state.time)
        assertTrue(state.playing)
        assertTrue(state.following)
        assertFalse(state.isEnded(replay))
    }

    @Test
    fun `最後まで再生してから最初から再生すると、指で変えた縮尺をやめて自動の縮尺に戻す`() {
        val state = DayReplayState(ReplayViewMode.NAVIGATION, initialAutoZoom = true)
        state.start(replay, date)
        state.time = replay.endTime
        state.playing = false
        state.onUserZoom()
        assertFalse(state.zoomsAutomatically)
        state.toggle(replay)
        assertTrue(state.zoomsAutomatically)
    }

    @Test
    fun `一時停止からの再開と、設定で自動ズームを切ったときは、その縮尺のまま`() {
        val paused = DayReplayState(ReplayViewMode.NAVIGATION, initialAutoZoom = true)
        paused.start(replay, date)
        paused.time = replay.startTime + 1
        paused.playing = false
        paused.onUserZoom()
        paused.toggle(replay)
        assertFalse("一時停止から再開しても、指で変えた縮尺のまま", paused.zoomsAutomatically)

        val off = DayReplayState(ReplayViewMode.NAVIGATION, initialAutoZoom = false)
        off.start(replay, date)
        off.time = replay.endTime
        off.playing = false
        off.toggle(replay)
        assertFalse("設定で切った自動ズームは戻さない", off.zoomsAutomatically)
    }

    @Test
    fun `やめると日と時刻を忘れる`() {
        val state = DayReplayState()
        state.start(replay, date)
        state.stop()
        assertFalse(state.active)
        assertNull(state.time)
        assertNull(state.sessionDate)
    }

    @Test
    fun `アニメーションを止めていることを、カメラに伝える`() {
        val state = DayReplayState(ReplayViewMode.CINEMATIC)
        state.start(replay, date)
        assertFalse(state.cameraInput(replay)!!.reduceMotion)
        state.reduceMotion = true
        assertTrue(state.cameraInput(replay)!!.reduceMotion)
        assertEquals(ReplayViewMode.CINEMATIC, state.cameraInput(replay)!!.viewMode)
    }

    @Test
    fun `ナビの速さと、ほかの見せ方の速さは別々に覚える`() {
        val state = DayReplayState(initialSpeed = ReplaySpeed.X60, initialNavigationSpeed = ReplaySpeed.X10)
        assertEquals(ReplaySpeed.X10, state.speed)
        state.speed = ReplaySpeed.X1
        state.selectMode(ReplayViewMode.CINEMATIC)
        assertEquals(ReplaySpeed.X60, state.speed)
        assertEquals(ReplaySpeed.CHOICES, state.speedChoices)
        state.speed = ReplaySpeed.X300
        state.selectMode(ReplayViewMode.NAVIGATION)
        assertEquals(ReplaySpeed.X1, state.speed)
    }
}
