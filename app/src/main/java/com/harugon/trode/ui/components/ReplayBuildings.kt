package com.harugon.trode.ui.components

import android.graphics.Color
import com.harugon.trode.ui.replay.ReplayNavigation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.light.Position

/**
 * リプレイのナビ・シネマで、建物を立ち上げて見せる（傾けた地図で、道を進んでいる感じを出す）
 *
 * 地図のスタイルが持つ建物の面（ソースレイヤーの名前に building を含む面のレイヤー）を元に、
 * 高さを付けたレイヤーを足す。建物の種類ごとに面のレイヤーが分かれているスタイル（国土地理院は普通建物・堅ろう建物・
 * 高層建物などで分かれている）では、同じソースレイヤーの面をまとめて立ち上げる（[footprint]）。
 * スタイルがもう建物を立ち上げている（OpenFreeMap Liberty など）ときは、ナビでは色・不透明度・陰影を
 * 3D カーナビ向けに整えて（やめたときに元の設定へ戻す）、シネマでは元のまま活かす。
 * 高さは地図のデータの高さ（OpenMapTiles の render_height、Mapbox の height）。高さのない地図
 * （国土地理院など）は、低い建物として [DEFAULT_HEIGHT_M] で立ち上げる。
 *
 * 寄ったときだけ見せる（引いた地図では建物が細かすぎて、経路が埋もれる）。
 */
internal object ReplayBuildings {
    const val LAYER = "replay-buildings-3d"

    /** 高さの分からない建物の高さ（m） */
    const val DEFAULT_HEIGHT_M = 8f

    /** 見せ方ごとの建物の見た目 */
    enum class Appearance {
        /** 3D カーナビ向け（明るく立体感のある色・高めの不透明度・方向光による陰影） */
        NAVIGATION,

        /** シネマ向け（控えめな不透明度で経路や街全体の流れを邪魔しない） */
        CINEMATIC
    }

    /** 3D 建物に当てる方向光の設定（JVM ユニットテストで検証する） */
    internal data class LightSpec(
        val anchor: String,
        val radial: Float,
        val azimuthal: Float,
        val polar: Float,
        val colorHex: String,
        val intensity: Float
    )

    /** 建物の見た目設定（色・不透明度・フェードイン縮尺・方向光） */
    internal data class BuildingStyle(
        val colorHex: String,
        val opacity: Float,
        val fadeInZoom: Float,
        val fullZoom: Float,
        val light: LightSpec?
    )

    /** この縮尺から立ち上げ始め、[FULL_ZOOM] で所定の濃さにする（ナビが街並みを保つ縮尺に合わせる） */
    private val FADE_IN_ZOOM = ReplayNavigation.BUILDINGS_FADE_IN_ZOOM.toFloat()
    private val FULL_ZOOM = ReplayNavigation.STREET_ZOOM.toFloat()

    /** ナビ・シネマごとの建物の見た目を返す */
    internal fun styleFor(isDarkMap: Boolean, appearance: Appearance): BuildingStyle = when (appearance) {
        Appearance.NAVIGATION -> BuildingStyle(
            colorHex = if (isDarkMap) "#374151" else "#ECE8E0",
            opacity = if (isDarkMap) 0.82f else 0.88f,
            fadeInZoom = FADE_IN_ZOOM,
            fullZoom = FULL_ZOOM,
            light = LightSpec(
                anchor = Property.ANCHOR_VIEWPORT,
                radial = 1.15f,
                azimuthal = 210f,
                polar = 35f,
                colorHex = if (isDarkMap) "#CBD5E1" else "#FFFDF8",
                intensity = if (isDarkMap) 0.30f else 0.35f
            )
        )
        Appearance.CINEMATIC -> BuildingStyle(
            colorHex = if (isDarkMap) "#2B3140" else "#DAD7D0",
            opacity = 0.65f,
            fadeInZoom = FADE_IN_ZOOM,
            fullZoom = FULL_ZOOM,
            light = null
        )
    }

    /** 既存の FillExtrusionLayer をナビ向けに調整したときの退避先 */
    internal data class SavedExtrusion(
        val layerId: String,
        val color: PropertyValue<String>,
        val opacity: PropertyValue<Float>,
        val verticalGradient: PropertyValue<Boolean>
    )

    /** 元のライト設定の退避先 */
    internal data class SavedLight(
        val anchor: String,
        val radial: Float,
        val azimuthal: Float,
        val polar: Float,
        val color: String,
        val intensity: Float
    ) {
        companion object {
            /** スタイルにライトの指定がないときの、MapLibre の既定値 */
            val DEFAULT = SavedLight(Property.ANCHOR_VIEWPORT, 1.15f, 210f, 30f, "#ffffff", 0.5f)
        }
    }

    /**
     * スタイルの JSON [styleJson] に書かれた元のライト（指定のない項目は MapLibre の既定値）
     *
     * 地図の Light から読むと、スタイルに指定がない項目で MapLibre がアプリごと異常終了する（国土地理院・OpenFreeMap が当たる）。
     * 縮尺で変わる式など、決まった値でないものは元に戻せないので null（ライトを変えない）。
     */
    internal fun originalLight(styleJson: String): SavedLight? {
        val default = SavedLight.DEFAULT
        return try {
            val light = Json.parseToJsonElement(styleJson).jsonObject["light"]?.jsonObject ?: return default
            val position = light["position"]?.jsonArray?.map { it.jsonPrimitive.float }
            if (position != null && position.size != 3) return null
            SavedLight(
                anchor = light["anchor"]?.jsonPrimitive?.content ?: default.anchor,
                radial = position?.get(0) ?: default.radial,
                azimuthal = position?.get(1) ?: default.azimuthal,
                polar = position?.get(2) ?: default.polar,
                color = light["color"]?.jsonPrimitive?.content ?: default.color,
                intensity = light["intensity"]?.jsonPrimitive?.float ?: default.intensity
            )
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    /** 適用した変更を元に戻すためのハンドル */
    internal class Session internal constructor(
        private val addedLayer: Boolean,
        private val savedExtrusions: List<SavedExtrusion>,
        private val savedLight: SavedLight?
    ) {
        fun restore(style: Style) {
            if (addedLayer) {
                style.getLayer(LAYER)?.let { style.removeLayer(it) }
            }
            for (saved in savedExtrusions) {
                val layer = style.getLayer(saved.layerId) as? FillExtrusionLayer ?: continue
                // 元のスタイルで指定がなかったもの（null）も渡し、ナビの上書きを消す
                layer.setProperties(
                    saved.color.toRestorable(),
                    saved.opacity.toRestorable(),
                    saved.verticalGradient.toRestorable()
                )
            }
            savedLight?.let { original ->
                style.light?.let { light ->
                    light.anchor = original.anchor
                    light.position = Position(original.radial, original.azimuthal, original.polar)
                    light.setColor(original.color)
                    light.intensity = original.intensity
                }
            }
        }
    }

    /**
     * 建物を立ち上げる（既存の 3D レイヤーがある場合はナビ向けに見た目を整える）
     *
     * @param below このレイヤーの下に足す（経路を建物の上に描く）。なければいちばん上
     * @return 元に戻すための [Session]（何も変更しなければ null）
     */
    fun show(
        style: Style,
        isDarkMap: Boolean,
        below: String?,
        appearance: Appearance = Appearance.NAVIGATION
    ): Session? {
        val spec = styleFor(isDarkMap, appearance)
        val opacityExpr = opacityExpression(spec)
        val layers = style.layers
        val existingExtrusions = layers.filterIsInstance<FillExtrusionLayer>()
            .filter { it.id != LAYER && it.visibility.value != Property.NONE }

        val savedLight = spec.light?.let { lightSpec ->
            val saved = originalLight(style.json) ?: return@let null
            style.light?.let { light ->
                light.anchor = lightSpec.anchor
                light.position = Position(lightSpec.radial, lightSpec.azimuthal, lightSpec.polar)
                light.setColor(Color.parseColor(lightSpec.colorHex))
                light.intensity = lightSpec.intensity
                saved
            }
        }

        if (existingExtrusions.isNotEmpty()) {
            if (appearance != Appearance.NAVIGATION) {
                return if (savedLight != null) Session(false, emptyList(), savedLight) else null
            }
            val savedExtrusions = existingExtrusions.map { layer ->
                val saved = SavedExtrusion(
                    layerId = layer.id,
                    color = layer.fillExtrusionColor,
                    opacity = layer.fillExtrusionOpacity,
                    verticalGradient = layer.fillExtrusionVerticalGradient
                )
                layer.setProperties(
                    PropertyFactory.fillExtrusionColor(Color.parseColor(spec.colorHex)),
                    PropertyFactory.fillExtrusionOpacity(opacityExpr),
                    PropertyFactory.fillExtrusionVerticalGradient(true)
                )
                saved
            }
            return Session(addedLayer = false, savedExtrusions = savedExtrusions, savedLight = savedLight)
        }

        if (style.getLayer(LAYER) != null) {
            return if (savedLight != null) Session(false, emptyList(), savedLight) else null
        }

        val footprint = footprint(
            layers.filterIsInstance<FillLayer>()
                .filter { it.visibility.value != Property.NONE }
                .map { Footprint(it.sourceId, it.sourceLayer, it.filter) }
        ) ?: return if (savedLight != null) Session(false, emptyList(), savedLight) else null

        val layer = FillExtrusionLayer(LAYER, footprint.sourceId).apply {
            sourceLayer = footprint.sourceLayer
            footprint.filter?.let { setFilter(it) }
            setProperties(
                PropertyFactory.fillExtrusionColor(Color.parseColor(spec.colorHex)),
                PropertyFactory.fillExtrusionHeight(heightExpression()),
                PropertyFactory.fillExtrusionBase(baseExpression()),
                PropertyFactory.fillExtrusionOpacity(opacityExpr),
                PropertyFactory.fillExtrusionVerticalGradient(true)
            )
        }
        if (below != null && style.getLayer(below) != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
        return Session(addedLayer = true, savedExtrusions = emptyList(), savedLight = savedLight)
    }

    /** 縮尺に応じて建物の不透明度を立ち上げる式 */
    internal fun opacityExpression(spec: BuildingStyle): Expression = Expression.interpolate(
        Expression.linear(), Expression.zoom(),
        Expression.stop(spec.fadeInZoom, 0f),
        Expression.stop(spec.fullZoom, spec.opacity)
    )

    /**
     * 建物の高さ（m）。値のないものを飛ばしてから数にする
     *
     * to-number は値がないと 0 にするので、先に数にすると coalesce が次の候補へ進まない（高さのない建物が平らのまま）。
     */
    internal fun heightExpression(): Expression = Expression.toNumber(
        Expression.coalesce(Expression.get("render_height"), Expression.get("height"), Expression.literal(DEFAULT_HEIGHT_M))
    )

    /** 建物の下端の高さ（m。張り出した階など。なければ地面から） */
    internal fun baseExpression(): Expression = Expression.toNumber(
        Expression.coalesce(Expression.get("render_min_height"), Expression.get("min_height"), Expression.literal(0f))
    )

    /**
     * 建物の面のレイヤー（ソース・ソースレイヤー・絞り込み）
     *
     * @property filter 絞り込み（null ならソースレイヤーの面をすべて）
     */
    internal data class Footprint(val sourceId: String, val sourceLayer: String, val filter: Expression?)

    /**
     * 面のレイヤー [layers]（スタイルの順）から、立ち上げる建物の面（建物の面がなければ null）
     *
     * 最初に見つかった建物の面と同じソース・ソースレイヤーの面をまとめ、絞り込みはどれかに当てはまるもの（any）にする。
     * どれかが絞り込みなしなら、絞り込まない。
     */
    internal fun footprint(layers: List<Footprint>): Footprint? {
        val first = layers.firstOrNull { it.sourceLayer.contains("building", ignoreCase = true) } ?: return null
        val same = layers.filter { it.sourceId == first.sourceId && it.sourceLayer == first.sourceLayer }
        val filters = same.map { it.filter }
        val filter = when {
            filters.any { it == null } -> null
            filters.size == 1 -> filters.single()
            else -> Expression.any(*filters.filterNotNull().toTypedArray())
        }
        return Footprint(first.sourceId, first.sourceLayer, filter)
    }

    /** 足した建物とライト・既存レイヤーの変更をすべて元に戻す */
    fun hide(style: Style, session: Session? = null) {
        if (session != null) {
            session.restore(style)
        } else {
            style.getLayer(LAYER)?.let { style.removeLayer(it) }
        }
    }
}
