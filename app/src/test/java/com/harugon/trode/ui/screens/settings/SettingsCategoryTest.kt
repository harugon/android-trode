package com.harugon.trode.ui.screens.settings

import com.harugon.trode.ui.navigation.Routes
import com.harugon.trode.ui.navigation.bottomNavItems
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCategoryTest {

    @Test
    fun `カテゴリのルートはほかの画面のルートと重ならない`() {
        val routes = SettingsCategory.entries.map { it.route } + SettingsSection.entries.map { it.route } + listOf(SettingsCategory.MAP_STYLE_ROUTE, SettingsCategory.DELETE_ROUTE)
        val others = bottomNavItems.map { it.route } + listOf(
            Routes.EXPORT, Routes.EDIT_HISTORY, Routes.SEARCH, Routes.PLACE,
            Routes.BACKUP, Routes.DIAGNOSTICS, Routes.PRIVACY, Routes.ONBOARDING, Routes.QUALITY
        )
        assertEquals(routes.size, routes.toSet().size)
        assertTrue(routes.none { it in others })
    }

    @Test
    fun `カテゴリのルートから戻せる`() {
        SettingsCategory.entries.forEach { assertEquals(it, SettingsCategory.fromRoute(it.route)) }
        SettingsSection.entries.forEach { assertEquals(it.category, SettingsCategory.fromRoute(it.route)) }
        assertNull(SettingsCategory.fromRoute("settings"))
        assertNull(SettingsCategory.fromRoute(null))
    }

    @Test
    fun `設定のトップに並べるカテゴリは11個で、名前が重ならない`() {
        assertEquals(11, SettingsCategory.entries.size)
        assertEquals(listOf(5, 3, 3), SettingsGroup.entries.map { group -> SettingsCategory.entries.count { it.group == group } })
        val titles = SettingsCategory.entries.map { it.title }
        assertEquals(titles.size, titles.toSet().size)
    }

    @Test
    fun 検索は全角半角と大文字小文字の違いを吸収し複数の語を使える() {
        assertEquals(searchSettings("GPS"), searchSettings(" ｇＰｓ "))
        assertEquals(SettingsSection.ACCURACY.route, searchSettings("ＧＰＳ　精度").single().destination)
        assertEquals(SettingsCategory.DISPLAY, searchSettings("ﾀﾞｰｸﾓｰﾄﾞ").single().category)
        assertEquals(SettingsSection.PHOTOS.route, searchSettings("写真 タイムライン").single().destination)
        assertEquals(SettingsSection.WEBHOOK_OPTIONS.route, searchSettings("webhook URL").single().destination)
        assertEquals(3, searchSettings("電池").size)
        assertEquals("電池の制限と省電力", searchSettings("省電力 Doze").single().title)
        assertEquals(listOf(SettingsSection.POI.route, SettingsCategory.REGIONS.route), searchSettings("FSQ").map { it.destination })
        for (place in listOf("フランス", "ハワイ", "Thailand")) assertEquals(place, listOf(SettingsCategory.REGIONS.route), searchSettings(place).map { it.destination })
        assertEquals(Routes.DIAGNOSTICS, searchSettings("衛星").single().destination)
        assertEquals(Routes.DIAGNOSTICS, searchSettings("気圧").single().destination)
        assertTrue(searchSettings("アップデート").isEmpty())
        assertEquals(SettingsSection.UPDATE.route, searchSettings("アップデート", updatesAvailable = true).single().destination)
        assertTrue(searchSettings("　 ").isEmpty())
        assertTrue(searchSettings("存在しない設定").isEmpty())
    }

    @Test
    fun 検索から設定や確認画面に直接移動できる() {
        assertEquals(SettingsCategory.DELETE_ROUTE, searchSettings("削除").single().destination)
        assertEquals(SettingsCategory.MAP_STYLE_ROUTE, searchSettings("Mapbox").single().destination)
        assertEquals(Routes.PRIVACY, searchSettings("ポリシー").single().destination)
        assertEquals(Routes.BACKUP, searchSettings("復元").single().destination)
        assertEquals(Routes.quality(), searchSettings("誤判定").single().destination)
        assertEquals(Routes.recordProblems(), searchSettings("記録漏れ").single().destination)
        assertEquals(Routes.DIAGNOSTICS, searchSettings("技術診断").single().destination)
        assertEquals("settings/places/TRIP", searchSettings("電車").single().destination)
        assertTrue(SettingsCategory.entries.all { category ->
            searchSettings(category.title).any { it.destination == category.route }
        })
    }

    @Test
    fun 記録の経過時間は分を境に単位を変える() {
        val utc = java.time.ZoneOffset.UTC
        assertEquals("12秒前", formatLastLocation(0, 12999, utc))
        assertEquals("1分前", formatLastLocation(0, 60000, utc))
    }

    @Test
    fun 期間と停止と連携先の名前で操作を探せる() {
        assertEquals(Routes.EXPORT, searchSettings("期間").single().destination)
        assertEquals(Routes.EXPORT, searchSettings("期間指定").single().destination)
        assertTrue(matchesRecordingToggle("停止"))
        assertTrue(matchesRecordingToggle("記録を止める"))
        for (query in listOf("Ｄｒｏｐｂｏｘ", "ドロップボックス")) {
            assertTrue(searchSettings(query, dropboxAvailable = false).isEmpty())
            assertEquals(Routes.BACKUP, searchSettings(query, dropboxAvailable = true).single().destination)
        }
    }
}
