package com.harugon.trode.ui.theme

import android.content.Context
import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 画面の明るさ */
enum class ThemeMode(val key: String, @param:StringRes private val labelRes: Int) {
    SYSTEM("system", R.string.match_device_settings),
    LIGHT("light", R.string.light),
    DARK("dark", R.string.dark);

    val label: String get() = txt(labelRes)

    companion object {
        fun fromKey(key: String?) = entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

/**
 * 表示の設定
 *
 * @property dynamicColor 壁紙の色を使う（Material You）。既定はオフで、Trode の配色で表示する
 * @property darkMap ダークのときに地図も暗くする（Mapbox のトークンがあるときだけ。Mapbox Dark で表示する）
 */
data class Appearance(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val darkMap: Boolean = true
)

/**
 * 表示の設定（バックアップに入れる。BackupFormat.BACKUP_PREFS）
 */
@Singleton
class AppearanceStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        const val PREFS_NAME = "app_appearance"
        private const val KEY_THEME = "theme"
        private const val KEY_DYNAMIC = "dynamic_color"
        private const val KEY_DARK_MAP = "dark_map"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _appearance = MutableStateFlow(load())
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    fun setThemeMode(mode: ThemeMode) = update { putString(KEY_THEME, mode.key) }
    fun setDynamicColor(enabled: Boolean) = update { putBoolean(KEY_DYNAMIC, enabled) }
    fun setDarkMap(enabled: Boolean) = update { putBoolean(KEY_DARK_MAP, enabled) }

    private fun update(block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _appearance.value = load()
    }

    private fun load() = Appearance(
        themeMode = ThemeMode.fromKey(prefs.getString(KEY_THEME, null)),
        dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false),
        darkMap = prefs.getBoolean(KEY_DARK_MAP, true)
    )
}
