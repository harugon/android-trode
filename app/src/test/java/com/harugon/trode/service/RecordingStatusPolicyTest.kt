package com.harugon.trode.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 記録の状態の判定（アプリ・ウィジェット・通知で共通）の仕様
 */
class RecordingStatusPolicyTest {

    private val minute = 60_000L
    private val now = 1_800_000_000_000L

    /** 問題のない、記録中の入力（ここから1つずつ変えて確かめる） */
    private fun healthy(
        lastFixAt: Long = now - minute,
        enabledAt: Long = now - 60 * minute
    ) = RecordingInputs(
        enabled = true,
        permissionsGranted = true,
        locationEnabled = true,
        serviceRunning = true,
        startFailed = false,
        lastFixAt = lastFixAt,
        enabledAt = enabledAt
    )

    private fun status(inputs: RecordingInputs) = RecordingStatusPolicy.evaluate(inputs, now).status

    @Test
    fun `位置が新しく届いていれば記録中`() {
        val snapshot = RecordingStatusPolicy.evaluate(healthy(), now)
        assertEquals(RecordingStatus.RECORDING, snapshot.status)
        assertEquals(minute, snapshot.silentForMs)
        assertFalse(snapshot.status.isProblem)
        assertTrue(snapshot.status.locationIsCurrent)
    }

    @Test
    fun `止めているときは、ほかの問題があっても停止中で、問題として扱わない`() {
        val inputs = healthy().copy(enabled = false, permissionsGranted = false, serviceRunning = false, lastFixAt = now - 600 * minute)
        assertEquals(RecordingStatus.STOPPED, status(inputs))
        assertFalse(RecordingStatus.STOPPED.isProblem)
    }

    // --- 位置の新しさ（10分で注意・30分で警告） ---

    @Test
    fun `10分までは記録中、10分を超えたら注意、30分を超えたら警告`() {
        assertEquals(RecordingStatus.RECORDING, status(healthy(lastFixAt = now - 10 * minute)))
        assertEquals(RecordingStatus.LOCATION_DELAYED, status(healthy(lastFixAt = now - 10 * minute - 1)))
        assertEquals(RecordingStatus.LOCATION_DELAYED, status(healthy(lastFixAt = now - 30 * minute)))
        assertEquals(RecordingStatus.LOCATION_STALE, status(healthy(lastFixAt = now - 30 * minute - 1)))
    }

    @Test
    fun `遅れは注意、古いは警告として、強さを分ける`() {
        assertEquals(RecordingStatus.Tone.CAUTION, RecordingStatus.LOCATION_DELAYED.tone)
        assertEquals(RecordingStatus.Tone.ERROR, RecordingStatus.LOCATION_STALE.tone)
        assertTrue(RecordingStatus.LOCATION_DELAYED.isProblem)
    }

    @Test
    fun `位置が遅れている・古いときは、今いる場所と断定しない`() {
        assertFalse(RecordingStatus.LOCATION_DELAYED.locationIsCurrent)
        assertFalse(RecordingStatus.LOCATION_STALE.locationIsCurrent)
        assertFalse(RecordingStatus.STOPPED.locationIsCurrent)
        assertFalse(RecordingStatus.NEEDS_RECOVERY.locationIsCurrent)
        assertEquals(listOf(RecordingStatus.RECORDING), RecordingStatus.entries.filter { it.locationIsCurrent })
    }

    @Test
    fun `端末の時計が戻されて最後の位置が未来になっても、警告しない`() {
        val snapshot = RecordingStatusPolicy.evaluate(healthy(lastFixAt = now + 5 * minute), now)
        assertEquals(RecordingStatus.RECORDING, snapshot.status)
        assertEquals(0L, snapshot.silentForMs)
    }

    // --- 初めての位置を待っている ---

    @Test
    fun `記録をオンにし直した直後は、前回の古い位置で古いと言わず、初めての位置を待っていると言う`() {
        val inputs = healthy(lastFixAt = now - 3 * 24 * 60 * minute, enabledAt = now - minute)
        val snapshot = RecordingStatusPolicy.evaluate(inputs, now)
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, snapshot.status)
        assertEquals(minute, snapshot.silentForMs)
        // 最後の位置の時刻は、そのまま表示に使える
        assertEquals(now - 3 * 24 * 60 * minute, snapshot.lastFixAt)
    }

    @Test
    fun `オンにしてから位置が届かないまま10分・30分たったら、遅れ・古いにする`() {
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, status(healthy(lastFixAt = 0L, enabledAt = now - 10 * minute)))
        assertEquals(RecordingStatus.LOCATION_DELAYED, status(healthy(lastFixAt = 0L, enabledAt = now - 11 * minute)))
        assertEquals(RecordingStatus.LOCATION_STALE, status(healthy(lastFixAt = 0L, enabledAt = now - 31 * minute)))
    }

    @Test
    fun `サービスが開始し直した直後（端末の起動・自動の復旧）も、前回の古い位置で古いと言わない`() {
        val inputs = healthy(lastFixAt = now - 8 * 60 * minute, enabledAt = now - 10 * 24 * 60 * minute)
            .copy(serviceStartedAt = now - 2 * minute)
        val snapshot = RecordingStatusPolicy.evaluate(inputs, now)
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, snapshot.status)
        assertEquals(2 * minute, snapshot.silentForMs)

        // 開始し直してからも届かなければ、開始した時刻から数えて遅れ・古いにする
        assertEquals(
            RecordingStatus.LOCATION_DELAYED,
            status(inputs.copy(serviceStartedAt = now - 15 * minute))
        )
        // 開始し直した後に位置が届けば記録中
        assertEquals(
            RecordingStatus.RECORDING,
            status(inputs.copy(lastFixAt = now - minute))
        )
    }

    @Test
    fun `オンにした時刻が分からないときは、最後の位置だけで判断する`() {
        assertEquals(RecordingStatus.RECORDING, status(healthy(lastFixAt = now - minute, enabledAt = 0L)))
        assertEquals(RecordingStatus.LOCATION_STALE, status(healthy(lastFixAt = now - 60 * minute, enabledAt = 0L)))
        // 一度も位置が届いておらず、いつ始めたかも分からない
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, status(healthy(lastFixAt = 0L, enabledAt = 0L)))
    }

    // --- サービスの停止と、位置が届かないことを区別する ---

    @Test
    fun `サービスが動いていなければ、位置の新しさにかかわらず要復旧`() {
        assertEquals(RecordingStatus.NEEDS_RECOVERY, status(healthy().copy(serviceRunning = false)))
        assertEquals(RecordingStatus.NEEDS_RECOVERY, status(healthy(lastFixAt = now - 60 * minute).copy(serviceRunning = false)))
        assertEquals(RecordingStatus.NEEDS_RECOVERY, status(healthy().copy(startFailed = true)))
    }

    @Test
    fun `サービスが動いていて位置だけが届かないときは、要復旧ではなく遅れ・古い`() {
        assertEquals(RecordingStatus.LOCATION_STALE, status(healthy(lastFixAt = now - 60 * minute)))
    }

    // --- 問題が重なったときの優先順位 ---

    @Test
    fun `権限がないときは、再起動では直らないので、位置情報オフやサービスの停止より先に伝える`() {
        val inputs = healthy(lastFixAt = now - 60 * minute).copy(
            permissionsGranted = false, locationEnabled = false, serviceRunning = false
        )
        assertEquals(RecordingStatus.NO_PERMISSION, status(inputs))
    }

    @Test
    fun `位置情報がオフのときは、サービスの停止や位置の古さより先に伝える`() {
        val inputs = healthy(lastFixAt = now - 60 * minute).copy(locationEnabled = false, serviceRunning = false)
        assertEquals(RecordingStatus.LOCATION_OFF, status(inputs))
    }

    @Test
    fun `サービスの停止は、初めての位置を待っていることより先に伝える`() {
        val inputs = healthy(lastFixAt = 0L, enabledAt = now - minute).copy(serviceRunning = false)
        assertEquals(RecordingStatus.NEEDS_RECOVERY, status(inputs))
    }

    @Test
    fun `直す操作が要る状態はどれも警告`() {
        listOf(
            RecordingStatus.LOCATION_STALE,
            RecordingStatus.NEEDS_RECOVERY,
            RecordingStatus.SAVE_FAILED,
            RecordingStatus.LOCATION_OFF,
            RecordingStatus.NO_PERMISSION
        ).forEach { assertEquals(it.name, RecordingStatus.Tone.ERROR, it.tone) }
        assertEquals(RecordingStatus.Tone.CAUTION, RecordingStatus.WAITING_FIRST_FIX.tone)
    }

    @Test
    fun `位置が届いていても保存できなければ、位置の遅れではなく保存の問題として伝える`() {
        val failing = healthy().copy(saveFailing = true)
        assertEquals(RecordingStatus.SAVE_FAILED, status(failing))
        assertEquals(RecordingStatus.SAVE_FAILED, status(failing.copy(lastFixAt = now - 60 * minute, enabledAt = 0L)))
        assertEquals("端末の空き容量を確かめてください", RecordingStatusTexts.detail(RecordingStatusPolicy.evaluate(failing, now)))
        // 先に直すべきことがあれば、そちらを伝える
        assertEquals(RecordingStatus.LOCATION_OFF, status(failing.copy(locationEnabled = false)))
        assertEquals(RecordingStatus.NEEDS_RECOVERY, status(failing.copy(serviceRunning = false)))
        assertEquals(RecordingStatus.STOPPED, status(failing.copy(enabled = false)))
    }

    // --- 文言 ---

    @Test
    fun `状態ごとに別の文言で伝える（色だけに頼らない）`() {
        val labels = RecordingStatus.entries.map { it.label }
        assertEquals(labels.size, labels.toSet().size)
        val shortLabels = RecordingStatus.entries.map { it.shortLabel }
        assertEquals(shortLabels.size, shortLabels.toSet().size)
    }

    @Test
    fun `補足は、届いていない時間を2時間までは分、それより長ければ時間で出す`() {
        fun detail(silentMinutes: Long) = RecordingStatusTexts.detail(
            RecordingStatusPolicy.evaluate(healthy(lastFixAt = now - silentMinutes * minute, enabledAt = 0L), now)
        )
        assertEquals("15分 届いていません", detail(15))
        assertEquals("119分 届いていません", detail(119))
        assertEquals("5時間 届いていません", detail(5 * 60))
        assertNull(detail(1))
    }
}
