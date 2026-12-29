package com.harugon.trode.screenshots

import android.content.Intent
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.harugon.trode.MainActivity
import com.harugon.trode.MainApplication
import com.harugon.trode.demo.DemoTrips
import com.harugon.trode.ui.replay.ReplayViewMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import java.io.File
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Google Play の掲載に使う画面を撮る（docs/store.md の「スクリーンショット」）
 *
 * 記録は [DemoTrips]、時計は 2026年12月29日で固定しているので、何度撮っても同じ日・同じ時刻・同じ位置になる。
 * 見出しと端末の枠は tools/store-screenshots で付ける。
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenshots {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val maps = Maps(instrumentation)
    private val screen = Screen(
        instrumentation.uiAutomation,
        File(requireNotNull(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")) { "画像の保存先がありません" }),
        maps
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
        screen.custom("マップ優先にする")
        screen.capture("2_route")
    }

    @Test
    fun replay() = replay(ReplayViewMode.NAVIGATION, at = NAVIGATION_AT, name = "3_replay")

    @Test
    fun cinema() = replay(ReplayViewMode.CINEMATIC, at = CINEMA_AT, name = "4_cinema")

    @Test
    fun municipalities() {
        // 塗り分けは確定した日の滞在から作るので、先にその日まで開いておく
        back(days = ChronoUnit.DAYS.between(DemoTrips.MIKAWA_DAY, DemoTrips.NOW.toLocalDate()).toInt())
        screen.waitFor("豊橋駅")
        screen.click("場所")
        screen.click("市区町村")
        screen.waitFor("全国を見る")
        screen.capture("5_municipalities")
    }

    /** 今日から [days] 日前のタイムラインを出す */
    private fun back(days: Int) {
        repeat(days) { i ->
            screen.click("前日")
            screen.waitFor(DemoTrips.NOW.toLocalDate().minusDays(i + 1L).format(DATE))
        }
    }

    private fun replay(mode: ReplayViewMode, at: Float, name: String) {
        back(days = 3)
        screen.click("この日を再生")
        screen.click("一時停止")
        screen.click("見せ方")
        screen.click("${mode.label}：${mode.description}")
        // 一時停止した所から近いとカメラの向きが前のまま残り、撮るたびに変わる。遠くから飛べば、その位置の向きになる
        screen.slide("再生の位置", FAR_AWAY)
        maps.awaitCamera()
        screen.slide("再生の位置", at)
        screen.capture(name)
    }

    private fun seed(app: MainApplication) = runBlocking {
        val records = DemoTrips.build()
        val database = app.database
        if (database.placeDao().observePlaces().first().isNotEmpty()) return@runBlocking
        // 途中まで入ったところで、アプリがタイムラインを作り始めないよう、まとめて入れる
        database.withTransaction {
            records.places.forEach { database.placeDao().insertPlace(it) }
            database.confirmationDao().insertAll(records.stays)
            database.locationDao().insertAll(records.locations)
            database.activityDao().insertAll(records.activities)
            records.routes.forEach { database.tripRouteDao().insert(it) }
        }
    }

    private companion object {
        /** ナビを撮る位置（1日の再生の中での割合。道が大きく曲がり、まわりに街がある） */
        const val NAVIGATION_AT = 0.022f

        /** どちらの位置からも遠いところ */
        const val FAR_AWAY = 0.9f

        /** シネマを撮る位置（大山崎ジャンクションのまわり） */
        const val CINEMA_AT = 0.555f

        /** 日付の見出しの読み上げと同じ書き方 */
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)
    }
}
