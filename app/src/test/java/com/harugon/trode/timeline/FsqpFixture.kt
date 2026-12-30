package com.harugon.trode.timeline

import java.io.DataOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/** 施設が1つだけ入った地域データ（.fsqp） */
fun fsqpFile(file: File, name: String, latitude: Double, longitude: Double): File {
    val y = (latitude * 1_000_000).roundToInt() + 90_000_000
    val x = (longitude * 1_000_000).roundToInt() + 180_000_000
    val tile = ByteArrayOutputStream()
    DataOutputStream(DeflaterOutputStream(tile, Deflater())).use {
        it.writeShort(y % 20_000)
        it.writeShort(x % 20_000)
        it.writeShort(0)
        it.write(ByteArray(12) { i -> (name.hashCode() + i).toByte() })
        it.writeUTF(name)
    }
    DataOutputStream(file.outputStream()).use {
        it.writeBytes("FSQ12026-12-17")
        it.writeInt(1)
        it.writeShort(0)
        it.writeInt(1)
        it.writeInt(y / 20_000 * 20_000 + x / 20_000)
        it.writeInt(0)
        it.write(tile.toByteArray())
    }
    return file
}
