package com.harugon.trode.diagnostics

import java.io.ByteArrayInputStream
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class NativeTombstoneTest {
    private fun v(n: Long): ByteArray {
        var x = n
        val out = mutableListOf<Byte>()
        do { val b = (x and 127).toInt(); x = x ushr 7; out.add((b or if (x != 0L) 128 else 0).toByte()) } while (x != 0L)
        return out.toByteArray()
    }
    private fun num(id: Int, value: Long) = v((id * 8).toLong()) + v(value)
    private fun data(id: Int, value: ByteArray) = v((id * 8 + 2).toLong()) + v(value.size.toLong()) + value
    private fun str(id: Int, value: String) = data(id, value.toByteArray())

    @Test fun extractsCrashingThreadAndFrames() {
        val signal = num(1, 11) + str(2, "SIGSEGV") + num(3, 1) + str(4, "SEGV_MAPERR") + num(8, 1) + num(9, 123)
        val frame = num(1, 4660) + str(4, "render") + num(5, 8) + str(6, "/data/app/private/libmaplibre.so")
        val thread = num(1, 42) + str(2, "RenderThread") + data(4, frame)
        val entry = num(1, 42) + data(2, thread)
        val bytes = num(6, 42) + data(10, signal) + str(14, "bad 35.123456 /data/user/0/private") + data(16, entry)
        val result = NativeTombstone.read(ByteArrayInputStream(bytes))
        assertTrue(result.contains("SIGSEGV (11)"))
        assertTrue(result.contains("fault 0x7b"))
        assertTrue(result.contains("RenderThread tid=42"))
        assertTrue(result.contains("pc 1234 libmaplibre.so render+8"))
        assertFalse(result.contains("35.123456"))
        assertFalse(result.contains("/data/"))
    }

    @Test fun malformedInputFallsBackAndIsBoundedAndClosed() {
        var closed = false
        val stream = object : InputStream() {
            var reads = 0
            override fun read(): Int { reads++; return if (reads == 1) 0 else 'a'.code }
            override fun close() { closed = true }
        }
        val result = NativeTombstone.read(stream)
        assertTrue(result.startsWith("トレースの文字列"))
        assertTrue(result.length <= NativeTombstone.MAX_SUMMARY)
        assertTrue(closed)
        assertTrue(stream.reads <= NativeTombstone.MAX_BYTES)
    }
}
