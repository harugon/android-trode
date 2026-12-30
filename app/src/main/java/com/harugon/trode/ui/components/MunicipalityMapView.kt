package com.harugon.trode.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.Municipality
import com.harugon.trode.timeline.MunicipalityLevel
import com.harugon.trode.timeline.MunicipalityMap
import com.harugon.trode.timeline.MunicipalityRecords
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 海の色（壁紙の色に合わせず、いつも水の色にする） */
private val SeaLight = Color(0xFFDDE9F4)
private val SeaDark = Color(0xFF0E1A26)

/** 市区町村の塗りの色（濃いほど深く関わった所。アプリの色から作り、Material You では壁紙の色になる） */
@Immutable
internal data class MunicipalityColors(
    val slept: Color,
    val stayed: Color,
    val passed: Color,
    val none: Color,
    val sea: Color,
    val border: Color
) {
    fun of(level: MunicipalityLevel?): Color = when (level) {
        MunicipalityLevel.SLEPT -> slept
        MunicipalityLevel.STAYED -> stayed
        MunicipalityLevel.PASSED -> passed
        null -> none
    }

    /** 塗りの上の名前の色（白で読める濃さなら白、明るければ黒） */
    fun label(level: MunicipalityLevel?): Color = if (of(level).luminance() < 0.3f) Color.White else Color.Black

    companion object {
        /** 明るい画面では濃いほど暗く、暗い画面では濃いほど明るくする（どちらも背景から離れるほど深い） */
        fun of(scheme: ColorScheme): MunicipalityColors {
            val dark = scheme.background.luminance() < 0.5f
            val none = if (dark) scheme.surfaceContainerHighest else scheme.surfaceContainer
            return if (dark) MunicipalityColors(
                slept = scheme.primary,
                stayed = lerp(scheme.inversePrimary, scheme.primary, 0.3f),
                passed = lerp(none, scheme.inversePrimary, 0.55f),
                none = none,
                sea = SeaDark,
                border = scheme.background
            ) else MunicipalityColors(
                // 白を混ぜるとくすむので、色相と鮮やかさは保って明るさだけを変える
                slept = scheme.primary.withLightness(0.31f),
                stayed = scheme.primary.withLightness(0.59f),
                passed = scheme.primary.withLightness(0.83f),
                none = none,
                sea = SeaLight,
                border = Color.White
            )
        }

        private fun Color.withLightness(lightness: Float): Color {
            val hsl = FloatArray(3).also { ColorUtils.colorToHSL(toArgb(), it) }
            return Color.hsl(hsl[0].coerceIn(0f, 360f), hsl[1].coerceIn(0f, 1f), lightness)
        }
    }
}

/**
 * 市区町村を塗り分けた地図
 *
 * タイルの地図は使わず、同梱した境界を自分で描く（通信しない）。2本の指で拡大し、動かせる。
 * 名前は、その市区町村の中に収まる広さがあるときだけ、広い順に重ならないように出す（拡大すると増える）。
 * 初めは離島を除いた範囲に寄せ、縮めると離島まで見える。
 *
 * @param world [map] は国の境界（世界の地図。小さくて見えない国は、塗った色の丸で示す）
 * @param prefecture 描く都道府県（全国なら null。全国では都道府県の境だけを引き、名前は出さない）
 * @param bottomInset 下端がシートに隠れる高さ
 * @param selected 縁を強調する市区町村
 * @param onSelect 市区町村をタップした（何もない所なら null）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MunicipalityMapView(
    map: MunicipalityMap,
    prefecture: Int?,
    records: MunicipalityRecords,
    modifier: Modifier = Modifier,
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    selected: Int? = null,
    world: Boolean = false,
    onSelect: (Municipality?) -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme.let { remember(it) { MunicipalityColors.of(it) } }
    val description = if (world) txt(R.string.world_map_of_countries_and_regions, records.levels.size) else remember(map, prefecture, records) {
        val targets = map.of(prefecture).filter { it.counted }
        val name = prefecture?.let(map::prefectureName) ?: txt(R.string.all_japan)
        txt(R.string.map_of_in_of_colored_in, name, MunicipalityMap.unit(prefecture), targets.size, targets.count { it.code in records.levels })
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val density = LocalDensity.current
        val edge = with(density) { 16.dp.toPx() }
        val frame = with(density) {
            Rect(edge, edge + topInset.toPx(), maxOf(edge + 1, maxWidth.toPx() - edge), maxOf(edge + topInset.toPx() + 1, maxHeight.toPx() - bottomInset.toPx() - edge))
        }
        val shapes by produceState<MunicipalityShapes?>(null, map, prefecture, frame, world) {
            value = withContext(Dispatchers.Default) { MunicipalityShapes.build(map, prefecture, frame, world) }
        }
        val viewport = remember(prefecture, world) { MunicipalityViewport(if (world) 40f else if (prefecture == null) 12f else 8f) }
        val currentShapes by rememberUpdatedState(shapes)
        val currentRecords by rememberUpdatedState(records)
        val currentOnSelect by rememberUpdatedState(onSelect)
        val currentBottomInset by rememberUpdatedState(with(density) { bottomInset.toPx() })
        val measurer = rememberTextMeasurer(cacheSize = 256)
        val labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
        val selectedColor = MaterialTheme.colorScheme.onSurface
        // 段階ごとに1つの形にまとめて描く（全国は1700を超えるので、動かすたびに1つずつ描かない）
        val fills = remember(shapes, records) { shapes?.merge { records.levels[it.code] }.orEmpty() }

        Canvas(
            Modifier.fillMaxSize()
                .semantics { contentDescription = description }
                .pointerInput(viewport) {
                    detectTransformGestures { centroid, pan, zoom, _ -> currentShapes?.let { viewport.transform(centroid, pan, zoom, Size(size.width.toFloat(), size.height.toFloat() - currentBottomInset), it.extent) } }
                }
                .pointerInput(viewport) {
                    detectTapGestures { tap ->
                        currentShapes?.let { shown ->
                            // 丸で示した小さな国は、指で正確には押せないので、近くを押しても選べるようにする
                            val dot = if (world) dots(shown, viewport, currentRecords).minByOrNull { (viewport.toScreen(it.label) - tap).getDistance() }
                                ?.takeIf { (viewport.toScreen(it.label) - tap).getDistance() <= DOT_TOUCH.toPx() } else null
                            currentOnSelect(dot?.municipality ?: shown.at(viewport.toContent(tap)))
                        }
                    }
                }
        ) {
            drawRect(colors.sea)
            val shown = shapes?.takeIf { it.prefecture == prefecture } ?: return@Canvas
            withTransform({
                translate(viewport.offset.x, viewport.offset.y)
                scale(viewport.scale, viewport.scale, Offset.Zero)
            }) {
                val line = 1.dp.toPx() / viewport.scale
                // 薄い段階から描き、濃い段階の縁を隠さない
                fills.forEach { (level, path) ->
                    drawPath(path, colors.of(level))
                    // 全国では境を引かないので、塗りの継ぎ目に海の色が透けないよう、同じ色で縁をふさぐ
                    if (shown.prefecture == null && !world) drawPath(path, colors.of(level), style = Stroke(line * 0.6f, join = StrokeJoin.Round))
                }
                if (world) {
                    drawPath(shown.borders, colors.border, style = Stroke(line * 0.6f, join = StrokeJoin.Round))
                } else if (shown.prefecture == null) {
                    // 市区町村の境は、見分けられる広さに拡大してから引く
                    if (viewport.scale >= NATION_DETAIL_SCALE) drawPath(shown.borders, colors.border, style = Stroke(line * 0.4f, join = StrokeJoin.Round))
                    drawPath(shown.prefectureBorders, colors.border, style = Stroke(line * 0.8f, join = StrokeJoin.Round))
                } else {
                    drawPath(shown.borders, colors.border, style = Stroke(line * 1.2f, join = StrokeJoin.Round))
                }
                selected?.let { code -> shown.shapes.firstOrNull { it.municipality.code == code } }
                    ?.let { drawPath(it.path, selectedColor, style = Stroke(line * 2.5f, join = StrokeJoin.Round)) }
            }
            if (world) dots(shown, viewport, records).forEach {
                val center = viewport.toScreen(it.label)
                drawCircle(colors.border, DOT_RADIUS.toPx() + 1.dp.toPx(), center)
                drawCircle(colors.of(records.levels[it.municipality.code]), DOT_RADIUS.toPx(), center)
            }
            if (world || shown.prefecture != null || viewport.scale >= NATION_LABEL_SCALE) {
                drawLabels(shown, viewport, measurer, labelStyle) { code -> colors.label(records.levels[code]) }
            }
        }

        AnimatedVisibility(
            visible = viewport.moved,
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            modifier = Modifier.align(Alignment.TopEnd).padding(top = topInset).padding(8.dp)
        ) {
            FilledTonalButton(
                onClick = viewport::reset,
                shapes = ButtonDefaults.shapes(),
                colors = mapControlButtonColors(),
                elevation = mapControlButtonElevation(),
                contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight, hasStartIcon = true),
                modifier = Modifier.heightIn(min = MAP_CONTROL_HEIGHT).semantics { contentDescription = txt(R.string.show_all) }
            ) {
                Icon(Icons.Default.ZoomOutMap, contentDescription = null, modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize))
                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                Text(txt(R.string.all_2), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** 全国の地図で、市区町村の境・名前を出し始める拡大率 */
private const val NATION_DETAIL_SCALE = 3f
private const val NATION_LABEL_SCALE = 5f

/** 塗った国のうち、いまの拡大率では小さくて見えないもの（丸で示す） */
private fun Density.dots(shapes: MunicipalityShapes, viewport: MunicipalityViewport, records: MunicipalityRecords): List<MunicipalityShapes.Shape> =
    shapes.shapes.filter { it.municipality.code in records.levels && it.labelRadius * viewport.scale < DOT_LIMIT.toPx() }

private val DOT_RADIUS = 4.dp
private val DOT_LIMIT = 2.dp
private val DOT_TOUCH = 20.dp

/** 名前を、市区町村の中に収まるものだけ、広い順に重ならないように書く */
private fun DrawScope.drawLabels(
    shapes: MunicipalityShapes,
    viewport: MunicipalityViewport,
    measurer: TextMeasurer,
    style: TextStyle,
    color: (Int) -> Color
) {
    val placed = mutableListOf<Rect>()
    val screen = Rect(Offset.Zero, size)
    for (shape in shapes.byLabelSize) {
        val radius = shape.labelRadius * viewport.scale
        // 広い順に並べてあるので、2文字も入らない所まで来たら、残りも入らない
        if (radius < MIN_LABEL_RADIUS.toPx()) break
        val center = viewport.toScreen(shape.label)
        if (!screen.contains(center)) continue
        val text = measurer.measure(shape.municipality.name, style)
        // 市区町村の形は横に長いことも多いので、内側に収まる円より少しはみ出すのは許す
        if (text.size.width > radius * 3.2f) continue
        val rect = Rect(center - Offset(text.size.width / 2f, text.size.height / 2f), Size(text.size.width.toFloat(), text.size.height.toFloat()))
        if (placed.any { it.overlaps(rect) }) continue
        placed += rect
        drawText(text, color(shape.municipality.code), rect.topLeft)
    }
}

private val MIN_LABEL_RADIUS = 10.dp

/** 地図の拡大と位置（画面の位置 = 地図の位置 × [scale] + [offset]） */
internal class MunicipalityViewport(private val maxScale: Float) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    val moved: Boolean get() = scale != 1f || offset != Offset.Zero

    /**
     * 指の動きに合わせて拡大・移動する
     *
     * @param size 見えている範囲の大きさ
     * @param extent 離島まで含めた、描いたもの全体の範囲（ここまで縮められ、これより外へは動かせない）
     */
    fun transform(centroid: Offset, pan: Offset, zoom: Float, size: Size, extent: Rect) {
        val minScale = minOf(1f, size.width / extent.width * 0.9f, size.height / extent.height * 0.9f)
        val next = (scale * zoom).coerceIn(minScale, maxScale)
        val moved = centroid + pan - (centroid - offset) * (next / scale)
        scale = next
        // 画面の真ん中が、いつも描いたものの範囲の中にあるようにする
        offset = Offset(
            moved.x.coerceIn(size.width / 2 - extent.right * next, size.width / 2 - extent.left * next),
            moved.y.coerceIn(size.height / 2 - extent.bottom * next, size.height / 2 - extent.top * next)
        )
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    fun toContent(screen: Offset): Offset = (screen - offset) / scale
    fun toScreen(content: Offset): Offset = content * scale + offset
}
