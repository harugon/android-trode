package com.harugon.trode.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Crashlytics に渡す形（送る中身を消す・まとめる・数を守る） */
class CrashlyticsReporterTest {

    /** 落ちるときは、ヒープダンプだけを止められるようになったかを確かめてから版を上げる（gradle/libs.versions.toml の firebaseBom） */
    @Test
    fun `ヒープダンプを送る版のCrashlyticsを使っていない`() {
        val uploader = runCatching { Class.forName("com.google.firebase.crashlytics.internal.network.ScottyUploader", false, javaClass.classLoader) }
        assertTrue(uploader.exceptionOrNull() is ClassNotFoundException)
    }

    @Test
    fun `消すもののない例外はそのまま渡す`() {
        val e = IllegalStateException("closed", RuntimeException("cause"))
        assertSame(e, ScrubbedThrowable.of(e))
    }

    @Test
    fun `原因や添えられた例外の文面の座標とURLも消し、発生箇所と種類を残す`() {
        val cause = IllegalArgumentException("at 35.681236,139.767125")
        val e = RuntimeException("failed", cause).apply { addSuppressed(Exception("https://example.com/hook?token=abc")) }
        val sent = ScrubbedThrowable.of(e)
        val text = sent.stackTraceToString()
        listOf("35.681236", "139.767125", "example.com", "abc").forEach { assertFalse(it, text.contains(it)) }
        assertTrue(text.contains("java.lang.IllegalArgumentException"))
        assertEquals("java.lang.RuntimeException: failed", sent.message)
        assertTrue(sent.stackTrace.contentEquals(e.stackTrace))
        assertTrue(sent.cause!!.stackTrace.contentEquals(cause.stackTrace))
    }

    @Test
    fun `原因が循環していても止まる`() {
        val a = RuntimeException("a 35.681236")
        val b = RuntimeException("b", a)
        a.initCause(b)
        assertFalse(ScrubbedThrowable.of(a).stackTraceToString().contains("35.681236"))
    }

    @Test
    fun `文面を読めない例外は発生箇所だけにする`() {
        class Broken : RuntimeException() {
            override val message: String get() = error("35.681236")
        }
        val e = Broken()
        val sent = ScrubbedThrowable.of(e)
        assertEquals(Broken::class.java.name, sent.message)
        assertTrue(sent.stackTrace.contentEquals(e.stackTrace))
    }

    private fun event(i: Int) = DiagnosticEvent(i * 60_000L, "DEVICE_IDLE", "$i")

    @Test
    fun `出来事は古いものから上書きし、消すと空になる`() {
        val keys = EventKeys()
        val sent = (0..20).map { keys.add(event(it)) }
        assertEquals(EventKeys.RECENT.toSet(), sent.map { it.first }.toSet())
        assertEquals(sent.first().first, sent.last().first)
        assertEquals("1970-01-01T00:20:00Z DEVICE_IDLE 20", sent.last().second)
        assertTrue(keys.clear().let { it.keys == EventKeys.RECENT.toSet() && it.values.all(String::isEmpty) })
    }

    private fun gap(reason: String, detail: String?, events: Int) =
        GapReport(reason, detail, 45, "30-60m", RemoteDiagnostics.POWER_TAG_KEYS.associateWith { "unknown" }, List(events, ::event))

    @Test
    fun `途切れには前後の出来事だけを添え、キーは64個に収める`() {
        val few = EventKeys.forGap(gap("SETTING", null, 1))
        assertEquals("1970-01-01T00:00:00Z DEVICE_IDLE 0", few["event.00"])
        // 今のプロセスで溜まった分は空で上書きする
        assertEquals("", few["event.19"])
        val most = gap("SETTING", "省電力", 40)
        assertTrue((EventKeys.forGap(most) + most.tags).size + 1 <= 64) // ほかに recording.enabled
    }

    @Test
    fun `途切れは理由と補足ごとにまとまる`() {
        fun frame(reason: String, detail: String?) = RecordingGapException(gap(reason, detail, 0)).stackTrace.single()
        assertEquals(frame("SETTING", "省電力"), frame("SETTING", "省電力"))
        assertNotEquals(frame("SETTING", "省電力"), frame("SETTING", null))
        assertNotEquals(frame("SETTING", null), frame("UNKNOWN", null))
    }

    @Test
    fun `ネイティブのクラッシュは読めたフレームを発生箇所にする`() {
        val e = NativeCrashException("signal SIGSEGV (11), code X (1)\nthread: map tid=5\n#0 pc 1a2b libmaplibre.so draw(int)+12\n#1 pc 3c  +0")
        assertEquals("signal SIGSEGV (11), code X (1)\nthread: map tid=5", e.message)
        assertEquals("libmaplibre.so", e.stackTrace[0].className)
        assertEquals("draw(int)", e.stackTrace[0].methodName)
        assertEquals("unknown", e.stackTrace[1].methodName)
    }
}
