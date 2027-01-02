package com.harugon.trode.map

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.HomeCountry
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
    val language: MapLanguage = MapLanguage.JAPANESE,
    /** 登録したカスタム地図 */
    val customMaps: List<CustomMap> = emptyList(),
    /** 通常地図に選んだカスタム地図（あれば [selected] より優先する） */
    val custom: CustomMap? = null,
    /** 旅のムービーに選んだカスタム地図 */
    val movieMap: CustomMap? = null,
    /** 選んでいないとき・選んだ地図を表示できないときのスタイル（使い始めた国で決まる） */
    val default: MapStyle = MapStyle.DEFAULT,
    /** 通常地図に選んだが、トークンがなくて表示できない Mapbox Studio の地図（トークンを設定し直せば戻る） */
    val locked: CustomMap? = null,
    /** この地図に描くものに、日本の外が含まれる（地図ごとに決めて渡す。[OutsideJapan]） */
    val outsideJapan: Boolean = false
) {
    /** [outsideJapan] を見ないで決めたスタイル */
    private val usual: MapStyle
        get() = if (custom != null) { if (custom.studio != null) MapStyle.MAPBOX_STREETS else MapStyle.DEFAULT_WORLD }
        else if (dark && MapStyle.MAPBOX_DARK.styleUri(mapboxToken) != null) MapStyle.MAPBOX_DARK
        else MapStyle.effective(selected, mapboxToken, default)

    /** 日本だけの地図で表示するか（日本の外を描くときは、世界の地図に替える） */
    val japanOnly: Boolean get() = usual.coverage == MapCoverage.JAPAN

    /** 日本の外が含まれるので、日本だけの地図の代わりに世界の地図で表示しているか（地図の上に理由を出す） */
    val worldInstead: Boolean get() = outsideJapan && japanOnly

    /**
     * 実際に表示するスタイル（トークンが必要なのに未設定なら初期値の地図。
     * ダークでトークンがあれば Mapbox Dark。国土地理院には暗い地図がないので、トークンがなければそのまま。
     * 国土地理院には日本の外の地図がないので、日本の外を描く地図では OpenFreeMap にする）
     *
     * カスタム地図では、ロゴ・出典・拡大の上限の決まりが同じ地図を返す（Mapbox Studio の地図は Mapbox、ほかは OpenFreeMap）。
     */
    val effective: MapStyle get() = if (worldInstead) MapStyle.DEFAULT_WORLD else usual

    /** 設定で選んだ地図の名前（表示できないものを含む） */
    val chosenLabel: String get() = (custom ?: locked)?.name ?: selected.label

    /** 実際に表示している地図の名前・出典（カスタム地図を含む） */
    val label: String get() = custom?.name ?: effective.label
    val credit: String get() = custom?.credit ?: effective.credit

    /** 実際に表示している地図の背景が暗いか（重ねる線と文字の色を決める） */
    val isDark: Boolean get() = custom?.dark ?: effective.isDark

    /** 地図に重ねる文字のフォント（空なら、文字の配信元がないので文字を重ねない） */
    val labelFonts: List<String> get() = custom?.labelFonts ?: effective.labelFonts

    /** 選んだスタイルと実際に表示しているスタイルが違う理由 */
    val override: MapStyleOverride
        get() = when {
            custom != null -> MapStyleOverride.NONE
            locked != null -> MapStyleOverride.NO_TOKEN
            usual == selected -> MapStyleOverride.NONE
            dark && usual == MapStyle.MAPBOX_DARK -> MapStyleOverride.DARK_THEME
            else -> MapStyleOverride.NO_TOKEN
        }

    /**
     * 設定の一覧に出す説明（選んだスタイルと、違うときは実際に表示しているスタイルとその理由）
     */
    val summary: String
        get() = custom?.name ?: when (override) {
            MapStyleOverride.NONE -> txt(R.string.label_with_description, effective.label, effective.description)
            MapStyleOverride.NO_TOKEN -> txt(R.string.showing_because_no_token_is_set, chosenLabel, effective.label)
            MapStyleOverride.DARK_THEME -> txt(R.string.showing_in_dark_theme, chosenLabel, effective.label)
        }
}

/** 選んだスタイルと違うスタイルで表示している理由 */
enum class MapStyleOverride {
    /** 選んだとおりに表示している */
    NONE,

    /** Mapbox を選んだがトークンが未設定なので、初期値の地図で表示している */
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
 *
 * 選んでいないときの初期値は、初めて起動したときに1度だけ決めて残す（[Region]。あとで SIM や言語が変わっても地図は変わらない）。
 * 前から使っている人は、これまでどおり国土地理院と日本語のまま。
 */
@Singleton
class MapSettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val homeCountry: HomeCountry = HomeCountry(context)
) {
    /** 初期値の組（日本か、それ以外か） */
    private enum class Region(val key: String, val style: MapStyle, val language: MapLanguage) {
        JAPAN("jp", MapStyle.DEFAULT, MapLanguage.JAPANESE),
        WORLD("world", MapStyle.DEFAULT_WORLD, MapLanguage.DEVICE)
    }

    companion object {
        private const val PREFS_NAME = "map_settings"
        private const val SECRET_PREFS_NAME = "mapbox_token"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_STYLE = "style"
        private const val KEY_TOKEN = "token"
        private const val KEY_REGION = "default_region"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secretPrefs = context.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE)

    private val region: Region = Region.entries.firstOrNull { it.key == prefs.getString(KEY_REGION, null) }
        ?: decideRegion().also { prefs.edit().putString(KEY_REGION, it.key).apply() }

    private val customPrefs = context.getSharedPreferences("custom_maps", Context.MODE_PRIVATE)
    private var catalog = runCatching {
        Json.decodeFromString<List<CustomMap>>(customPrefs.getString("catalog", null) ?: "[]")
            .filter { it.isStored(context) }
    }.getOrDefault(emptyList())

    internal fun addCustom(map: CustomMap) {
        require(map.isStored(context))
        catalog = catalog + map
        customPrefs.edit().putString("catalog", Json.encodeToString(catalog)).apply()
        _settings.value = load()
    }

    fun selectCustom(map: CustomMap?, movie: Boolean) {
        require(map == null || (map in catalog && (!movie || map.allowMovie)))
        customPrefs.edit().putString(if (movie) "movie" else "normal", map?.id).apply()
        _settings.value = load()
    }

    fun removeCustom(map: CustomMap) {
        if (map !in catalog) return
        catalog = catalog - map
        val edit = customPrefs.edit().putString("catalog", Json.encodeToString(catalog))
        for (key in listOf("normal", "movie")) if (customPrefs.getString(key, null) == map.id) edit.remove(key)
        edit.apply()
        _settings.value = load()
        map.discard(context)
    }

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<MapSettings> = _settings.asStateFlow()

    /**
     * スタイルを選ぶ（トークンが必要なスタイルは、トークンを設定してからでないと選べない）
     */
    fun setStyle(style: MapStyle) {
        if (style.styleUri(_settings.value.mapboxToken) == null) return
        customPrefs.edit().remove("normal").apply()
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

    private fun decideRegion(): Region {
        fun flag(prefs: String, key: String) = context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getBoolean(key, false)
        // 初回の案内を終えた・もう記録しているなら、この初期値ができる前から使っている人（OnboardingStore・ServiceStateManager の値）
        val existing = flag("onboarding", "done") || flag("service_state_prefs", "service_enabled")
        return if (existing || homeCountry.code().let { it == null || it == "JP" }) Region.JAPAN else Region.WORLD
    }

    private fun load(): MapSettings {
        val token = secretPrefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
        val chosen = catalog.find { it.id == customPrefs.getString("normal", null) }
        val locked = chosen?.takeIf { it.studio != null && token == null }
        return MapSettings(
            customMaps = catalog,
            custom = chosen.takeIf { locked == null },
            locked = locked,
            movieMap = catalog.find { it.allowMovie && it.id == customPrefs.getString("movie", null) },
            default = region.style,
            language = MapLanguage.fromKey(prefs.getString(KEY_LANGUAGE, null), region.language),
            selected = MapStyle.fromKey(prefs.getString(KEY_STYLE, null), region.style),
            mapboxToken = token
        )
    }
}
