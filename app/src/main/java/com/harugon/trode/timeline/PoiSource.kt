package com.harugon.trode.timeline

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
    val label: String,
    val shortLabel: String,
    val description: String,
    val credit: String,
    val creditUrl: String,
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
        label = "FSQ OS Places",
        shortLabel = "FSQ（端末内）",
        description = "端末内の Foursquare の公開データから探す。通信不要で回数の上限もない",
        credit = "出典: Foursquare OS Places（Apache 2.0）",
        creditUrl = "https://docs.foursquare.com/data-products/docs/fsq-places-open-source",
        sendsLocation = false
    ),

    /** 日本国内の施設を検索する OpenPOI API（応答が速いが、駅の名前は取れにくい） */
    OPEN_POI(
        key = "openpoi",
        label = "OpenPOI API",
        shortLabel = "OpenPOI（店舗・コンビニ）",
        description = "応答が速い。日本国内のみで、駅の名前は取れにくい",
        credit = "出典: OpenPOI API",
        creditUrl = "https://openpoiapi.com/attribution.html"
    ),

    /** OpenStreetMap の Overpass API（世界中で使え駅に強いが、応答が遅いことがある） */
    OPEN_STREET_MAP(
        key = "osm",
        label = "OpenStreetMap",
        shortLabel = "OSM（その他）",
        description = "世界中で使え、駅の名前に強い。応答が遅いことがある",
        credit = "© OpenStreetMap contributors",
        creditUrl = "https://www.openstreetmap.org/copyright"
    ),

    /**
     * Wikipedia（日本語版）の GeoSearch（駅・観光名所・公共施設などのランドマーク。記事のある施設だけ）
     *
     * 記事の座標は施設の入口とは限らないので、自動命名には使わない。
     */
    WIKIPEDIA(
        key = "wikipedia",
        label = "Wikipedia",
        shortLabel = "Wikipedia（ランドマーク）",
        description = "駅・観光名所・公共施設などのランドマーク。記事の座標は施設の入口とは限らない",
        credit = "出典: Wikipedia（CC BY-SA 4.0）",
        creditUrl = "https://ja.wikipedia.org/wiki/Wikipedia:%E8%91%97%E4%BD%9C%E6%A8%A9",
        autoLookup = false
    );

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
