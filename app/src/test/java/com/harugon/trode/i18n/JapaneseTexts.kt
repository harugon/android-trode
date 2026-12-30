package com.harugon.trode.i18n

import com.harugon.trode.R
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 端末のない単体テストで使う文。res/values-ja を（なければ res/values を）ファイルのまま読む
 *
 * META-INF/services から読まれるので、テストごとに用意しなくてよい。
 */
class JapaneseTexts : Texts.Source {
    override val version: Any = "ja"

    private val strings: Map<Int, String> by lazy { byId(R.string::class.java, TextFiles.strings("values") + TextFiles.strings("values-ja")) }
    private val plurals: Map<Int, String> by lazy {
        byId(R.plurals::class.java, TextFiles.plurals("values-ja").mapValues { it.value.getValue("other") })
    }

    override fun text(id: Int, args: Array<out Any?>): String {
        val text = strings[id] ?: error("文がありません: $id")
        return if (args.isEmpty()) text else String.format(Locale.JAPAN, text, *args)
    }

    override fun count(id: Int, count: Int, args: Array<out Any?>): String =
        String.format(Locale.JAPAN, plurals[id] ?: error("文がありません: $id"), *args)

    private fun byId(ids: Class<*>, texts: Map<String, String>): Map<Int, String> =
        ids.fields.mapNotNull { field -> texts[field.name]?.let { field.getInt(null) to it } }.toMap()
}

/** res の文のファイル */
object TextFiles {
    fun strings(folder: String): Map<String, String> =
        elements(folder, "string").associate { it.getAttribute("name") to unescape(it.textContent) }

    fun plurals(folder: String): Map<String, Map<String, String>> = elements(folder, "plurals").associate { plural ->
        val items = plural.getElementsByTagName("item")
        plural.getAttribute("name") to (0 until items.length).map { items.item(it) as Element }
            .associate { it.getAttribute("quantity") to unescape(it.textContent) }
    }

    /** 訳さないと決めた文の名前 */
    fun untranslatable(): Set<String> =
        elements("values", "string").filter { it.getAttribute("translatable") == "false" }.map { it.getAttribute("name") }.toSet()

    private fun elements(folder: String, tag: String): List<Element> =
        listOf("main", "updater").flatMap { File("src/$it/res/$folder").listFiles().orEmpty().toList() }
            .filter { it.name == "strings.xml" || it.name == "texts.xml" }
            .flatMap { file ->
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.getElementsByTagName(tag)
                (0 until nodes.length).map { nodes.item(it) as Element }
            }

    /** 資源の書き方（前後の " と、\ のあとの文字）をほどく */
    private fun unescape(raw: String): String {
        val text = if (raw.length >= 2 && raw.startsWith('"') && raw.endsWith('"')) raw.substring(1, raw.length - 1) else raw
        return Regex("""\\(.)""").replace(text) {
            when (val c = it.groupValues[1]) { "n" -> "\n"; "t" -> "\t"; else -> c }
        }
    }
}
