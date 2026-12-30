package com.harugon.trode.ui.screens

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * メイン画面の地図とタイムラインの分け方（4段階でスナップする）
 */
enum class MapSplit(@param:StringRes private val labelRes: Int) {
    /** タイムラインだけ（地図は隠し、境界のつまみだけ残す） */
    TIMELINE_ONLY(R.string.timeline_only),

    /** これまでの高さ */
    STANDARD(R.string.standard),

    /** 地図を広く */
    MAP_FIRST(R.string.larger_map),

    /** 地図を画面いっぱいに（タイムラインは境界のつまみと日付の切り替えだけ見える） */
    MAP_FULL(R.string.full_map);

    val label: String get() = txt(labelRes)

    /**
     * 境界をタップしたときの段階: 標準以外なら標準へ、標準なら直前に使っていた段階へ戻す
     *
     * 段階を順に送ると目的の段階まで遠いので、よく使う2つを行き来する。ほかの段階へはドラッグで動かす。
     */
    fun toggled(previous: MapSplit?): MapSplit =
        if (this != STANDARD) STANDARD else previous?.takeIf { it != STANDARD } ?: MAP_FIRST

    /** 地名などのラベルを出す広さか（狭い地図では込み合うので出さない） */
    val showsLabels: Boolean get() = this == MAP_FIRST || this == MAP_FULL
}

/**
 * 地図の高さとスナップの計算（Compose に依存しない。高さは dp の数値）
 *
 * 地図の高さはステータスバーより下の、見えている部分。地図の枠はステータスバーの裏まで伸ばし、
 * タイムラインは角の丸いシートにして、地図の下端に [OVERLAP_DP] だけ重ねる（境界のつまみはシートの上端に置く）。
 */
object MapSplitLayout {
    /** 標準の地図の高さ（スマートフォンの縦向き） */
    const val STANDARD_DP = 200f

    /** 幅の広い画面（縦向きのタブレットなど）で、標準の地図が占める割合（表示できる高さに対して） */
    const val STANDARD_WIDE_RATIO = 0.4f

    /** マップ優先のときに地図が占める割合（表示できる高さに対して） */
    const val MAP_FIRST_RATIO = 0.6f

    /** マップ優先でもタイムラインに残す高さ（日付の切り替えと最初の数件が見える） */
    const val MIN_TIMELINE_DP = 220f

    /** マップ全画面のときにタイムラインに残す高さ（重なりと合わせて、境界のつまみと日付の切り替えが見える） */
    const val FULL_PEEK_DP = 52f

    /** 地図の下端にタイムラインが重なる高さ */
    const val OVERLAP_DP = 20f

    /** 地図をこの高さより縮めると、ステータスバーの裏の地図と重なりも一緒に消していく（0 で地図が隠れる） */
    const val COLLAPSE_RAMP_DP = 56f

    /** 指を離したときの速さを、この秒数ぶん先の位置として見る（素早く払うと次の段階へ進む） */
    const val FLING_PROJECTION_S = 0.12f

    /**
     * 標準の地図の高さ
     *
     * スマートフォンでは [STANDARD_DP]。幅の広い画面（[wide]）では、固定の高さだと横に細長くなって経路が収まらないので、
     * 高さに合わせて広げる。
     */
    fun standardDp(availableDp: Float, wide: Boolean = false): Float =
        (if (wide) (availableDp * STANDARD_WIDE_RATIO).coerceAtLeast(STANDARD_DP) else STANDARD_DP).coerceAtMost(availableDp / 2)

    /**
     * 段階ごとの地図の高さ
     *
     * @param availableDp 地図とタイムラインで分け合える高さ（上下のシステムバーを除く）
     * @param standardDp 標準の段階の高さ（[MapSplitLayout.standardDp]。半分に折って立てているときは折り目に合わせた高さ）
     */
    fun heightOf(split: MapSplit, availableDp: Float, standardDp: Float = standardDp(availableDp)): Float {
        val standard = standardDp.coerceIn(0f, (availableDp - FULL_PEEK_DP).coerceAtLeast(0f))
        val mapFirst = (availableDp * MAP_FIRST_RATIO)
            .coerceAtMost(availableDp - MIN_TIMELINE_DP)
            .coerceAtLeast(standard)
        return when (split) {
            MapSplit.TIMELINE_ONLY -> 0f
            MapSplit.STANDARD -> standard
            MapSplit.MAP_FIRST -> mapFirst
            MapSplit.MAP_FULL -> (availableDp - FULL_PEEK_DP).coerceAtLeast(mapFirst)
        }
    }

    /**
     * 指を離した位置と速さから、止まる段階を決める
     *
     * @param heightDp 指を離したときの地図の高さ
     * @param velocityDpPerS 下向き（地図が伸びる向き）が正
     */
    fun snapTarget(
        heightDp: Float,
        velocityDpPerS: Float,
        availableDp: Float,
        standardDp: Float = standardDp(availableDp)
    ): MapSplit {
        val projected = heightDp + velocityDpPerS * FLING_PROJECTION_S
        return MapSplit.entries.minBy { abs(heightOf(it, availableDp, standardDp) - projected) }
    }

    /**
     * 高さを [fromDp] から [toDp] へ動かしたときに通り過ぎた段階（なければ null）
     *
     * 動かし始めの高さにある段階は数えない（段階から離れるときには手応えを返さない）。端で止まったときは、
     * 端の段階に着いた1回だけ返す（それ以上は高さが変わらないので返さない）。
     */
    fun crossedStage(fromDp: Float, toDp: Float, availableDp: Float, standardDp: Float = standardDp(availableDp)): MapSplit? {
        if (fromDp == toDp) return null
        return MapSplit.entries.firstOrNull {
            val h = heightOf(it, availableDp, standardDp)
            if (toDp > fromDp) h > fromDp && h <= toDp else h < fromDp && h >= toDp
        }
    }

    /** ドラッグ中に動かせる範囲 */
    fun clamp(heightDp: Float, availableDp: Float, standardDp: Float = standardDp(availableDp)): Float =
        heightDp.coerceIn(
            heightOf(MapSplit.TIMELINE_ONLY, availableDp, standardDp),
            heightOf(MapSplit.MAP_FULL, availableDp, standardDp)
        )

    /** 地図をどれだけ出すか（0 で隠す、1 でステータスバーの裏と重なりまで出す） */
    fun reveal(heightDp: Float): Float = (heightDp / COLLAPSE_RAMP_DP).coerceIn(0f, 1f)

    /** 地図の枠の高さ（ステータスバーの裏 [topDp] を含む） */
    fun mapFrameDp(heightDp: Float, topDp: Float): Float = heightDp + topDp * reveal(heightDp)

    /** タイムラインの上端（地図の下端に重ねる。地図を隠したときはステータスバーのすぐ下） */
    fun timelineTopDp(heightDp: Float, topDp: Float): Float =
        (mapFrameDp(heightDp, topDp) - OVERLAP_DP * reveal(heightDp)).coerceAtLeast(topDp)
}

/**
 * 地図の高さ（ドラッグ中の位置とスナップのアニメーション）
 *
 * 高さは描画（レイアウト）の段階で読むので、ドラッグ中に画面全体を組み立て直さない。
 * 地図（MapLibre）は作り直さず、表示する領域だけを変える（全画面にしても、表示している位置とズームを保つ）。
 */
class MapSplitState internal constructor(
    initialSplit: MapSplit,
    internal var availableDp: Float,
    internal var standardDp: Float,
    private val onSettled: (MapSplit) -> Unit
) {
    internal val height = Animatable(MapSplitLayout.heightOf(initialSplit, availableDp, standardDp))

    /** 段階に止まるときの動き（テーマのモーション。Expressive では少し弾む） */
    internal var settleSpec: AnimationSpec<Float> = spring(stiffness = 500f)

    /** いまの地図の高さ（dp） */
    val heightDp: Float get() = height.value

    /** ドラッグで高さを変える（段階の高さを通り過ぎたら、その段階を返す。手応えを返すのに使う） */
    internal suspend fun dragBy(deltaDp: Float): MapSplit? {
        val from = height.value
        val to = MapSplitLayout.clamp(from + deltaDp, availableDp, standardDp)
        height.snapTo(to)
        return MapSplitLayout.crossedStage(from, to, availableDp, standardDp)
    }

    internal suspend fun settle(velocityDpPerS: Float) {
        val target = MapSplitLayout.snapTarget(height.value, velocityDpPerS, availableDp, standardDp)
        animateTo(target)
    }

    internal suspend fun animateTo(split: MapSplit) {
        onSettled(split)
        height.animateTo(MapSplitLayout.heightOf(split, availableDp, standardDp), settleSpec)
    }
}

@Composable
fun rememberMapSplitState(
    split: MapSplit,
    availableDp: Float,
    standardDp: Float = MapSplitLayout.standardDp(availableDp),
    onSettled: (MapSplit) -> Unit
): MapSplitState {
    val state = remember { MapSplitState(split, availableDp, standardDp, onSettled) }
    state.settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec()
    // 画面の向き・大きさ・折り方が変わったら、選んでいる段階の高さに合わせ直す
    LaunchedEffect(availableDp, standardDp) {
        state.availableDp = availableDp
        state.standardDp = standardDp
        if (!state.height.isRunning) state.height.snapTo(MapSplitLayout.heightOf(split, availableDp, standardDp))
    }
    return state
}

/**
 * 境界のつまみの高さ（つまみの上下の余白を含む）
 *
 * 48dp 取ると地図と日付の間が空きすぎるので低くする。代わりに、下の日付の帯などをつかんでも動かせるようにする（[mapSplitDrag]）。
 * 変えたら [MapSplitLayout.FULL_PEEK_DP] も合わせる
 */
internal val MAP_SPLIT_HANDLE_HEIGHT = 16.dp

/**
 * 上下にドラッグして地図の高さを変え、離すと4段階のどれかに止める（タイムラインのシート全体に付ける）
 *
 * ドラッグは中の部品が先に受け取るので、一覧のスクロールや日付を左右に払う操作はそのまま使える。
 * ここに届くのは、つまみ・日付の帯・詳細の見出しなど、上下に動かないところをつかんだときだけになる。
 *
 * @param interactionSource ドラッグ中かどうかをつまみに伝える（[MapSplitHandle] と同じものを渡す）
 */
@Composable
fun Modifier.mapSplitDrag(state: MapSplitState, interactionSource: MutableInteractionSource): Modifier {
    val scope = rememberCoroutineScope()
    val density = androidx.compose.ui.platform.LocalDensity.current
    // 触覚の手応え: ドラッグで段階を通り過ぎるたびに軽く刻み、離したときに区切りを返す（端末の「タップ時の振動」の設定に従う）
    val haptic = LocalHapticFeedback.current
    val dragState = rememberDraggableState { deltaPx ->
        scope.launch {
            if (state.dragBy(with(density) { deltaPx.toDp().value }) != null) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }
        }
    }
    return draggable(
        state = dragState,
        orientation = Orientation.Vertical,
        interactionSource = interactionSource,
        onDragStopped = { velocityPx ->
            haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
            state.settle(with(density) { velocityPx.toDp().value })
        }
    )
}

/**
 * 地図とタイムラインの境界のつまみ
 *
 * タップで [tapTarget] へ切り替える（標準と直前の段階を行き来する。MapSplit.toggled）。ドラッグは [mapSplitDrag] が受ける。
 */
@Composable
fun MapSplitHandle(
    state: MapSplitState,
    current: MapSplit,
    tapTarget: MapSplit,
    interactionSource: MutableInteractionSource,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    // Expressive: 触っている間（押す・ドラッグ）はつまみを太く長くし、アクセントの色にする
    val dragged by interactionSource.collectIsDraggedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val active = dragged || pressed
    val handleWidth by animateDpAsState(
        targetValue = if (active) 56.dp else 36.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "handleWidth"
    )
    val handleHeight by animateDpAsState(
        targetValue = if (active) 6.dp else 4.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "handleHeight"
    )
    val handleColor by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "handleColor"
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(MAP_SPLIT_HANDLE_HEIGHT)
            .clickable(interactionSource = interactionSource, indication = null, role = Role.Button) {
                scope.launch { state.animateTo(tapTarget) }
            }
            .semantics {
                contentDescription = txt(R.string.divider_between_the_map_and_the_timeline)
                stateDescription = current.label
                customActions = MapSplit.entries.filter { it != current }.map { split ->
                    CustomAccessibilityAction(txt(R.string.change_to_2, split.label)) {
                        scope.launch { state.animateTo(split) }
                        true
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = handleWidth, height = handleHeight)
                .clip(CircleShape)
                .background(handleColor)
        )
    }
}

/** 上の余白を描画の段階で決める（ドラッグ中に組み立て直さない） */
fun Modifier.layoutTopInset(inset: () -> Dp): Modifier = layout { measurable, constraints ->
    val top = inset().roundToPx().coerceIn(0, constraints.maxHeight)
    val placeable = measurable.measure(
        constraints.copy(
            minHeight = (constraints.minHeight - top).coerceAtLeast(0),
            maxHeight = constraints.maxHeight - top
        )
    )
    layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, top) }
}

/**
 * 高さを描画の段階で決め、中身は [minContentHeight] より小さくせずに上端から切り抜く
 *
 * 地図（MapLibre の描画面）は大きさ0にすると描画面を作れないので、ほとんど隠れるまで縮めても
 * 最小の大きさで描き、はみ出た部分を切る。
 */
fun Modifier.layoutHeightClipped(minContentHeight: Dp, height: () -> Dp): Modifier = clipToBounds().layout { measurable, constraints ->
    val h = height().roundToPx().coerceIn(constraints.minHeight, constraints.maxHeight)
    val contentHeight = h.coerceAtLeast(minContentHeight.roundToPx())
    val placeable = measurable.measure(constraints.copy(minHeight = contentHeight, maxHeight = contentHeight))
    layout(placeable.width, h) { placeable.place(0, 0) }
}
