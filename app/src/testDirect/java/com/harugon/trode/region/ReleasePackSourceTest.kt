package com.harugon.trode.region

import android.app.DownloadManager
import android.content.Context
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.timeline.fsqpFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDownloadManager.ShadowRequest
import java.io.File
import java.security.MessageDigest

/** GitHub Releases からの受け取り（DownloadManager は見本で、通信しない） */
@RunWith(RobolectricTestRunner::class)
class ReleasePackSourceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dir = File(context.noBackupFilesDir, "regions")
    private val manager = context.getSystemService(DownloadManager::class.java)
    private val data = fsqpFile(File(context.cacheDir, "pack.fsqp"), "カフェ", 35.0, 139.0).readBytes()
    private val pack = pack(sha256 = MessageDigest.getInstance("SHA-256").digest(data).toHexString())
    private var received = data

    private fun pack(sha256: String) = RegionPack("jp", listOf("JP"), tag = "fsq-jp-x", sha256 = sha256, size = 1_000, places = 1, release = "2026-12-17")

    @Before
    fun clean() {
        dir.deleteRecursively()
        context.getSharedPreferences("region_packs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() = clean()

    private fun source(pack: RegionPack = this.pack) =
        ReleasePackSource(context, RegionCatalog(listOf(pack)), CoroutineScope(Dispatchers.IO)) { _, _ -> received.inputStream() }

    private fun request(): ShadowRequest = shadowOf(shadowOf(manager).getRequest(id()))
    private fun id() = context.getSharedPreferences("region_packs", Context.MODE_PRIVATE).getLong("jp_download", -1)

    private fun finish(status: Int) = request().setStatus(status)

    private fun ReleasePackSource.awaitEnd() = runBlocking { withTimeout(10_000) { states.first { it.getValue("jp").download == null } } }.getValue("jp")

    @Test
    fun `選ぶまでは何も受け取らない`() {
        val source = source()
        source.refresh()
        assertEquals(0, shadowOf(manager).requestCount)
        assertNull(source.states.value.getValue("jp").file)
    }

    @Test
    fun `受け取ったファイルを確かめて入れ、作り直しても残る`() {
        val source = source()
        source.download(pack, allowMetered = false)
        assertEquals("https://github.com/harugon/android-trode/releases/download/fsq-jp-x/jp.fsqp", request().uri.toString())
        assertFalse("初めは Wi-Fi を待つ", request().allowedOverMetered)
        assertEquals(Step.WAITING, source.states.value.getValue("jp").download?.step)

        finish(DownloadManager.STATUS_SUCCESSFUL)
        val status = source.awaitEnd()
        assertNotNull(status.file)
        assertNull(status.failure)
        assertFalse(status.outdated)
        assertEquals(-1L, id())

        assertNotNull(source().states.value.getValue("jp").file)
        assertTrue("一覧の版が変わったら、新しい版があると出す", source(pack("ff")).states.value.getValue("jp").outdated)

        source.remove(pack)
        assertNull(source.states.value.getValue("jp").file)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun `中身が違うファイルは入れず、前の版を残す`() {
        dir.mkdirs()
        File(dir, "jp.fsqp").writeBytes(data)
        received = data + 1
        val source = source()
        source.download(pack, allowMetered = true)
        finish(DownloadManager.STATUS_SUCCESSFUL)
        val status = source.awaitEnd()
        assertEquals(RegionFailure.BROKEN, status.failure)
        assertNotNull(status.file)
        assertEquals(data.size.toLong(), File(dir, "jp.fsqp").length())
        assertEquals("途中のファイルを残さない", 1, dir.listFiles()?.size)
    }

    @Test
    fun `分け方が変わって一覧からなくなったパックは、起動したときに消す`() {
        dir.mkdirs()
        File(dir, "jp.fsqp").writeBytes(data)
        for (name in listOf("us-1.fsqp", "us-1.fsqp.installing", "jp.fsqp.installing")) File(dir, name).writeBytes(data)
        val old = manager.enqueue(DownloadManager.Request("https://example.com/us-2.fsqp".toUri()))
        val prefs = context.getSharedPreferences("region_packs", Context.MODE_PRIVATE)
        prefs.edit().putString("jp_sha256", pack.sha256).putString("us-1_sha256", "old").putLong("us-2_download", old).commit()
        assertFalse(source().states.value.getValue("jp").outdated)
        assertEquals(listOf("jp.fsqp"), dir.list()?.toList())
        assertEquals(setOf("jp_sha256"), prefs.all.keys)
        assertNull("受け取りもやめる", shadowOf(manager).getRequest(old))
    }

    @Test
    fun `受け取れなかったら理由を出し、もう一度選べる`() {
        val source = source()
        source.download(pack, allowMetered = false)
        finish(DownloadManager.STATUS_FAILED)
        assertEquals(RegionFailure.NETWORK, source.awaitEnd().failure)
        source.download(pack, allowMetered = false)
        assertNotNull(source.states.value.getValue("jp").download)
        source.cancel(pack)
        assertNull(source.states.value.getValue("jp").download)
    }
}
