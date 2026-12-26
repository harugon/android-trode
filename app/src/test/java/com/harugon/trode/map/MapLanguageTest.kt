package com.harugon.trode.map

import com.harugon.trode.ui.components.isNameLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maplibre.android.style.expressions.Expression
import java.util.Locale

class MapLanguageTest {
    @Test
    fun japaneseByDefaultForAllMapboxStyles() {
        assertEquals(MapLanguage.JAPANESE, MapLanguage.fromKey(null))
        assertEquals(MapLanguage.JAPANESE, MapLanguage.fromKey("unknown"))
        MapStyle.entries.filter { it.requiresToken }.forEach {
            assertEquals(listOf("name_ja", "name"), MapLanguage.JAPANESE.nameFields(it, Locale.US))
        }
    }

    @Test
    fun languageAndStyleDetermineFallback() {
        val style = MapStyle.MAPBOX_STREETS
        assertEquals(listOf("name"), MapLanguage.LOCAL.nameFields(style, Locale.US))
        assertEquals(listOf("name_en", "name"), MapLanguage.ENGLISH.nameFields(style, Locale.JAPAN))
        assertEquals(listOf("name_fr", "name"), MapLanguage.DEVICE.nameFields(style, Locale.FRANCE))
        assertEquals(listOf("name"), MapLanguage.DEVICE.nameFields(style, Locale.ROOT))
        assertEquals(
            listOf("name:ja", "name_ja", "name"),
            MapLanguage.JAPANESE.nameFields(MapStyle.OPENFREEMAP_LIBERTY, Locale.US)
        )
        MapLanguage.entries.forEach {
            assertTrue(it.nameFields(MapStyle.GSI, Locale.US).isEmpty())
            assertTrue(it.nameFields(MapStyle.GSI_PALE, Locale.US).isEmpty())
            assertTrue(it.nameFields(MapStyle.GSI_PHOTO, Locale.US).isEmpty())
            assertEquals(it, MapLanguage.fromKey(it.key))
        }
    }

    @Test
    fun recognisesMapboxAndLibertyNames() {
        val name = Expression.coalesce(Expression.get("name_en"), Expression.get("name"))
        assertTrue(name.toArray().isNameLabel())
        assertTrue(Expression.raw("""["format",["get","name"],{}]""").toArray().isNameLabel())
        val liberty = Expression.raw(
            """["case",["has","name:nonlatin"],["concat",["get","name:latin"]," ",["get","name:nonlatin"]],["coalesce",["get","name_en"],["get","name"]]]"""
        )
        assertTrue(liberty.toArray().isNameLabel())
    }

    @Test
    fun leavesRoadNumbersAndMixedLabelsAlone() {
        assertFalse(Expression.get("ref").toArray().isNameLabel())
        assertFalse(Expression.get("housenumber").toArray().isNameLabel())
        assertFalse(Expression.concat(Expression.get("name"), Expression.get("ref")).toArray().isNameLabel())
    }
}
