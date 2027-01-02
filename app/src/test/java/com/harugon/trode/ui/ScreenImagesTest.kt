package com.harugon.trode.ui

import com.harugon.trode.ui.screens.settings.AppLockCard
import com.harugon.trode.ui.screens.AppLockCover
import com.harugon.trode.ui.screens.ImportedRecordsNote
import com.harugon.trode.ui.screens.RecordSourceSelector
import com.harugon.trode.timeline.RecordSource
import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.R
import com.harugon.trode.ask.HistoryAnswers
import com.harugon.trode.ask.HistoryQuestionRules
import com.harugon.trode.ask.HistoryRecords
import com.harugon.trode.ask.HistoryTrip
import com.harugon.trode.ask.HistoryVocabulary
import com.harugon.trode.ask.QuestionModelStatus
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.diagnostics.AnswerCheckReport
import com.harugon.trode.diagnostics.AnswerScore
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.JudgementChange
import com.harugon.trode.diagnostics.JudgementVariant
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.diagnostics.SegmentOutline
import com.harugon.trode.i18n.Texts
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.FakeClock
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.DayIndex
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.FsqOsPlaces
import com.harugon.trode.timeline.LocalPlace
import com.harugon.trode.timeline.ModeTotal
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.PlaceHistories
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineEngine
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.VisitEdit
import com.harugon.trode.ui.navigation.AdaptiveAppScaffold
import com.harugon.trode.ui.navigation.Screen
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.screens.AnswerCheckCard
import com.harugon.trode.ui.screens.AskContent
import com.harugon.trode.ui.screens.AskMap
import com.harugon.trode.ui.screens.AssignPlaceScreen
import com.harugon.trode.ui.screens.DayReplayControls
import com.harugon.trode.ui.screens.DaySummaryCard
import com.harugon.trode.ui.screens.EveryVisitDialog
import com.harugon.trode.ui.screens.JoinVisitsScreen
import com.harugon.trode.ui.screens.ModernDateSelector
import com.harugon.trode.ui.screens.PhotoViewer
import com.harugon.trode.ui.screens.PlaceEditScreen
import com.harugon.trode.ui.screens.PlaceMap
import com.harugon.trode.ui.screens.PlaceSummaryCard
import com.harugon.trode.ui.screens.QualityContent
import com.harugon.trode.ui.screens.QualitySelection
import com.harugon.trode.ui.screens.RetimeVisitScreen
import com.harugon.trode.ui.screens.SplitVisitScreen
import com.harugon.trode.ui.screens.SummaryCard
import com.harugon.trode.ui.screens.TimelineItemDetail
import com.harugon.trode.ui.screens.TimelineList
import com.harugon.trode.ui.screens.TripModeDialog
import com.harugon.trode.ui.screens.VerdictActions
import com.harugon.trode.ui.screens.VisitMenuActions
import com.harugon.trode.ui.screens.VisitMenuScreen
import com.harugon.trode.ui.screens.VisitReviewActions
import com.harugon.trode.ui.screens.VisitReviewScreen
import com.harugon.trode.ui.screens.VisitToTripScreen
import com.harugon.trode.ui.screens.settings.AppliedStyleCard
import com.harugon.trode.ui.screens.settings.SettingsScaffold
import com.harugon.trode.ui.screens.settings.SettingsSectionHeader
import com.harugon.trode.ui.screens.settings.mapStyleOptions
import com.harugon.trode.ui.theme.LocalActivityColors
import com.harugon.trode.ui.theme.TrodeTheme
import com.harugon.trode.widget.RouteSketchRenderer
import com.harugon.trode.widget.RouteSketches
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Calendar
import kotlinx.coroutines.awaitCancellation
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * 画面の見た目を画像に書き出す（架空の1日。値の確かめはほかのテストで行う）
 *
 * 画像は app/build/reports/screens/ に出る。ほかの単体テストとは別に、環境変数を付けて動かす（付けなければ飛ばす）。
 *
 *   TRODE_SCREENS=1 ./gradlew :app:testDebugUnitTest --tests '*ScreenImagesTest' --rerun
 *
 * 英語の画面は、TRODE_SCREENS_LANGUAGE=en も付ける。
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "ja-rJP-w400dp-h860dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenImagesTest {

    @get:Rule
    val compose = createComposeRule()

    @Before
    fun onlyWhenAsked() {
        assumeTrue(System.getenv("TRODE_SCREENS") == "1")
        if (english) {
            RuntimeEnvironment.setQualifiers("+en-rUS")
            Texts.install(ApplicationProvider.getApplicationContext())
        }
    }

    @After
    fun resetLanguage() = Texts.reset()

    private val english = System.getenv("TRODE_SCREENS_LANGUAGE") == "en"

    /** README に載せる画面の、架空の場所や路線の名前（英語の画面では英語にする） */
    private fun name(ja: String, en: String) = if (english) en else ja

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
        visit(at(10, 58), at(12, 10), name("喫茶ノラ", "Cafe Nora"), 3, name("カフェ", "Cafe"), PlaceKind.FOOD).copy(isOngoing = true),
        trip(at(10, 40), at(10, 58), MovementMode.BICYCLE, 3_900.0, 13.0),
        visit(at(9, 21), at(10, 40), name("あさひ市場", "Asahi Market"), 2, name("買い物", "Shopping"), PlaceKind.SHOPPING),
        trip(at(9, 12), at(9, 21), MovementMode.WALKING, 600.0, 4.0),
        trip(at(8, 58), at(9, 12), MovementMode.VEHICLE, 6_300.0, 27.0, VehicleKind.TRAIN, name("しおさい線 経由", "via Shiosai Line")),
        trip(at(8, 42), at(8, 55), MovementMode.WALKING, 900.0, 4.0),
        visit(at(7, 30), at(8, 42), name("自宅", "Home"), 1, category = "HOME")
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

    private fun shoot(name: String, dark: Boolean, settleMs: Long = 400, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { TrodeTheme(darkTheme = dark, content = content) }
        compose.mainClock.advanceTimeBy(settleMs)
        save(name, compose.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun `タイムライン（ライト）`() = shoot("timeline-light", dark = false) { Home(day) }

    /** 地図のスタイルの選択画面（見本のタイルは、撮るまでに届かなければ地図の印になる） */
    @Composable
    private fun MapStyles(settings: MapSettings) = SettingsScaffold(title = txt(R.string.map_style), onBack = {}) {
        item { AppliedStyleCard(settings, darkMapEnabled = true, onDarkMapChange = {}, onSetToken = {}) }
        mapStyleOptions(settings, onSelect = {}, onSetToken = {})
    }

    @Test
    @Config(qualifiers = "ja-rJP-w400dp-h3600dp-xhdpi")
    fun `地図のスタイル（日本・ライト）`() = shoot("map-style-japan", dark = false) { MapStyles(MapSettings()) }

    @Test
    @Config(qualifiers = "ja-rJP-w400dp-h3600dp-xhdpi")
    fun `地図のスタイル（日本の外・ダーク）`() = shoot("map-style-world-dark", dark = true) {
        MapStyles(MapSettings(selected = MapStyle.DEFAULT_WORLD, default = MapStyle.DEFAULT_WORLD, dark = true))
    }

    /** Google タイムラインから取り込んだ日のタイムラインの見出しと、両方の記録がある期間の統計 */
    @Test
    fun `取り込んだ記録の見分け`() = shoot("imported", dark = false) {
        Surface(Modifier.fillMaxSize()) {
            TimelineList(items = day, header = {
                item { RecordSourceSelector(RecordSource.TRODE, onSelect = {}) }
                item { DaySummaryCard(summary = null, compact = false, items = day) }
                item { ImportedRecordsNote(Modifier.padding(horizontal = 32.dp, vertical = 8.dp)) }
            })
        }
    }

    @Test
    fun `アプリのロック（ライト）`() = shoot("app-lock", dark = false, settleMs = 1_500) { AppLockCover(onUnlock = {}) }

    @Test
    fun `アプリのロック（ダーク）`() = shoot("app-lock-dark", dark = true, settleMs = 1_500) { AppLockCover(onUnlock = {}) }

    @Test
    @Config(qualifiers = "ja-rJP-w860dp-h400dp-land-xhdpi")
    fun `アプリのロック（横向き）`() = shoot("app-lock-land", dark = false, settleMs = 1_500) { AppLockCover(onUnlock = {}) }

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h568dp-xhdpi", fontScale = 2f)
    fun `アプリのロック（狭い画面・大きな文字）`() = shoot("app-lock-large-text", dark = false, settleMs = 1_500) { AppLockCover(onUnlock = {}) }

    @Test
    fun `アプリのロックの設定`() = shoot("app-lock-setting", dark = false) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                AppLockCard(enabled = true, canLock = true, onChange = {})
                AppLockCard(enabled = false, canLock = false, onChange = {})
            }
        }
    }

    @Test
    fun `タイムライン（ダーク）`() = shoot("timeline-dark", dark = true) { Home(day) }

    // ---- 飛行機と国 ----

    private val tokyoPlace = LocalPlace("JP", ZoneId.of("Asia/Tokyo"))
    private val westCoast = LocalPlace("US", ZoneId.of("America/Los_Angeles"))

    /** 日本時間の 2026-12-31 の [hour]:[minute]（前の日は、負の時間で書く） */
    private fun newYearEve(hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 12, 31, 0, 0).plusHours(hour.toLong()).plusMinutes(minute.toLong()).atZone(ZoneId.of("Asia/Tokyo")).toInstant().toEpochMilli()

    /** サンフランシスコから成田へ飛んだ日（架空） */
    private val flightDay by lazy {
        listOf(
            trip(newYearEve(16, 14), newYearEve(17, 25), MovementMode.VEHICLE, 68_000.0, 57.0, VehicleKind.TRAIN, "見本ライナー 経由").copy(startPlace = tokyoPlace, endPlace = tokyoPlace),
            visit(newYearEve(15, 22), newYearEve(16, 14), "成田国際空港", 11, "空港", PlaceKind.TRANSIT).copy(startPlace = tokyoPlace, endPlace = tokyoPlace),
            trip(newYearEve(4, 31), newYearEve(15, 22), MovementMode.VEHICLE, 8_222_000.0, 758.0).copy(
                isFlightInferred = true, inferenceLabel = txt(R.string.plane_estimated), inferenceDescription = txt(R.string.moved_too_fast_for_a_ground_vehicle),
                inferredMs = 651 * 60_000L, startPlace = westCoast, endPlace = tokyoPlace
            ),
            visit(newYearEve(3, 17), newYearEve(4, 31), "サンフランシスコ国際空港", 12, "空港", PlaceKind.TRANSIT).copy(startPlace = westCoast, endPlace = westCoast),
            trip(newYearEve(2, 40), newYearEve(3, 17), MovementMode.VEHICLE, 21_000.0, 34.0, VehicleKind.ROAD_VEHICLE).copy(startPlace = westCoast, endPlace = westCoast)
        )
    }

    @Composable
    private fun FlightHome() = CompositionLocalProvider(LocalAppClock provides FakeClock.at(LocalDateTime.of(2026, 12, 31, 21, 0))) {
        AdaptiveAppScaffold(
            showNavigation = true, items = listOf(Screen.Timeline, Screen.Places, Screen.Stats, Screen.Settings),
            isSelected = { it == Screen.Timeline }, onSelect = {}
        ) { modifier ->
            Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                ModernDateSelector(
                    selectedDate = LocalDate.of(2026, 12, 31), isToday = true, onPreviousDay = {}, onNextDay = {}, onOpenDatePicker = {},
                    onToday = {}, showMoreMenu = false, onMoreMenuToggle = {}, onReplay = {}, onDayNote = {}
                )
                TimelineList(items = flightDay)
            }
        }
    }

    @Test
    fun `飛行機と国（ライト）`() = shoot("flight-light", dark = false) { FlightHome() }

    @Test
    fun `飛行機と国（ダーク）`() = shoot("flight-dark", dark = true) { FlightHome() }

    @Test
    @Config(qualifiers = "+w320dp-h1100dp", fontScale = 1.6f)
    fun `飛行機と国（狭い画面・大きな文字）`() = shoot("flight-large-text", dark = false) { FlightHome() }

    /** 島へフェリーで渡った日（架空。帰りの船は、位置が取れず「記録なし」のまま） */
    private val ferryDay by lazy {
        listOf(
            TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(16, 10), endTime = at(17, 0)),
            visit(at(11, 5), at(16, 10), "見本島の美術館", 21, "美術館", PlaceKind.OUTING),
            trip(at(10, 12), at(11, 5), MovementMode.VEHICLE, 24_300.0, 27.0).copy(
                isShipInferred = true, inferenceLabel = txt(R.string.boat_estimated), inferenceDescription = txt(R.string.moved_over_open_sea), inferredMs = 18 * 60_000L
            ),
            visit(at(9, 40), at(10, 12), "見本港フェリーターミナル", 22, "乗り場", PlaceKind.TRANSIT),
            trip(at(9, 5), at(9, 40), MovementMode.VEHICLE, 18_000.0, 31.0, VehicleKind.ROAD_VEHICLE, "国道 経由")
        )
    }

    @Test
    fun `船（ライト）`() = shoot("ship-light", dark = false) { Home(ferryDay) }

    @Test
    fun `船（ダーク）`() = shoot("ship-dark", dark = true) { Home(ferryDay) }

    /** 手で直した車の移動（アプリの判定に戻す・地図で調べ直す・滞在と結合が出る） */
    @Composable
    private fun CarModeDialog() = TripModeDialog(
        errand[1].copy(isVehicleKindCorrected = true), onDismiss = {}, onSelect = {}, onMakeStay = {}, onRelookup = {}
    )

    @Test
    fun `車を直すダイアログ`() = shootDialog("car-mode-dialog") { CarModeDialog() }

    @Test
    @Config(qualifiers = "+w360dp-h1100dp", fontScale = 1.6f)
    fun `車を直すダイアログ（大きな文字）`() = shootDialog("car-mode-dialog-large") { CarModeDialog() }

    @Test
    fun `車を直すダイアログ（ダーク）`() = shootDialog("car-mode-dialog-dark", dark = true) { CarModeDialog() }

    @Test
    fun `飛行機を直すダイアログ`() = shootDialog("flight-mode-dialog") { TripModeDialog(flightDay[2], onDismiss = {}, onSelect = {}, onMakeStay = {}, onCorrect = {}) }

    @Test
    fun `船を直すダイアログ`() = shootDialog("ship-mode-dialog") { TripModeDialog(ferryDay[2], onDismiss = {}, onSelect = {}, onMakeStay = {}, onCorrect = {}) }

    @Test
    fun `記録なしを直すダイアログ`() = shootDialog("gap-mode-dialog") { TripModeDialog(ferryDay[0], onDismiss = {}, onSelect = {}) }

    private fun shootDialog(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.setContent { TrodeTheme(darkTheme = dark) { content() } }
        compose.waitForIdle()
        // ダイアログは別のウィンドウなので captureToImage には写らない。ウィンドウの中身を直接描く
        val view = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
        val bitmap = createBitmap(view.width, view.height)
        view.draw(android.graphics.Canvas(bitmap))
        save(name, bitmap)
    }

    /** 駅で乗り降りする1日（住所・乗った駅と降りた駅・名前なし・確認のボタンが出る） */
    private val commute = listOf(
        visit(at(8, 21), at(12, 10), "見本市港町２丁目", 6).copy(isPlaceNamed = false, needsPlaceName = true, address = "千葉県見本市港町２丁目３−１０"),
        trip(at(8, 17), at(8, 21), MovementMode.WALKING, 332.0, 5.6),
        trip(at(7, 51), at(8, 17), MovementMode.VEHICLE, 24_300.0, 56.0, VehicleKind.TRAIN, "しおさい線 → みなと線 経由").copy(railSpan = "見本中央 → 見本国際空港"),
        trip(at(7, 36), at(7, 46), MovementMode.VEHICLE, 10_600.0, 63.6, VehicleKind.TRAIN, "しおさい線 経由").copy(railSpan = "西見本 → 見本中央"),
        visit(at(7, 25), at(7, 36), "西見本駅", 7, "駅", PlaceKind.TRANSIT).copy(isPlaceNamed = false, address = "千葉県見本市市橋４丁目１４−２０"),
        trip(at(7, 20), at(7, 25), MovementMode.VEHICLE, 2_300.0, 29.0),
        visit(at(6, 0), at(7, 20), "自宅", 1, category = "HOME").copy(address = "千葉県見本市大菅北２１−７")
    )

    @Composable
    private fun Commute() = Surface {
        TimelineList(items = commute, onEdit = {}, checks = commute.filter { it.mode == MovementMode.VEHICLE && it.vehicleKind == null }.associate { (it.kind to it.startTime) to QualityKind.VEHICLE })
    }

    @Test
    fun `駅で乗り降りする1日`() = shoot("commute", dark = false) { Commute() }

    @Test
    fun `駅で乗り降りする1日（ダーク）`() = shoot("commute-dark", dark = true) { Commute() }

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h1200dp-xhdpi", fontScale = 2f)
    fun `狭い画面と大きな文字の、駅で乗り降りする1日`() = shoot("commute-narrow", dark = false) { Commute() }

    @Test
    fun `移動手段ごとの跡`() = shoot("tracks", dark = false) {
        Home(
            listOf(
                trip(at(12, 0), at(12, 30), MovementMode.RUNNING, 5_000.0, 10.0),
                trip(at(11, 0), at(11, 30), MovementMode.VEHICLE, 12_000.0, 24.0, VehicleKind.ROAD_VEHICLE, "国道 経由"),
                trip(at(10, 30), at(11, 0), MovementMode.VEHICLE, 14_000.0, 28.0, VehicleKind.TRAIN, "しおさい線 経由"),
                trip(at(10, 0), at(10, 30), MovementMode.VEHICLE, 9_000.0, 18.0),
                TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(9, 0), endTime = at(10, 0)),
                visit(at(8, 0), at(9, 0), "見本オフィス", 5, category = "WORK")
            )
        )
    }

    private val order = day.reversed().map { it.copy(isOngoing = false) }
    private val market = order.single { it.placeId == 2L }
    private val dayRange = TimeRange(at(0, 0), at(23, 59))

    private fun place(id: Long, name: String) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, addressShort = "見本市中央区", createdAt = 0, updatedAt = 0)

    /** 編集を当てたあとの1日（直した滞在の前後の区間は、境目までに縮む・伸びる） */
    private fun moved(edit: VisitEdit): List<TimelineItem> {
        val (start, end) = edit.corrections.single().let { it.startTime to it.endTime }
        return order.map {
            when {
                it === market -> it.copy(startTime = start, endTime = end)
                it.endTime == market.startTime -> it.copy(endTime = start)
                it.startTime == market.endTime -> it.copy(startTime = end)
                else -> it
            }
        }
    }

    /** 地図は JVM のテストでは描けないので、置き方だけを確かめる */
    private val mapSpace: PlaceMap = { state, modifier ->
        Box(modifier.background(MaterialTheme.colorScheme.surfaceDim), Alignment.Center) { Text("地図の場所（候補${state.pins.size}件）") }
    }

    private val stayIssue = QualityIssue(
        QualityKind.VISIT, market.startTime, market.endTime, "歩いていたかもしれません（1分に72歩・約240m移動）", placeId = market.placeId, title = "あさひ市場"
    )

    /** 滞在の編集画面（[name] は画像の名前の終わり） */
    @Composable
    private fun Editor(name: String) = when (name) {
        "menu" -> VisitMenuScreen(market, VisitNeighbors(order.first(), order.last()), VisitMenuActions(), onClose = {})
        "review" -> VisitReviewScreen(market, VisitNeighbors(order.first(), order.last()), stayIssue, VisitReviewActions(), onClose = {})
        "place" -> AssignPlaceScreen(
            market.copy(centerLatitude = 35.0, centerLongitude = 139.0), listOf(place(4, "港の広場") to 40.0, place(5, "見本オフィス") to 320.0), listOf(PoiCandidate("架空ベーカリー", "fsq:bakery", 35.0, 139.0, 25.0)),
            onClose = {}, onAnswer = { _, _ -> }, allowNotHere = true, asking = true, nested = true, map = mapSpace, onRename = {}
        )
        "new-place" -> AssignPlaceScreen(
            market.copy(placeName = "見本石油 森のSS", isPlaceNamed = false, centerLatitude = 35.0, centerLongitude = 139.0), listOf(place(4, "港の広場") to 40.0), emptyList(),
            onClose = {}, onAnswer = { _, _ -> }, allowNotHere = true, nested = true, otherVisits = 3, onRename = {}
        )
        "time" -> RetimeVisitScreen(market, order, dayRange, { moved(it) }, onClose = {}, onSave = { _, _ -> }, nested = true)
        "calculating" -> RetimeVisitScreen(market, order, dayRange, { awaitCancellation() }, onClose = {}, onSave = { _, _ -> }, nested = true)
        "join" -> JoinVisitsScreen(market, order.dropLast(2), order.takeLast(3), onClose = {}, onJoin = { _, _ -> }, nested = true)
        "trip" -> VisitToTripScreen(market, order, { order.filter { it !== market }.map { if (it.endTime == market.startTime) it.copy(endTime = market.endTime, distanceMeters = 640.0) else it } }, onClose = {}, onSave = {}, nested = true)
        "split" -> SplitVisitScreen(market, order, { null }, onClose = {}, onSplit = { _, _ -> }, nested = true)
        "facility" -> PlaceEditScreen(
            market.copy(
                placeName = "見本石油 森のSS", isPlaceNamed = false, hasPoiName = true, autoPoiName = "見本石油 森のSS", address = "見本県見本市見本町2丁目5",
                autoFacility = ExternalPlaceRef(ExternalPlaceRef.SOURCE_FSQ, null, facilityType = "fsq:travel_and_transportation/fuel_station")
            ),
            NearbyPoiState.Idle, false, {}, onClose = {}, onSave = { _, _, _, _ -> }, onChoosePlace = null, nested = true, otherVisits = 3
        )
        else -> PlaceEditScreen(market, NearbyPoiState.Idle, false, {}, onClose = {}, onSave = { _, _, _, _ -> }, onChoosePlace = null, nested = true, otherVisits = 3)
    }

    /** 時刻を1分ずつ変えるボタンの名前（英語の画面でも探せるように、文の資源から作る） */
    private val arriveLater get() = txt(R.string.make_1_minute_later, txt(R.string.arrival))
    private val leaveEarlier get() = txt(R.string.make_1_minute_earlier, txt(R.string.departure))

    private fun editor(name: String, dark: Boolean = false, suffix: String = "", press: List<String> = emptyList(), act: () -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent { TrodeTheme(darkTheme = dark) { Surface { Editor(name) } } }
        compose.mainClock.advanceTimeBy(400)
        press.forEach {
            compose.onNodeWithContentDescription(it).performClick()
            compose.mainClock.advanceTimeBy(400)
        }
        act()
        compose.mainClock.advanceTimeBy(400)
        save("editor-$name$suffix", compose.onRoot().captureToImage().asAndroidBitmap())
    }

    @Test
    fun `編集メニュー`() = editor("menu")

    @Test
    fun `その施設かどうかを聞く`() = editor("facility") { typeName("いつもの店") }

    @Test
    fun `別の場所として登録する（ダーク）`() = editor("facility", dark = true, suffix = "-new-dark") {
        compose.onNodeWithText(txt(R.string.no_register_as_a_different_place)).performClick()
        typeName("見本さんの家")
    }

    private fun typeName(name: String) = compose.onNode(hasSetTextAction()).performTextInput(name)

    @Test
    fun `滞在の確認`() = editor("review")

    @Test
    fun `滞在の確認（ダーク）`() = editor("review", dark = true, suffix = "-dark")

    @Test
    fun `ここはどこ？`() = editor("place")

    @Test
    fun `新しい場所に名前を付ける`() = editor("new-place") { registerNew() }

    @Test
    fun `ほかの訪問も変えるかを聞く`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { TrodeTheme(darkTheme = false) { Surface { EveryVisitDialog("見本石油 森のSS", "見本さんの家", 3, onDismiss = {}) {} } } }
        compose.mainClock.advanceTimeBy(400)
        save("editor-every-visit", compose.onNode(isDialog()).captureToImage().asAndroidBitmap())
    }

    private fun registerNew() {
        compose.onNodeWithText(txt(R.string.new_place)).performClick()
        compose.mainClock.advanceTimeBy(400)
        typeName("見本さんの家")
    }

    @Test
    @Config(qualifiers = "ja-rJP-w740dp-h360dp-land-xhdpi")
    fun `横向きのここはどこ？`() = editor("place", suffix = "-land")

    @Test
    fun `計算中の時刻を変更`() = editor("calculating", press = listOf(arriveLater))

    @Test
    fun `時刻を変更`() = editor("time", press = List(5) { leaveEarlier })

    @Test
    fun `時刻を変更（ダーク）`() = editor("time", dark = true, suffix = "-dark", press = listOf(arriveLater))

    @Test
    fun `滞在を結合`() = editor("join")

    @Test
    fun `滞在を分割`() = editor("split")

    @Test
    fun `移動の一部にする`() = editor("trip")

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `狭い画面と大きな文字の移動の一部にする`() = editor("trip", suffix = "-narrow")

    @Test
    fun `場所の名前`() = editor("details")

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `狭い画面と大きな文字の編集メニュー`() = editor("menu", suffix = "-narrow")

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `狭い画面と大きな文字の滞在の確認`() = editor("review", suffix = "-narrow")

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `狭い画面と大きな文字の時刻を変更`() = editor("time", suffix = "-narrow", press = listOf(arriveLater))

    @Test
    @Config(qualifiers = "ja-rJP-w740dp-h360dp-land-xhdpi")
    fun `横向きの滞在を分割`() = editor("split", suffix = "-land")

    /** 電車か車か決めきれないときに、実際に出る文（JudgementsTest で確かめている） */
    private val UNDECIDED = "線路と道路が近く、見分けられませんでした"

    private fun quality(name: String, dark: Boolean = false, problems: Boolean = false, select: Boolean = false) = shoot(name, dark) {
        val date = LocalDate.of(2026, 12, 26)
        val visit = QualityIssue(QualityKind.PLACE, market.startTime, market.endTime, "すぐ近くに、ほかの場所があります", placeId = 2, title = "あさひ市場", reasons = listOf("ほかの日に3回訪れている"))
        val vehicle = QualityIssue(QualityKind.VEHICLE, at(8, 58), at(9, 12), UNDECIDED, mode = MovementMode.VEHICLE.name, title = "車/電車")
        val gap = QualityIssue(QualityKind.GAP, at(1, 0), at(3, 0), "端末の電源が切れていました")
        val state = QualityState(
            7, date, issues = mapOf(date to listOf(visit, vehicle, gap)), confirmed = mapOf(date to listOf(visit.copy(start = at(7, 30), end = at(8, 42), title = "自宅"))),
            changed = mapOf(Picked(date, visit) to "場所"), reviews = mapOf(date to DayReview(Confirmations.DayState.NONE, visits = 3, trips = 4, candidates = 2, undecided = 1))
        )
        val selection = remember { QualitySelection().apply { if (select) start() } }
        Surface(Modifier.fillMaxSize()) { QualityContent(state, {}, {}, problems = problems, selection = selection) { _, _ -> } }
    }

    @Test
    fun `記録の確認`() = quality("quality")

    @Test
    fun `記録の確認（ダーク・まとめて選ぶ）`() = quality("quality-select-dark", dark = true, select = true)

    @Test
    fun `記録の問題`() = quality("quality-problems", problems = true)

    @Test
    fun `滞在の詳細での確認`() = shoot("detail-question", dark = false) {
        val issue = QualityIssue(QualityKind.PLACE, market.startTime, market.endTime, "すぐ近くに、ほかの場所があります", placeId = market.placeId, title = "あさひ市場")
        val item = market.copy(isPlaceNamed = false)
        Surface(Modifier.fillMaxSize()) {
            TimelineItemDetail(
                detail = TimelineDetail.Shown(TimelineFocus.of(item)!!, item), onBack = {}, onEdit = {}, onNamePlace = {}, onOpenPlace = {}, onPhotoClick = {},
                placeCheck = PlaceCheck(reasons = listOf("ほかの日に3回訪れている")), question = DetailQuestion(issue), verdicts = VerdictActions(), onShowDay = {}
            )
        }
    }

    @Test
    fun `未確認のあるタイムライン`() = shoot("timeline-checks", dark = false) {
        Surface(Modifier.fillMaxSize()) {
            TimelineList(
                items = day, onEdit = {},
                checks = mapOf((TimelineItem.Kind.VISIT to market.startTime) to QualityKind.PLACE, (TimelineItem.Kind.TRIP to at(8, 58)) to QualityKind.VEHICLE)
            )
        }
    }

    private val clock = FakeClock.at(LocalDateTime.of(2026, 12, 26, 20, 0), ZoneId.systemDefault())

    /** 家から給油に寄って戻った日（長い名前と、短い滞在） */
    private val fuelStop = "見本石油 セルフ見本中央南SS"
    private val errand = listOf(
        visit(at(16, 57), at(19, 0), "自宅", 1, category = "HOME").copy(isPlaceNamed = false, address = "見本県見本市見本北１－２", centerLatitude = 35.0, centerLongitude = 139.0),
        trip(at(16, 52), at(16, 57), MovementMode.VEHICLE, 2_100.0, 22.0, VehicleKind.ROAD_VEHICLE).copy(locations = drive(at(16, 52), at(16, 57), 35.02, 35.0)),
        visit(at(16, 48), at(16, 52), fuelStop, 2, "ガソリンスタンド", PlaceKind.TRANSIT)
            .copy(address = "見本県見本市見本南５丁目１－１", isVisitCorrected = true, isPlaceChosen = true, centerLatitude = 35.02, centerLongitude = 139.0),
        trip(at(16, 44), at(16, 48), MovementMode.VEHICLE, 2_200.0, 30.0, VehicleKind.ROAD_VEHICLE).copy(locations = drive(at(16, 44), at(16, 48), 35.0, 35.02)),
        visit(at(1, 12), at(16, 44), "自宅", 1, category = "HOME").copy(isPlaceNamed = false, address = "見本県見本市見本北１－２", centerLatitude = 35.0, centerLongitude = 139.0)
    )

    private fun drive(from: Long, to: Long, start: Double, end: Double) = (from..to step 5_000L).map {
        val f = (it - from).toDouble() / (to - from)
        // 出てすぐと着く前はゆっくり走る
        fix(it, 0.0, 0.0, if (f < 0.15 || f > 0.85) 1.7f else 9.4f).copy(latitude = start + (end - start) * f, provider = "GPS")
    }

    /** 移動中（速い・遅い）・滞在中・記録なしの操作カードを縦に並べる（高さと、数字の位置がそろうか） */
    private fun replayCards(name: String) = shoot(name, dark = false) {
        val gap = TimelineItem(kind = TimelineItem.Kind.GAP, startTime = at(19, 0), endTime = at(20, 0))
        val replay = DayReplay.of(errand + gap, ReplaySpeed.X60)!!
        CompositionLocalProvider(LocalAppClock provides clock) {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceDim)) {
                listOf(at(16, 46), at(16, 44) + 10_000, at(16, 49), at(19, 30)).forEach { time ->
                    val state = remember { DayReplayState(initialSpeed = ReplaySpeed.X60).apply { start(replay); playing = false; this.time = time } }
                    DayReplayControls(state, replay, onClose = null)
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h900dp-xhdpi")
    fun `再生の操作カード`() = replayCards("replay-cards")

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h1300dp-xhdpi", fontScale = 1.5f)
    fun `大きな文字の再生の操作カード`() = replayCards("replay-cards-large")

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h780dp-xhdpi")
    fun `長い名前の滞在と、推定した自宅`() = shoot("timeline-errand", dark = false) {
        Surface(Modifier.fillMaxSize()) { TimelineList(items = errand, onEdit = {}) }
    }

    /** 行の高い滞在（折り返す住所・手で直した印・写真）と、上下で移動手段が違う滞在で、カードと跡の区切りが分かるか */
    private fun joinedTracks(name: String, dark: Boolean) = shootPhoto(name, dark) {
        val photos = remember { listOf(samplePhoto("a", at(16, 49), 800, 800), samplePhoto("b", at(16, 50), 800, 800)) }
        val home = errand.first()
        val walk = trip(at(19, 0), at(19, 12), MovementMode.WALKING, 800.0, 4.0)
        val market = visit(at(19, 12), at(19, 40), "あさひ市場", 3, "買い物", PlaceKind.SHOPPING)
        val items = listOf(market, walk, home) + errand.drop(1).map { if (it.placeName == fuelStop) it.copy(photos = photos) else it }
        Surface(Modifier.fillMaxSize()) { TimelineList(items = items, onEdit = {}) }
    }

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h860dp-xhdpi")
    fun `滞在のカードと移動の跡`() = joinedTracks("timeline-joined", dark = false)

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h860dp-xhdpi")
    fun `滞在のカードと移動の跡（ダーク）`() = joinedTracks("timeline-joined-dark", dark = true)

    @Test
    @Config(qualifiers = "ja-rJP-w360dp-h400dp-xhdpi")
    fun `場所のまとめ`() = shoot("place-summary", dark = false) {
        val station = PlaceEntity(
            placeId = 2, latitude = 35.02, longitude = 139.0, radiusMeters = 50.0, name = fuelStop, address = "見本県見本市見本南５丁目１－１",
            externalPlaceSource = "fsq", externalPlaceType = FsqOsPlaces.typeOf("Travel and Transportation > Fuel Station"), createdAt = 0, updatedAt = 0
        )
        val visits = listOf(VisitEntity(placeId = 2, startTime = at(16, 48) - 86_400_000L, endTime = at(16, 52) - 86_400_000L, latitude = 35.02, longitude = 139.0))
        CompositionLocalProvider(LocalAppClock provides clock) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp)) {
                PlaceSummaryCard(PlaceHistories.of(station, visits, now = clock.millis(), zone = clock.zone()))
            }
        }
    }

    @Test
    fun `統計の合計`() = shoot("stats", dark = false) {
        Column(Modifier.background(MaterialTheme.colorScheme.background)) { SummaryCard(summary, footnote = "記録した日 7日・1日平均 11.7km") }
    }

    private fun answerCheck(name: String, dark: Boolean = false) = shoot(name, dark) {
        fun score(found: Int, splits: Int, lost: Int, arrive: Long, leave: Long, mode: Long) = AnswerScore(
            visits = 42, visitsFound = found, startErrorsMs = listOf(arrive * 1000), endErrorsMs = listOf(leave * 1000), splits = splits,
            trips = 31, tripsFound = 31 - lost, tripMs = 100, rightModeMs = mode
        )
        fun change(day: Int, hour: Int, minute: Int, length: Int, mode: MovementMode = MovementMode.WALKING, added: Boolean = true) = JudgementChange(
            LocalDate.of(2026, 12, day), SegmentOutline(SegmentOutline.Kind.TRIP, at(hour, minute), at(hour, minute) + length * 60_000L, mode), added
        )
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsSectionHeader("答え合わせ")
            AnswerCheckCard(
                AnswerCheckState.Done(
                    AnswerCheckReport(
                        days = 28, answeredDays = 19, answers = 73,
                        scores = mapOf(
                            JudgementVariant.BEFORE to score(40, 3, 6, 95, 130, 91),
                            JudgementVariant.CURRENT to score(40, 3, 1, 95, 110, 93),
                            JudgementVariant.DRIFT to score(41, 1, 1, 80, 110, 93)
                        ),
                        walks = listOf(change(25, 17, 32, 28), change(24, 17, 40, 24), change(22, 6, 48, 31), change(20, 17, 35, 26)),
                        drift = listOf(change(23, 14, 10, 6, added = false)), driftPlaces = true
                    )
                ),
                onCheck = {}
            )
        }
    }

    @Test
    fun `答え合わせ`() = answerCheck("answer-check")

    @Test
    fun `答え合わせ（ダーク）`() = answerCheck("answer-check-dark", dark = true)

    @Test
    fun `答え合わせを始める前と途中`() = shoot("answer-check-start", dark = false) {
        Column(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsSectionHeader("答え合わせ")
            AnswerCheckCard(AnswerCheckState.Idle, onCheck = {})
            AnswerCheckCard(AnswerCheckState.Running(12, 28), onCheck = {})
        }
    }

    @Test
    @Config(qualifiers = "ja-rJP-w320dp-h900dp-xhdpi", fontScale = 1.5f)
    fun `狭い画面と大きな文字の答え合わせ`() = answerCheck("answer-check-narrow")

    /** 夕方に近所を28分歩いて戻った日を、本物の判定に渡した結果 */
    private fun walkDay(walks: Boolean): List<TimelineItem> {
        val points = mutableListOf<LocationEntity>()
        fun stay(from: Long, to: Long) = (from until to step 60_000L).forEach { points += fix(it, 0.0, 0.0, 0f) }
        stay(at(12, 0), at(17, 32))
        for (i in 0 until 28 * 12) {
            val turn = 2 * Math.PI * i / (28 * 12)
            points += fix(at(17, 32) + i * 5_000L, 110 * kotlin.math.sin(2 * turn), 110 * (1 - kotlin.math.cos(turn)), 1.0f)
        }
        stay(at(18, 0), at(21, 0))
        return TimelineEngine.build(points, emptyList(), at(12, 0), at(21, 0), at(23, 0), walks = walks).map { s ->
            when (s) {
                is TripSegment -> trip(s.startTime, s.endTime, s.mode, s.distanceMeters, s.distanceMeters / s.durationMs * 3_600)
                else -> visit(s.startTime, s.endTime, "自宅", 1, category = "HOME")
            }
        }.sortedByDescending { it.startTime }
    }

    private fun fix(time: Long, east: Double, north: Double, speed: Float) = LocationEntity(
        fixTime = time, receivedAt = time, savedAt = time, latitude = 35.0 + north / 111_320.0, longitude = 139.0 + east / 91_190.0,
        accuracy = 10f, speed = speed, provider = LocationEntity.PROVIDER_FUSED
    )

    @Test
    fun `近所の散歩（前の判定）`() = shoot("walk-before", dark = false) { TimelineList(items = walkDay(walks = false)) }

    @Test
    fun `近所の散歩（今の判定）`() = shoot("walk-after", dark = false) { TimelineList(items = walkDay(walks = true)) }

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

    // ---- 写真を大きく見る画面 ----

    /** 見本の写真（読み込みはダウンロードした画像の置き場から行うので、そこに絵を描いて置く） */
    private fun samplePhoto(name: String, takenAt: Long, width: Int, height: Int): LinkedPhoto {
        val url = "https://example.com/$name.png"
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, 0xFF3E7CB1.toInt(), 0xFFF6C98F.toInt(), android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.color = 0xFFFFF1CF.toInt()
        canvas.drawCircle(w * 0.7f, h * 0.42f, w * 0.07f, paint)
        for ((color, top, bump) in listOf(Triple(0xFF6E8CA0.toInt(), 0.55f, 0.16f), Triple(0xFF3F6B5C.toInt(), 0.68f, 0.12f), Triple(0xFF24463B.toInt(), 0.82f, 0.08f))) {
            paint.color = color
            canvas.drawPath(android.graphics.Path().apply {
                moveTo(0f, h)
                lineTo(0f, h * top)
                cubicTo(w * 0.25f, h * (top - bump), w * 0.4f, h * (top + bump / 2), w * 0.6f, h * top)
                cubicTo(w * 0.75f, h * (top - bump), w * 0.9f, h * (top - bump / 2), w, h * top)
                lineTo(w, h)
                close()
            }, paint)
        }
        val app = ApplicationProvider.getApplicationContext<android.content.Context>()
        val file = File(app.cacheDir, "images/" + java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) })
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // 画像を読む仕組みの準備が、読み込みの裏のスレッドで始まると Robolectric ごと落ちるので、先にここで1度読んでおく
        android.graphics.BitmapFactory.decodeFile(file.path)
        return LinkedPhoto(url, takenAt)
    }

    private fun shootPhoto(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { CompositionLocalProvider(LocalAppClock provides clock) { TrodeTheme(darkTheme = dark, content = content) } }
        repeat(100) {
            compose.mainClock.advanceTimeBy(50)
            shadowOf(Looper.getMainLooper()).idle()
            if (compose.onAllNodes(hasContentDescription("写真", substring = true)).fetchSemanticsNodes().isEmpty()) Thread.sleep(50)
        }
        save(name, compose.onAllNodes(isRoot()).let { it[it.fetchSemanticsNodes().size - 1] }.captureToImage().asAndroidBitmap())
    }

    @Test
    fun `写真を大きく見る画面`() = shootPhoto("photo-viewer") {
        val photos = remember { listOf(samplePhoto("wide", at(9, 48), 1600, 1200), samplePhoto("tall", at(10, 5), 1200, 1600), samplePhoto("last", at(10, 21), 1600, 900)) }
        PhotoViewer(photos, photos.first(), "あさひ市場", onDismiss = {}, onRemove = {})
    }

    @Test
    fun `縦の写真を大きく見る画面`() = shootPhoto("photo-viewer-tall") {
        val photos = remember { listOf(samplePhoto("wide", at(9, 48), 1600, 1200), samplePhoto("tall", at(10, 5), 1200, 1600)) }
        PhotoViewer(photos, photos.last(), "あさひ市場", onDismiss = {}, onRemove = {})
    }

    // ---- 履歴に聞く ----

    private val askZone = ZoneId.systemDefault()
    private val askToday = LocalDate.of(2026, 12, 26)
    private val askPlaces = listOf(
        Triple("喫茶ノラ", "amenity=cafe", 35.012 to 139.004), Triple("麺処みほん", "amenity=restaurant", 35.004 to 139.016),
        Triple("見本食堂", "amenity=restaurant", 35.007 to 138.995), Triple("駅前歯科", "amenity=dentist", 35.010 to 139.012),
        Triple("あさひ市場", "shop=supermarket", 35.002 to 139.002)
    ).mapIndexed { i, (name, type, at) ->
        PlaceEntity(placeId = i + 1L, latitude = at.first, longitude = at.second, radiusMeters = 50.0, name = name, poiName = name, poiType = type, createdAt = 0, updatedAt = 0)
    }

    private fun askTime(month: Int, day: Int, hour: Int, minute: Int = 0) =
        LocalDateTime.of(2026, month, day, hour, minute).atZone(askZone).toInstant().toEpochMilli()

    private fun askRecords(): HistoryRecords {
        val visits = listOf(
            listOf(1, 12, 25, 10, 72), listOf(2, 12, 25, 13, 45), listOf(5, 12, 25, 16, 35), listOf(1, 12, 20, 11, 95), listOf(3, 12, 18, 19, 80),
            listOf(1, 12, 13, 10, 60), listOf(2, 12, 11, 12, 40), listOf(3, 12, 5, 18, 70), listOf(1, 12, 2, 15, 55),
            listOf(4, 10, 14, 17, 45), listOf(4, 6, 17, 17, 50), listOf(5, 11, 8, 10, 30), listOf(5, 11, 1, 10, 25), listOf(1, 11, 3, 14, 80)
        ).mapIndexed { i, (place, month, day, hour, minutes) ->
            val start = askTime(month, day, hour, 5)
            VisitEntity(visitId = i + 1L, placeId = place.toLong(), startTime = start, endTime = start + minutes * 60_000L, latitude = 35.0, longitude = 139.0)
        }
        val trips = listOf(listOf(19, 9, 22, 1_600), listOf(19, 17, 31, 2_300), listOf(20, 10, 48, 3_700), listOf(20, 15, 26, 1_900)).map { (day, hour, minutes, meters) ->
            val start = askTime(12, day, hour)
            HistoryTrip(LocalDate.of(2026, 12, day), start, start + minutes * 60_000L, MovementMode.WALKING, meters.toDouble(), PassName("徒歩", MovementMode.WALKING), askPlaces[0])
        }
        return HistoryRecords(DayIndex(emptyList(), askZone), askPlaces, visits, trips, emptyList())
    }

    private fun askState(question: String): AskUiState {
        val records = askRecords()
        val query = HistoryQuestionRules.read(question, HistoryVocabulary(askPlaces), askToday).query
        val answer = HistoryAnswers.answer(query, records, askToday, askZone).copy(since = LocalDate.of(2025, 1, 1))
        return AskUiState(AskedQuestion(question, query, byModel = true), AskResult.Done(answer), QuestionModelStatus.Ready)
    }

    private fun shootAsk(name: String, question: String) = shootPhoto(name) { AskSample(question) }

    @Test
    fun `履歴に聞く（いつ）`() = shootAsk("ask-latest", "最後に歯医者へ行ったのはいつ？")

    @Test
    fun `履歴に聞く（距離）`() = shootAsk("ask-distance", "先週末どれくらい歩いた？")

    @Test
    fun `履歴に聞く（回数）`() = shootAsk("ask-count", "今月の外食は？")

    @Test
    fun `履歴に聞く（よく行く場所）`() = shootAsk("ask-top", "今年いちばんよく行った場所は？")

    @Test
    fun `履歴に聞く（1日）`() = shootAsk("ask-list", "昨日は何してた？")

    /** 見本の地図（JVM のテストでは地図を描けないので、道と印だけを描く） */
    private val askMap: AskMap = { pins, _, modifier ->
        val measurer = rememberTextMeasurer()
        val label = MaterialTheme.typography.labelMedium
        val mark = LocalActivityColors.current.visitOnMap
        Canvas(modifier.background(Color(0xFFEFEDE6))) {
            val road = Color.White
            for (x in listOf(0.18f, 0.46f, 0.79f)) drawLine(road, Offset(size.width * x, 0f), Offset(size.width * (x + 0.08f), size.height), 9.dp.toPx())
            for (y in listOf(0.24f, 0.62f)) drawLine(road, Offset(0f, size.height * y), Offset(size.width, size.height * (y + 0.12f)), 9.dp.toPx())
            drawLine(Color(0xFFB9D6E3), Offset(0f, size.height * 0.95f), Offset(size.width, size.height * 0.80f), 18.dp.toPx())
            val lats = pins.map { it.place.latitude }
            val lngs = pins.map { it.place.longitude }
            fun part(value: Double, all: List<Double>) = if (all.max() == all.min()) 0.5f else ((value - all.min()) / (all.max() - all.min())).toFloat()
            pins.forEach { pin ->
                val at = Offset(size.width * (0.17f + 0.6f * part(pin.place.longitude, lngs)), size.height * (0.78f - 0.58f * part(pin.place.latitude, lats)))
                drawCircle(Color.White, 12.dp.toPx(), at)
                drawCircle(mark, 10.dp.toPx(), at)
                pin.order?.let { n ->
                    // 実際の印と同じく、右上の小さな丸に番号を出す
                    val badge = at + Offset(10.dp.toPx(), -10.dp.toPx())
                    drawCircle(Color.White, 9.dp.toPx(), badge)
                    drawCircle(Color(0xFF1F2937), 7.5.dp.toPx(), badge)
                    val number = measurer.measure("$n", label.copy(color = Color.White, fontSize = 10.sp))
                    drawText(number, topLeft = badge - Offset(number.size.width / 2f, number.size.height / 2f))
                }
                val name = measurer.measure(pin.place.displayName, label.copy(color = Color(0xFF1F2937)))
                drawText(name, topLeft = at + Offset(-name.size.width / 2f, 11.dp.toPx()))
            }
        }
    }

    @Composable
    private fun AskSample(question: String) {
        val state = remember {
            val start = askTime(12, 25, 10, 5)
            askState(question).copy(
                photos = mapOf(
                    start to listOf(samplePhoto("ask1", start + 600_000, 1200, 900), samplePhoto("ask2", start + 900_000, 900, 1200)),
                    askTime(12, 25, 13, 5) to listOf(samplePhoto("ask3", askTime(12, 25, 13, 12), 1200, 1200)),
                    askTime(12, 20, 11, 5) to listOf(samplePhoto("ask4", askTime(12, 20, 11, 30), 1600, 900), samplePhoto("ask5", askTime(12, 20, 11, 40), 1200, 900)),
                    askTime(10, 14, 17, 5) to listOf(samplePhoto("ask6", askTime(10, 14, 17, 48), 1200, 900))
                )
            )
        }
        AskContent(state, {}, {}, {}, {}, {}, {}, {}, map = askMap)
    }
}
