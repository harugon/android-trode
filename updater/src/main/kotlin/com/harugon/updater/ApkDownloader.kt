package com.harugon.updater

import android.content.Context
import android.os.StatFs
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class InsufficientStorageException(val requiredBytes: Long) : IOException("not enough storage")

/**
 * APK のダウンロード（12.2）。アプリ専用のキャッシュ領域に `.part` で書き、終わってから名前を変える。
 * 途中で失敗・中断したら不完全なファイルを消す（19章）。レジュームは行わず、次回は最初から取り直す（10.4）。
 */
internal class ApkDownloader(context: Context, private val api: UpdateApiClient) {
    val dir: File = File(context.applicationContext.noBackupFilesDir, "updater").apply { mkdirs() }

    fun fileFor(info: UpdateInfo): File = File(dir, "${info.packageName}-${info.versionCode}.apk")

    suspend fun download(info: UpdateInfo, onProgress: (Float?) -> Unit): File = withContext(Dispatchers.IO) {
        val target = fileFor(info)
        val part = File(dir, target.name + ".part")
        part.delete()
        // 余裕を持って APK の2倍の空きを求める（インストール時にも展開されるため）
        val free = StatFs(dir.absolutePath).availableBytes
        if (free < info.sizeBytes * 2) throw InsufficientStorageException(info.sizeBytes * 2)

        val (input, length) = api.openApk(info.downloadUrl)
        if (length >= 0 && length != info.sizeBytes) {
            input.close()
            throw IOException("unexpected Content-Length")
        }
        try {
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            input.use { inp ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var lastReported = -1
                    while (true) {
                        ensureActive()
                        val n = inp.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > info.sizeBytes) throw IOException("APK is larger than expected")
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                        val pct = (total * 100 / info.sizeBytes).toInt()
                        if (pct != lastReported) {
                            lastReported = pct
                            onProgress(total.toFloat() / info.sizeBytes)
                        }
                    }
                    out.fd.sync()
                }
            }
            if (total != info.sizeBytes) throw IOException("download was interrupted")
            target.delete()
            if (!part.renameTo(target)) throw IOException("rename failed")
            target
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
    }

    /** ダウンロード済み・作業中の APK をすべて消す（keep に渡したファイルは残す）。 */
    fun cleanup(keep: File? = null) {
        dir.listFiles()?.forEach { if (it != keep) it.delete() }
    }
}
