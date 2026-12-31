package com.harugon.trode.data.local

import kotlinx.serialization.Serializable

/**
 * ユーザーが候補から選んだ施設の出どころ（場所のユーザー命名 name に付ける）
 *
 * 名前を自由に入力した場所には付けない。自動取得の施設名（poiName / poiType）とは別に持つ。
 * 自動取得した施設の「呼び方だけ変える」を選んだときは、その施設を選んだものとして付ける（[com.harugon.trode.timeline.PlaceKinds.autoFacility]）。
 *
 * @property source 検索先（SOURCE_*）
 * @property id 検索先での施設の ID（形は検索先ごと。SOURCE_* を参照）。検索先が返さなかったときと、自動取得した施設（ID を保存していない）のときは null
 * @property attribution 施設ごとの出典（OpenPOI のライセンスと出典表示の JSON。ほかは null）
 * @property facilityType 施設の種類（書式は自動取得の poiType と同じ。OSM は `amenity=cafe`、OpenPOI は `openpoi:cafe`、
 *   Wikipedia は `wikipedia:station`、Open Places は `openplaces:food_and_drink/cafe`、
 *   FSQ OS Places は `fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe`）。場所の種類（PlaceKinds）を決めるのに使う。
 *   種類を返さなかった施設は null
 */
@Serializable
data class ExternalPlaceRef(
    val source: String,
    val id: String?,
    val attribution: String? = null,
    val facilityType: String? = null
) {
    companion object {
        /** Open Places API。id は place_id */
        const val SOURCE_OPEN_PLACES = "openplaces"

        /** OpenStreetMap（Overpass API）。id は要素の種類と番号（例: node/123456789） */
        const val SOURCE_OPEN_STREET_MAP = "osm"

        /**
         * OpenPOI API。施設の ID を返さないので、データの出どころ（source）と座標で代わりにする
         * （例: jff/35.681236,139.767124）。同じ座標に重なる施設は名前で見分ける。応答に id が加われば、それを使う
         */
        const val SOURCE_OPEN_POI = "openpoi"

        /** Wikipedia（日本語版）の記事。id は jawiki/ と記事の pageid（例: jawiki/12345） */
        const val SOURCE_WIKIPEDIA = "wikipedia"

        /** Foursquare の公開データ FSQ OS Places（端末に取り込んだもの）。id は fsq_place_id */
        const val SOURCE_FSQ = "fsq"
    }
}

/**
 * 編集ダイアログで候補から選んだ施設（選んだときの名前と出どころ）
 */
data class PlacePick(val name: String, val ref: ExternalPlaceRef) {

    /**
     * 名前の欄が [enteredName] のまま保存するときの出どころ
     *
     * 選んだ後に名前を書き換えた・空にしたときは、自由入力として扱う（null）。
     */
    fun refFor(enteredName: String?): ExternalPlaceRef? = ref.takeIf { enteredName?.trim() == name }
}
