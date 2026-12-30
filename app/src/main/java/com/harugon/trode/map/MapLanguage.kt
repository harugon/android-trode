package com.harugon.trode.map

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.util.Locale

enum class MapLanguage(val key: String, @param:StringRes private val labelRes: Int) {
    JAPANESE("ja", R.string.japanese_preferred),
    LOCAL("local", R.string.local_language),
    ENGLISH("en", R.string.english),
    DEVICE("device", R.string.match_device_language);

    val label: String get() = txt(labelRes)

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
