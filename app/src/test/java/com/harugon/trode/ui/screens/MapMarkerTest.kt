package com.harugon.trode.ui.screens

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.components.MapMarkerImages
import com.harugon.trode.ui.components.MapMarkerKind
import com.harugon.trode.ui.theme.LightColorScheme
import com.harugon.trode.ui.theme.activityColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 地図の滞在のマーカー（形の種類と、訪れた順番）
 */
class MapMarkerTest {

    private val colors = activityColors(LightColorScheme, darkTheme = false, harmonize = false)

    private fun visit(start: Long, category: String?, name: String) = TimelineItem(
        kind = TimelineItem.Kind.VISIT,
        startTime = start,
        endTime = start + 60_000,
        centerLatitude = 35.0,
        centerLongitude = 139.0,
        placeName = name,
        placeCategory = category
    )

    @Test
    fun `番号は一覧の並びによらず、その日に訪れた古い順に1から振る`() {
        // タイムラインの一覧は新しい順に並ぶ
        val items = listOf(
            visit(3_000_000, null, "カフェ"),
            visit(2_000_000, PlaceEntity.CATEGORY_WORK, "オフィス"),
            visit(1_000_000, PlaceEntity.CATEGORY_HOME, "自宅")
        )
        val markers = buildMapMarkers(items, colors)
        assertEquals(listOf("自宅", "オフィス", "カフェ"), markers.map { it.label })
        assertEquals(listOf(1, 2, 3), markers.map { it.order })
    }

    @Test
    fun `自宅と職場は専用の形、そのほかの場所は共通の形にする`() {
        assertEquals(MapMarkerKind.HOME, mapMarkerKind(PlaceEntity.CATEGORY_HOME))
        assertEquals(MapMarkerKind.WORK, mapMarkerKind(PlaceEntity.CATEGORY_WORK))
        assertEquals(MapMarkerKind.PLACE, mapMarkerKind(null))
        assertEquals(MapMarkerKind.PLACE, mapMarkerKind(PlaceEntity.CATEGORY_NONE))
    }

    @Test
    fun `マーカーの画像は種類と色の組ごとに1枚（色の書き方の違いでは分けない）`() {
        assertEquals(
            MapMarkerImages.imageName(MapMarkerKind.HOME, "#1e5eff"),
            MapMarkerImages.imageName(MapMarkerKind.HOME, "#1E5EFF")
        )
        assertNotEquals(
            MapMarkerImages.imageName(MapMarkerKind.HOME, "#1E5EFF"),
            MapMarkerImages.imageName(MapMarkerKind.WORK, "#1E5EFF")
        )
        assertNotEquals(
            MapMarkerImages.imageName(MapMarkerKind.HOME, "#1E5EFF"),
            MapMarkerImages.imageName(MapMarkerKind.HOME, "#10B981")
        )
    }
}
