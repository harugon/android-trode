package com.harugon.trode.ui.components

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Commute
import androidx.compose.material.icons.filled.DirectionsBoat
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Train
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import org.maplibre.android.maps.Style
import kotlin.math.roundToInt

/**
 * 地図の滞在のマーカーの種類（自宅・職場・そのほかの場所でアイコンを変える）
 */
enum class MapMarkerKind { HOME, WORK, PLACE }

/**
 * 地図の今の地点の印に入れる、移動手段のアイコン
 */
enum class MapCursorIcon(val vector: ImageVector, val facing: Facing) {
    WALK(Icons.AutoMirrored.Filled.DirectionsWalk, Facing.RIGHT),
    RUN(Icons.AutoMirrored.Filled.DirectionsRun, Facing.RIGHT),
    BICYCLE(Icons.AutoMirrored.Filled.DirectionsBike, Facing.RIGHT),
    CAR(Icons.Filled.DirectionsCar, Facing.FRONT),
    TRAIN(Icons.Filled.Train, Facing.FRONT),
    /** 車か電車か決めきれない乗り物（車と電車を並べた絵） */
    VEHICLE(Icons.Filled.Commute, Facing.FRONT),
    PLANE(Icons.Filled.Flight, Facing.UP),
    SHIP(Icons.Filled.DirectionsBoat, Facing.FRONT);

    /**
     * アイコンの絵が向いている向き（進む向きに合わせる方法が決まる）
     *
     * - [RIGHT]: 横から見た絵で右を向いている。画面の左へ進むときは左右を反転する
     * - [FRONT]: 正面から見た絵。向きは変えない
     * - [UP]: 上を向いた絵。進む方角へ回す
     */
    enum class Facing { RIGHT, FRONT, UP }
}

/**
 * 地図に描く画像（滞在のマーカーと、今の地点の移動手段のアイコン）
 *
 * マーカーは直径 20dp の丸を滞在の色で塗り、白い縁取りと白いアイコン（自宅は家、職場はかばん、そのほかは点）を重ねる。
 * アイコンで種類が分かるので、色だけには頼らない（形は丸にそろえて、地図を騒がしくしない）。
 * 引いた地図ではこの画像を使わず、小さな点だけを描く（MiniMapView の PLACE_DOTS_LAYER）。
 * 地図のレイヤーは画像の色を変えられないので、種類と色の組ごとに1枚ずつ作ってスタイルに登録する。
 */
internal object MapMarkerImages {
    /** マーカーの大きさ（影の余白を含む。丸は直径 20dp） */
    private const val MARKER_DP = 24f

    /** 影のために空ける余白 */
    private const val MARKER_PAD_DP = 2f

    /** 種類と色の組に対応する画像の名前（同じ組は1枚を使い回す） */
    fun imageName(kind: MapMarkerKind, colorHex: String): String =
        "marker-${kind.name.lowercase()}-${colorHex.removePrefix("#").uppercase()}"

    /** 今の地点の印の丸の大きさ（縁取りと影を含む） */
    private const val CURSOR_DP = 36f

    /** 移動手段のアイコンと色の組に対応する画像の名前 */
    fun cursorImageName(icon: MapCursorIcon, colorHex: String): String =
        "cursor-${icon.name.lowercase()}-${colorHex.removePrefix("#").uppercase()}"

    /** 今の地点の印に使う画像を、まだなければスタイルに登録する（アイコンのない印では何もしない） */
    fun ensureCursor(style: Style, cursor: MapCursor?, density: Float) {
        val icon = cursor?.icon ?: return
        val name = cursorImageName(icon, cursor.colorHex)
        if (style.getImage(name) != null) return
        val color = try {
            android.graphics.Color.parseColor(cursor.colorHex)
        } catch (e: IllegalArgumentException) {
            return
        }
        style.addImage(name, cursorBitmap(icon, color, density))
    }

    /** 移動手段の色の丸に、白い縁取りと白いアイコン（経路の色と同じなので、どの手段で動いているかが一目で分かる） */
    internal fun cursorBitmap(icon: MapCursorIcon, color: Int, density: Float): Bitmap {
        val bitmap = cursorDiscBitmap(color, density)
        val canvas = Canvas(bitmap)
        canvas.drawBitmap(cursorGlyphBitmap(icon, density), 0f, 0f, null)
        return bitmap
    }

    /** 今の地点の印の丸（影・白い縁取り・移動手段の色）。アイコンは [cursorGlyphBitmap] を重ねる */
    internal fun cursorDiscBitmap(color: Int, density: Float): Bitmap {
        val size = (CURSOR_DP * density).roundToInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = size / 2f
        val radius = c - 3f * density
        // 影は下へずらさず周りに広げる（飛行機はアイコンを回すので、ずらすと影が横や上に出る）
        canvas.drawCircle(c, c, radius + 0.3f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0x40000000
            maskFilter = BlurMaskFilter(1.5f * density, BlurMaskFilter.Blur.NORMAL)
        })
        canvas.drawCircle(c, c, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE })
        canvas.drawCircle(c, c, radius - 2.5f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
        return bitmap
    }

    /** 今の地点の印の、白い移動手段のアイコンだけ（丸と同じ大きさの透明な画像の真ん中。回す・反転するときはこれだけを動かす） */
    internal fun cursorGlyphBitmap(icon: MapCursorIcon, density: Float): Bitmap {
        val size = (CURSOR_DP * density).roundToInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = size / 2f
        val glyph = 20f * density
        Canvas(bitmap).drawPath(vectorPath(icon.vector, glyph, c - glyph / 2, c - glyph / 2), Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            style = Paint.Style.FILL
        })
        return bitmap
    }

    /** Material のアイコンの形を、[size] の正方形に収めた Path にする（[left]・[top] の位置へ置く） */
    private fun vectorPath(vector: ImageVector, size: Float, left: Float, top: Float): Path {
        val out = Path()
        fun collect(group: VectorGroup) {
            group.forEach { node ->
                when (node) {
                    is VectorPath -> out.addPath(node.pathData.toPath().asAndroidPath())
                    is VectorGroup -> collect(node)
                }
            }
        }
        collect(vector.root)
        out.transform(Matrix().apply {
            setScale(size / vector.viewportWidth, size / vector.viewportHeight)
            postTranslate(left, top)
        })
        return out
    }

    /** まだ登録していないマーカーの画像を、スタイルに登録する */
    fun ensure(style: Style, markers: List<MapMarker>, density: Float) {
        markers.map { it.kind to it.colorHex }.distinct().forEach { (kind, hex) ->
            val name = imageName(kind, hex)
            if (style.getImage(name) != null) return@forEach
            val color = try {
                android.graphics.Color.parseColor(hex)
            } catch (e: IllegalArgumentException) {
                return@forEach
            }
            style.addImage(name, markerBitmap(kind, color, density))
        }
    }

    private fun markerBitmap(kind: MapMarkerKind, color: Int, density: Float): Bitmap {
        val size = (MARKER_DP * density).roundToInt()
        val pad = MARKER_PAD_DP * density
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val c = size / 2f
        val radius = c - pad

        // 地図の上に浮いて見えるよう、下に少しずらした淡い影
        canvas.drawCircle(c, c + 0.6f * density, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = 0x33000000
            maskFilter = BlurMaskFilter(1.2f * density, BlurMaskFilter.Blur.NORMAL)
        })
        // 白い縁取り（どの地図の色の上でも輪郭が見える）と、滞在の色の丸
        canvas.drawCircle(c, c, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE })
        canvas.drawCircle(c, c, radius - 2f * density, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })

        drawGlyph(canvas, kind, c, c, radius * 1.0f)
        return bitmap
    }

    /** 形の中の白いアイコン（自宅は家、職場はかばん、そのほかは点） */
    private fun drawGlyph(canvas: Canvas, kind: MapMarkerKind, cx: Float, cy: Float, g: Float) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            style = Paint.Style.FILL
        }
        when (kind) {
            MapMarkerKind.HOME -> {
                val house = Path().apply {
                    moveTo(cx, cy - 0.5f * g)
                    lineTo(cx + 0.52f * g, cy - 0.04f * g)
                    lineTo(cx + 0.36f * g, cy - 0.04f * g)
                    lineTo(cx + 0.36f * g, cy + 0.46f * g)
                    lineTo(cx - 0.36f * g, cy + 0.46f * g)
                    lineTo(cx - 0.36f * g, cy - 0.04f * g)
                    lineTo(cx - 0.52f * g, cy - 0.04f * g)
                    close()
                }
                canvas.drawPath(house, fill)
            }
            MapMarkerKind.WORK -> {
                val r = 0.1f * g
                canvas.drawRoundRect(RectF(cx - 0.48f * g, cy - 0.2f * g, cx + 0.48f * g, cy + 0.42f * g), r, r, fill)
                canvas.drawRoundRect(
                    RectF(cx - 0.2f * g, cy - 0.4f * g, cx + 0.2f * g, cy - 0.14f * g), r, r,
                    Paint(fill).apply {
                        style = Paint.Style.STROKE
                        strokeWidth = 0.1f * g
                    }
                )
            }
            MapMarkerKind.PLACE -> canvas.drawCircle(cx, cy, 0.22f * g, fill)
        }
    }
}
