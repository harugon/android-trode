package com.harugon.trode.ui.movie

import android.content.Context
import android.graphics.*
import kotlinx.coroutines.*
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import com.harugon.trode.map.MapStyle
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.util.Locale

internal suspend fun loadMap(context: Context, track: MovieTrack, style: MapStyle): Bitmap = withTimeout(30_000) {
    MapLibre.getInstance(context)
    val options = MapSnapshotter.Options(SIZE, SIZE)
        .withPixelRatio(1f)
        .withStyleBuilder(Style.Builder().fromUri(style.styleUriBase))
        .withCameraPosition(CameraPosition.Builder()
            .target(LatLng(track.latitude, track.longitude)).zoom(track.zoom).build())
        .withLogo(false).withAttribution(false)
    suspendCancellableCoroutine { continuation ->
        val snapshot = MapSnapshotter(context, options)
        continuation.invokeOnCancellation {
            android.os.Handler(context.mainLooper).post { snapshot.cancel() }
        }
        snapshot.start({ continuation.resume(it.bitmap) }, { continuation.resumeWithException(IllegalStateException(it)) })
    }
}

// Each preview / encoder owns its trail. A backwards seek rebuilds just the visible prefix.
internal class MovieFrame(private val track: MovieTrack, private val map: Bitmap, style: MapStyle) {
    private val credit = if (style == MapStyle.GSI_PALE) "地理院タイル（国土地理院）を加工して作成"
        else "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
    private val trail = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
    private val history = Canvas(trail)
    private var painted = 0
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xffe00068.toInt()
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val bounds = Rect(0, 0, SIZE, SIZE)

    fun draw(canvas: Canvas, fraction: Float) {
        val meters = track.ends.last() * fraction.coerceIn(0f, 1f)
        val index = track.segment(meters)
        if (index < painted) {
            trail.eraseColor(Color.TRANSPARENT)
            painted = 0
        }
        val lines = track.lines
        if (index > painted) {
            history.drawLines(lines, painted * 4, (index - painted) * 4, ink)
            painted = index
        }
        canvas.drawBitmap(map, null, bounds, null)
        canvas.drawBitmap(trail, null, bounds, null)
        val start = if (index == 0) 0.0 else track.ends[index - 1]
        val t = ((meters - start) / (track.ends[index] - start)).toFloat()
        val k = index * 4
        val x = lines[k] + (lines[k+2] - lines[k]) * t
        val y = lines[k+1] + (lines[k+3] - lines[k+1]) * t
        canvas.drawLine(lines[k], lines[k+1], x, y, ink)
        label.color = Color.WHITE
        canvas.drawCircle(x, y, 13f, label)
        canvas.drawCircle(x, y, 9f, ink)
        label.color = 0xe6191821.toInt()
        canvas.drawRoundRect(20f, 20f, 700f, 80f, 22f, 22f, label)
        canvas.drawRoundRect(12f, 677f, 708f, 712f, 12f, 12f, label)
        label.color = Color.WHITE
        label.textSize = 30f
        label.textAlign = Paint.Align.LEFT
        canvas.drawText(track.dates[index], 42f, 61f, label)
        label.textAlign = Paint.Align.RIGHT
        canvas.drawText(String.format(Locale.ROOT, "%.2f km", meters / 1000), 676f, 61f, label)
        label.textAlign = Paint.Align.CENTER
        label.textSize = 18f
        canvas.drawText("Trode   ·   $credit", 360f, 701f, label)
    }
}
