package com.harugon.trode.ui.movie

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import com.harugon.trode.map.CustomMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.snapshotter.MapSnapshotter
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.floor
import kotlin.math.log2

/** 背景の地図の1枚（ズーム [z] で世界を 2^z × 2^z に分けたうちの1つ） */
internal data class TileId(val z: Int, val x: Int, val y: Int) {
    val parent get() = TileId(z - 1, x shr 1, y shr 1)
}

/** 地図の1枚を [TILE_PIXELS] 四方の画像にする */
internal fun interface TileSource {
    suspend fun load(id: TileId): Bitmap

    /** 使い終わったら呼ぶ */
    fun close() {}
}

/** 1枚の画像の大きさ（動画は論理画素の1.5倍で作る） */
internal const val TILE_PIXELS = TILE * 3 / 2

/** 端で地名が切れないように、これだけ広く描いてから切り出す */
internal const val TILE_MARGIN = 128

/**
 * 1枚を描くときに頼む範囲。世界の上下の外は頼めない（MapLibre が中心をずらしてしまう）ので、内側だけにする。
 *
 * @property top 頼んだ画像のうち、切り出す所の上端
 */
internal class TileWindow(id: TileId) {
    private val world = TILE_PIXELS.toLong() shl id.z
    private val from = maxOf(0L, id.y.toLong() * TILE_PIXELS - TILE_MARGIN)
    private val to = minOf(world, (id.y + 1L) * TILE_PIXELS + TILE_MARGIN)
    val height = (to - from).toInt()
    val top = (id.y.toLong() * TILE_PIXELS - from).toInt()
    val latitude = mercatorLatitude((from + to) / 2.0 / world)
    val longitude = mercatorLongitude((id.x + 0.5) / (1L shl id.z))

    companion object {
        const val WIDTH = TILE_PIXELS + TILE_MARGIN * 2
    }
}

/** 地図の配信元から描く（[custom] がなければ、アプリに入れてある動画用の暗い地図） */
internal class OnlineTiles(private val context: Context, private val custom: CustomMap?, private val names: List<String>) : TileSource {
    private var snapshotter: MapSnapshotter? = null
    private var height = 0

    // MapSnapshotter は、返事の処理が終わるまで次を頼めない。Main（immediate ではない）なら、続きは必ずその後に動く。
    override suspend fun load(id: TileId): Bitmap = withContext(Dispatchers.Main) {
        val window = TileWindow(id)
        val camera = CameraPosition.Builder().target(LatLng(window.latitude, window.longitude))
            .zoom(id.z + log2(TILE_PIXELS / TILE.toDouble())).build()
        val current = snapshotter?.takeIf { height == window.height }?.apply { setCameraPosition(camera) } ?: run {
            MapLibre.getInstance(context)
            val style = custom?.let { Style.Builder().fromUri(it.styleUri(context)) } ?: Style.Builder().fromJson(style())
            MapSnapshotter(context, MapSnapshotter.Options(TileWindow.WIDTH, window.height).withPixelRatio(1f)
                .withStyleBuilder(style).withCameraPosition(camera).withLogo(false).withAttribution(false))
                .also { snapshotter = it; height = window.height }
        }
        val image = try {
            withTimeout(TIMEOUT_MS) {
                suspendCancellableCoroutine<Bitmap> { continuation ->
                    continuation.invokeOnCancellation {
                        android.os.Handler(context.mainLooper).post { current.cancel() }
                    }
                    current.start({ if (continuation.isActive) continuation.resume(it.bitmap) }, {
                        if (continuation.isActive) continuation.resumeWithException(IOException(it))
                    })
                }
            }
        } catch (e: Throwable) {
            snapshotter = null
            throw if (e is TimeoutCancellationException) IOException("Map timed out", e) else e
        }
        withContext(Dispatchers.Default) { crop(image, window) }
    }

    override fun close() {
        snapshotter?.cancel()
        snapshotter = null
    }

    private suspend fun style(): String = withContext(Dispatchers.IO) {
        val style = JSONObject(context.assets.open("trode-movie.json").use { it.readBytes().decodeToString() })
        val label = JSONArray().put("coalesce").apply { names.forEach { put(JSONArray().put("get").put(it)) } }
        val layers = style.getJSONArray("layers")
        for (i in 0 until layers.length()) layers.getJSONObject(i).optJSONObject("layout")?.put("text-field", label)
        style.toString()
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}

/** 広く描いた画像から1枚を切り出す（同時にたくさん持つので、半分の大きさの形式にする） */
internal fun crop(image: Bitmap, window: TileWindow): Bitmap {
    val source = if (image.config == Bitmap.Config.HARDWARE) image.copy(Bitmap.Config.ARGB_8888, false) else image
    return Bitmap.createBitmap(source, TILE_MARGIN, window.top, TILE_PIXELS, TILE_PIXELS).copy(Bitmap.Config.RGB_565, false)
}

/** 使う分だけ読み込み、最近使ったものを持っておく */
internal class MovieTiles(private val source: TileSource) {
    private val images = LruCache<TileId, Bitmap>(CAPACITY)
    private val failed = ConcurrentHashMap.newKeySet<TileId>()
    private val lock = Mutex()

    operator fun get(id: TileId): Bitmap? = images.get(wrap(id))

    /** まだなく、読み込みに失敗してもいない */
    fun wanted(id: TileId) = wrap(id).let { images.get(it) == null && it !in failed }

    /** @throws IOException 読み込めなかった */
    suspend fun load(id: TileId) {
        val key = wrap(id)
        lock.withLock {
            if (images.get(key) != null) return
            try {
                images.put(key, source.load(key))
                failed -= key
            } catch (e: IOException) {
                failed += key
                throw e
            }
        }
    }

    fun close() = source.close()

    private fun wrap(id: TileId) = id.copy(x = Math.floorMod(id.x, 1 shl id.z))

    companion object {
        /** 画面に入る枚数（縮尺の切り替わりで2段分）より多くする。1枚は約1.2MB */
        const val CAPACITY = 72

        /** 縮尺の切り替わりで、2段を重ねて溶かす範囲（ズームの小数部） */
        private const val FADE_FROM = 0.4
        private const val FADE_TO = 0.6

        /** [view] を描くのに使う段と、その濃さ（下から重ねる順） */
        fun levels(view: MovieView): List<Pair<Int, Float>> {
            val low = floor(view.zoom).toInt()
            val f = view.zoom - low
            return when {
                f <= FADE_FROM -> listOf(low to 1f)
                f >= FADE_TO -> listOf(low + 1 to 1f)
                else -> listOf(low to 1f, low + 1 to ((f - FADE_FROM) / (FADE_TO - FADE_FROM)).toFloat())
            }
        }

        /** [view] に入る、段 [z] の地図 */
        fun visible(view: MovieView, format: MovieFormat, z: Int): List<TileId> {
            val scale = TILE * Math.pow(2.0, view.zoom)
            val count = 1 shl z
            val halfWidth = format.width / scale / 2
            val halfHeight = format.height / scale / 2
            val rows = floor((view.y - halfHeight) * count).toInt().coerceAtLeast(0)..floor((view.y + halfHeight) * count).toInt().coerceAtMost(count - 1)
            val columns = floor((view.x - halfWidth) * count).toInt()..floor((view.x + halfWidth) * count).toInt()
            return rows.flatMap { y -> columns.map { x -> TileId(z, x, y) } }
        }
    }
}
