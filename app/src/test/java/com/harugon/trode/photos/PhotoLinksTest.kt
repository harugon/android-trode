package com.harugon.trode.photos

import com.harugon.trode.data.local.PhotoOverrideEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoLinksTest {

    private val slots = listOf(
        PhotoLinks.Slot(key = 0, start = 0, end = 100),    // 滞在
        PhotoLinks.Slot(key = 100, start = 100, end = 200), // 移動
        PhotoLinks.Slot(key = 200, start = 200, end = 300)  // 滞在
    )

    private fun override(uri: String, kind: String, start: Long? = null, end: Long? = null, placeId: Long? = null) =
        PhotoOverrideEntity(uri = uri, kind = kind, startTime = start, endTime = end, placeId = placeId, createdAt = 0)

    @Test
    fun `撮影時刻の入る区間に付ける`() {
        val result = PhotoLinks.assign(slots, listOf(DevicePhoto("a", 50), DevicePhoto("b", 150), DevicePhoto("c", 250)), emptyList())
        assertEquals(listOf("a"), result[0]?.map { it.uri })
        assertEquals(listOf("b"), result[100]?.map { it.uri })
        assertEquals(listOf("c"), result[200]?.map { it.uri })
    }

    @Test
    fun `外した写真は付けない`() {
        val result = PhotoLinks.assign(
            slots,
            listOf(DevicePhoto("a", 50), DevicePhoto("b", 60)),
            listOf(override("a", PhotoOverrideEntity.KIND_EXCLUDE))
        )
        assertEquals(listOf("b"), result[0]?.map { it.uri })
    }

    @Test
    fun `追加した写真は、その滞在に最も重なる区間に付く`() {
        val result = PhotoLinks.assign(
            slots, emptyList(), listOf(override("picked", PhotoOverrideEntity.KIND_ATTACH, start = 190, end = 300))
        )
        assertNull(result[100])
        assertTrue(result[200]!!.single().attached)
    }

    @Test
    fun `場所の写真は訪問の時間の写真と、その場所に追加した写真`() {
        val photos = listOf(DevicePhoto("in", 50), DevicePhoto("out", 500))
        val overrides = listOf(override("added", PhotoOverrideEntity.KIND_ATTACH, start = 900, end = 950, placeId = 7))
        val result = PhotoLinks.forPlace(7, listOf(0L to 100L), photos, overrides)
        assertEquals(listOf("added", "in"), result.map { it.uri })
    }

    @Test
    fun `Wikidata と Commons の応答から画像と出典を読む`() {
        val entity = """{"entities":{"Q1":{"claims":{"P18":[{"mainsnak":{"datavalue":{"value":"Tokyo Station.jpg"}}}]}}}}"""
        assertEquals("Tokyo Station.jpg", WikimediaImages.imageFileName(entity, "Q1"))
        assertNull(WikimediaImages.imageFileName("""{"entities":{"Q1":{"claims":{}}}}""", "Q1"))

        val info = """{"query":{"pages":{"123":{"imageinfo":[{"url":"https://u/full.jpg","thumburl":"https://u/800px.jpg",
            "extmetadata":{"Artist":{"value":"<a href=\"x\">Taro</a>"},"LicenseShortName":{"value":"CC BY-SA 4.0"}}}]}}}}"""
        val image = WikimediaImages.image(info)!!
        assertEquals("https://u/800px.jpg", image.url)
        assertEquals("Taro / CC BY-SA 4.0 / Wikimedia Commons", image.attribution)
    }
}
