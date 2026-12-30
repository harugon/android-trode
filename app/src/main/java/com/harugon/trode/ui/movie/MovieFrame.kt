package com.harugon.trode.ui.movie

import android.graphics.*
import com.harugon.trode.R
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import java.io.IOException
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.*

/**
 * 旅のムービーの1コマを描く（画面の再生と MP4 の書き出しで同じものを使う）
 *
 * @param dark 背景の地図が暗いか（線と文字の色を決める）
 * @param credit 背景の地図の出典
 */
internal class MovieFrame(
    val track: MovieTrack, val format: MovieFormat, val tiles: MovieTiles, private val visits: MovieVisits,
    private val dark: Boolean, private val credit: String
) {
    private val camera = MovieCamera(track, format, visits.regions.isNotEmpty())
    private val w = format.width.toFloat()
    private val h = format.height.toFloat()
    private val mainEnd = MovieTrack.INTRO + track.body

    private val ink = if (dark) 0xfff4f6fa.toInt() else 0xff15181e.toInt()
    private val sub = if (dark) 0xffb3bac7.toInt() else 0xff4a5160.toInt()
    private val halo = if (dark) AtlasTiles.SEA else Color.WHITE
    private val colors = if (dark) intArrayOf(0xff5ecaff.toInt(), 0xffffb44c.toInt(), 0xff42ecc5.toInt(), 0xffff6a9c.toInt())
        else intArrayOf(0xff1452cc.toInt(), 0xffc04a00.toInt(), 0xff007858.toInt(), 0xffd60056.toInt())

    private val image = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val shadeTop = RadialGradient(0f, 0f, 1f, shade(), SHADE_STOPS, Shader.TileMode.CLAMP)

    private val year = DateTimeFormatter.ofPattern(txt(R.string.movie_pattern_year), textLocale())
    private val day = DateTimeFormatter.ofPattern(txt(R.string.movie_pattern_day), textLocale())
    private val weekday = DateTimeFormatter.ofPattern(txt(R.string.movie_pattern_weekday), textLocale())
    private val cellLabels = DateTimeFormatter.ofPattern(
        when (track.cells.first().unit) {
            ChronoUnit.DAYS -> "M/d"
            ChronoUnit.MONTHS -> txt(R.string.movie_pattern_month)
            else -> txt(R.string.movie_pattern_year)
        }, textLocale()
    ).let { pattern -> track.cells.map { pattern.format(it.first) } }

    /** 色ごとの線（x0, y0, x1, y1 の繰り返し。[originX]・[originY] を原点に、[UNIT] 分の1を単位とする） */
    private val originX = (track.west + track.east) / 2
    private val originY = (track.north + track.south) / 2
    private val lines: Array<FloatArray>

    /** 移動ごとの、[lines] の中での始まり（数） */
    private val offsets = IntArray(track.moves.size)

    /** 移動 i より前にある、その色の線の数 */
    private val before = Array(MoveKind.entries.size) { IntArray(track.moves.size + 1) }

    init {
        val counts = IntArray(MoveKind.entries.size)
        for ((i, move) in track.moves.withIndex()) {
            for (kind in counts.indices) before[kind][i] = counts[kind]
            offsets[i] = counts[move.kind.ordinal]
            counts[move.kind.ordinal] += move.size - 1
        }
        for (kind in counts.indices) before[kind][track.moves.size] = counts[kind]
        lines = Array(counts.size) { FloatArray(counts[it] * 4) }
        for ((i, move) in track.moves.withIndex()) {
            val out = lines[move.kind.ordinal]
            var at = offsets[i] * 4
            for (j in 1 until move.size) {
                out[at++] = unitX(move.x[j - 1])
                out[at++] = unitY(move.y[j - 1])
                out[at++] = unitX(move.x[j])
                out[at++] = unitY(move.y[j])
            }
        }
    }

    private val kinds = MoveKind.entries.filter { lines[it.ordinal].isNotEmpty() }

    private fun unitX(x: Double) = ((x - originX) * UNIT).toFloat()
    private fun unitY(y: Double) = ((y - originY) * UNIT).toFloat()

    private fun shade() = SHADE_ALPHA.map { a -> (halo and 0xffffff) or ((a * if (dark) 0.85f else 0.75f) * 255).toInt().shl(24) }.toIntArray()

    /** [seconds] のコマを描くのに使う地図 */
    fun tilesAt(seconds: Double): List<TileId> {
        val view = camera.at(seconds)
        return MovieTiles.levels(view).flatMap { MovieTiles.visible(view, format, it.first) }
    }

    /** [seconds] から [ahead] 秒の間に使う地図のうち、次に読むもの */
    fun nextTile(seconds: Double, ahead: Double): TileId? {
        val needed = mutableSetOf<TileId>()
        var t = seconds
        // 持っておける枚数を超えて先を読むと、いま使うものが追い出される
        while (t <= min(track.total, seconds + ahead) && needed.size < MovieTiles.CAPACITY * 2 / 3) {
            val visible = tilesAt(t)
            visible.firstOrNull(tiles::wanted)?.let { return it }
            needed += visible
            t += 0.25
        }
        return null
    }

    /** [seconds] のコマを描くのに使う地図を、すべて読み込む（失敗したら、もう一度だけ試す） */
    suspend fun prepare(seconds: Double) {
        for (id in tilesAt(seconds)) if (tiles[id] == null) {
            try {
                tiles.load(id)
            } catch (_: IOException) {
                tiles.load(id)
            }
        }
    }

    fun draw(canvas: Canvas, seconds: Double) {
        val view = camera.at(seconds)
        val now = track.at(seconds)
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        drawMap(canvas, view)
        drawTrail(canvas, view, now)
        if (seconds < mainEnd + 0.4) drawHead(canvas, view, now, seconds)
        // 地名や線と重なっても読めるように、文字の下だけ地図をやわらかく沈める
        shadeAt(canvas, 0f, 0f, 520f, 300f)
        shadeAt(canvas, w / 2, h, w * 0.8f, 150f)
        if (visits.regions.isNotEmpty()) drawVisits(canvas, seconds - mainEnd)
        drawTexts(canvas, now, seconds)
        canvas.restore()
    }

    private fun drawMap(canvas: Canvas, view: MovieView) {
        canvas.drawColor(halo)
        val scale = TILE * 2.0.pow(view.zoom)
        val target = RectF()
        val source = Rect()
        for ((index, level) in MovieTiles.levels(view).withIndex()) {
            val (z, alpha) = level
            val size = scale / (1 shl z)
            image.alpha = (alpha * 255).roundToInt()
            for (id in MovieTiles.visible(view, format, z)) {
                val left = w / 2 + (id.x.toDouble() / (1 shl z) - view.x) * scale
                val top = h / 2 + (id.y.toDouble() / (1 shl z) - view.y) * scale
                target.set(left.toFloat(), top.toFloat(), (left + size).toFloat(), (top + size).toFloat())
                val own = tiles[id]
                if (own != null) {
                    canvas.drawBitmap(own, null, target, image)
                    continue
                }
                if (index > 0) continue
                // まだ読めていなければ、1段ずつ粗い地図で代わりに描く
                var parent = id
                while (parent.z > 0) {
                    parent = parent.parent
                    val coarse = tiles[parent] ?: continue
                    val part = TILE_PIXELS shr (id.z - parent.z)
                    if (part == 0) break
                    val x = (id.x - (parent.x shl (id.z - parent.z))) * part
                    val y = (id.y - (parent.y shl (id.z - parent.z))) * part
                    source.set(x, y, x + part, y + part)
                    canvas.drawBitmap(coarse, source, target, image)
                    break
                }
            }
        }
        image.alpha = 255
    }

    private fun screenX(view: MovieView, x: Double) = (w / 2 + (x - view.x) * TILE * 2.0.pow(view.zoom)).toFloat()
    private fun screenY(view: MovieView, y: Double) = (h / 2 + (y - view.y) * TILE * 2.0.pow(view.zoom)).toFloat()

    /** 通り過ぎた線。何度通っても濃さが変わらないように、ほのかな光も不透明な色で先に敷く */
    private fun drawTrail(canvas: Canvas, view: MovieView, now: MovieMoment) {
        val scale = (TILE * 2.0.pow(view.zoom) / UNIT).toFloat()
        canvas.save()
        canvas.translate(screenX(view, originX), screenY(view, originY))
        canvas.scale(scale, scale)
        for (pass in 0..1) for (kind in kinds) {
            val color = colors[kind.ordinal]
            pen.color = if (pass == 0) blend(halo, color, 0.28f) else blend(halo, color, 0.86f)
            pen.strokeWidth = (if (pass == 0) 6f else 2.2f) / scale
            var count = before[kind.ordinal][now.done]
            if (now.move >= 0 && track.moves[now.move].kind == kind) {
                count = offsets[now.move] + now.point
                val move = track.moves[now.move]
                canvas.drawLine(unitX(move.x[now.point]), unitY(move.y[now.point]), unitX(now.x), unitY(now.y), pen)
            }
            if (count > 0) canvas.drawLines(lines[kind.ordinal], 0, count * 4, pen)
        }
        canvas.restore()
    }

    /** 直前に通った所を、現在地に近いほど明るく太く描き、先に印を置く */
    private fun drawHead(canvas: Canvas, view: MovieView, now: MovieMoment, seconds: Double) {
        val from = seconds - TAIL
        val latest = if (now.move >= 0) now.move else now.done - 1
        var i = latest
        while (i >= 0 && track.secondsAt(i, 1.0) > from) {
            val move = track.moves[i]
            val color = colors[move.kind.ordinal]
            val end = if (i == now.move) now.point + 1 else move.size - 1
            for (j in end downTo 1) {
                val fresh = ((track.secondsAt(i, move.along[j]).coerceAtMost(seconds) - from) / TAIL).toFloat()
                if (fresh <= 0) break
                val tip = i == now.move && j == end
                pen.color = blend(color, ink, 0.55f * fresh * fresh)
                pen.strokeWidth = 2.2f + 2.4f * fresh
                canvas.drawLine(
                    screenX(view, move.x[j - 1]), screenY(view, move.y[j - 1]),
                    screenX(view, if (tip) now.x else move.x[j]), screenY(view, if (tip) now.y else move.y[j]), pen
                )
            }
            i--
        }
        // 通勤のような一瞬の往復で印がちらつかないよう、前後 0.1 秒をならした所に置く
        val around = (-4..4).map { track.at(seconds + it * 0.025) }
        val x = screenX(view, around.sumOf { it.x } / around.size)
        val y = screenY(view, around.sumOf { it.y } / around.size)
        pen.color = if (now.gliding) sub else colors[track.moves[max(0, latest)].kind.ordinal]
        pen.alpha = 70
        canvas.drawCircle(x, y, 16f, pen)
        pen.color = halo
        canvas.drawCircle(x, y, 8f, pen)
        pen.color = ink
        canvas.drawCircle(x, y, 6f, pen)
    }

    private fun drawTexts(canvas: Canvas, now: MovieMoment, seconds: Double) {
        val date = track.dateAt(now.time)
        text(canvas, year.format(date), EDGE, EDGE + 18, 21f, sub)
        val width = text(canvas, day.format(date), EDGE, EDGE + 72, 54f, ink, bold = true)
        text(canvas, weekday.format(date), EDGE + width + 8, EDGE + 72, 22f, sub)
        var line = EDGE + 112
        track.labelAt(seconds)?.let {
            text(canvas, it, EDGE, line, 28f, ink, bold = true, room = w - EDGE * 2)
            line += 34
        }
        text(canvas, String.format(Locale.ROOT, if (now.km > 0 && now.km < 10) "%.1f km" else "%,.0f km", now.km), EDGE, line, 22f, sub)

        val bar = h - EDGE - 24
        val cells = track.cells
        val gap = min(4f, (w - EDGE * 2) / cells.size / 4)
        val cell = (w - EDGE * 2 - gap * (cells.size - 1)) / cells.size
        letters.textSize = 15f
        letters.typeface = medium
        val step = ceil((cellLabels.maxOf(letters::measureText) + 8) / (cell + gap)).toInt()
        for ((i, part) in cells.withIndex()) {
            val x = EDGE + i * (cell + gap)
            val done = ((now.time - part.start).toFloat() / (part.end - part.start)).coerceIn(0f, 1f)
            pen.color = blend(halo, ink, 0.24f)
            canvas.drawRect(x, bar, x + cell, bar + 5, pen)
            pen.color = ink
            if (done > 0) canvas.drawRect(x, bar, x + cell * done, bar + 5, pen)
            if (i % step == 0) text(canvas, cellLabels[i], x, bar + 24, 15f, if (now.time in part.start until part.end) ink else sub)
        }
        var x = EDGE
        for (kind in kinds) {
            pen.color = colors[kind.ordinal]
            canvas.drawRect(x, bar - 25, x + 18, bar - 21, pen)
            x += 24 + text(canvas, txt(LABELS[kind.ordinal]), x + 24, bar - 17, 15f, ink) + 20
        }
        text(canvas, credit, w - EDGE, h - 14, 11f, sub, right = true, room = w - EDGE * 2)
    }

    private fun drawVisits(canvas: Canvas, seconds: Double) {
        fun fade(from: Double, length: Double) = ((seconds - from) / length).coerceIn(0.0, 1.0).toFloat()
        if (seconds <= 0.6) return
        val below = format == MovieFormat.TALL
        val columns = if (below) 3 else 2
        val width = if (below) w - EDGE * 2 else min(w * 0.42f, 470f)
        val x = w - EDGE - width
        val y = if (below) h * 0.55f else EDGE
        val bottom = h - EDGE - 70
        pen.shader = if (below) LinearGradient(0f, y - 90, 0f, y + 20, halo and 0xffffff, halo and 0xe0ffffff.toInt(), Shader.TileMode.CLAMP)
            else LinearGradient(x - 70, 0f, x + 10, 0f, halo and 0xffffff, halo and 0xe0ffffff.toInt(), Shader.TileMode.CLAMP)
        pen.alpha = (255 * fade(0.6, 0.6)).toInt()
        canvas.drawRect(if (below) 0f else x - 70, if (below) y - 90 else 0f, w, h, pen)
        pen.shader = null
        pen.alpha = 255

        val regions = visits.regions
        val title = txt(if (visits.abroad) R.string.movie_visited_places else R.string.movie_visited_prefectures, regions.size)
        text(canvas, title, x, y + 26, 27f, ink, bold = true, room = width, alpha = fade(0.8, 0.4))
        val rows = ceil(regions.size / columns.toFloat()).toInt()
        val gap = 24f
        val column = (width - gap * (columns - 1)) / columns
        val row = min(if (below) 50f else 42f, (bottom - y - 46) / rows)
        val size = min(min(if (below) 25f else 22f, row * 0.62f), column / 6.6f)
        for ((i, region) in regions.withIndex()) {
            val left = x + i / rows * (column + gap)
            val alpha = fade(1.0 + min(i * 0.06, 1.6), 0.4)
            val base = y + 46 + i % rows * row + row * 0.7f + (1 - alpha) * 8
            val count = txt(R.string.movie_times, region.second)
            val taken = text(canvas, count, left + column, base, size, ink, bold = true, right = true, alpha = alpha)
            text(canvas, region.first, left, base, size, ink, room = column - taken - 6, alpha = alpha)
            pen.color = ink
            pen.alpha = (45 * alpha).toInt()
            canvas.drawRect(left, base + row * 0.24f, left + column, base + row * 0.24f + 1, pen)
        }
        pen.alpha = 255
    }

    private fun shadeAt(canvas: Canvas, x: Float, y: Float, width: Float, height: Float) {
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(width, height)
        pen.shader = shadeTop
        pen.color = Color.BLACK
        canvas.drawRect(-1f, -1f, 1f, 1f, pen)
        pen.shader = null
        canvas.restore()
    }

    /** @return 描いた幅（[room] に入らなければ、入る大きさまで縮める） */
    private fun text(
        canvas: Canvas, value: String, x: Float, y: Float, size: Float, color: Int, bold: Boolean = false,
        right: Boolean = false, room: Float = Float.MAX_VALUE, alpha: Float = 1f
    ): Float {
        letters.typeface = if (bold) Typeface.DEFAULT_BOLD else medium
        letters.textSize = size
        letters.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        letters.color = color
        letters.alpha = (255 * alpha).toInt()
        val width = letters.measureText(value)
        if (width > room) letters.textSize = size * room / width
        canvas.drawText(value, x, y, letters)
        return min(width, room)
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        fun part(shift: Int): Int {
            val a = from shr shift and 255
            return (a + ((to shr shift and 255) - a) * t).roundToInt() shl shift
        }
        return 0xff000000.toInt() or part(16) or part(8) or part(0)
    }

    private companion object {
        const val EDGE = 36f

        /** 明るく描く、直前の秒数 */
        const val TAIL = 1.2

        /** 線の座標の単位（世界の幅の何分の1か）。Float で持っても、いちばん寄ったときに画素より細かい */
        const val UNIT = 100_000.0

        val SHADE_ALPHA = floatArrayOf(1f, 0.85f, 0.3f, 0f)
        val SHADE_STOPS = floatArrayOf(0f, 0.35f, 0.7f, 1f)
        val LABELS = intArrayOf(R.string.plane, R.string.car_train, R.string.cycling, R.string.walking)
    }
}
