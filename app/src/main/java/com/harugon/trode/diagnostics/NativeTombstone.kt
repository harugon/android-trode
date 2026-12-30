package com.harugon.trode.diagnostics

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.io.InputStream

/** Android の tombstone protobuf から、診断に必要な部分だけを読む。 */
internal object NativeTombstone {
    const val MAX_BYTES = 256 * 1024
    const val MAX_SUMMARY = 8192
    private const val MAX_FRAMES = 20

    /** 形を読み解けた要約の始まり（読み解けず、文字列を拾っただけのものと見分ける） */
    const val PARSED_PREFIX = "signal "

    fun read(stream: InputStream): String = try {
        val bytes = stream.use { it.readNBytes(MAX_BYTES) }
        val summary = runCatching { parse(bytes) }.getOrNull() ?: fallback(bytes)
        CrashScrubber.scrub(summary).take(MAX_SUMMARY)
    } catch (_: Exception) {
        txt(R.string.couldnt_read_the_native_trace)
    }

    private data class Field(val number: Int, val value: Long = 0, val bytes: ByteArray? = null)
    private fun fields(data: ByteArray): List<Field> {
        var pos = 0
        fun varint(): Long {
            var result = 0L
            for (shift in 0..63 step 7) {
                require(pos < data.size)
                val b = data[pos++].toInt() and 255
                if (shift == 63) require(b <= 1)
                result = result or ((b and 127).toLong() shl shift)
                if (b and 128 == 0) return result
            }
            error("varint")
        }
        val result = mutableListOf<Field>()
        while (pos < data.size) {
            val tag = varint()
            val number = (tag ushr 3).toInt()
            require(number > 0)
            when ((tag and 7).toInt()) {
                0 -> result.add(Field(number, varint()))
                1 -> { require(data.size - pos >= 8); pos += 8 }
                2 -> {
                    val len = varint()
                    require(len >= 0 && len <= data.size - pos)
                    val end = pos + len.toInt()
                    result.add(Field(number, bytes = data.copyOfRange(pos, end)))
                    pos = end
                }
                5 -> { require(data.size - pos >= 4); pos += 4 }
                else -> error("wire type")
            }
        }
        return result
    }
    private fun List<Field>.number(id: Int) = lastOrNull { it.number == id && it.bytes == null }?.value
    private fun List<Field>.bytes(id: Int) = lastOrNull { it.number == id }?.bytes
    private fun List<Field>.string(id: Int) = bytes(id)?.toString(Charsets.UTF_8)?.take(512)
    private fun hex(n: Long) = java.lang.Long.toHexString(n)

    private fun parse(data: ByteArray): String {
        val root = fields(data)
        val signal = root.bytes(10)?.let(::fields) ?: error("signal missing")
        val tid = root.number(6)
        val thread = root.asSequence().filter { it.number == 16 && it.bytes != null }.map { fields(it.bytes!!) }
            .firstOrNull { it.number(1) == tid }?.bytes(2)?.let(::fields)
        return buildString {
            append("$PARSED_PREFIX${signal.string(2).orEmpty()} (${signal.number(1) ?: 0}), code ${signal.string(4).orEmpty()} (${signal.number(3) ?: 0})")
            if (signal.number(8) == 1L) append(", fault 0x${hex(signal.number(9) ?: 0)}")
            root.string(14)?.takeIf { it.isNotBlank() }?.let { append("\nabort: $it") }
            append("\nthread: ${thread?.string(2).orEmpty()} tid=${tid ?: 0}")
            thread?.filter { it.number == 4 && it.bytes != null }?.take(MAX_FRAMES)?.forEachIndexed { i, f ->
                val frame = fields(f.bytes!!)
                val file = frame.string(6).orEmpty().substringAfterLast('/')
                append("\n#$i pc ${hex(frame.number(1) ?: 0)} $file ${frame.string(4).orEmpty()}+${frame.number(5) ?: 0}")
            }
        }
    }

    private fun fallback(data: ByteArray): String {
        val out = StringBuilder("トレースの文字列:\n")
        val part = StringBuilder()
        fun flush() {
            if (part.length >= 4 && out.length < MAX_SUMMARY) out.append(part.take(512)).append('\n')
            part.setLength(0)
        }
        for (b in data) {
            val c = b.toInt() and 255
            if (c in 32..126) { if (part.length < 512) part.append(c.toChar()) } else flush()
            if (out.length >= MAX_SUMMARY) break
        }
        flush()
        return out.toString()
    }
}
