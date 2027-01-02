package com.harugon.trode.ui.components

import android.graphics.Color
import com.harugon.trode.timeline.RailLineRecord
import com.harugon.trode.timeline.RailNetwork
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * 地図に重ねる、乗った鉄道の線
 *
 * @param ridden 乗った駅間
 * @param selected 選んでいる路線（乗っていない区間も薄く描き、ほかの路線は淡くする）
 */
class RailOverlay(network: RailNetwork, ridden: Set<Int>, selected: RailLineRecord? = null) : LineOverlay {
    override val bounds: List<LatLng>
    override val features: FeatureCollection

    init {
        var south = 90.0; var north = -90.0; var west = 180.0; var east = -180.0
        val line = selected?.let { network.edgesOf(it.line.id).toSet() }
        features = FeatureCollection.fromFeatures((ridden + line.orEmpty()).map { edge ->
            val shape = network.shape(edge)
            val kind = when (edge) {
                in selected?.edges ?: ridden -> KIND_RIDDEN
                in line.orEmpty() -> KIND_REST
                else -> KIND_OTHER
            }
            Feature.fromGeometry(LineString.fromLngLats(List(shape.size / 2) { i ->
                val lon = shape[i * 2]; val lat = shape[i * 2 + 1]
                if (line == null || edge in line) {
                    south = minOf(south, lat); north = maxOf(north, lat); west = minOf(west, lon); east = maxOf(east, lon)
                }
                Point.fromLngLat(lon, lat)
            })).apply { addStringProperty(KIND, kind) }
        })
        bounds = if (south > north) JAPAN else listOf(LatLng(south, west), LatLng(north, east))
    }

    override fun addTo(style: Style, dark: Boolean) = try {
        style.addSource(GeoJsonSource(SOURCE, features))
        val labels = style.layers.firstOrNull { it is SymbolLayer }?.id
        fun add(layer: Layer) = if (labels != null) style.addLayerBelow(layer, labels) else style.addLayer(layer)

        // 下の地図の線路や道路に紛れないよう、地図を少し淡くする
        add(BackgroundLayer("rail-dim").apply {
            setProperties(
                PropertyFactory.backgroundColor(if (dark) Color.BLACK else Color.WHITE),
                PropertyFactory.backgroundOpacity(if (dark) 0.2f else 0.35f)
            )
        })
        for ((kind, color) in listOf(
            KIND_OTHER to if (dark) OTHER_DARK else OTHER_LIGHT,
            KIND_REST to if (dark) REST_DARK else REST_LIGHT,
            KIND_RIDDEN to if (dark) RIDDEN_DARK else RIDDEN_LIGHT
        )) add(LineLayer("rail-$kind", SOURCE).apply {
            setFilter(Expression.eq(Expression.get(KIND), Expression.literal(kind)))
            setProperties(
                PropertyFactory.lineColor(color),
                PropertyFactory.lineWidth(lineWidthByZoom(1.6, 4.0, 7.0)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        })
    } catch (e: RuntimeException) {
        android.util.Log.w("RailOverlay", "乗った鉄道を描けませんでした", e)
        Unit
    }

    override fun update(style: Style) { style.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(features) }

    private companion object {
        const val SOURCE = "rail-lines"
        const val KIND = "kind"
        const val KIND_RIDDEN = "ridden"
        const val KIND_REST = "rest"
        const val KIND_OTHER = "other"

        /** 線の色。一覧の進み具合の棒と同じ青を、地図の上で目立つ濃さにする */
        const val RIDDEN_LIGHT = 0xff0b6ec8.toInt()
        const val RIDDEN_DARK = 0xff6fb8ff.toInt()
        const val OTHER_LIGHT = 0xffa9cdef.toInt()
        const val OTHER_DARK = 0xff34608c.toInt()
        const val REST_LIGHT = 0xff9a97a8.toInt()
        const val REST_DARK = 0xff7c7a88.toInt()

        /** まだ1つも乗っていないときに出す範囲（北海道から九州まで） */
        val JAPAN = listOf(LatLng(31.0, 129.5), LatLng(45.5, 145.8))
    }
}
