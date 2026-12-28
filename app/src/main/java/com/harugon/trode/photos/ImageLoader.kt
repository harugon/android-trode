package com.harugon.trode.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.util.Size
import com.harugon.trode.analytics.NetworkTimer
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 写真の縮小画像を読む（端末の写真は MediaStore の縮小画像、Commons の画像はダウンロードして端末に残す）
 *
 * 画像のライブラリを足さずに済む、最低限のもの。メモリに直近のものを残す。
 * 端末に残した画像は [DISK_LIMIT_BYTES] までにし、超えたら長く使っていないものから消す。
 */
object ImageLoader {

    /** 端末に残すダウンロードした画像の合計の上限 */
    private const val DISK_LIMIT_BYTES = 50L * 1024 * 1024

    private val memory = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /**
     * [model] は content:// か https:// の URI。[sizePx] は欲しい辺の長さ
     *
     * @param now 今の時刻（保存した画像を使った時刻として残し、古いものから消す）
     */
    fun load(context: Context, model: String, sizePx: Int, now: Long): Bitmap? {
        val key = "$model@$sizePx"
        memory.get(key)?.let { return it }
        val bitmap = runCatching {
            if (model.startsWith("http")) loadRemote(context, model, sizePx, now) else
                context.contentResolver.loadThumbnail(Uri.parse(model), Size(sizePx, sizePx), null)
        }.getOrNull() ?: return null
        memory.put(key, bitmap)
        return bitmap
    }

    private fun loadRemote(context: Context, url: String, sizePx: Int, now: Long): Bitmap? {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        val file = File(dir, sha1(url))
        if (!file.exists()) {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 20_000
                setRequestProperty("User-Agent", PlaceImageFetcher.USER_AGENT)
            }
            val timing = NetworkTimer.start(url)
            try {
                if (conn.responseCode.also(timing::responseCode) != 200) return null
                val tmp = File(dir, file.name + ".tmp")
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.renameTo(file)
            } finally {
                timing.stop()
                conn.disconnect()
            }
            trim(dir, keep = file)
        } else {
            // 使った順に消せるよう、使った時刻を残す
            file.setLastModified(now)
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** 上限を超えた分を、長く使っていない画像から消す（[keep] は今使う画像なので消さない） */
    private fun trim(dir: File, keep: File) {
        val files = dir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") }.orEmpty()
        var total = files.sumOf { it.length() }
        for (old in files.sortedBy { it.lastModified() }) {
            if (total <= DISK_LIMIT_BYTES) break
            if (old == keep) continue
            val size = old.length()
            if (old.delete()) total -= size
        }
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
