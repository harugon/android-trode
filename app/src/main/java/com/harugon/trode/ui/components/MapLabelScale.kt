package com.harugon.trode.ui.components

import android.util.Log
import com.harugon.trode.map.GSI_HILLSHADE_TILES
import com.harugon.trode.map.GSI_PHOTO_TILES
import com.harugon.trode.map.MapLabelSize
import com.harugon.trode.map.MapSymbols
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.RasterLayer
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.RasterSource
import org.maplibre.android.style.sources.TileSet

private const val TAG = "MapLabelScale"

/**
 * ラベルの文字を [MapLabelSize.scale] の倍率で大きくする（端末の文字サイズの設定に合わせる）
 *
 * 式を読めないレイヤーは元のまま残す（地図が描けなくなるより、文字が小さいままのほうがよい）。
 */
internal fun Style.scaleLabels(fontScale: Float) {
    val scale = MapLabelSize.scale(fontScale) ?: return
    for (layer in layers.filterIsInstance<SymbolLayer>()) {
        try {
            val size = layer.textSize
            val expression = size.expression?.toArray()
            when {
                size.isExpression && expression != null -> layer.setProperties(
                    PropertyFactory.textSize(Expression.raw(MapLabelSize.toJson(MapLabelSize.scaledExpression(expression, scale))))
                )
                size.value != null -> layer.setProperties(PropertyFactory.textSize(size.value!! * scale))
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "ラベルの大きさを変えられないレイヤー: ${layer.id}", e)
        }
    }
}

/**
 * 地図記号（学校・神社・病院・田畑・三角点などのアイコン）を隠し、地名の文字は残す
 *
 * どのレイヤーをどう扱うかは [MapSymbols.action] が決める。読めないレイヤーは元のまま残す。
 */
internal fun Style.hideMapSymbols() {
    for (layer in layers.filterIsInstance<SymbolLayer>()) {
        try {
            if (layer.iconImage.isNull) continue
            val text = layer.textField
            val textField: Any? = when {
                text.isNull -> null
                text.isExpression -> text.expression?.toArray()
                else -> text.value?.formattedSections?.joinToString("") { it.text }
            }
            when (MapSymbols.action(hasIcon = true, textField = textField)) {
                MapSymbols.Action.HIDE_LAYER -> layer.setProperties(PropertyFactory.visibility("none"))
                MapSymbols.Action.HIDE_ICON -> layer.setProperties(PropertyFactory.iconImage(""))
                MapSymbols.Action.KEEP -> Unit
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "地図記号を隠せないレイヤー: ${layer.id}", e)
        }
    }
}

/**
 * 国土地理院の写真を一番下に敷き、標準地図からは文字（地名・駅名など）だけを残す
 *
 * 道路や建物の線・塗りは写真と重なって見にくいので隠す。
 */
internal fun Style.useGsiPhoto() {
    for (layer in layers) {
        if (layer is BackgroundLayer || layer is FillLayer || layer is FillExtrusionLayer || layer is LineLayer) {
            layer.setProperties(PropertyFactory.visibility("none"))
        }
    }
    if (getSource(GSI_PHOTO_SOURCE) == null) {
        val tiles = TileSet("2.2.0", GSI_PHOTO_TILES).apply {
            setMinZoom(2f)
            setMaxZoom(18f)
        }
        addSource(RasterSource(GSI_PHOTO_SOURCE, tiles, 256))
    }
    if (getLayer(GSI_PHOTO_LAYER) == null) {
        addLayerAt(RasterLayer(GSI_PHOTO_LAYER, GSI_PHOTO_SOURCE), 0)
    }
}

private const val GSI_PHOTO_SOURCE = "gsi-photo"
private const val GSI_PHOTO_LAYER = "gsi-photo"

/**
 * 国土地理院の陰影起伏図を地図の一番下に半透明で敷き、山や谷の起伏を濃淡で見せる
 *
 * 一番下に置くので、水面や建物などの塗りはその上に描かれ、陰影が出るのは陸の地肌だけになる。
 */
internal fun Style.addGsiHillshade() {
    if (getSource(GSI_HILLSHADE_SOURCE) == null) {
        val tiles = TileSet("2.2.0", GSI_HILLSHADE_TILES).apply {
            setMinZoom(2f)
            setMaxZoom(16f)
        }
        addSource(RasterSource(GSI_HILLSHADE_SOURCE, tiles, 256))
    }
    if (getLayer(GSI_HILLSHADE_LAYER) == null) {
        addLayerAt(
            RasterLayer(GSI_HILLSHADE_LAYER, GSI_HILLSHADE_SOURCE)
                .withProperties(PropertyFactory.rasterOpacity(GSI_HILLSHADE_OPACITY)),
            0
        )
    }
}

private const val GSI_HILLSHADE_SOURCE = "gsi-hillshade"
private const val GSI_HILLSHADE_LAYER = "gsi-hillshade"

/** 陰影の濃さ（濃すぎると地名や経路の線が読みにくくなる） */
private const val GSI_HILLSHADE_OPACITY = 0.35f
