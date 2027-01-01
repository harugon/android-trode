package com.harugon.trode.widget

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.service.RecordingInputs
import com.harugon.trode.service.RecordingSnapshot
import com.harugon.trode.service.RecordingStatus
import com.harugon.trode.service.RecordingStatusPolicy
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.ui.navigation.AppDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WidgetContentsTest {

    private val minute = 60_000L
    private val zone = ZoneId.of("Asia/Tokyo")

    /** 2026-10-24 9:00（日本時間）からの経過 */
    private val base = LocalDate.of(2026, 10, 24).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    private fun at(minutes: Long) = base + minutes * minute

    private val cafe = PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = "カフェ", createdAt = 0, updatedAt = 0)

    /** 記録の状態（アプリ・通知と同じ判定） */
    private fun snapshot(recording: Boolean, lastFixAt: Long, now: Long, enabledAt: Long = 0L): RecordingSnapshot =
        RecordingStatusPolicy.evaluate(
            RecordingInputs(
                enabled = recording,
                permissionsGranted = true,
                locationEnabled = true,
                serviceRunning = true,
                lastFixAt = lastFixAt,
                enabledAt = enabledAt
            ),
            now
        )

    private fun content(entries: List<TimelineEntry>, recording: Boolean, lastFixAt: Long, now: Long, enabledAt: Long = 0L) =
        WidgetContents.of(entries, snapshot(recording, lastFixAt, now, enabledAt), now = now, zone = zone)

    private val walkThenCafe = listOf(
        TimelineEntry(TripSegment(at(0), at(30), MovementMode.WALKING, emptyList(), 2500.0, 1.0, 1.0)),
        TimelineEntry(VisitSegment(at(30), at(90), 35.0, 139.0, 30.0, emptyList(), isOngoing = true), cafe)
    )

    @Test
    fun `滞在中なら場所の名前と今日の要約を出す`() {
        val content = content(walkThenCafe, recording = true, lastFixAt = at(89), now = at(90))

        assertEquals(RecordingStatus.RECORDING, content.status)
        assertEquals("記録中", content.statusText)
        assertFalse(content.warning)
        assertNull(content.statusDetail)
        assertEquals(WidgetActivity.STAY, content.activity)
        assertEquals("カフェに滞在中", content.headline)
        assertEquals("2.5km", content.distance)
        assertEquals("1か所", content.places)
        assertEquals("今日: 移動 2.5km ・ 1か所", content.today)
        assertEquals("最終測位 10:29", content.lastFix)
    }

    @Test
    fun `移動中なら移動手段を出す`() {
        val entries = listOf(TimelineEntry(TripSegment(at(0), at(20), MovementMode.BICYCLE, emptyList(), 4000.0, 4.0, 5.0, isOngoing = true)))
        val content = content(entries, recording = true, lastFixAt = at(20), now = at(20))
        assertEquals(WidgetActivity.MOVE, content.activity)
        assertEquals(MovementMode.BICYCLE, content.mode)
        assertTrue(content.headline.endsWith("で移動中"))
    }

    @Test
    fun `位置が30分を超えて届いていなければ警告し、今そこにいるとは言わない`() {
        val content = content(walkThenCafe, recording = true, lastFixAt = at(30), now = at(90))
        assertEquals(RecordingStatus.LOCATION_STALE, content.status)
        assertTrue(content.warning)
        assertEquals("測位が古い", content.statusText)
        assertEquals("60分 届いていません", content.statusDetail)
        // 最後の滞在が続いている扱いでも、断定しない
        assertEquals("最後に確認: カフェ", content.headline)
        assertEquals("最終測位 9:30", content.lastFix)
    }

    @Test
    fun `位置が10分を超えて届いていなければ注意にとどめ、今そこにいるとは言わない`() {
        val content = content(walkThenCafe, recording = true, lastFixAt = at(75), now = at(90))
        assertEquals(RecordingStatus.LOCATION_DELAYED, content.status)
        assertEquals(RecordingStatus.Tone.CAUTION, content.tone)
        assertFalse(content.warning)
        assertEquals("測位の遅れ", content.statusText)
        assertEquals("15分 届いていません", content.statusDetail)
        assertEquals("最後に確認: カフェ", content.headline)
    }

    @Test
    fun `長く届いていなければ時間で出す`() {
        val content = content(emptyList(), recording = true, lastFixAt = at(0), now = at(5 * 60))
        assertEquals("5時間 届いていません", content.statusDetail)
    }

    @Test
    fun `記録が有効でも位置が一度も届いていなければ未取得として区別する`() {
        val content = content(emptyList(), recording = true, lastFixAt = 0L, now = at(0))
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, content.status)
        assertEquals(RecordingStatus.Tone.CAUTION, content.tone)
        assertEquals("測位待ち", content.statusText)
        assertEquals("現在地を取得しています", content.headline)
        assertNull(content.lastFix)
    }

    @Test
    fun `記録をオンにし直した直後は、前回の古い位置で古いと言わない`() {
        val content = content(walkThenCafe, recording = true, lastFixAt = at(-24 * 60), now = at(90), enabledAt = at(89))
        assertEquals(RecordingStatus.WAITING_FIRST_FIX, content.status)
        assertEquals("最後に確認: カフェ", content.headline)
        assertEquals("最終測位 10/23 9:00", content.lastFix)
    }

    @Test
    fun `記録を止めていれば停止中と出し、アプリと同じく警告の色にはしない。最後の場所も断定しない`() {
        val content = content(walkThenCafe, recording = false, lastFixAt = at(89), now = at(90))
        assertEquals(RecordingStatus.STOPPED, content.status)
        assertEquals(RecordingStatus.Tone.NEUTRAL, content.tone)
        assertFalse(content.warning)
        assertEquals("停止中", content.statusText)
        assertEquals("最後に確認: カフェ", content.headline)
    }

    @Test
    fun `アプリと同じ判定の状態と文言をそのまま出す（要復旧・権限・位置情報オフ）`() {
        val base = RecordingInputs(
            enabled = true, permissionsGranted = true, locationEnabled = true, serviceRunning = true, lastFixAt = at(89)
        )
        listOf(
            base.copy(serviceRunning = false) to RecordingStatus.NEEDS_RECOVERY,
            base.copy(permissionsGranted = false) to RecordingStatus.NO_PERMISSION,
            base.copy(locationEnabled = false) to RecordingStatus.LOCATION_OFF
        ).forEach { (inputs, expected) ->
            val content = WidgetContents.of(walkThenCafe, RecordingStatusPolicy.evaluate(inputs, at(90)), now = at(90), zone = zone)
            assertEquals(expected, content.status)
            assertEquals(expected.shortLabel, content.statusText)
            assertTrue(content.warning)
            // 最近まで位置が届いていても、記録できていない状態では今そこにいると言わない
            assertEquals("最後に確認: カフェ", content.headline)
        }
    }

    @Test
    fun `前の日の最終測位は日付も付ける`() {
        val content = content(emptyList(), recording = false, lastFixAt = at(-24 * 60), now = at(0))
        assertEquals("最終測位 10/23 9:00", content.lastFix)
    }

    @Test
    fun `プレビューは架空の固定の内容で、状態は記録中`() {
        val sample = WidgetContents.sample()
        assertEquals(RecordingStatus.RECORDING, sample.status)
        assertEquals("カフェに滞在中", sample.headline)
        assertEquals("今日: 移動 2.5km ・ 3か所", sample.today)
    }

    @Test
    fun `場所の名前を出さない設定では、滞在中とだけ出す`() {
        val fresh = WidgetContents.of(walkThenCafe, snapshot(true, at(89), at(90)), now = at(90), zone = zone, showPlaceNames = false)
        assertEquals("滞在中", fresh.headline)
        val old = WidgetContents.of(walkThenCafe, snapshot(true, at(30), at(90)), now = at(90), zone = zone, showPlaceNames = false)
        assertEquals("最後に確認: 滞在", old.headline)
        assertFalse(old.headline.contains("カフェ"))
    }

    @Test
    fun `タップで、直す操作が要るときは記録の設定、それ以外はタイムラインを開く`() {
        assertEquals(AppDestination.TIMELINE, content(walkThenCafe, recording = true, lastFixAt = at(89), now = at(90)).destination)
        assertEquals(AppDestination.TIMELINE, content(walkThenCafe, recording = false, lastFixAt = at(89), now = at(90)).destination)
        assertEquals(AppDestination.TIMELINE, content(walkThenCafe, recording = true, lastFixAt = at(75), now = at(90)).destination)
        assertEquals(
            AppDestination.RECORDING_SETTINGS,
            content(walkThenCafe, recording = true, lastFixAt = at(30), now = at(90)).destination
        )
        RecordingStatus.entries.filter { it.tone == RecordingStatus.Tone.ERROR }.forEach {
            assertEquals(AppDestination.RECORDING_SETTINGS, WidgetContent.destinationOf(it))
        }
    }

    @Test
    fun `1行しか出せないときは、問題があれば状態、なければ今いる場所を出す`() {
        assertEquals("カフェに滞在中", content(walkThenCafe, recording = true, lastFixAt = at(89), now = at(90)).singleLine)
        assertEquals("測位が古い", content(walkThenCafe, recording = true, lastFixAt = at(30), now = at(90)).singleLine)
    }

    @Test
    fun `アプリのロックを使うときは、場所・移動・今日の要約を隠し、記録の状態だけを出す`() {
        val hidden = content(walkThenCafe, recording = true, lastFixAt = at(89), now = at(90)).conceal()
        assertEquals("記録中", hidden.statusText)
        assertEquals("記録中", hidden.singleLine)
        assertEquals("アプリを開いて確認", hidden.headline)
        assertEquals(WidgetActivity.NONE, hidden.activity)
        assertEquals("", hidden.distance + hidden.places)
        // 直す操作が要ることは、隠さずに知らせる
        val problem = content(walkThenCafe, recording = true, lastFixAt = at(30), now = at(90))
        assertEquals(problem.statusDetail, problem.conceal().statusDetail)
        assertEquals(problem.destination, problem.conceal().destination)
    }

    @Test
    fun `隠しているときは、どの大きさでも今日の要約の場所を空けない`() {
        for (width in listOf(WidgetLayouts.COMPACT_WIDTH, WidgetLayouts.WIDE_WIDTH)) {
            for (height in listOf(WidgetLayouts.COMPACT_HEIGHT, WidgetLayouts.DETAILED_HEIGHT, WidgetLayouts.DETAILED_TALL_HEIGHT)) {
                assertFalse(WidgetLayouts.plan(width, height, 1f, hasDetail = true, hasStats = false).showStats)
            }
        }
    }
}
