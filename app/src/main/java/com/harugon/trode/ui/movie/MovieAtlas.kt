package com.harugon.trode.ui.movie

import android.graphics.*
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MunicipalityMap
import kotlin.math.*

// Offline overview drawn in the same Web Mercator viewport as the online snapshot.
internal fun movieAtlas(track: MovieTrack, world: MunicipalityMap, japan: MunicipalityMap): Bitmap {
    val w = track.format.videoWidth
    val h = track.format.videoHeight
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    pen.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xff081628.toInt(), 0xff08334a.toInt(), Shader.TileMode.CLAMP)
    canvas.drawPaint(pen)
    pen.shader = null
    val scale = 768 * 2.0.pow(track.zoom) / 360
    val unit = MunicipalityMap.SCALE.toDouble()
    fun mercator(y: Double) = Math.toDegrees(asinh(tan(Math.toRadians(y.coerceIn(-85.05, 85.05)))))
    val cy = mercator(track.latitude)
    fun y(lat: Double) = (h/2 + (cy - mercator(lat)) * scale).toFloat()
    val labels = mutableListOf<Triple<Float, Float, String>>()
    val path = Path()
    for (layer in listOf(world, japan)) {
        val lines = layer.lines
        for (region in layer.municipalities) {
            val lon = region.labelX / unit
            val cx = GeoMath.longitudeDelta(track.longitude, lon)
            fun x(value: Double) = (w/2 + (cx + GeoMath.longitudeDelta(lon, value)) * scale).toFloat()
            for (area in region.areas) {
                if (y(area.maxY/unit) > h || y(area.minY/unit) < 0) continue
                if (x(area.minX/unit) > w || x(area.maxX/unit) < 0) continue
                path.rewind()
                path.fillType = Path.FillType.EVEN_ODD
                for (ring in area.rings) {
                    var first = true
                    for (ref in ring) {
                        val line = if (ref < 0) ref.inv() else ref
                        val range = lines.start(line) until lines.end(line)
                        for (i in if (ref < 0) range.reversed() else range) {
                            val px = x(lines.x[i]/unit)
                            val py = y(lines.y[i]/unit)
                            if (first) path.moveTo(px, py) else path.lineTo(px, py)
                            first = false
                        }
                    }
                    path.close()
                }
                pen.style = Paint.Style.FILL
                pen.color = if (layer === japan) 0xff243749.toInt() else 0xff1d3044.toInt()
                canvas.drawPath(path, pen)
                pen.style = Paint.Style.STROKE
                pen.strokeWidth = 1.6f
                pen.color = 0xff41596b.toInt()
                canvas.drawPath(path, pen)
            }
            val px = x(lon)
            val py = y(region.labelY/unit)
            if (px in 80f..(w-80f) && py in 80f..(h-80f) && region.labelRadius / unit * scale > 31) {
                labels.add(Triple(px,py,region.name))
            }
        }
    }
    pen.style = Paint.Style.FILL
    pen.color = 0x234db3cd
    for (i in 0..w step 48) for (j in 0..h step 48) canvas.drawCircle(i.toFloat(), j.toFloat(), 1.5f, pen)
    pen.textAlign = Paint.Align.CENTER
    pen.color = 0xff91a9bd.toInt()
    pen.textSize = 20f
    val drawn = mutableListOf<RectF>()
    for ((px,py,name) in labels) {
        val radius = pen.measureText(name)/2 + 18
        val bounds = RectF(px-radius, py-28, px+radius, py+14)
        if (drawn.none { RectF.intersects(it, bounds) }) {
            canvas.drawText(name, px, py, pen)
            drawn += bounds
        }
    }
    return bitmap
}
