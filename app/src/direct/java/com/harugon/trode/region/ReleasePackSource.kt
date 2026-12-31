package com.harugon.trode.region

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.net.toUri
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.timeline.FsqBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * GitHub Releases から地域データをダウンロードする
 *
 * - 受け取りは Android の DownloadManager に任せる（アプリを閉じても続き、途切れても再開し、進み具合を通知に出す）
 * - 受け取ったファイルは SHA-256 と中身の形を確かめてから noBackupFilesDir に入れる
 *   （いつでも受け取り直せるので、バックアップや機種変更の転送に含めない）
 * - 新しい版を受け取っている間・受け取れなかったときは、前の版をそのまま使う
 * - 分け方が変わって一覧からなくなったパックは、使われず容量だけを取るので、起動したときに消す
 */
internal class ReleasePackSource(
    private val context: Context,
    private val catalog: RegionCatalog,
    private val scope: CoroutineScope,
    /** 受け取り終えたファイルを開く（テストで差し替える） */
    private val open: (DownloadManager, Long) -> InputStream = { manager, id -> ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(id)) }
) : RegionPackSource {
    companion object {
        private const val TAG = "ReleasePackSource"
        private const val PREFS_NAME = "region_packs"
        private const val BASE_URL = "https://github.com/harugon/android-trode/releases/download"
        private const val POLL_MS = 1_000L

        /** 入れている途中のファイルの名前の終わり */
        private const val INSTALLING = ".installing"

        /** 受け取ったあとも、記録に使う空きを残す */
        private const val RESERVE_BYTES = 300L * 1024 * 1024

        fun url(pack: RegionPack) = "$BASE_URL/${pack.tag}/${pack.fileName}"

        /** 写しながら SHA-256 を求める */
        fun copyAndHash(input: InputStream, target: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            target.outputStream().use { out ->
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
                out.fd.sync()
            }
            return digest.digest().toHexString()
        }
    }

    private val manager: DownloadManager? = context.getSystemService(DownloadManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val dir = File(context.noBackupFilesDir, "regions")
    private val mutex = Mutex()
    private var polling: Job? = null

    init {
        removeUnlisted()
    }

    private val _states = MutableStateFlow(catalog.packs.associate { it.id to installedStatus(it) })
    override val states: StateFlow<Map<String, RegionStatus>> = _states.asStateFlow()

    private fun file(pack: RegionPack) = File(dir, pack.fileName)
    private fun downloadKey(pack: RegionPack) = "${pack.id}_download"
    private fun shaKey(pack: RegionPack) = "${pack.id}_sha256"
    private fun downloadId(pack: RegionPack): Long? = prefs.getLong(downloadKey(pack), -1L).takeIf { it >= 0 }

    private fun installedStatus(pack: RegionPack): RegionStatus {
        val file = file(pack).takeIf { it.exists() } ?: return RegionStatus()
        return RegionStatus(file, outdated = prefs.getString(shaKey(pack), null) != pack.sha256)
    }

    /**
     * 一覧にないパックのファイルと、受け取りの途中のものを消す（中身はいつでも受け取り直せる）
     *
     * 入れている途中でアプリが止まると、書きかけのファイルが残る。起動したときには入れているものがないので、どのパックのものも消す
     * （一覧にあるパックは、受け取ったファイルからもう一度入れる）。
     */
    private fun removeUnlisted() {
        val files = catalog.packs.map { it.fileName }.toSet()
        dir.listFiles { file -> (file.name.endsWith(".fsqp") || file.name.endsWith(INSTALLING)) && file.name !in files }?.forEach { it.delete() }
        val ids = catalog.packs.map { it.id }.toSet()
        val keys = prefs.all.keys.filter { it.removeSuffix("_download").removeSuffix("_sha256") !in ids }
        if (keys.isEmpty()) return
        keys.filter { it.endsWith("_download") }.forEach { manager?.remove(prefs.getLong(it, -1L)) }
        prefs.edit().apply { keys.forEach(::remove) }.apply()
    }

    private fun set(pack: RegionPack, status: RegionStatus) = _states.update { it + (pack.id to status) }

    override fun refresh() {
        if (catalog.packs.none { downloadId(it) != null }) return
        synchronized(this) {
            if (polling?.isActive == true) return
            polling = scope.launch(Dispatchers.IO) {
                while (mutex.withLock { catalog.packs.map { check(it) }.any { active -> active } }) delay(POLL_MS)
            }
        }
    }

    override fun download(pack: RegionPack, allowMetered: Boolean) {
        val manager = manager ?: return fail(pack, RegionFailure.UNAVAILABLE)
        if (downloadId(pack) != null) return
        // 受け取ったファイルを、確かめながら写すので、しばらくは2倍の大きさがいる
        if (context.noBackupFilesDir.usableSpace < pack.size * 2 + RESERVE_BYTES) return fail(pack, RegionFailure.STORAGE)
        try {
            val request = DownloadManager.Request(url(pack).toUri())
                .setTitle(RegionTexts.name(pack))
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setAllowedOverMetered(allowMetered)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(context, null, "regions/${pack.id}-${pack.sha256.take(12)}.download")
            prefs.edit().putLong(downloadKey(pack), manager.enqueue(request)).apply()
        } catch (e: IllegalStateException) {
            // 共有ストレージが使えない
            Log.w(TAG, "ダウンロードを始められません: ${pack.id}", e)
            return fail(pack, RegionFailure.UNAVAILABLE)
        }
        set(pack, installedStatus(pack).copy(download = RegionDownload(0, pack.size, Step.WAITING)))
        refresh()
    }

    override fun cancel(pack: RegionPack) {
        forgetDownload(pack)
        set(pack, installedStatus(pack))
    }

    override fun remove(pack: RegionPack) {
        forgetDownload(pack)
        file(pack).delete()
        prefs.edit().remove(shaKey(pack)).apply()
        set(pack, RegionStatus())
    }

    override fun confirm(activity: Activity) = Unit

    private fun fail(pack: RegionPack, reason: RegionFailure) = set(pack, installedStatus(pack).copy(failure = reason))

    /** 受け取りをやめる（DownloadManager が受け取った分も消える） */
    private fun forgetDownload(pack: RegionPack) {
        val id = downloadId(pack) ?: return
        prefs.edit().remove(downloadKey(pack)).apply()
        manager?.remove(id)
    }

    /** 1つの受け取りの今の状態を読む。@return まだ続いているか */
    private fun check(pack: RegionPack): Boolean {
        val id = downloadId(pack) ?: return false
        val manager = manager ?: return false
        val row = manager.query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (!c.moveToFirst()) null else Row(
                status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                received = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            )
        }
        when (row?.status) {
            // ユーザーがダウンロードの一覧から消した
            null -> {
                prefs.edit().remove(downloadKey(pack)).apply()
                set(pack, installedStatus(pack))
            }
            DownloadManager.STATUS_SUCCESSFUL -> install(pack, id)
            DownloadManager.STATUS_FAILED -> {
                forgetDownload(pack)
                fail(pack, if (row.reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) RegionFailure.STORAGE else RegionFailure.NETWORK)
            }
            else -> {
                val step = if (row.status == DownloadManager.STATUS_RUNNING) Step.RECEIVING else Step.WAITING
                set(pack, installedStatus(pack).copy(download = RegionDownload(row.received, pack.size, step)))
                return true
            }
        }
        return false
    }

    private data class Row(val status: Int, val reason: Int, val received: Long)

    private fun install(pack: RegionPack, id: Long) {
        set(pack, installedStatus(pack).copy(download = RegionDownload(pack.size, pack.size, Step.INSTALLING)))
        val temp = File(dir, pack.fileName + INSTALLING)
        val failure = try {
            dir.mkdirs()
            val hash = open(checkNotNull(manager), id).use { copyAndHash(it, temp) }
            when {
                // 入れている間にやめた
                downloadId(pack) != id -> null
                hash != pack.sha256 || FsqBundle.info(temp) == null -> RegionFailure.BROKEN
                !temp.renameTo(file(pack)) -> RegionFailure.STORAGE
                else -> null.also { prefs.edit().putString(shaKey(pack), pack.sha256).commit() }
            }
        } catch (e: IOException) {
            Log.w(TAG, "地域データを入れられません: ${pack.id}", e)
            RegionFailure.STORAGE
        } finally {
            temp.delete()
            forgetDownload(pack)
        }
        if (failure == null) set(pack, installedStatus(pack)) else fail(pack, failure)
    }
}
