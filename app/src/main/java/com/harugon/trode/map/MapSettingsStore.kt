package com.harugon.trode.map

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 地図の設定
 *
 * @property selected 設定で選んだスタイル（トークンを消しても選択は残し、再び設定すれば戻る）
 * @property mapboxToken Mapbox のアクセストークン（未設定なら null）
 */
data class MapSettings(
    val selected: MapStyle = MapStyle.DEFAULT,
    val mapboxToken: String? = null,
    /** ダークで表示している（設定 → 地図と表示 の「地図も暗くする」がオンのときだけ true にして渡す） */
    val dark: Boolean = false,
    val language: MapLanguage = MapLanguage.JAPANESE
) {
    /**
     * 実際に表示するスタイル（トークンが必要なのに未設定なら国土地理院。
     * ダークでトークンがあれば Mapbox Dark。国土地理院には暗い地図がないので、トークンがなければそのまま）
     */
    val effective: MapStyle
        get() = if (dark && MapStyle.MAPBOX_DARK.styleUri(mapboxToken) != null) MapStyle.MAPBOX_DARK
        else MapStyle.effective(selected, mapboxToken)

    /** 選んだスタイルと実際に表示しているスタイルが違う理由 */
    val override: MapStyleOverride
        get() = when {
            effective == selected -> MapStyleOverride.NONE
            dark && effective == MapStyle.MAPBOX_DARK -> MapStyleOverride.DARK_THEME
            else -> MapStyleOverride.NO_TOKEN
        }

    /**
     * 設定の一覧に出す説明（選んだスタイルと、違うときは実際に表示しているスタイルとその理由）
     */
    val summary: String
        get() = when (override) {
            MapStyleOverride.NONE -> "${effective.label}（${effective.description}）"
            MapStyleOverride.NO_TOKEN -> "${selected.label}（トークンが未設定のため${effective.label}で表示中）"
            MapStyleOverride.DARK_THEME -> "${selected.label}（ダークのため${effective.label}で表示中）"
        }
}

/** 選んだスタイルと違うスタイルで表示している理由 */
enum class MapStyleOverride {
    /** 選んだとおりに表示している */
    NONE,

    /** Mapbox を選んだがトークンが未設定なので、国土地理院で表示している */
    NO_TOKEN,

    /** ダークで「地図も暗くする」がオンなので、Mapbox Dark で表示している */
    DARK_THEME
}

/**
 * 地図の設定（SharedPreferences）
 *
 * スタイルの選択はバックアップするが、アクセストークンは Webhook のシークレットと同じく
 * バックアップ・機種変更の転送から外す（data_extraction_rules.xml）。
 * トークンはソースに埋め込まず、ユーザーが設定画面で入力したものだけを使う。
 */
@Singleton
class MapSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS_NAME = "map_settings"
        private const val SECRET_PREFS_NAME = "mapbox_token"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_STYLE = "style"
        private const val KEY_TOKEN = "token"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secretPrefs = context.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<MapSettings> = _settings.asStateFlow()

    /**
     * スタイルを選ぶ（トークンが必要なスタイルは、トークンを設定してからでないと選べない）
     */
    fun setStyle(style: MapStyle) {
        if (style.styleUri(_settings.value.mapboxToken) == null) return
        prefs.edit().putString(KEY_STYLE, style.key).apply()
        _settings.value = load()
    }

    /**
     * Mapbox のアクセストークンを保存する（空なら消す）
     */
    fun setMapboxToken(token: String?) {
        val trimmed = token?.trim().orEmpty()
        secretPrefs.edit().apply {
            if (trimmed.isEmpty()) remove(KEY_TOKEN) else putString(KEY_TOKEN, trimmed)
        }.apply()
        _settings.value = load()
    }

    fun setLanguage(language: MapLanguage) {
        prefs.edit().putString(KEY_LANGUAGE, language.key).apply()
        _settings.value = load()
    }

    private fun load() = MapSettings(
        language = MapLanguage.fromKey(prefs.getString(KEY_LANGUAGE, null)),
        selected = MapStyle.fromKey(prefs.getString(KEY_STYLE, null)),
        mapboxToken = secretPrefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
    )
}
