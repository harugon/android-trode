package com.harugon.trode.timeline

import android.content.Context
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * タイムライン判定のユーザー設定（SharedPreferences）
 *
 * 値が変わると params が更新され、TimelineRepository が表示中の日を再計算する
 * （確定して保存した日は再計算しない。TimelineParams を参照）。
 * 周辺施設名の自動取得とその検索先、移動の経路の照合は判定に影響しないため、params とは別に持つ。
 */
@Singleton
class TimelineSettingsStore @Inject constructor(
    @ApplicationContext context: Context,
    private val clock: AppClock
) {
    companion object {
        private const val PREFS_NAME = "timeline_settings"
        private const val KEY_STAY_MIN_MINUTES = "stay_min_minutes"
        private const val KEY_MAX_ACCURACY_M = "max_accuracy_m"
        private const val KEY_SMOOTHING = "smoothing"
        private const val KEY_POI_LOOKUP = "poi_lookup"
        private const val KEY_POI_SOURCE = "poi_source"
        private const val KEY_POI_SOURCE_CHANGED_AT = "poi_source_changed_at"
        private const val KEY_POI_SOURCE_DEFAULT = "poi_source_default"
        private const val KEY_ROUTE_LOOKUP = "route_lookup"
        private const val KEY_OSM_FALLBACK = "osm_fallback"

        /** 検索先ごとの、座標を送ることへの同意 */
        private fun allowedKey(source: String) = "location_allowed_$source"

        /** 設定画面で選べる「滞在とみなす時間」（分） */
        val STAY_MIN_MINUTES_OPTIONS = listOf(3, 5, 10, 15)

        /** 設定画面で選べる「使用する位置の精度上限」（メートル） */
        val MAX_ACCURACY_OPTIONS = listOf(30, 50, 100)
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // 検索先を選んでいなければ、アプリの初期値が変わると検索先も変わる。選んで切り替えたときと同じく、
        // 前の検索先で見つからなかった場所を調べ直す
        if (!prefs.contains(KEY_POI_SOURCE) && prefs.getString(KEY_POI_SOURCE_DEFAULT, null) != PoiSource.DEFAULT.key) {
            prefs.edit()
                .putString(KEY_POI_SOURCE_DEFAULT, PoiSource.DEFAULT.key)
                .putLong(KEY_POI_SOURCE_CHANGED_AT, clock.millis())
                .apply()
        }
        // 同意を取るようになる前に自分で選んだ検索先は、同意したものとして続ける
        prefs.getString(KEY_POI_SOURCE, null)?.let { key ->
            val chosen = PoiSource.fromKey(key)
            if (chosen.sendsLocation && !isAllowed(chosen)) allow(chosen)
        }
    }

    private val _params = MutableStateFlow(load())
    val params: StateFlow<TimelineParams> = _params.asStateFlow()

    private val _poiLookupEnabled = MutableStateFlow(prefs.getBoolean(KEY_POI_LOOKUP, true))

    /** 周辺施設の名前を自動取得するか */
    val poiLookupEnabled: StateFlow<Boolean> = _poiLookupEnabled.asStateFlow()

    private val _routeLookupEnabled = MutableStateFlow(prefs.getBoolean(KEY_ROUTE_LOOKUP, false))

    /**
     * 「車/電車」の移動を地図と照らし合わせ、電車か車か・経由した道を調べるか
     *
     * 経路の点を外へ送るので、初期値はオフ（ユーザーが送る内容の説明を読んでからオンにする）。
     * 送り先は「OpenStreetMap の公開 Overpass サーバー」という種類で説明して同意してもらう。サーバーを足したり替えたりしても
     * 同意は取り直さず、どのサーバーかはプライバシーの説明に書く（OverpassClient.ENDPOINTS）。
     */
    val routeLookupEnabled: StateFlow<Boolean> = _routeLookupEnabled.asStateFlow()

    private val _poiSource = MutableStateFlow(PoiSource.fromKey(prefs.getString(KEY_POI_SOURCE, null)))

    /** 周辺施設の名前を調べる検索先（自動取得と、名前を選び直すときの一覧の両方） */
    val poiSource: StateFlow<PoiSource> = _poiSource.asStateFlow()

    /** [source] に、探す場所の座標を送ることに同意しているか（端末の中で探すものは、いつでも使える） */
    fun isAllowed(source: PoiSource): Boolean = !source.sendsLocation || isAllowed(source.key)

    fun allow(source: PoiSource) = allow(source.key)

    /** 検索先の種類にないもの（Open Places の手動検索）は、出どころの名前で持つ */
    fun isAllowed(source: String): Boolean = prefs.getBoolean(allowedKey(source), false)

    fun allow(source: String) {
        prefs.edit().putBoolean(allowedKey(source), true).apply()
    }

    private val _osmFallback = MutableStateFlow(prefs.getBoolean(KEY_OSM_FALLBACK, false))

    /**
     * 施設データのない国の場所を、OpenStreetMap で調べてよいか（検索先が FSQ OS Places のときに使う）
     *
     * 座標を外へ送るので、初期値はオフ（ユーザーが送る内容の説明を読んでからオンにする）。
     */
    val osmFallback: StateFlow<Boolean> = _osmFallback.asStateFlow()

    fun setOsmFallback(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OSM_FALLBACK, enabled).apply()
        if (enabled) allow(PoiSource.OPEN_STREET_MAP)
        _osmFallback.value = enabled
    }

    /**
     * 検索先を最後に切り替えた時刻（切り替えていなければ 0）
     *
     * これより前に見つからなかった場所は、新しい検索先で調べ直す。
     */
    val poiSourceChangedAt: Long
        get() = prefs.getLong(KEY_POI_SOURCE_CHANGED_AT, 0L)

    fun setStayMinMinutes(minutes: Int) {
        prefs.edit().putInt(KEY_STAY_MIN_MINUTES, minutes).apply()
        _params.value = load()
    }

    fun setMaxAccuracyM(meters: Int) {
        prefs.edit().putInt(KEY_MAX_ACCURACY_M, meters).apply()
        _params.value = load()
    }

    fun setSmoothing(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SMOOTHING, enabled).apply()
        _params.value = load()
    }

    fun setPoiLookupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_POI_LOOKUP, enabled).apply()
        _poiLookupEnabled.value = enabled
    }

    fun setRouteLookupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ROUTE_LOOKUP, enabled).apply()
        _routeLookupEnabled.value = enabled
    }

    /**
     * 自動取得の検索先を変える（自動取得に使えない検索先は選べない。編集画面での一時的な切り替えはここを通さない）
     *
     * 座標を送る検索先は、画面で説明して同意を取ってから呼ぶ（呼んだら同意したものとして残す）。
     */
    fun setPoiSource(source: PoiSource) {
        if (source == _poiSource.value || !source.autoLookup) return
        prefs.edit()
            .putString(KEY_POI_SOURCE, source.key)
            .putLong(KEY_POI_SOURCE_CHANGED_AT, clock.millis())
            .apply()
        if (source.sendsLocation) allow(source)
        _poiSource.value = source
    }

    /**
     * 検索先を切り替えたときと同じく、これより前に見つからなかった場所を調べ直させる
     * （端末内のデータを取り込み直したときなど、検索先は同じでも中身が変わったとき）
     */
    fun markPoiSourceChanged() {
        prefs.edit().putLong(KEY_POI_SOURCE_CHANGED_AT, clock.millis()).apply()
    }

    private fun load(): TimelineParams {
        val defaults = TimelineParams()
        return TimelineParams(
            stayMinDurationMs = prefs.getInt(
                KEY_STAY_MIN_MINUTES,
                (defaults.stayMinDurationMs / 60_000).toInt()
            ) * 60_000L,
            maxAccuracyM = prefs.getInt(KEY_MAX_ACCURACY_M, defaults.maxAccuracyM.toInt()).toFloat(),
            smoothing = prefs.getBoolean(KEY_SMOOTHING, defaults.smoothing)
        )
    }
}
