package com.harugon.trode.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.R
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.navigation.AdaptiveAppScaffold
import com.harugon.trode.ui.navigation.Screen
import com.harugon.trode.ui.screens.DaySummaryCard
import com.harugon.trode.ui.screens.ModernDateSelector
import com.harugon.trode.ui.screens.SummaryCard
import com.harugon.trode.ui.screens.TimelineList
import com.harugon.trode.ui.theme.TrodeTheme
import com.harugon.trode.widget.RouteSketchRenderer
import com.harugon.trode.widget.RouteSketches
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Calendar

/**
 * 画面の見た目を画像に書き出す（架空の1日。値の確かめはほかのテストで行う）
 *
 * 画像は app/build/reports/screens/ に出る。ほかの単体テストとは別に、環境変数を付けて動かす（付けなければ飛ばす）。
 *
 *   TRODE_SCREENS=1 ./gradlew :app:testDebugUnitTest --tests '*ScreenImagesTest' --rerun
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenImagesTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun onlyWhenAsked() = assumeTrue(System.getenv("TRODE_SCREENS") == "1")

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance().apply {
        set(2026, Calendar.DECEMBER, 26, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun visit(start: Long, end: Long, name: String, id: Long, label: String? = null, kind: PlaceKind? = null, category: String? = null) =
        TimelineItem(
            kind = TimelineItem.Kind.VISIT, startTime = start, endTime = end, placeId = id, placeName = name, isPlaceNamed = true,
            placeLabel = label, placeKind = kind, placeCategory = category
        )

    private fun trip(start: Long, end: Long, mode: MovementMode, meters: Double, speed: Double, kind: VehicleKind? = null, via: String? = null) =
        TimelineItem(
            kind = TimelineItem.Kind.TRIP, startTime = start, endTime = end, mode = mode, distanceMeters = meters,
            averageSpeedKmh = speed, vehicleKind = kind, routeVia = via
        )

    private val day = listOf(
        visit(at(10, 58), at(12, 10), "喫茶ノラ", 3, "カフェ", PlaceKind.FOOD).copy(isOngoing = true),
        trip(at(10, 40), at(10, 58), MovementMode.BICYCLE, 3_900.0, 13.0),
        visit(at(9, 21), at(10, 40), "あさひ市場", 2, "買い物", PlaceKind.SHOPPING),
        trip(at(9, 12), at(9, 21), MovementMode.WALKING, 600.0, 4.0),
        trip(at(8, 58), at(9, 12), MovementMode.VEHICLE, 6_300.0, 27.0, VehicleKind.TRAIN, "しおさい線 経由"),
        trip(at(8, 42), at(8, 55), MovementMode.WALKING, 900.0, 4.0),
        visit(at(7, 30), at(8, 42), "自宅", 1, category = "HOME")
    )

    private val summary = DaySummary(
        visitCount = 3, tripCount = 4, distanceMeters = 11_700.0, movingMs = 54 * 60_000L, placeCount = 3,
        byMode = mapOf(
            MovementMode.WALKING to ModeTotal(22 * 60_000L, 1_500.0),
            MovementMode.BICYCLE to ModeTotal(18 * 60_000L, 3_900.0),
            MovementMode.VEHICLE to ModeTotal(14 * 60_000L, 6_300.0)
        )
    )

    @Composable
    private fun Home(items: List<TimelineItem>) {
        AdaptiveAppScaffold(
            showNavigation = true,
            items = listOf(Screen.Timeline, Screen.Places, Screen.Stats, Screen.Settings),
            isSelected = { it == Screen.Timeline },
            onSelect = {}
        ) { modifier ->
            Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                ModernDateSelector(
                    selectedDate = LocalDate.of(2026, 12, 26), isToday = true, onPreviousDay = {}, onNextDay = {}, onOpenDatePicker = {},
                    onToday = {}, showMoreMenu = false, onMoreMenuToggle = {}, onReplay = {}, onDayNote = {}
                )
                TimelineList(items = items, header = {
                    item { DaySummaryCard(summary = summary, compact = false, items = items) }
                })
            }
        }
    }

    private fun save(name: String, bitmap: Bitmap) {
        val file = File("build/reports/screens/$name.png")
        file.parentFile?.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 0)
    }

    private fun shoot(name: String, dark: Boolean, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { TrodeTheme(darkTheme = dark, content = content) }
        compose.mainClock.advanceTimeBy(400)
        save(name, compose.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun `タイムライン（ライト）`() = shoot("timeline-light", dark = false) { Home(day) }

    @Test
    fun `タイムライン（ダーク）`() = shoot("timeline-dark", dark = true) { Home(day) }

    @Test
    fun `移動手段ごとの跡`() = shoot("tracks", dark = false) {
        Home(
            listOf(
                trip(at(12, 0), at(12, 30), MovementMode.RUNNING, 5_000.0, 10.0),
                trip(at(11, 0), at(11, 30), MovementMode.VEHICLE, 12_000.0, 24.0, VehicleKind.ROAD_VEHICLE, "国道 経由"),
                trip(at(10, 0), at(10, 30), MovementMode.VEHICLE, 9_000.0, 18.0),
                TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(9, 0), endTime = at(10, 0)),
                visit(at(8, 0), at(9, 0), "見本オフィス", 5, category = "WORK")
            )
        )
    }

    @Test
    fun `統計の合計`() = shoot("stats", dark = false) {
        Column(Modifier.background(MaterialTheme.colorScheme.background)) { SummaryCard(summary, footnote = "記録した日 7日・1日平均 11.7km") }
    }

    @Test
    fun `経路のウィジェットの図`() {
        listOf(false to "widget-route-light", true to "widget-route-dark").forEach { (night, name) ->
            save(name, RouteSketchRenderer.render(RouteSketches.sample(), 320f, 170f, 3f, night))
        }
    }

    @Test
    fun `アイコン`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val bitmap = createBitmap(432, 432)
        val canvas = android.graphics.Canvas(bitmap)
        listOf(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground).forEach { id ->
            ContextCompat.getDrawable(context, id)!!.apply { setBounds(0, 0, 432, 432) }.draw(canvas)
        }
        save("icon", bitmap)
    }
}
