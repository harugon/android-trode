package com.harugon.trode.ui.components

import android.graphics.Color
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue

/**
 * 3D カーナビビュー専用の地図配色（ナビ中だけ適用し、2D・全体・シネマや通常地図に戻したら元の配色へ戻す）
 *
 * スタイル URI を読み直さずにベース地図の背景・水・緑地・道路・建物底面の色だけを整えるため、
 * モード切替時にタイル再読み込みのちらつきが起きない。分類と配色は android.* に依存せず JVM ユニットテストで検証する。
 */
internal object NavigationMapTheme {

    /** ベース地図のレイヤー種別（判定に使う抽象型） */
    enum class LayerKind { BACKGROUND, FILL, LINE }

    /** ナビ専用配色で色を整える対象ロール */
    enum class LayerRole {
        BACKGROUND,
        LAND,
        WATER,
        PARK,
        ROAD_CASING,
        ROAD_FILL,
        BUILDING_FOOTPRINT
    }

    /** ナビビュー専用のカラーパレット */
    internal data class Palette(
        val background: String,
        val land: String,
        val water: String,
        val park: String,
        val roadCasing: String,
        val roadFill: String,
        val buildingFootprint: String
    ) {
        fun colorFor(role: LayerRole): String = when (role) {
            LayerRole.BACKGROUND -> background
            LayerRole.LAND -> land
            LayerRole.WATER -> water
            LayerRole.PARK -> park
            LayerRole.ROAD_CASING -> roadCasing
            LayerRole.ROAD_FILL -> roadFill
            LayerRole.BUILDING_FOOTPRINT -> buildingFootprint
        }
    }

    /** 明るい地図向け: 立体的な街並みとピンクの経路が映えるカーナビ配色 */
    val LIGHT_PALETTE = Palette(
        background = "#F2F1EC",
        land = "#F2F1EC",
        water = "#A8D8F5",
        park = "#CBE8BA",
        roadCasing = "#D4D8DF",
        roadFill = "#FFFFFF",
        buildingFootprint = "#E5E1D8"
    )

    /** 暗い地図（Mapbox Dark）向け: 夜のカーナビ風配色 */
    val DARK_PALETTE = Palette(
        background = "#151B26",
        land = "#1A2230",
        water = "#163554",
        park = "#1B3329",
        roadCasing = "#101620",
        roadFill = "#334155",
        buildingFootprint = "#253041"
    )

    fun paletteFor(isDarkMap: Boolean): Palette = if (isDarkMap) DARK_PALETTE else LIGHT_PALETTE

    /** アプリ自身が追加したオーバーレイ系レイヤーの接頭辞（ベース地図の配色変更から除外する） */
    private val APP_LAYER_PREFIXES = listOf(
        "segment-routes",
        "replay-",
        "place-",
        "area-",
        "cursor-",
        "current-location",
        "route-",
        "markers-",
        "cinema-",
        "gsi-",
        "municipality-",
        "heatmap-"
    )

    /** アプリ独自のレイヤーか（true ならベース地図の配色変更を行わない） */
    internal fun isAppLayer(layerId: String): Boolean {
        if (layerId == "background-layer") return true
        val lower = layerId.lowercase()
        return APP_LAYER_PREFIXES.any { lower.startsWith(it) }
    }

    /**
     * ベース地図のレイヤーがどの配色ロールに当たるかを判定する（対象外は null）
     *
     * OpenFreeMap Liberty・Mapbox・国土地理院の主なソースレイヤー名・レイヤー ID に対応する。
     * 鉄道・境界・等高線・ラベルなどは誤って塗り替えないよう除外する。
     */
    internal fun classify(layerId: String, sourceLayer: String?, kind: LayerKind): LayerRole? {
        if (isAppLayer(layerId)) return null
        val id = layerId.lowercase()
        val src = sourceLayer?.lowercase().orEmpty()

        return when (kind) {
            LayerKind.BACKGROUND -> LayerRole.BACKGROUND
            LayerKind.FILL -> classifyFill(id, src)
            LayerKind.LINE -> classifyLine(id, src)
        }
    }

    private fun classifyFill(id: String, src: String): LayerRole? {
        if (src.contains("building") || id.contains("building")) return LayerRole.BUILDING_FOOTPRINT
        if (src.contains("water") || id.contains("water")) return LayerRole.WATER
        if (src == "park" || id.contains("park") || id.contains("grass") || id.contains("wood") ||
            id.contains("forest") || id.contains("green") || id.contains("vegetation") || id.contains("garden")
        ) {
            return LayerRole.PARK
        }
        if (id == "land" || id.startsWith("land-") || id == "earth" || src == "landcover" && id.contains("land")) {
            return LayerRole.LAND
        }
        return null
    }

    private fun classifyLine(id: String, src: String): LayerRole? {
        // 鉄道・航路・境界・トンネル破線・歩道細線などはそのまま残す
        if (id.contains("rail") || id.contains("transit") || id.contains("ferry") ||
            id.contains("boundary") || id.contains("admin") || id.contains("contour") ||
            id.contains("aeroway") || id.contains("runway") || id.contains("taxiway") ||
            id.contains("waterway") || id.contains("river") || id.contains("stream") ||
            id.contains("outline") && id.contains("building")
        ) {
            return null
        }
        val isRoad = src == "transportation" || src == "road" || src == "rdcl" ||
            id.contains("road") || id.contains("highway") || id.contains("street") ||
            id.contains("motorway") || id.contains("trunk") || id.contains("primary") ||
            id.contains("secondary") || id.contains("tertiary") || id.contains("residential") ||
            id.contains("service") || id.contains("link")
        if (!isRoad) return null
        return if (id.contains("casing") || id.contains("case") || id.contains("outline") || id.contains("border")) {
            LayerRole.ROAD_CASING
        } else {
            LayerRole.ROAD_FILL
        }
    }

    internal data class SavedProperty(
        val layerId: String,
        val property: PropertyValue<String>
    )

    /** 適用したナビ配色を元に戻すためのハンドル */
    internal class Handle(private val saved: List<SavedProperty>) {
        fun restore(style: Style) {
            for (item in saved) {
                val layer = style.getLayer(item.layerId) ?: continue
                // 元のスタイルで指定がなかった色（null）も渡し、ナビの上書きを消す
                layer.setProperties(item.property.toRestorable())
            }
        }
    }

    /**
     * スタイルにナビ専用配色を適用し、元に戻すための [Handle] を返す
     *
     * 航空写真スタイル（[skipForPhoto] = true）では写真の視認性を損ねないよう何もしない。
     */
    fun apply(style: Style, isDarkMap: Boolean, skipForPhoto: Boolean): Handle? {
        if (skipForPhoto) return null
        val palette = paletteFor(isDarkMap)
        val saved = mutableListOf<SavedProperty>()

        for (layer in style.layers) {
            when (layer) {
                is BackgroundLayer -> {
                    val role = classify(layer.id, null, LayerKind.BACKGROUND) ?: continue
                    val prev = layer.backgroundColor
                    saved += SavedProperty(layer.id, prev)
                    layer.setProperties(PropertyFactory.backgroundColor(Color.parseColor(palette.colorFor(role))))
                }
                is FillLayer -> {
                    val role = classify(layer.id, layer.sourceLayer, LayerKind.FILL) ?: continue
                    val prev = layer.fillColor
                    saved += SavedProperty(layer.id, prev)
                    layer.setProperties(PropertyFactory.fillColor(Color.parseColor(palette.colorFor(role))))
                }
                is LineLayer -> {
                    val role = classify(layer.id, layer.sourceLayer, LayerKind.LINE) ?: continue
                    val prev = layer.lineColor
                    saved += SavedProperty(layer.id, prev)
                    layer.setProperties(PropertyFactory.lineColor(Color.parseColor(palette.colorFor(role))))
                }
            }
        }
        return if (saved.isEmpty()) null else Handle(saved)
    }
}
