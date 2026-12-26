package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.AdaptiveLayout
import com.harugon.trode.ui.LocalWindowLayout

/**
 * 左に地図、右に一覧や操作のパネルを並べる（Material 3 の supporting pane の並べ方）
 *
 * タイムライン・場所・移動の線で同じものを使い、画面を切り替えても境目が動かないようにする。
 * 画面が折り目で左右に分かれているときは、境目を折り目に合わせる。
 * 地図は端末の端（ステータスバーの裏）まで伸ばし、パネルはシステムバーと切り欠きを避ける。
 * パネルを隠しても地図は作り直さない（表示している位置とズームを保つ）。
 *
 * @param showMap false なら、パネルを全幅に出す
 * @param showPane false なら、地図を全幅に出す（リプレイの再生専用画面・地図の全画面）
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun MapPaneScaffold(
    showMap: Boolean,
    showPane: Boolean,
    modifier: Modifier = Modifier,
    map: @Composable (Modifier) -> Unit,
    pane: @Composable (Modifier) -> Unit
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val width = maxWidth
        val paneWidth = AdaptiveLayout.timelinePaneWidth(width.value).dp
        SupportingPaneScaffold(
            directive = paneDirective(both = showMap && showPane),
            value = paneValue(primary = showMap, secondary = showPane),
            mainPane = {
                if (showMap) map(Modifier.preferredWidth((width - paneWidth).coerceAtLeast(1.dp)).fillMaxSize())
            },
            supportingPane = {
                if (showPane) pane(
                    Modifier
                        .preferredWidth(paneWidth)
                        .fillMaxSize()
                        .windowInsetsPadding(
                            WindowInsets.systemBars.union(WindowInsets.displayCutout)
                                .only(WindowInsetsSides.Vertical + WindowInsetsSides.End)
                        )
                )
            }
        )
    }
}

/**
 * 左に一覧、右に詳細を並べる（Material 3 の list-detail の並べ方）。狭いときは片方だけを出す
 *
 * @param showDetail 狭いときに詳細を出すか（広いときは両方出す）
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ListDetailScaffold(
    wide: Boolean,
    showDetail: Boolean,
    list: @Composable () -> Unit,
    detail: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth
        val listWidth = (width * 0.39f).coerceIn(252.dp, 380.dp)
        val listShown = wide || !showDetail
        val detailShown = wide || showDetail
        ListDetailPaneScaffold(
            directive = paneDirective(both = wide),
            value = paneValue(primary = detailShown, secondary = listShown),
            listPane = {
                if (listShown) Box(Modifier.preferredWidth(listWidth).fillMaxSize()) {
                    list()
                    if (wide) VerticalDivider(Modifier.align(Alignment.CenterEnd))
                }
            },
            detailPane = {
                if (detailShown) Box(Modifier.preferredWidth((width - listWidth).coerceAtLeast(1.dp)).fillMaxSize()) { detail() }
            }
        )
    }
}

/** 隙間なく並べ、画面を左右に分けている折り目には何も置かない（片方だけ出すときは全幅を使う） */
@Composable
private fun paneDirective(both: Boolean) = PaneScaffoldDirective(
    maxHorizontalPartitions = if (both) 2 else 1,
    horizontalPartitionSpacerSize = 0.dp,
    maxVerticalPartitions = 1,
    verticalPartitionSpacerSize = 0.dp,
    defaultPanePreferredWidth = AdaptiveLayout.TIMELINE_PANE_COMFORTABLE_DP.dp,
    excludedBounds = if (both) LocalWindowLayout.current?.verticalHinges.orEmpty() else emptyList()
)

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private fun paneValue(primary: Boolean, secondary: Boolean) = ThreePaneScaffoldValue(
    primary = if (primary) PaneAdaptedValue.Expanded else PaneAdaptedValue.Hidden,
    secondary = if (secondary) PaneAdaptedValue.Expanded else PaneAdaptedValue.Hidden,
    tertiary = PaneAdaptedValue.Hidden
)

/**
 * 中身の幅を [maxContentWidth] までにする縦の一覧（広い画面で1行が長くなりすぎないようにする）
 *
 * 超えた分は左右の余白にする。一覧そのものは全幅のままなので、余白の上でもスクロールできる。
 */
@Composable
internal fun ReadableLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    maxContentWidth: Dp = AdaptiveLayout.READABLE_MAX_WIDTH_DP.dp,
    content: LazyListScope.() -> Unit
) {
    BoxWithConstraints(modifier) {
        val gutter = AdaptiveLayout.sideGutter(maxWidth.value, maxContentWidth.value).dp
        val direction = LocalLayoutDirection.current
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            contentPadding = PaddingValues(
                start = contentPadding.calculateStartPadding(direction) + gutter,
                end = contentPadding.calculateEndPadding(direction) + gutter,
                top = contentPadding.calculateTopPadding(),
                bottom = contentPadding.calculateBottomPadding()
            ),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}

/**
 * 半分に折って立てているときに、折り目の上へ収める高さを測る
 *
 * [modifier] を付けた部品の上端から折り目の下端までを [height] で返す（立てていなければ null）。
 */
@Stable
internal class AboveFold(private val foldDp: Float?, private val density: Float) {
    private var topPx by mutableFloatStateOf(0f)
    val modifier: Modifier = if (foldDp == null) Modifier else Modifier.onGloballyPositioned { topPx = it.positionInWindow().y }
    val height: Dp? get() = foldDp?.let { (it - topPx / density).coerceAtLeast(0f).dp }
}

@Composable
internal fun rememberAboveFold(): AboveFold {
    val fold = LocalWindowLayout.current?.tabletopFoldDp
    val density = LocalDensity.current.density
    return remember(fold, density) { AboveFold(fold, density) }
}
