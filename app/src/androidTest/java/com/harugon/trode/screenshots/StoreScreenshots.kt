package com.harugon.trode.screenshots

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harugon.trode.MainActivity
import com.harugon.trode.MainApplication
import com.harugon.trode.demo.DemoTrips
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File

/**
 * Google Play の掲載に使う画面を撮る（docs/store.md の「スクリーンショット」）
 *
 * 記録は [DemoTrips]、時計は 2026年12月29日で固定しているので、何度撮っても同じ日・同じ時刻・同じ位置になる。
 * 見出しと端末の枠は tools/store-screenshots で付ける。
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshots {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val screen = Screen(
        instrumentation.uiAutomation,
        File(requireNotNull(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")) { "画像の保存先がありません" })
    )

    @get:Rule
    val dumpOnFailure = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) = screen.dump(description.methodName)
    }

    @Before
    fun open() {
        val app = instrumentation.targetContext.applicationContext as MainApplication
        seed(app)
        app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        screen.waitFor("前日")
    }

    @Test
    fun timeline() {
        back(days = 2)
        screen.capture("1_timeline")
    }

    @Test
    fun route() {
        back(days = 3)
        screen.custom("地図とタイムラインの境界", "マップ優先にする")
        screen.capture("2_route")
    }

    @Test
    fun replay() = replay("ナビ", at = 0.022f, name = "3_replay")

    @Test
    fun cinema() = replay("シネマ", at = 0.45f, name = "4_cinema")

    @Test
    fun municipalities() {
        screen.click("場所")
        screen.click("市区町村")
        screen.waitFor("全国を見る")
        screen.capture("5_municipalities")
    }

    /** 今日から [days] 日前のタイムラインを出す */
    private fun back(days: Int) {
        repeat(days) { i ->
            screen.click("前日")
            screen.waitFor(DemoTrips.NOW.toLocalDate().minusDays(i + 1L).let { "${it.year}年${it.monthValue}月${it.dayOfMonth}日" })
        }
    }

    private fun replay(mode: String, at: Float, name: String) {
        back(days = 3)
        screen.click("この日を再生")
        screen.click("一時停止")
        screen.click("見せ方")
        screen.click("$mode：")
        screen.slide("再生の位置", at)
        screen.capture(name)
    }

    private fun seed(app: MainApplication) = runBlocking {
        val records = DemoTrips.build()
        val database = app.database
        if (database.placeDao().observePlaces().first().isNotEmpty()) return@runBlocking
        records.places.forEach { database.placeDao().insertPlace(it) }
        database.locationDao().insertAll(records.locations)
        database.activityDao().insertAll(records.activities)
        records.routes.forEach { database.tripRouteDao().insert(it) }
    }
}
