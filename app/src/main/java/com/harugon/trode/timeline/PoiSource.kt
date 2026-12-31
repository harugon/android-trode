package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.i18n.isJapaneseText
import com.harugon.trode.i18n.txt

/**
 * 周辺施設の名前を調べる検索先
 *
 * @property key 設定に保存する値
 * @property shortLabel 編集画面の切り替えに出す、得意なものを添えた短い名前
 * @property credit 施設名を表示するときに添える出典
 * @property creditUrl 出典・ライセンスのページ
 * @property sendsLocation 探す場所の座標を外へ送るか（送るものは、使う前に説明して同意を取る。[TimelineSettingsStore.isAllowed]）
 * @property autoLookup 場所の名前の自動取得に使えるか（使えないものは、ユーザーが候補から選ぶときだけ使う）
 */
enum class PoiSource(
    val key: String,
    @param:StringRes private val labelRes: Int,
    @param:StringRes private val shortLabelRes: Int,
    @param:StringRes private val descriptionRes: Int,
    @param:StringRes private val creditRes: Int,
    private val creditPage: String,
    val autoLookup: Boolean = true,
    val sendsLocation: Boolean = true
) {
    /**
     * Foursquare の公開データ FSQ OS Places（Apache 2.0）を端末に取り込んで引く（[FsqPlacesStore]）
     *
     * 問い合わせは端末の中で完結し、回数の上限もない。地域データ（設定 → 地域データ）か、自分で取り込んだデータを使う。
     */
    FSQ_OS_PLACES(
        key = "fsq",
        labelRes = R.string.fsq_os_places,
        shortLabelRes = R.string.fsq_on_this_device,
        descriptionRes = R.string.searches_foursquares_open_data_on_your,
        creditRes = R.string.source_foursquare_os_places_apache_2_0,
        creditPage = "https://docs.foursquare.com/data-products/docs/fsq-places-open-source",
        sendsLocation = false
    ),

    /** 日本国内の施設を検索する OpenPOI API（応答が速いが、駅の名前は取れにくい） */
    OPEN_POI(
        key = "openpoi",
        labelRes = R.string.openpoi_api,
        shortLabelRes = R.string.openpoi_shops,
        descriptionRes = R.string.fast_japan_only_and_weak_on_station,
        creditRes = R.string.source_openpoi_api,
        creditPage = "https://openpoiapi.com/attribution.html"
    ),

    /** OpenStreetMap の Overpass API（世界中で使え駅に強いが、応答が遅いことがある） */
    OPEN_STREET_MAP(
        key = "osm",
        labelRes = R.string.openstreetmap,
        shortLabelRes = R.string.osm_other,
        descriptionRes = R.string.works_worldwide_and_is_strong_on_station,
        creditRes = R.string.credit_openstreetmap,
        creditPage = "https://www.openstreetmap.org/copyright"
    ),

    /**
     * Wikipedia の GeoSearch（駅・観光名所・公共施設などのランドマーク。記事のある施設だけ）
     *
     * 記事の座標は施設の入口とは限らないので、自動命名には使わない。
     */
    WIKIPEDIA(
        key = "wikipedia",
        labelRes = R.string.wikipedia,
        shortLabelRes = R.string.wikipedia_landmarks,
        descriptionRes = R.string.landmarks_such_as_stations_sights_and,
        creditRes = R.string.source_wikipedia_cc_by_sa_4_0,
        creditPage = "https://ja.wikipedia.org/wiki/Wikipedia:%E8%91%97%E4%BD%9C%E6%A8%A9",
        autoLookup = false
    );

    val label: String get() = txt(labelRes)
    val shortLabel: String get() = txt(shortLabelRes)
    val description: String get() = txt(descriptionRes)
    val credit: String get() = txt(creditRes)

    /** 名前と一緒に保存する、施設の出どころの検索先（ExternalPlaceRef.SOURCE_*） */
    val externalSource: String
        get() = when (this) {
            OPEN_POI -> ExternalPlaceRef.SOURCE_OPEN_POI
            OPEN_STREET_MAP -> ExternalPlaceRef.SOURCE_OPEN_STREET_MAP
            WIKIPEDIA -> ExternalPlaceRef.SOURCE_WIKIPEDIA
            FSQ_OS_PLACES -> ExternalPlaceRef.SOURCE_FSQ
        }
    val creditUrl: String
        get() = if (this == WIKIPEDIA && !isJapaneseText()) "https://en.wikipedia.org/wiki/Wikipedia:Copyrights" else creditPage

    companion object {
        /** 端末の中だけで探し、滞在した場所の座標を外へ送らない検索先を初期値にする */
        val DEFAULT = FSQ_OS_PLACES

        /** 自動取得の検索先として設定で選べるもの */
        val AUTO_LOOKUP: List<PoiSource> = entries.filter { it.autoLookup }

        /** 自動取得の検索先の設定を読む（自動取得に使えないものは既定に戻す） */
        fun fromKey(key: String?): PoiSource = AUTO_LOOKUP.firstOrNull { it.key == key } ?: DEFAULT

        /** 近くの施設の種類 [type] の書式から、どの検索先で見つけたかを見分ける（Open Places は近くの施設に出ないので含まない） */
        fun ofType(type: String): PoiSource = when {
            type.startsWith(OpenPoiApi.TYPE_PREFIX) -> OPEN_POI
            type.startsWith(WikipediaGeoSearch.TYPE_PREFIX) -> WIKIPEDIA
            type.startsWith(FsqOsPlaces.TYPE_PREFIX) -> FSQ_OS_PLACES
            else -> OPEN_STREET_MAP
        }

        /** 施設の種類（poiType・候補から選んだ施設の種類）の表示名。保存した種類の書式から検索先を見分ける */
        fun typeLabel(type: String): String = when {
            type.startsWith(OpenPoiApi.TYPE_PREFIX) -> OpenPoiApi.typeLabel(type)
            type.startsWith(WikipediaGeoSearch.TYPE_PREFIX) -> WikipediaGeoSearch.typeLabel(type)
            type.startsWith(OpenPlacesApi.TYPE_PREFIX) -> OpenPlacesApi.typeLabel(type)
            type.startsWith(FsqOsPlaces.TYPE_PREFIX) -> FsqOsPlaces.typeLabel(type)
            else -> OverpassPoi.typeLabel(type)
        }
    }
}
