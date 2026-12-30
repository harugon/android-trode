package com.harugon.trode.ui.movie

import android.graphics.*
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MunicipalityMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

/** 通信できないときの地図。アプリに入っている国と市区町村の境界から、[OnlineTiles] と同じ色で描く */
internal class AtlasTiles(private val world: MunicipalityMap, private val japan: MunicipalityMap) : TileSource {
    override suspend fun load(id: TileId): Bitmap = withContext(Dispatchers.Default) {
        val window = TileWindow(id)
        crop(draw(id, window), window)
    }

    private fun draw(id: TileId, window: TileWindow): Bitmap {
        val w = TileWindow.WIDTH
        val h = window.height
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(SEA)
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        val size = TILE_PIXELS * 2.0.pow(id.z)
        val unit = MunicipalityMap.SCALE.toDouble()
        val cy = mercatorY(window.latitude)
        fun y(lat: Double) = (h / 2 + (mercatorY(lat) - cy) * size).toFloat()
        val labels = mutableListOf<Triple<Float, Float, String>>()
        val path = Path()
        for (layer in listOf(world, japan)) {
            val lines = layer.lines
            // 全国が入る広さで市区町村の境目を引くと、線だらけになる
            val borders = layer === world || id.z >= 7
            for (region in layer.municipalities) {
                val lon = region.labelX / unit
                val cx = GeoMath.longitudeDelta(window.longitude, lon)
                fun x(value: Double) = (w / 2 + (cx + GeoMath.longitudeDelta(lon, value)) / 360 * size).toFloat()
                for (area in region.areas) {
                    if (y(area.maxY / unit) > h || y(area.minY / unit) < 0) continue
                    if (x(area.minX / unit) > w || x(area.maxX / unit) < 0) continue
                    path.rewind()
                    path.fillType = Path.FillType.EVEN_ODD
                    for (ring in area.rings) {
                        var first = true
                        for (ref in ring) {
                            val line = if (ref < 0) ref.inv() else ref
                            val range = lines.start(line) until lines.end(line)
                            for (i in if (ref < 0) range.reversed() else range) {
                                val px = x(lines.x[i] / unit)
                                val py = y(lines.y[i] / unit)
                                if (first) path.moveTo(px, py) else path.lineTo(px, py)
                                first = false
                            }
                        }
                        path.close()
                    }
                    pen.style = Paint.Style.FILL
                    pen.color = LAND
                    canvas.drawPath(path, pen)
                    pen.style = Paint.Style.STROKE
                    pen.strokeWidth = 1.2f
                    pen.color = if (borders) BORDER else LAND
                    canvas.drawPath(path, pen)
                }
                if (borders && region.labelRadius / unit / 360 * size > 26) {
                    labels.add(Triple(x(lon), y(region.labelY / unit), region.name))
                }
            }
        }
        pen.style = Paint.Style.FILL
        pen.textAlign = Paint.Align.CENTER
        pen.color = LABEL
        pen.textSize = 19f
        val drawn = mutableListOf<RectF>()
        for ((px, py, name) in labels) {
            val radius = pen.measureText(name) / 2 + 18
            val bounds = RectF(px - radius, py - 28, px + radius, py + 14)
            if (drawn.none { RectF.intersects(it, bounds) }) {
                canvas.drawText(name, px, py, pen)
                drawn += bounds
            }
        }
        return bitmap
    }

    companion object {
        // RGB_565 にしても変わらない色にする（文字の下の影と色がずれて、縞が出ないように）
        const val SEA = 0xff080c18.toInt()
        private const val LAND = 0xff212839.toInt()
        private const val BORDER = 0xff394356.toInt()
        private const val LABEL = 0xff8e98aa.toInt()
    }
}
