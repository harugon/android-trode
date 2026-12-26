package com.harugon.trode.photos

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.CommuteFixture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 場所の画像を出す・探す条件（自宅・職場では、どの画面でも出さず、探しもしない）
 */
@RunWith(RobolectricTestRunner::class)
class PlaceImageTest {
    private val tower = PlaceEntity(
        placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, poiName = "見本タワー", poiWikidata = "Q1",
        imageUrl = "https://sample.invalid/a.jpg", imageAttribution = "撮影者 / CC0", createdAt = 0, updatedAt = 0
    )

    @Test
    fun `画像を見つけたあとで職場・自宅にした場所は、画像を出さない（種別を戻せばまた出す）`() {
        assertEquals("https://sample.invalid/a.jpg", tower.image?.url)
        val special = listOf(
            tower.copy(category = PlaceEntity.CATEGORY_WORK), tower.copy(category = PlaceEntity.CATEGORY_HOME),
            tower.copy(autoCategory = PlaceEntity.CATEGORY_WORK)
        )
        special.forEach { assertNull(it.image) }
        assertNotNull(special.first().copy(category = PlaceEntity.CATEGORY_NONE).image)
    }

    @Test
    fun `自宅・職場の施設は、画像を探さない`() = runBlocking {
        val unknown = tower.copy(imageUrl = null, imageAttribution = null)
        assertTrue(unknown.wantsImage)
        assertFalse(tower.wantsImage)
        val work = unknown.copy(category = PlaceEntity.CATEGORY_WORK)
        assertFalse(work.wantsImage)

        CommuteFixture().use { f ->
            f.db.placeDao().updatePlace(work)
            PlaceImageFetcher(f.db.placeDao(), f.clock).ensureImage(work)
            // 探していれば、見つからなくても探した時刻が残る
            assertNull(f.db.placeDao().getPlace(1)!!.imageAttemptedAt)
        }
    }
}
