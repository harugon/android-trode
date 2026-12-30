package com.harugon.trode.ui.movie

import kotlin.math.*

/** 画面に映す所（[x]・[y] は中心。世界の幅と高さを1とする） */
internal class MovieView(val x: Double, val y: Double, val zoom: Double)

/**
 * 旅のムービーのカメラ
 *
 * 全体を見せてから現在地に寄り、前後の動きが入る広さで追いかけ、最後にまた全体へ引く。先の動きも見てから決められるように、
 * 動画の全体の分を先に作っておく（途中から再生しても、書き出しても、必ず同じ画になる）。
 *
 * 人に見せる動画なので、どんなに短い移動でも、画面の短い辺に [SPAN_KM] が入るより近くへは寄らない。
 */
internal class MovieCamera(track: MovieTrack, private val format: MovieFormat, summary: Boolean) {
    private val xs: DoubleArray
    private val ys: DoubleArray
    private val zooms: DoubleArray

    init {
        val count = ceil(track.total * RATE).toInt() + 1
        val moments = List(count) { track.at(it.toDouble() / RATE) }
        val wide = fit(track.west, track.east, track.north, track.south, PADDING)
        // 最後は、訪れた所の一覧を置く場所を空ける
        val ending = if (summary) fit(track.west, track.east, track.north, track.south, when (format) {
            MovieFormat.SQUARE -> Padding(0.06, 0.26, 0.57, 0.18)
            MovieFormat.TALL -> Padding(0.12, 0.17, 0.12, 0.5)
            MovieFormat.WIDE -> Padding(0.07, 0.26, 0.46, 0.18)
        }) else wide
        val radius = (WINDOW * RATE).roundToInt()
        val end = MovieTrack.INTRO + track.body
        val targets = List(count) { i ->
            val t = i.toDouble() / RATE
            if (t >= end) ending
            else if (t <= MovieTrack.INTRO * 0.9) wide
            else {
                val near = moments.subList(max(0, i - radius), min(count, i + radius + 1))
                fit(near.minOf { it.x }, near.maxOf { it.x }, near.minOf { it.y }, near.maxOf { it.y }, PADDING)
            }
        }
        xs = smooth(DoubleArray(count) { targets[it].x })
        ys = smooth(DoubleArray(count) { targets[it].y })
        zooms = smooth(DoubleArray(count) { targets[it].zoom })
        for (i in 0 until count) {
            val scale = TILE * 2.0.pow(zooms[i])
            // なめらかにした結果、現在地が画面の端に寄りすぎたら、その分だけ中心をずらす。最後の全体の図でも
            // 同じ幅を使い、本編との境目でカメラが飛ばないようにする
            val dx = 0.44 * format.width / scale
            val height = format.height / scale
            xs[i] = xs[i].coerceIn(moments[i].x - dx, moments[i].x + dx)
            ys[i] = ys[i].coerceIn(moments[i].y - 0.24 * height, moments[i].y + 0.33 * height) // 下には帯と凡例がある
            // 世界の上下の外は、なるべく映さない
            val half = format.height / scale / 2
            ys[i] = if (half < 0.5) ys[i].coerceIn(half, 1 - half) else 0.5
        }
    }

    fun at(seconds: Double): MovieView {
        val f = (seconds * RATE).coerceIn(0.0, (xs.size - 1).toDouble())
        val i = f.toInt().coerceAtMost(xs.size - 2)
        fun of(values: DoubleArray) = values[i] + (values[i + 1] - values[i]) * (f - i)
        return MovieView(of(xs), of(ys), of(zooms))
    }

    private class Padding(val left: Double, val top: Double, val right: Double, val bottom: Double)

    private fun fit(west: Double, east: Double, north: Double, south: Double, padding: Padding): MovieView {
        val width = format.width * (1 - padding.left - padding.right)
        val height = format.height * (1 - padding.top - padding.bottom)
        val scale = min(width / max(east - west, 1e-9), height / max(south - north, 1e-9)) / TILE
        val zoom = log2(scale).coerceIn(0.0, maxZoom(mercatorLatitude((north + south) / 2)))
        val world = TILE * 2.0.pow(zoom)
        return MovieView(
            (west + east) / 2 + (padding.right - padding.left) / 2 * format.width / world,
            (north + south) / 2 + (padding.bottom - padding.top) / 2 * format.height / world, zoom
        )
    }

    private fun smooth(values: DoubleArray): DoubleArray {
        val sigma = SMOOTH * RATE
        val radius = ceil(sigma * 3).toInt()
        val kernel = DoubleArray(radius * 2 + 1) { exp(-(it - radius.toDouble()).pow(2) / (2 * sigma * sigma)) }
        val sum = kernel.sum()
        return DoubleArray(values.size) { i ->
            var v = 0.0
            for (k in kernel.indices) v += values[(i + k - radius).coerceIn(values.indices)] * kernel[k]
            v / sum
        }
    }

    companion object {
        /** 画面の短い辺に、少なくともこの距離を入れる（県がひとつ入るくらい） */
        const val SPAN_KM = 150.0
        private const val EQUATOR_KM = 40_075.0
        private const val SHORT_SIDE = 720

        private const val RATE = 30

        /** 前後何秒の動きを画面に収めるか */
        private const val WINDOW = 2.2

        /** 動きのなめらかさ（秒） */
        private const val SMOOTH = 0.8

        private val PADDING = Padding(0.14, 0.24, 0.14, 0.2)

        /** 緯度 [latitude] を映すときに、寄ってよいズームの上限 */
        fun maxZoom(latitude: Double): Double =
            log2(EQUATOR_KM * cos(Math.toRadians(latitude)) * SHORT_SIDE / (TILE * SPAN_KM)).coerceAtLeast(0.0)
    }
}
