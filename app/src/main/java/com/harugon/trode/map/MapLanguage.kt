package com.harugon.trode.map

import java.util.Locale

enum class MapLanguage(val key: String, val label: String) {
    JAPANESE("ja", "日本語（優先）"),
    LOCAL("local", "現地語"),
    ENGLISH("en", "英語"),
    DEVICE("device", "端末の言語に合わせる");

    internal fun nameFields(style: MapStyle, locale: Locale): List<String> {
        if (style.isGsi) return emptyList()
        val language = when (this) {
            LOCAL -> return listOf("name")
            DEVICE -> locale.language.ifEmpty { return listOf("name") }
            else -> key
        }
        return if (style == MapStyle.OPENFREEMAP_LIBERTY) {
            listOf("name:$language", "name_$language", "name")
        } else {
            listOf("name_$language", "name")
        }
    }

    companion object {
        fun fromKey(key: String?, default: MapLanguage = JAPANESE) = entries.firstOrNull { it.key == key } ?: default
    }
}
