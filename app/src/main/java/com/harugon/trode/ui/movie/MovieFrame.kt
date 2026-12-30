package com.harugon.trode.ui.movie

import android.content.Context
import android.graphics.*
import kotlinx.coroutines.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlin.math.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.Locale

internal suspend fun loadMap(context: Context, track: MovieTrack, selection: MovieOptions): Bitmap = withTimeout(30_000) {
    val slice = track.mapSlice()
    MapLibre.getInstance(context)
    val options = MapSnapshotter.Options(track.format.videoWidth, slice.height)
        .withPixelRatio(1f)
        .withStyleBuilder(Style.Builder().fromUri(selection.custom?.styleUri(context) ?: selection.style.url))
        .withCameraPosition(CameraPosition.Builder()
            .target(LatLng(slice.latitude, track.longitude)).zoom(track.zoom + log2(1.5)).build())
        .withLogo(false).withAttribution(false)
    val map = suspendCancellableCoroutine { continuation ->
        val snapshot = MapSnapshotter(context, options)
        continuation.invokeOnCancellation {
            android.os.Handler(context.mainLooper).post { snapshot.cancel() }
        }
        snapshot.start({ continuation.resume(it.bitmap) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
    fillOutsideWorld(map, slice, track.format.videoHeight)
}

/** 世界の上下の外は、地図の端の1行を引き伸ばして埋める */
internal fun fillOutsideWorld(map: Bitmap, slice: MapSlice, height: Int): Bitmap {
    if (slice.height == height) return map
    val width = map.width
    val bottom = slice.top + slice.height
    return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawBitmap(map, 0f, slice.top.toFloat(), null)
        canvas.drawBitmap(map, Rect(0, 0, width, 1), Rect(0, 0, width, slice.top), null)
        canvas.drawBitmap(map, Rect(0, slice.height - 1, width, slice.height), Rect(0, bottom, width, height), null)
    }
}

// Each preview / encoder owns its trail. A backwards seek rebuilds just the visible prefix.
internal class MovieFrame(
    private val track: MovieTrack, private val map: Bitmap, private val options: MovieOptions
) {
    val format = track.format
    private val w = format.width.toFloat()
    private val h = format.height.toFloat()
    private val bounds = RectF(0f, 0f, w, h)
    private val trail = Bitmap.createBitmap(format.videoWidth, format.videoHeight, Bitmap.Config.ARGB_8888)
    private val history = Canvas(trail).apply { scale(1.5f, 1.5f) }
    private var painted = 0
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val dark = options.custom?.dark ?: (options.style == MovieMap.DARK || options.style == MovieMap.ATLAS)
    private val colors = if (dark)
        intArrayOf(0xffff558e.toInt(), 0xffffb44c.toInt(), 0xff42ecc5.toInt(), 0xff5ecaff.toInt())
    else intArrayOf(0xffd60056.toInt(), 0xffc04a00.toInt(), 0xff007858.toInt(), 0xff1452cc.toInt())
    private val months = IntArray(12) {
        Color.HSVToColor(floatArrayOf((335f + it * 30) % 360, 0.82f, if (dark) 1f else 0.72f))
    }
    private val ranks = track.regions.entries.sortedByDescending { it.value }.take(4)
    private val credit = if (options.custom != null) options.custom.credit + "   ·   MLIT Japan N03 (modified, CC BY 4.0)"
        else if (options.style == MovieMap.ATLAS) "Natural Earth   ·   MLIT Japan N03 (modified, CC BY 4.0)"
        else "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors   ·   MLIT Japan N03 (modified, CC BY 4.0)"
    private fun color(index: Int): Int {
        val leg = track.legs[index]
        return when (options.color) {
            TrailColor.MODE -> colors[leg.mode.ordinal]
            TrailColor.MONTH -> months[leg.date.substring(5, 7).toInt() - 1]
            TrailColor.PINK -> colors[0]
        }
    }

    private fun text(canvas: Canvas, value: String, x: Float, y: Float, size: Float,
                     maxWidth: Float, right: Boolean = false, color: Int = Color.WHITE) {
        label.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        label.textSize = size
        label.color = color
        val width = label.measureText(value)
        if (width > maxWidth) label.textSize *= maxWidth / width
        canvas.drawText(value, x, y, label)
    }

    private fun smooth(v: Float): Float {
        val t = v.coerceIn(0f, 1f)
        return t * t * (3 - 2*t)
    }

    private fun point(distance: Double, index: Int, axis: Int): Float {
        val start = if (index == 0) 0.0 else track.ends[index-1]
        val t = ((distance - start) / (track.ends[index] - start)).toFloat()
        val i = index * 4 + axis
        return track.lines[i] + (track.lines[i+2] - track.lines[i]) * t
    }

    // Sample in distance space so the camera is deterministic on seeks and export.
    private fun camera(canvas: Canvas, t: Float, x: Float, y: Float): Float {
        if (options.camera == CameraMode.OVERVIEW) return 1f
        var sx = 0f
        var sy = 0f
        for (i in -5..5) {
            val d = track.ends.last() * (t + i * 0.004f).coerceIn(0f, 1f)
            val index = track.segment(d)
            sx += point(d, index, 0) * (6 - abs(i))
            sy += point(d, index, 1) * (6 - abs(i))
        }
        val zoom = if (options.camera == CameraMode.FOLLOW) min(2.5f, track.maxCamera)
            else 1f + min(1.1f, track.maxCamera - 1f) * smooth(t / 0.14f) * smooth((1f - t) / 0.17f)
        fun offset(center: Float, cursor: Float, size: Float): Float {
            val margin = (size / 2 - 120) / zoom
            val focus = (center / 36).coerceIn(cursor - margin, cursor + margin)
            return (size / 2 - focus * zoom).coerceIn(size * (1 - zoom), 0f)
        }
        canvas.translate(offset(sx, x, w), offset(sy, y, h))
        canvas.scale(zoom, zoom)
        return zoom
    }

    fun draw(canvas: Canvas, fraction: Float) {
        val t = (fraction / if (options.ending) 0.84f else 1f).coerceIn(0f, 1f)
        val meters = track.ends.last() * t
        val index = track.segment(meters)
        val leg = track.legs[index]
        if (index < painted) {
            trail.eraseColor(Color.TRANSPARENT)
            painted = 0
        }
        while (painted < index) {
            val start = painted
            val tint = color(start)
            do { painted++ } while (painted < index && color(painted) == tint)
            ink.color = tint
            ink.strokeWidth = 4.5f
            history.drawLines(track.lines, start * 4, (painted-start) * 4, ink)
        }
        val x = point(meters, index, 0)
        val y = point(meters, index, 1)
        val tint = color(index)
        canvas.save()
        val zoom = camera(canvas, t, x, y)
        canvas.drawBitmap(map, null, bounds, filter)
        canvas.drawBitmap(trail, null, bounds, filter)
        ink.color = tint
        ink.strokeWidth = 4.5f
        canvas.drawLine(track.lines[index*4], track.lines[index*4+1], x, y, ink)
        ink.alpha = 68
        canvas.drawCircle(x, y, (22f + 5f * sin(fraction * 75f)) / zoom, ink)
        ink.color = Color.WHITE
        canvas.drawCircle(x, y, 12f / zoom, ink)
        ink.color = tint
        canvas.drawCircle(x, y, 8f / zoom, ink)
        canvas.restore()

        val panel = 0xe5101421.toInt()
        ink.color = panel
        canvas.drawRoundRect(24f, 24f, w-24, 106f, 22f, 22f, ink)
        ink.color = tint
        canvas.drawCircle(51f, 51f, 7f, ink)
        text(canvas, leg.date, 69f, 59f, 24f, 180f)
        text(canvas, leg.area?.let(options.range::label) ?: "Trode", 44f, 91f, 26f, w-345)
        text(canvas, leg.mode.label, w-45, 54f, 21f, 225f, true, 0xffc5cfdf.toInt())
        text(canvas, String.format(Locale.ROOT, "%,.2f km", meters / 1000), w-45, 91f, 32f, 265f, true)
        ink.color = panel
        canvas.drawRoundRect(24f, h-65, w-24, h-16, 15f, 15f, ink)
        ink.color = 0xff505665.toInt()
        canvas.drawLine(44f, h-54, w-44, h-54, ink)
        ink.color = tint
        canvas.drawLine(44f, h-54, 44 + (w-88)*t, h-54, ink)
        text(canvas, credit, 44f, h-29, 17f, w-88)
        if (options.ending && fraction > 0.84f) {
            val fade = smooth((fraction - 0.84f) / 0.04f)
            val left = w/2 - 288
            val top = h/2 - 62 - ranks.size * 24 + 26*(1-fade)
            canvas.saveLayerAlpha(left, top, left+576, top+124+ranks.size*48, (255*fade).toInt())
            ink.color = 0xf5101421.toInt()
            canvas.drawRoundRect(left, top, left+576, top+124+ranks.size*48, 30f, 30f, ink)
            text(canvas, txt(R.string.movie_summary, track.days, track.regions.size), left+32, top+50, 31f, 512f)
            text(canvas, track.legs.first().date + "   –   " + leg.date, left+32, top+88, 21f, 512f, color = 0xffbfc6da.toInt())
            ranks.forEachIndexed { i, region ->
                val baseline = top + 135 + i*48
                text(canvas, region.key, left+32, baseline, 24f, 285f)
                ink.color = colors[i]
                canvas.drawLine(left+330, baseline-9, left+330+125f*region.value/ranks.first().value, baseline-9, ink)
                text(canvas, txt(R.string.movie_days, region.value), left+544, baseline, 20f, 78f, true)
            }
            canvas.restore()
        }
    }
}
