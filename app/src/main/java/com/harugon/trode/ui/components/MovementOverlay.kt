package com.harugon.trode.ui.components

import com.harugon.trode.timeline.GeoMath
import android.graphics.Color
import com.harugon.trode.timeline.MovementLineSet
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
import kotlin.math.sqrt

/**
 * 移動の地図に重ねる線。GeoJSON は地図の操作とは独立して、集計後にバックグラウンドで一度だけ組み立てる。
 *
 * 1本ずつは薄い線にして重ねるので、何度も通った道ほど濃く見える。日数が多いほど1本を薄くして、
 * 1年分でも毎日の道だけが塗りつぶされないようにする。
 */
class MovementOverlay(lines: MovementLineSet) : LineOverlay {
    /** 線があった日数（凡例に出す） */
    val days = lines.days
    override val bounds: List<LatLng>
    override val features: FeatureCollection
    val opacity: Float = (1.2 / sqrt(days.coerceAtLeast(1).toDouble())).coerceIn(0.12, 0.5).toFloat()

    init {
        var south = 90.0; var north = -90.0
        val longitudes = ArrayList<Double>()
        features = FeatureCollection.fromFeatures(lines.paths.map { path ->
            Feature.fromGeometry(LineString.fromLngLats(List(path.size) { i ->
                val lon = path.longitude(i); val lat = path.latitude(i)
                if (lat < south) south = lat
                if (lat > north) north = lat
                longitudes += lon
                Point.fromLngLat(lon, lat)
            })).apply { addStringProperty("mode", path.mode.name) }
        })
        bounds = if (longitudes.isEmpty()) emptyList() else {
            val span = GeoMath.longitudeSpan(longitudes)
            buildList {
                add(LatLng(south, GeoMath.normalizeLongitude(span.start)))
                add(LatLng(north, GeoMath.normalizeLongitude(span.endInclusive)))
                // 世界の半周を超える本当に広い範囲は、端だけだと短い方の円弧に誤解される。
                // その場合だけ元の経度を渡して、全体表示の範囲を保持する。
                if (span.endInclusive - span.start > 180.0) {
                    longitudes.distinct().forEach { add(LatLng((south + north) / 2, it)) }
                }
            }.distinct()
        }
    }

    override fun addTo(style: Style, dark: Boolean) = addMovementLayers(style, this, dark)
    override fun update(style: Style) = updateMovementLayers(style, this)
}

private const val MOVEMENT_SOURCE = "movement-lines"

/** 線の色（凡例と同じ）。明るい地図では濃い赤紫、暗い地図では光って見える橙 */
internal const val MOVEMENT_LINE_LIGHT = 0xffbe185d.toInt()
internal const val MOVEMENT_LINE_DARK = 0xffffc478.toInt()

/**
 * 経路を地図のラベルの下に描く。下の地図は少し淡くして、線を目立たせる。
 */
private fun addMovementLayers(style: Style, overlay: MovementOverlay, dark: Boolean) {
    try {
        style.addSource(GeoJsonSource(MOVEMENT_SOURCE, overlay.features))
        val labels = style.layers.firstOrNull { it is SymbolLayer }?.id
        fun add(layer: Layer) = if (labels != null) style.addLayerBelow(layer, labels) else style.addLayer(layer)

        add(BackgroundLayer("movement-dim").apply {
            setProperties(
                PropertyFactory.backgroundColor(if (dark) Color.BLACK else Color.WHITE),
                PropertyFactory.backgroundOpacity(if (dark) 0.2f else 0.4f)
            )
        })
        if (dark) {
            add(LineLayer("movement-glow", MOVEMENT_SOURCE).apply {
                setProperties(
                    PropertyFactory.lineColor(MOVEMENT_LINE_DARK),
                    PropertyFactory.lineWidth(lineWidthByZoom(3.0, 6.0, 12.0)),
                    PropertyFactory.lineBlur(4f),
                    PropertyFactory.lineOpacity(overlay.opacity * 0.35f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
            })
        }
        add(LineLayer("movement-line", MOVEMENT_SOURCE).apply {
            setProperties(
                PropertyFactory.lineColor(if (dark) MOVEMENT_LINE_DARK else MOVEMENT_LINE_LIGHT),
                PropertyFactory.lineWidth(lineWidthByZoom(0.8, 1.6, 3.5)),
                PropertyFactory.lineOpacity(overlay.opacity),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        })
    } catch (e: RuntimeException) {
        android.util.Log.w("MovementOverlay", "移動の線を描けませんでした", e)
    }
}

/** 市内（ズーム12）を基準に、広域では細く、近所では太く */
internal fun lineWidthByZoom(country: Double, city: Double, street: Double): Expression =
    Expression.interpolate(Expression.exponential(1.5f), Expression.zoom(),
        Expression.stop(5, country), Expression.stop(12, city), Expression.stop(16, street))

/** 期間や手段を変えたとき、スタイルを読み直さずに線と濃さだけを入れ替える */
private fun updateMovementLayers(style: Style, overlay: MovementOverlay) {
    style.getSourceAs<GeoJsonSource>(MOVEMENT_SOURCE)?.setGeoJson(overlay.features)
    style.getLayerAs<LineLayer>("movement-line")?.setProperties(PropertyFactory.lineOpacity(overlay.opacity))
    style.getLayerAs<LineLayer>("movement-glow")?.setProperties(PropertyFactory.lineOpacity(overlay.opacity * 0.35f))
}
