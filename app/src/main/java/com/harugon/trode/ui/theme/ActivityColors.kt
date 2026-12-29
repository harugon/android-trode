package com.harugon.trode.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.google.android.material.color.MaterialColors
import com.harugon.trode.ui.PlaceLook

/**
 * 滞在・移動手段の1つの色
 *
 * @property color アイコン・文字・地図の線の色
 * @property lightColor ライトでのアイコンの背景などの薄い色
 */
@Immutable
data class ActivityColor(val color: Color, val lightColor: Color)

/**
 * 場所の種類の1つの色
 *
 * @property color アイコン・左の線・文字のもとになる色（ダークでは明るめ）
 * @property lightColor ライトでの薄い色
 * @property solid アイコンを載せる塗り（場所の一覧のアイコンの地）。種類のある場所はライト・ダークとも濃いままにして
 *   白いアイコンを載せる。アイコンの色は [iconOn] で決める（ダークの滞在の塗りは明るいので、濃いアイコンになる）
 */
@Immutable
data class PlaceColor(val color: Color, val lightColor: Color, val solid: Color)

/**
 * タイムライン・統計・地図で使う、滞在と移動手段の配色（TrodeTheme が配る）
 *
 * @property vehicle 車（車と電車をまとめた合計・飛行機や船などもこの色）
 * @property train 電車
 * @property unknownVehicle 車か電車か決めきれない乗り物（まだはっきりしていないことが伝わるよう、車の色を淡くしたもの）
 * @property visitOnMap 地図に描く滞在のマーカーの色。地図はダークでも明るいことがあるので、
 *   ダークでもライトと同じ濃い土の色にする（ダークの primary は淡く、白い縁取りのマーカーが沈むため）
 * @property gap 記録なしの区間（控えめな灰色。テーマの outline から作り、壁紙の色・ダークに合わせる）
 * @property unknown 移動手段が分からない移動（gap より少し濃い灰色）
 * @property places 場所の種類ごとの色（[place] で引く）。自宅と種類の分からない場所は滞在の色（[visit]）
 */
@Immutable
data class ActivityColors(
    val visit: ActivityColor,
    val walking: ActivityColor,
    val running: ActivityColor,
    val bicycle: ActivityColor,
    val vehicle: ActivityColor,
    val train: ActivityColor,
    val unknownVehicle: ActivityColor,
    val visitOnMap: Color,
    val gap: ActivityColor,
    val unknown: ActivityColor,
    val places: Map<PlaceLook, PlaceColor>
) {
    /** 場所の種類の色 */
    fun place(look: PlaceLook): PlaceColor = places.getValue(look)
}

/** 移動手段の色（ライト・ダーク。歩きはテープと同じピンクの仲間で、地図の上でも読める濃さにする） */
private val WalkingBase = Color(0xFFDB2263) to Color(0xFFFF6496)   // ピンク
private val RunningBase = Color(0xFFC68000) to Color(0xFFF7C04A)   // 琥珀
private val BicycleBase = Color(0xFF45919C) to Color(0xFF3FC0CE)   // 青緑
private val VehicleBase = Color(0xFF5A41CF) to Color(0xFF8C66FB)   // 紫
private val TrainBase = Color(0xFF0B6EC8) to Color(0xFF45A0F0)     // 青
private val UnknownVehicleBase = Color(0xFF8E82D8) to Color(0xFFC4BAF2)   // 淡い紫

/** 地図に描く滞在の印の色（土）。地図は設定によってはダークでも明るいので、アプリの明るさでは変えない（白い縁取りで浮かせる） */
private val VisitOnMap = Color(0xFF241C20)

/**
 * 場所の種類の色（ライト・ダーク）
 *
 * 白いアイコンを載せるので、濃い方はどれも白との差を 3:1 以上にする。移動手段の色とも、場所どうしでも見分けられるように選ぶ
 * （PlaceColorsTest）。色だけでは伝えず、必ずアイコンを添える。
 */
private val PlaceBaseColors: Map<PlaceLook, Pair<Color, Color>> = mapOf(
    PlaceLook.WORK to (Color(0xFF8A5A33) to Color(0xFFC89B72)),      // 茶（かばん）
    PlaceLook.FOOD to (Color(0xFFE8620A) to Color(0xFFFF9550)),      // オレンジ
    PlaceLook.SHOPPING to (Color(0xFFA8449B) to Color(0xFFF09AD9)),  // 赤紫（歩きのピンクから離す）
    PlaceLook.TRANSIT to (Color(0xFF3730A3) to Color(0xFF93A6F8)),   // 藍
    PlaceLook.FUEL to (Color(0xFF3730A3) to Color(0xFF93A6F8)),      // 交通と同じ藍（絵で見分ける）
    PlaceLook.LEARNING to (Color(0xFF00695C) to Color(0xFF4FC3A1)),  // 深い緑青
    PlaceLook.MEDICAL to (Color(0xFFB3261E) to Color(0xFFFF7070)),   // 赤
    PlaceLook.SPORTS to (Color(0xFF6B7A00) to Color(0xFFBCCB4B)),    // 黄緑
    PlaceLook.OUTING to (Color(0xFF15803D) to Color(0xFF74CC68)),    // 緑
    PlaceLook.LODGING to (Color(0xFF7B1FA2) to Color(0xFFC58BF2)),   // 紫
    PlaceLook.PUBLIC to (Color(0xFF52667A) to Color(0xFF9FB3C8))     // 青灰
)

/** 薄い色を作るときに、もとの色を背景に混ぜる割合 */
private const val LIGHT_COLOR_ALPHA = 0.14f

/**
 * 配色から滞在・移動手段・場所の種類の色を作る
 *
 * 滞在は土（primary）にし、Material You では壁紙の色に合わせて変わる。
 * Material You のダークの primary は淡く、移動手段の色の中で沈むので、濃い inversePrimary と混ぜて中くらいの明るさにする。
 * [harmonize] のとき（Material You）は、移動手段と場所の種類の色を primary の色相へ少しだけ寄せて壁紙の色になじませる
 * （寄せるのは最大15度なので、紫は紫・琥珀は琥珀のまま見分けられる）
 */
fun activityColors(scheme: ColorScheme, darkTheme: Boolean, harmonize: Boolean): ActivityColors {
    fun Color.fit(): Color = if (harmonize) harmonizeWith(scheme.primary) else this
    fun Color.light(): Color = copy(alpha = LIGHT_COLOR_ALPHA).compositeOver(scheme.surface)
    fun Pair<Color, Color>.mode(): ActivityColor = (if (darkTheme) second else first).fit().let { ActivityColor(it, it.light()) }
    val visit = if (harmonize && darkTheme) lerp(scheme.primary, scheme.inversePrimary, 0.4f) else scheme.primary
    val visitOnMap = when {
        !harmonize -> VisitOnMap
        darkTheme -> scheme.inversePrimary
        else -> scheme.primary
    }
    return ActivityColors(
        visit = ActivityColor(visit, visit.light()),
        walking = WalkingBase.mode(),
        running = RunningBase.mode(),
        bicycle = BicycleBase.mode(),
        vehicle = VehicleBase.mode(),
        train = TrainBase.mode(),
        unknownVehicle = UnknownVehicleBase.mode(),
        visitOnMap = visitOnMap,
        gap = ActivityColor(scheme.outline, scheme.surfaceContainerHigh),
        unknown = ActivityColor(scheme.onSurfaceVariant, scheme.surfaceContainerHigh),
        places = PlaceLook.entries.associateWith { look ->
            val base = PlaceBaseColors[look] ?: return@associateWith PlaceColor(visit, visit.light(), visit)
            val solid = base.first.fit()
            val color = if (darkTheme) base.second.fit() else solid
            PlaceColor(color, color.light(), solid)
        }
    )
}

/** 塗り [fill] の上に載せるアイコンの色（白で 3:1 に足りないほど明るい塗りの上では、濃い土にする） */
fun iconOn(fill: Color): Color = if (fill.luminance() > MAX_LUMINANCE_FOR_WHITE) DarkIcon else Color.White

/** 白との差が 3:1 になる明るさ（(1 + 0.05) / (x + 0.05) = 3） */
private const val MAX_LUMINANCE_FOR_WHITE = 0.3f
private val DarkIcon = Color(0xFF241C20)

private fun Color.harmonizeWith(target: Color): Color = Color(MaterialColors.harmonize(toArgb(), target.toArgb()))

val LocalActivityColors = staticCompositionLocalOf {
    activityColors(LightColorScheme, darkTheme = false, harmonize = false)
}
