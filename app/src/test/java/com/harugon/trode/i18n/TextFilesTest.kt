package com.harugon.trode.i18n

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 英語（res/values）と日本語（res/values-ja）の文が、同じ組でそろっているか
 */
class TextFilesTest {

    private val english = TextFiles.strings("values")
    private val japanese = TextFiles.strings("values-ja")
    private val englishPlurals = TextFiles.plurals("values")
    private val japanesePlurals = TextFiles.plurals("values-ja")

    @Test
    fun `どの文も、英語と日本語の両方がある`() {
        assertEquals(emptySet<String>(), (english.keys - TextFiles.untranslatable()) - japanese.keys)
        assertEquals(emptySet<String>(), japanese.keys - english.keys)
        assertEquals(englishPlurals.keys, japanesePlurals.keys)
    }

    @Test
    fun `差し込む値は、英語と日本語で同じ`() {
        val different = japanese.keys.filter { placeholders(japanese.getValue(it)) != placeholders(english.getValue(it)) } +
            japanesePlurals.keys.filter { name ->
                (englishPlurals.getValue(name).values + japanesePlurals.getValue(name).values).map(::placeholders).distinct().size > 1
            }
        assertEquals(emptyList<String>(), different)
    }

    @Test
    fun `英語の文に、訳し忘れの日本語がない`() {
        // 日本語の名前そのものを例に出している文
        val quoted = setOf("showing_maps_the_map_of_the_area_shown")
        val left = (english - quoted).filterValues(JAPANESE::containsMatchIn).keys +
            englishPlurals.filterValues { forms -> forms.values.any(JAPANESE::containsMatchIn) }.keys
        assertEquals(emptySet<String>(), left)
    }

    /** 差し込む場所（%1$s など）と、書式の数（%.1f など） */
    private fun placeholders(text: String): Set<String> = PLACEHOLDER.findAll(text).map { it.value }.toSet()

    private companion object {
        val PLACEHOLDER = Regex("""%(?:\d+\$)?[,.]?\d*[sdf]""")
        val JAPANESE = Regex("[\\u3040-\\u30ff\\u3400-\\u9fff\\uff01-\\uff5e、。「」・〜]")
    }
}
