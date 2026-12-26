package com.harugon.trode.simulation

import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimelineSegment
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.timeline.splitAtPositionGaps
import java.io.File
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * シミュレーション結果を地図に重ねて SVG に描く
 *
 * Android の単体テストは java.awt を参照できないため、画像ではなく SVG（テキスト）で書き出す。
 * ブラウザでそのまま開ける。背景は国土地理院の淡色地図タイルを埋め込む
 * （環境変数 SIMULATION_TILES=0 で無効化し、方眼のみにできる）。
 */
class SimulationRenderer(private val tileCacheDir: File) {

    data class Bounds(val minLat: Double, val maxLat: Double, val minLon: Double, val maxLon: Double)

    /**
     * パネルの下に描く、時刻ごとの値のグラフ（気圧・1分あたりの歩数など）
     *
     * @property highlight 色を付ける時間帯（地下にいた・歩いた時間など）
     */
    data class Chart(
        val title: String,
        val unit: String,
        val points: List<Pair<Long, Double>>,
        val highlight: List<LongRange> = emptyList(),
        val highlightLabel: String? = null
    )

    private val mapWidth = 1100
    private val mapHeight = 900
    private val panelWidth = 460
    private val zone = ZoneId.of("Asia/Tokyo")
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)

    private val modeColors = mapOf(
        MovementMode.WALKING to "#10B981",
        MovementMode.RUNNING to "#F59E0B",
        MovementMode.BICYCLE to "#45919C",
        MovementMode.VEHICLE to "#8B5CF6"
    )
    private val visitColor = "#6366F1"
    private val inferredColor = "#6B7280"
    private val coarseColor = "#F97316"
    private val rawColor = "#475569"
    private val rejectColor = "#DC2626"
    private val excludedColor = "#DB2777"

    fun render(
        file: File,
        title: String,
        description: List<String>,
        result: GpsSimulator.Result,
        segments: List<TimelineSegment>,
        bounds: Bounds,
        metrics: List<String>,
        chart: Chart? = null
    ) {
        val view = View.fit(bounds, mapWidth, mapHeight)
        val svg = StringBuilder()
        svg.append("""<svg xmlns="http://www.w3.org/2000/svg" width="${mapWidth + panelWidth}" height="$mapHeight" """)
            .append("""font-family="IPAGothic, 'Noto Sans CJK JP', 'Hiragino Sans', sans-serif">""").append('\n')
        svg.append("""<defs><clipPath id="map"><rect width="$mapWidth" height="$mapHeight"/></clipPath></defs>""").append('\n')
        svg.append("""<g clip-path="url(#map)">""").append('\n')

        drawBaseMap(svg, view)
        // 地図を少し薄くして重ね描きを見やすくする
        svg.append("""<rect width="$mapWidth" height="$mapHeight" fill="#fff" fill-opacity="0.4"/>""").append('\n')

        val adopted = result.locations.filter { it.isAdopted }
        val coarse = result.locations.filter { !it.isAdopted && it.rejectReason == "POOR_ACCURACY" }
        val rejected = result.locations.filter { !it.isAdopted && it.rejectReason != "POOR_ACCURACY" }

        // 1. 真の経路（黒の破線）
        svg.polyline(view, result.truth.map { it.second.lat to it.second.lon }, "#000", 2.0, opacity = 0.7, dash = "6 6")

        // 2. 粗い測位（地下の基地局測位）: 精度の円
        coarse.forEach { p ->
            val (x, y) = view.toPixel(p.latitude, p.longitude)
            val r = view.metersToPixels(p.accuracy!!.toDouble(), p.latitude)
            svg.circle(x, y, r, fill = coarseColor, fillOpacity = 0.07, stroke = coarseColor, strokeOpacity = 0.6, strokeWidth = 1.0)
            svg.circle(x, y, 3.0, fill = coarseColor)
        }

        // 判定結果: 滞在の半径（生の点の揺れが見えるよう、点より下に描く）
        segments.filterIsInstance<VisitSegment>().forEach { visit ->
            val (x, y) = view.toPixel(visit.latitude, visit.longitude)
            val r = max(view.metersToPixels(visit.radiusMeters, visit.latitude), 8.0)
            svg.circle(x, y, r, fill = visitColor, fillOpacity = 0.12, stroke = visitColor, strokeWidth = 2.5)
        }

        // 3. 生の採用点（灰色の点と線）: 揺れがそのまま見える
        svg.polyline(view, adopted.map { it.latitude to it.longitude }, "#64748B", 1.2, opacity = 0.6)
        adopted.forEach { p ->
            val (x, y) = view.toPixel(p.latitude, p.longitude)
            svg.circle(x, y, 2.5, fill = rawColor, fillOpacity = 0.8)
        }

        // 4. 判定結果: 移動（手段ごとの色）
        // 推定した区間（位置が取れず前後を直線で結んだところ）は灰色の破線にする（アプリの地図と同じ考え方）
        segments.filterIsInstance<TripSegment>().forEach { trip ->
            splitAtPositionGaps(trip.points).filter { it.size >= 2 }.forEach { run ->
                val points = run.map { it.latitude to it.longitude }
                svg.polyline(view, points, "#fff", 8.0)
                svg.polyline(view, points, modeColors.getValue(trip.mode), 5.0)
            }
            trip.inferredSpans.forEach { (a, b) ->
                svg.polyline(view, listOf(a.latitude to a.longitude, b.latitude to b.longitude), inferredColor, 5.0, dash = "14 10")
            }
        }

        // 5. 判定結果: 滞在の中心
        segments.filterIsInstance<VisitSegment>().forEach { visit ->
            val (x, y) = view.toPixel(visit.latitude, visit.longitude)
            svg.circle(x, y, 6.0, fill = visitColor, stroke = "#fff", strokeWidth = 2.0)
        }

        // 6. 保存はされたが、タイムラインの計算で跳びとして除いた点
        val used = segments.flatMap { segment ->
            when (segment) {
                is VisitSegment -> segment.points
                is TripSegment -> segment.points
                is GapSegment -> emptyList()
            }
        }.map { it.fixTime }.toSet()
        val first = segments.minOfOrNull { it.startTime } ?: 0L
        val last = segments.maxOfOrNull { it.endTime } ?: 0L
        adopted.filter { it.fixTime !in used && it.fixTime in first..last }.forEach { p ->
            val (x, y) = view.toPixel(p.latitude, p.longitude)
            svg.circle(x, y, 7.0, fill = excludedColor, fillOpacity = 0.15, stroke = excludedColor, strokeWidth = 2.5)
        }

        // 7. 保存時に却下された点（ワープ・時刻の問題）
        rejected.forEach { p ->
            val (x, y) = view.toPixel(p.latitude, p.longitude)
            svg.cross(x, y, rejectColor)
        }

        drawScaleBar(svg, view, bounds)
        drawLegend(svg)
        svg.text(10.0, mapHeight - 10.0, "地図: 国土地理院（淡色地図）", 12, color = "#3C3C3C")
        svg.append("</g>\n")

        drawPanel(svg, title, description, segments, metrics, result)
        chart?.let { drawChart(svg, it) }
        svg.append("</svg>\n")
        file.parentFile.mkdirs()
        file.writeText(svg.toString())
    }

    // ============================================================
    // 右側のパネル（アプリのタイムラインと同じ判定結果）
    // ============================================================

    private fun drawPanel(
        svg: StringBuilder,
        title: String,
        description: List<String>,
        segments: List<TimelineSegment>,
        metrics: List<String>,
        result: GpsSimulator.Result
    ) {
        val x0 = mapWidth.toDouble()
        svg.append("""<rect x="$x0" width="$panelWidth" height="$mapHeight" fill="#F8FAFC"/>""")
        svg.append("""<rect x="$x0" width="1" height="$mapHeight" fill="#E2E8F0"/>""").append('\n')

        var y = 40.0
        svg.text(x0 + 24, y, title, 22, bold = true, color = "#0F172A")
        y += 28
        description.forEach { svg.text(x0 + 24, y, it, 14, color = "#475569"); y += 20 }

        y += 16
        svg.text(x0 + 24, y, "タイムライン（アプリの判定結果）", 16, bold = true, color = "#0F172A")
        y += 14

        segments.forEach { segment ->
            y += 30
            val (color, label, detail) = when (segment) {
                is VisitSegment -> Triple(visitColor, "滞在", duration(segment.durationMs))
                is TripSegment -> {
                    val inferredMs = segment.inferredSpans.sumOf { (a, b) -> b.fixTime - a.fixTime }
                    val partial = if (segment.inference == null && inferredMs > 0) "（推定${duration(inferredMs)}）" else ""
                    Triple(
                        if (segment.inference != null) inferredColor else modeColors.getValue(segment.mode),
                        segment.displayLabel,
                        "${duration(segment.durationMs)}・${distance(segment.distanceMeters)}$partial"
                    )
                }
                is GapSegment -> Triple("#9CA3AF", "記録なし", duration(segment.durationMs))
            }
            svg.circle(x0 + 33, y - 5, 7.0, fill = color)
            svg.text(
                x0 + 50, y,
                "${timeFormat.format(Instant.ofEpochMilli(segment.startTime))}–${timeFormat.format(Instant.ofEpochMilli(segment.endTime))}",
                13, color = "#64748B"
            )
            svg.text(x0 + 150, y, label, 15, bold = true, color = "#0F172A")
            svg.text(x0 + 290, y, detail, 14, color = "#475569")
        }

        y += 44
        svg.text(x0 + 24, y, "数値", 16, bold = true, color = "#0F172A")
        val adopted = result.locations.count { it.isAdopted }
        val coarse = result.locations.count { !it.isAdopted && it.rejectReason == "POOR_ACCURACY" }
        val rejected = result.locations.size - adopted - coarse
        (listOf("測位点 ${result.locations.size}点（採用 $adopted / 粗い測位 $coarse / 却下 $rejected）") + metrics)
            .forEach { y += 22; svg.text(x0 + 24, y, it, 14, color = "#334155") }
    }

    private fun drawChart(svg: StringBuilder, chart: Chart) {
        if (chart.points.size < 2) return
        val left = mapWidth + 24.0
        val width = panelWidth - 48.0
        val height = 130.0
        val top = mapHeight - height - 40.0
        val t0 = chart.points.first().first
        val t1 = chart.points.last().first
        val lo = chart.points.minOf { it.second }
        val hi = chart.points.maxOf { it.second }
        val pad = max((hi - lo) * 0.08, 0.05)
        val vMin = lo - pad
        val vMax = hi + pad
        fun x(t: Long) = left + (t - t0).toDouble() / max(t1 - t0, 1) * width
        fun y(v: Double) = top + (vMax - v) / (vMax - vMin) * height

        svg.text(left, top - 12, chart.title, 15, bold = true, color = "#0F172A")
        svg.append("""<rect x="${f(left)}" y="${f(top)}" width="${f(width)}" height="${f(height)}" fill="#fff" stroke="#CBD5E1"/>""").append('\n')
        chart.highlight.forEach { range ->
            val a = x(range.first.coerceIn(t0, t1))
            val b = x(range.last.coerceIn(t0, t1))
            svg.append("""<rect x="${f(a)}" y="${f(top)}" width="${f(b - a)}" height="${f(height)}" fill="$coarseColor" fill-opacity="0.15"/>""").append('\n')
        }
        svg.append("<polyline fill=\"none\" stroke=\"#0F172A\" stroke-width=\"1.5\" points=\"")
        chart.points.forEach { (t, v) -> svg.append(f(x(t))).append(',').append(f(y(v))).append(' ') }
        svg.append("\"/>\n")
        chart.points.forEach { (t, v) -> svg.circle(x(t), y(v), 1.8, fill = "#0F172A") }

        // 値の幅は枠の外（題の右）に出す（枠の中に書くと線と重なる）
        svg.append("<text x=\"${f(left + width)}\" y=\"${f(top - 12)}\" font-size=\"12\" fill=\"#64748B\" text-anchor=\"end\">")
            .append(escape(String.format(Locale.US, "%.1f〜%.1f %s", lo, hi, chart.unit))).append("</text>\n")
        svg.text(left, top + height + 16, timeFormat.format(Instant.ofEpochMilli(t0)), 11, color = "#64748B")
        svg.text(left + width - 30, top + height + 16, timeFormat.format(Instant.ofEpochMilli(t1)), 11, color = "#64748B")
        chart.highlightLabel?.let {
            svg.rect(left + 60, top + height + 6, 12.0, 12.0, coarseColor, 0.3)
            svg.text(left + 78, top + height + 16, it, 11, color = "#64748B")
        }
    }

    private fun StringBuilder.rect(x: Double, y: Double, w: Double, h: Double, fill: String, opacity: Double) {
        append("<rect x=\"${f(x)}\" y=\"${f(y)}\" width=\"${f(w)}\" height=\"${f(h)}\" fill=\"$fill\" fill-opacity=\"$opacity\"/>\n")
    }

    private fun drawLegend(svg: StringBuilder) {
        val items = listOf<Pair<String, (Double, Double) -> Unit>>(
            "真の経路" to { x, y -> svg.line(x, y, x + 28, y, "#000", 2.0, dash = "6 6") },
            "生の測位点（採用）" to { x, y -> svg.circle(x + 14, y, 3.0, fill = rawColor) },
            "保存時に却下（ワープ等）" to { x, y -> svg.cross(x + 14, y, rejectColor) },
            "判定で除外した跳び" to { x, y ->
                svg.circle(x + 14, y, 6.0, fill = excludedColor, fillOpacity = 0.15, stroke = excludedColor, strokeWidth = 2.5)
            },
            "粗い測位（地下）と精度円" to { x, y ->
                svg.circle(x + 14, y, 8.0, fill = coarseColor, fillOpacity = 0.07, stroke = coarseColor, strokeWidth = 1.5)
            },
            "判定: 滞在（半径）" to { x, y ->
                svg.circle(x + 14, y, 8.0, fill = visitColor, fillOpacity = 0.18, stroke = visitColor, strokeWidth = 2.5)
            },
            "判定: 移動（色=手段）" to { x, y ->
                svg.line(x, y, x + 12, y, modeColors.getValue(MovementMode.WALKING), 5.0)
                svg.line(x + 16, y, x + 28, y, modeColors.getValue(MovementMode.VEHICLE), 5.0)
            },
            "判定: 推定の区間（直線）" to { x, y -> svg.line(x, y, x + 28, y, inferredColor, 5.0, dash = "8 5", cap = "butt") }
        )
        val boxH = 18 + items.size * 24
        svg.append("""<rect x="14" y="14" width="230" height="$boxH" rx="6" fill="#fff" fill-opacity="0.9" stroke="#CBD5E1"/>""")
            .append('\n')
        items.forEachIndexed { i, (label, icon) ->
            val y = 36.0 + i * 24
            icon(26.0, y - 4)
            svg.text(66.0, y, label, 13, color = "#1E293B")
        }
    }

    private fun drawScaleBar(svg: StringBuilder, view: View, bounds: Bounds) {
        val lat = (bounds.minLat + bounds.maxLat) / 2
        val candidates = listOf(50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0)
        val meters = candidates.lastOrNull { view.metersToPixels(it, lat) <= 220 } ?: 50.0
        val px = view.metersToPixels(meters, lat)
        val x = mapWidth - px - 30
        val y = mapHeight - 30.0
        svg.append("""<rect x="${f(x - 10)}" y="${f(y - 24)}" width="${f(px + 20)}" height="34" fill="#fff" fill-opacity="0.85"/>""")
        svg.line(x, y, x + px, y, "#1E293B", 3.0)
        svg.line(x, y - 6, x, y + 4, "#1E293B", 3.0)
        svg.line(x + px, y - 6, x + px, y + 4, "#1E293B", 3.0)
        svg.text(x, y - 8, if (meters >= 1000) "${(meters / 1000).toInt()}km" else "${meters.toInt()}m", 13, color = "#1E293B")
    }

    // ============================================================
    // 背景地図（国土地理院タイル）
    // ============================================================

    private fun drawBaseMap(svg: StringBuilder, view: View) {
        svg.append("""<rect width="$mapWidth" height="$mapHeight" fill="#F2F2EE"/>""").append('\n')
        val useTiles = System.getenv("SIMULATION_TILES") != "0"
        val n = 2.0.pow(view.zoom)
        val firstX = floor(view.originX / 256).toInt()
        val firstY = floor(view.originY / 256).toInt()
        val lastX = floor((view.originX + mapWidth) / 256).toInt()
        val lastY = floor((view.originY + mapHeight) / 256).toInt()
        for (tx in firstX..lastX) for (ty in firstY..lastY) {
            if (tx < 0 || ty < 0 || tx >= n || ty >= n) continue
            val dx = tx * 256 - view.originX
            val dy = ty * 256 - view.originY
            val tile = if (useTiles) loadTile(view.zoom, tx, ty) else null
            if (tile != null) {
                svg.append("""<image x="${f(dx)}" y="${f(dy)}" width="256" height="256" href="data:image/png;base64,""")
                    .append(Base64.getEncoder().encodeToString(tile)).append("\"/>\n")
            } else {
                svg.append("""<rect x="${f(dx)}" y="${f(dy)}" width="256" height="256" fill="none" stroke="#E1E1DC"/>""").append('\n')
            }
        }
    }

    private fun loadTile(z: Int, x: Int, y: Int): ByteArray? {
        val cached = File(tileCacheDir, "pale/$z/$x/$y.png")
        return try {
            if (!cached.exists()) {
                cached.parentFile.mkdirs()
                URI("https://cyberjapandata.gsi.go.jp/xyz/pale/$z/$x/$y.png").toURL().openStream().use { input ->
                    cached.outputStream().use { input.copyTo(it) }
                }
            }
            cached.readBytes()
        } catch (e: Exception) {
            null
        }
    }

    // ============================================================
    // SVG の部品
    // ============================================================

    private fun f(v: Double) = String.format(Locale.US, "%.1f", v)

    private fun StringBuilder.polyline(
        view: View,
        points: List<Pair<Double, Double>>,
        color: String,
        width: Double,
        opacity: Double = 1.0,
        dash: String? = null
    ) {
        if (points.size < 2) return
        append("<polyline fill=\"none\" stroke=\"$color\" stroke-width=\"$width\" stroke-opacity=\"$opacity\" ")
        append("stroke-linecap=\"round\" stroke-linejoin=\"round\"")
        dash?.let { append(" stroke-dasharray=\"$it\"") }
        append(" points=\"")
        points.forEach { (lat, lon) ->
            val (x, y) = view.toPixel(lat, lon)
            append(f(x)).append(',').append(f(y)).append(' ')
        }
        append("\"/>\n")
    }

    private fun StringBuilder.circle(
        x: Double, y: Double, r: Double,
        fill: String = "none", fillOpacity: Double = 1.0,
        stroke: String? = null, strokeOpacity: Double = 1.0, strokeWidth: Double = 1.0
    ) {
        append("<circle cx=\"${f(x)}\" cy=\"${f(y)}\" r=\"${f(r)}\" fill=\"$fill\" fill-opacity=\"$fillOpacity\"")
        stroke?.let { append(" stroke=\"$it\" stroke-opacity=\"$strokeOpacity\" stroke-width=\"$strokeWidth\"") }
        append("/>\n")
    }

    private fun StringBuilder.line(
        x1: Double, y1: Double, x2: Double, y2: Double,
        color: String, width: Double, dash: String? = null, cap: String = "round"
    ) {
        append("<line x1=\"${f(x1)}\" y1=\"${f(y1)}\" x2=\"${f(x2)}\" y2=\"${f(y2)}\" stroke=\"$color\" stroke-width=\"$width\" stroke-linecap=\"$cap\"")
        dash?.let { append(" stroke-dasharray=\"$it\"") }
        append("/>\n")
    }

    private fun StringBuilder.cross(x: Double, y: Double, color: String) {
        line(x - 6, y - 6, x + 6, y + 6, color, 2.5)
        line(x - 6, y + 6, x + 6, y - 6, color, 2.5)
    }

    private fun StringBuilder.text(x: Double, y: Double, text: String, size: Int, bold: Boolean = false, color: String) {
        append("<text x=\"${f(x)}\" y=\"${f(y)}\" font-size=\"$size\" fill=\"$color\"")
        if (bold) append(" font-weight=\"bold\"")
        append('>').append(escape(text)).append("</text>\n")
    }

    private fun escape(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun duration(ms: Long): String {
        val minutes = ms / 60_000
        return if (minutes < 60) "${minutes}分" else "${minutes / 60}時間${minutes % 60}分"
    }

    private fun distance(meters: Double): String =
        if (meters < 1000) "${meters.toInt()}m" else String.format(Locale.US, "%.1fkm", meters / 1000)

    /**
     * Webメルカトルの表示範囲
     */
    class View(val zoom: Int, val originX: Double, val originY: Double) {
        fun toPixel(lat: Double, lon: Double): Pair<Double, Double> {
            val (wx, wy) = world(lat, lon, zoom)
            return (wx - originX) to (wy - originY)
        }

        fun metersToPixels(meters: Double, lat: Double): Double {
            val worldSize = 256 * 2.0.pow(zoom)
            return meters * worldSize / (40_075_016.686 * cos(Math.toRadians(lat)))
        }

        companion object {
            fun world(lat: Double, lon: Double, zoom: Int): Pair<Double, Double> {
                val size = 256 * 2.0.pow(zoom)
                val x = (lon + 180) / 360 * size
                val latRad = Math.toRadians(lat)
                val y = (1 - ln(tan(latRad) + 1 / cos(latRad)) / PI) / 2 * size
                return x to y
            }

            fun fit(bounds: Bounds, width: Int, height: Int): View {
                for (z in 18 downTo 3) {
                    val (x1, y1) = world(bounds.maxLat, bounds.minLon, z)
                    val (x2, y2) = world(bounds.minLat, bounds.maxLon, z)
                    if (x2 - x1 <= width * 0.9 && y2 - y1 <= height * 0.9) {
                        val cx = (x1 + x2) / 2
                        val cy = (y1 + y2) / 2
                        return View(z, cx - width / 2.0, cy - height / 2.0)
                    }
                }
                val (x, y) = world((bounds.minLat + bounds.maxLat) / 2, (bounds.minLon + bounds.maxLon) / 2, 3)
                return View(3, x - width / 2.0, y - height / 2.0)
            }
        }
    }

    companion object {
        fun boundsOf(points: List<Pair<Double, Double>>, paddingM: Double = 80.0): Bounds {
            val minLat = points.minOf { it.first }
            val maxLat = points.maxOf { it.first }
            val minLon = points.minOf { it.second }
            val maxLon = points.maxOf { it.second }
            val padLat = paddingM / 111_320.0
            val padLon = paddingM / (111_320.0 * cos(Math.toRadians((minLat + maxLat) / 2)))
            return Bounds(minLat - padLat, maxLat + padLat, minLon - padLon, maxLon + padLon)
        }
    }
}
