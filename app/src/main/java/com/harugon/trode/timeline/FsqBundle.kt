package com.harugon.trode.timeline

import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.InflaterInputStream
import kotlin.math.floor

/**
 * tools/fsq で作った、読み取り専用の地域データ（.fsqp）。
 * 検索範囲に重なる 0.02 度四方の区画だけをメモリ上で展開する。
 * SQLite の手動取り込みは別の経路で扱う。
 */
internal class FsqBundle(private val data: ByteBuffer) {
    companion object {
        private const val MAGIC = 0x46535131 // FSQ1
        private const val COLUMNS = 20_000
        private const val STEP = 20_000 // 100万分の1度単位
        private const val HEADER_BYTES = 18

        /** 先頭だけを読んで、形を確かめる（読めなければ null） */
        fun info(file: File): FsqDataInfo? = try {
            DataInputStream(file.inputStream()).use { stream ->
                val bytes = ByteArray(HEADER_BYTES)
                stream.readFully(bytes)
                header(ByteBuffer.wrap(bytes))
            }
        } catch (_: IOException) {
            null
        }

        private fun header(input: ByteBuffer): FsqDataInfo {
            if (input.int != MAGIC) throw IOException("Unsupported FSQ bundle")
            val date = ByteArray(10).also { input.get(it) }.decodeToString()
            return FsqDataInfo(date, null, input.int.toLong(), pack = true)
        }

        /** マッピングは、ファイルを閉じたり消したりした後も有効 */
        fun open(file: File): FsqBundle =
            RandomAccessFile(file, "r").use { FsqBundle(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) }

        private fun ByteBuffer.u16() = short.toInt() and 0xffff
        private fun ByteBuffer.text() = ByteArray(u16()).also { get(it) }.decodeToString()
        private fun grid(value: Double, offset: Int) = floor((value + offset) * 1_000_000 / STEP).toInt()
    }

    val info = header(data)
    private val categories = buildMap {
        repeat(data.u16()) { put(data.u16(), data.text()) }
    }
    private val tileCount = data.int
    private val index = data.position()
    private val body = index + tileCount * 8

    // 索引は (区画番号, 圧縮データの相対位置) の昇順。区画は施設があるものだけ。
    private fun key(i: Int) = data.getInt(index + i * 8)
    private fun start(i: Int) = if (i == tileCount) data.limit() else body + data.getInt(index + i * 8 + 4)

    private fun lowerBound(target: Int): Int {
        var low = 0
        var high = tileCount
        while (low < high) {
            val mid = (low + high) ushr 1
            if (key(mid) < target) low = mid + 1 else high = mid
        }
        return low
    }

    fun query(box: FsqOsPlaces.BoundingBox): List<FsqOsPlaces.Row> = buildList {
        val west = grid(box.minLng, 180)
        val east = grid(box.maxLng, 180)
        for (y in grid(box.minLat, 90)..grid(box.maxLat, 90)) {
            var i = lowerBound(y * COLUMNS + west)
            while (i < tileCount && key(i) <= y * COLUMNS + east) {
                val x = key(i) % COLUMNS
                val offset = start(i)
                val compressed = ByteArray(start(i + 1) - offset)
                data.duplicate().apply { position(offset); get(compressed) }
                val tile = ByteBuffer.wrap(InflaterInputStream(compressed.inputStream()).use { it.readBytes() })
                while (tile.hasRemaining()) {
                    val lat = (y * STEP + tile.u16() - 90_000_000) / 1_000_000.0
                    val lon = (x * STEP + tile.u16() - 180_000_000) / 1_000_000.0
                    val category = tile.u16()
                    if (lat in box.minLat..box.maxLat && lon in box.minLng..box.maxLng) {
                        val id = ByteArray(12).also { tile.get(it) }.toHexString()
                        add(FsqOsPlaces.Row(id, tile.text(), lat, lon, categories[category]))
                    } else {
                        tile.position(tile.position() + 12)
                        val length = tile.u16()
                        tile.position(tile.position() + length)
                    }
                }
                i++
            }
        }
    }
}
