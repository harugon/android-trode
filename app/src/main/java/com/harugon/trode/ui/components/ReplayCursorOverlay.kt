package com.harugon.trode.ui.components

import com.harugon.trode.timeline.GeoMath
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.replay.ReplayViewMode
import org.maplibre.android.geometry.LatLng
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** リプレイ中の現在地点カーソルの見せ方 */
internal enum class ReplayCursorStyle {
    /** 通常の移動手段アイコン（2D・全体・シネマなど） */
    STANDARD,

    /** 3D カーナビ専用の進行方向矢印パック（白円ベース＋ピンクの進行方向矢印） */
    NAVIGATION_ARROW
}

/**
 * リプレイ中に地図の上へ重ねて描く、今の地点の印の1フレーム分
 *
 * 地図のレイヤー（GeoJSON）で描くと、地図が印のデータを読み直すのを待つので、カメラより1〜数フレーム遅れて
 * 印がガタガタ揺れる。リプレイ中はカメラを動かしたのと同じフレームで画面の位置を求め、地図の上に重ねて描く。
 *
 * @property x 印の中心の、地図の中での位置（px）
 * @property y 印の中心の、地図の中での位置（px）
 * @property rotation アイコンを回す角度（度。画面の上が 0 で時計回り。上を向いた絵・ナビ矢印で使う）
 * @property flip 左右の向き（1 で絵のまま、-1 で反転。途中の値は向きを変えている途中）
 * @property style カーソルの見せ方（ナビ中は [ReplayCursorStyle.NAVIGATION_ARROW]）
 */
internal class ReplayCursorFrame(
    val x: Float,
    val y: Float,
    val cursor: MapCursor,
    val rotation: Float,
    val flip: Float,
    val style: ReplayCursorStyle = ReplayCursorStyle.STANDARD
)

/** 画面の上で進む向き（度。画面の上が 0 で時計回り。地図を回していれば、その分を引く） */
internal fun screenHeading(heading: Double?, mapBearing: Double): Double? = heading?.let { it - mapBearing }

/** ナビ矢印の向きを測るのに、画面に写す先の地点までの距離（真上から見たときの dp） */
internal const val NAV_ARROW_AHEAD_DP = 16.0

/** [from] から方角 [heading]（度）へ [meters] 進んだ地点（画面に写して向きを測るだけの、短い距離に使う） */
internal fun pointAhead(from: LatLng, heading: Double, meters: Double): LatLng {
    val rad = Math.toRadians(heading)
    val lat = from.latitude + meters * cos(rad) / METERS_PER_DEGREE
    val lng = GeoMath.normalizeLongitude(from.longitude + meters * sin(rad) / (METERS_PER_DEGREE * cos(Math.toRadians(from.latitude))))
    return LatLng(lat, lng)
}

private const val METERS_PER_DEGREE = 111_320.0

/** 画面の上の差 [dx]・[dy]（px。下が正）の向き（度。画面の上が 0 で時計回り。差がなければ null） */
internal fun projectedHeading(dx: Float, dy: Float): Double? =
    if (dx == 0f && dy == 0f) null else Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble()))

/** リプレイの表示モードと終了状態からカーソルの見せ方を決める */
internal fun replayCursorStyle(viewMode: ReplayViewMode, ended: Boolean): ReplayCursorStyle =
    if (!ended && viewMode == ReplayViewMode.NAVIGATION) ReplayCursorStyle.NAVIGATION_ARROW else ReplayCursorStyle.STANDARD

/**
 * ナビ矢印の回転角（度。0〜360 に正規化し、画面の上が 0 で時計回り）
 *
 * 進行方向が測れない瞬間（停車中・滞在直後など）は上向き（0°）を保つ。
 */
internal fun navigationArrowRotation(screenHeading: Double?): Float {
    val raw = screenHeading ?: return 0f
    if (!raw.isFinite()) return 0f
    val normalized = ((raw % 360.0) + 360.0) % 360.0
    return normalized.toFloat()
}

/**
 * 横向きの絵（右を向いた人・自転車）を、画面の上で進む向きに合わせて左右に反転する
 *
 * 左右どちらかへはっきり進んでいるときだけ向きを変え、上下へ進んでいる間は前の向きのまま（細かく揺れない）。
 * 向きを変えるときは [FLIP_MS] かけて絵を縮めてから広げる（くるっと振り向く）。最初の1回は、すぐその向きにする。
 */
internal class CursorFacing {
    private var target: Float? = null
    private var scale = 1f

    /** 画面の上で進む向き [screenHeading]（度。null なら向きを変えない）、前のフレームから [elapsedMs] 経ったときの左右の向き */
    fun update(screenHeading: Double?, elapsedMs: Long): Float {
        val sideways = screenHeading?.let { sin(Math.toRadians(it)) }
        val wanted = when {
            sideways == null -> target
            sideways > TURN_THRESHOLD -> 1f
            sideways < -TURN_THRESHOLD -> -1f
            // はっきり左右へ進んでいなければ、前の向きのまま（最初は、少しでも寄っている側）
            else -> target ?: if (sideways < 0) -1f else 1f
        } ?: return scale
        if (target == null) scale = wanted
        target = wanted
        val step = 2f * elapsedMs.coerceAtLeast(0) / FLIP_MS
        scale = if (abs(wanted - scale) <= step) wanted else scale + step * if (wanted > scale) 1f else -1f
        return scale
    }

    companion object {
        /** 左右へ進んでいるとみなす、横の向きの割合（sin。0.3 は真横から約 72° まで） */
        const val TURN_THRESHOLD = 0.3

        /** 向きを変えるのにかける時間 */
        const val FLIP_MS = 220f
    }
}

/** ナビ専用矢印カーソルの色（経路のテープのピンクとそろえ、白い丸の上でも読める濃さにする） */
private val NavArrowPink = Color(0xFFDB2263)
private val NavPuckBorder = Color(0xFFCBD5E1)

/**
 * リプレイの今の地点の印（[frame] が null なら何も描かない）。地図と同じ大きさで重ね、指の操作は拾わない
 *
 * - 通常: 地図のレイヤーの印と同じ（淡い輪、移動中は手段の色の丸と白いアイコン、それ以外は白い縁取りの点）
 * - ナビ: 白い円形パックの中に進行方向を向いたピンクの矢印を描く
 */
@Composable
internal fun ReplayCursorOverlay(frame: () -> ReplayCursorFrame?, modifier: Modifier = Modifier) {
    val discs = remember { HashMap<Int, ImageBitmap>() }
    val glyphs = remember { HashMap<MapCursorIcon, ImageBitmap>() }
    Canvas(modifier) {
        val f = frame() ?: return@Canvas
        val center = Offset(f.x, f.y)
        if (f.style == ReplayCursorStyle.NAVIGATION_ARROW) {
            drawNavigationArrowPuck(center, f.rotation)
            return@Canvas
        }
        val argb = try {
            android.graphics.Color.parseColor(f.cursor.colorHex)
        } catch (e: IllegalArgumentException) {
            return@Canvas
        }
        val color = Color(argb)
        val icon = f.cursor.icon
        drawCircle(color.copy(alpha = 0.25f), radius = (if (icon != null) 24 else 16).dp.toPx(), center = center)
        if (icon == null) {
            drawCircle(Color.White, radius = 11.dp.toPx(), center = center)
            drawCircle(color, radius = 8.dp.toPx(), center = center)
            return@Canvas
        }
        val disc = discs.getOrPut(argb) { MapMarkerImages.cursorDiscBitmap(argb, density).asImageBitmap() }
        val glyph = glyphs.getOrPut(icon) { MapMarkerImages.cursorGlyphBitmap(icon, density).asImageBitmap() }
        val topLeft = Offset(f.x - disc.width / 2f, f.y - disc.height / 2f)
        drawImage(disc, topLeft)
        rotate(f.rotation, pivot = center) {
            scale(scaleX = f.flip, scaleY = 1f, pivot = center) {
                drawImage(glyph, topLeft)
            }
        }
    }
}

/** 白円ベース＋ピンクの進行方向矢印のカーナビ風マーカーを描く */
private fun DrawScope.drawNavigationArrowPuck(center: Offset, rotation: Float) {
    val haloRadius = 26.dp.toPx()
    val puckRadius = 17.5.dp.toPx()
    val shadowOffsetY = 2.dp.toPx()
    val borderWidth = 1.25.dp.toPx()

    drawCircle(NavArrowPink.copy(alpha = 0.18f), radius = haloRadius, center = center)
    drawCircle(Color.Black.copy(alpha = 0.18f), radius = puckRadius + 0.5.dp.toPx(), center = Offset(center.x, center.y + shadowOffsetY))
    drawCircle(Color.White, radius = puckRadius, center = center)
    drawCircle(NavPuckBorder, radius = puckRadius, center = center, style = Stroke(width = borderWidth))

    // 上向き（0°）を基準にしたナビ矢印シェブロンを進行方向へ回転して描く
    val arrowHeight = 11.dp.toPx()
    val arrowHalfWidth = 8.5.dp.toPx()
    val tailY = 8.5.dp.toPx()
    val notchY = 4.dp.toPx()
    val path = Path().apply {
        moveTo(center.x, center.y - arrowHeight)
        lineTo(center.x + arrowHalfWidth, center.y + tailY)
        lineTo(center.x, center.y + notchY)
        lineTo(center.x - arrowHalfWidth, center.y + tailY)
        close()
    }
    rotate(rotation, pivot = center) {
        drawPath(path, color = NavArrowPink)
    }
}
