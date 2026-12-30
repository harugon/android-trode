package com.harugon.trode.map

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapSettingsStoreTest {

    private lateinit var context: Context
    private val token = "pk.eyJ1IjoidGVzdCJ9.abc"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        listOf("map_settings", "mapbox_token").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test
    fun `表示言語は初期値が日本語でスタイル変更後も復元できる`() {
        val store = MapSettingsStore(context)
        assertEquals(MapLanguage.JAPANESE, store.settings.value.language)
        store.setLanguage(MapLanguage.ENGLISH)
        store.setStyle(MapStyle.OPENFREEMAP_LIBERTY)
        assertEquals(MapLanguage.ENGLISH, MapSettingsStore(context).settings.value.language)
    }

    @Test
    fun `初めは国土地理院で、トークンがないと Mapbox を選べない`() {
        val store = MapSettingsStore(context)
        assertEquals(MapStyle.GSI, store.settings.value.effective)

        store.setStyle(MapStyle.MAPBOX_DARK)

        assertEquals(MapStyle.GSI, store.settings.value.selected)
    }

    /** 日本の外の端末として作る */
    private fun abroad(): Context {
        val config = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.US) }
        return context.createConfigurationContext(config)
    }

    @Test
    fun `日本の外で使い始めた人は OpenFreeMap と端末の言語になり、あとで国が変わっても変えない`() {
        MapSettingsStore(abroad()).settings.value.let {
            assertEquals(MapStyle.OPENFREEMAP_LIBERTY, it.effective)
            assertEquals(MapLanguage.DEVICE, it.language)
            assertEquals("トークンがなければ初期値の地図", MapStyle.OPENFREEMAP_LIBERTY, it.copy(selected = MapStyle.MAPBOX_LIGHT).effective)
        }
        assertEquals(MapStyle.OPENFREEMAP_LIBERTY, MapSettingsStore(context).settings.value.effective)
    }

    @Test
    fun `前から使っている人は、日本の外でも国土地理院のまま`() {
        val onboarding = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)
        onboarding.edit().putBoolean("done", true).commit()
        val settings = MapSettingsStore(abroad()).settings.value
        onboarding.edit().clear().commit()
        assertEquals(MapStyle.GSI, settings.effective)
        assertEquals(MapLanguage.JAPANESE, settings.language)
    }

    @Test
    fun `OpenFreeMap Liberty はトークンなしで保存と復元ができる`() {
        val store = MapSettingsStore(context)
        store.setStyle(MapStyle.OPENFREEMAP_LIBERTY)

        assertEquals(MapStyle.OPENFREEMAP_LIBERTY, store.settings.value.selected)
        assertEquals(MapStyle.OPENFREEMAP_LIBERTY, MapSettingsStore(context).settings.value.effective)
        // 既存のダーク設定: Mapbox トークンがある場合だけ Mapbox Dark を優先する。
        assertEquals(MapStyle.OPENFREEMAP_LIBERTY, MapSettings(selected = MapStyle.OPENFREEMAP_LIBERTY, dark = true).effective)
        assertEquals(
            MapStyle.MAPBOX_DARK,
            MapSettings(selected = MapStyle.OPENFREEMAP_LIBERTY, mapboxToken = token, dark = true).effective
        )
    }

    @Test
    fun `トークンを消すと国土地理院で表示し、設定し直すと選んでいたスタイルに戻る`() {
        val store = MapSettingsStore(context)
        store.setMapboxToken(" $token ")
        store.setStyle(MapStyle.MAPBOX_OUTDOORS)
        assertEquals(MapStyle.MAPBOX_OUTDOORS, MapSettingsStore(context).settings.value.effective)
        assertEquals(token, MapSettingsStore(context).settings.value.mapboxToken)

        store.setMapboxToken(null)
        assertNull(store.settings.value.mapboxToken)
        assertEquals(MapStyle.MAPBOX_OUTDOORS, store.settings.value.selected)
        assertEquals(MapStyle.GSI, store.settings.value.effective)

        store.setMapboxToken(token)
        assertEquals(MapStyle.MAPBOX_OUTDOORS, store.settings.value.effective)
    }
}
