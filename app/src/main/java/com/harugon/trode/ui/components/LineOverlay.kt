package com.harugon.trode.ui.components

import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.geojson.FeatureCollection

/**
 * 地図に重ねる線のまとまり（移動の線・乗った鉄道）
 *
 * 線は重ねるものを作るときに一度だけ組み立て、地図の操作では作り直さない。中身が変わったときは、スタイルを読み直さずに入れ替える。
 */
interface LineOverlay {
    /** 全体が収まる範囲（南西と北東の角。線がなければ空） */
    val bounds: List<LatLng>

    /** 描く線（[bounds] の角だけでは、線がどの国を通るか分からない） */
    val features: FeatureCollection

    /** 読み込んだばかりのスタイルに、線を足す */
    fun addTo(style: Style, dark: Boolean)

    /** 同じ種類の線が描いてあるスタイルの、線だけを入れ替える */
    fun update(style: Style)
}
