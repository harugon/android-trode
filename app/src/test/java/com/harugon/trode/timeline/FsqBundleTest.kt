package com.harugon.trode.timeline

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.util.zip.DeflaterOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FsqBundleTest {
    // 35度・139度を挟む対角の2区画。境界の両側と索引の末尾を確かめる。
    private fun sample(): FsqBundle {
        fun tile(offset: Int, name: String): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(DeflaterOutputStream(bytes)).use {
                it.writeShort(offset)
                it.writeShort(offset)
                it.writeShort(2)
                it.write(ByteArray(12) { n -> n.toByte() })
                it.writeUTF(name)
            }
            return bytes.toByteArray()
        }
        val south = tile(19999, "南店")
        val north = tile(0, "北店")
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeBytes("FSQ12026-11-17")
            it.writeInt(2)
            it.writeShort(1)
            it.writeShort(2)
            it.writeUTF("Retail")
            it.writeInt(2)
            it.writeInt(6249 * 20000 + 15949)
            it.writeInt(0)
            it.writeInt(6250 * 20000 + 15950)
            it.writeInt(south.size)
            it.write(south)
            it.write(north)
        }
        return FsqBundle(ByteBuffer.wrap(bytes.toByteArray()))
    }

    @Test
    fun acrossBoundary() {
        val bundle = sample()
        assertEquals(FsqDataInfo("2026-11-17", null, 2, bundled = true), bundle.info)
        val rows = bundle.query(FsqOsPlaces.boundingBox(35.0, 139.0, 10.0))
        assertEquals(listOf("南店", "北店"), rows.map { it.name })
        assertEquals(34.999999, rows.first().latitude, 0.0000001)
        assertEquals("000102030405060708090a0b", rows.last().fsqPlaceId)
        assertEquals("Retail", rows.last().category)
        assertTrue(bundle.query(FsqOsPlaces.boundingBox(35.01, 139.01, 10.0)).isEmpty())
        assertTrue(bundle.query(FsqOsPlaces.boundingBox(45.0, 143.0, 50.0)).isEmpty())
    }

    @Test
    fun datelineTiles() {
        fun tile(offset: Int, id: Int, name: String): ByteArray {
            val bytes = ByteArrayOutputStream()
            DataOutputStream(DeflaterOutputStream(bytes)).use {
                it.writeShort(0)
                it.writeShort(offset)
                it.writeShort(2)
                it.write(ByteArray(12) { id.toByte() })
                it.writeUTF(name)
            }
            return bytes.toByteArray()
        }
        val west = tile(100, 1, "西店")
        val east = tile(19900, 2, "東店")
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeBytes("FSQ12026-11-17")
            it.writeInt(2)
            it.writeShort(1)
            it.writeShort(2)
            it.writeUTF("Retail")
            it.writeInt(2)
            it.writeInt(4500 * 20000)
            it.writeInt(0)
            it.writeInt(4500 * 20000 + 17999)
            it.writeInt(west.size)
            it.write(west)
            it.write(east)
        }
        val bundle = FsqBundle(ByteBuffer.wrap(bytes.toByteArray()))
        val rows = FsqOsPlaces.boundingBoxes(0.0, 179.9999, 100.0).flatMap(bundle::query)
        assertEquals(setOf("西店", "東店"), rows.map { it.name }.toSet())
        assertTrue(rows.all { GeoMath.distance(0.0, 179.9999, it.latitude, it.longitude) < 100.0 })
    }
}
