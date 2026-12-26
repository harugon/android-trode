package com.harugon.trode.ui

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.separatingHorizontalHingeBounds
import androidx.compose.material3.adaptive.separatingVerticalHingeBounds
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/**
 * 画面の幅に合わせた並べ方（スマートフォンの縦・横、タブレット、折りたたみ）
 *
 * 幅の区切りは Material 3 のウィンドウの大きさの区分（Compact < 600dp ≤ Medium < 840dp ≤ Expanded）に合わせる。
 * 並べ方は表示している領域の大きさ（BoxWithConstraints）と端末の折り方から決め、左右のパネルの配置と折り目を避けるのは
 * material3-adaptive に任せる（`components/AdaptivePanes.kt`）。マルチウィンドウで幅が狭くなったときも、その幅で決め直す。
 */
object AdaptiveLayout {
    /** これより広ければ、下のバーの代わりに左のレールで画面を切り替える（Medium 以上） */
    const val RAIL_MIN_WIDTH_DP = 600f

    /** これより広ければ、縦向きでも地図とタイムラインを左右に並べる（Expanded） */
    const val TWO_PANE_MIN_WIDTH_DP = 840f

    /** 左右に並べるときの右のパネル（タイムライン・場所の一覧など）の幅の範囲（地図に残りを使う） */
    const val TIMELINE_PANE_MIN_DP = 320f
    const val TIMELINE_PANE_MAX_DP = 480f

    /** 幅の半分までに収まるなら、右のパネルに確保する幅（日付や場所の名前が切れにくい） */
    const val TIMELINE_PANE_COMFORTABLE_DP = 360f

    /** 下のバーではなく左のレールを使うか */
    fun useNavigationRail(widthDp: Float): Boolean = widthDp >= RAIL_MIN_WIDTH_DP

    /**
     * 地図とタイムラインを左右に並べるか（[widthDp] はレールの幅を引く前のウィンドウの幅）
     *
     * 横向きのスマートフォン（幅は Medium でも高さが低い）では、上下に分けるとどちらも狭くなるので並べる。
     * タブレット・折りたたみの縦向き（Medium で縦長）は、今までどおり上下に分ける。
     */
    fun useTwoPane(widthDp: Float, heightDp: Float): Boolean =
        widthDp >= TWO_PANE_MIN_WIDTH_DP || (widthDp >= RAIL_MIN_WIDTH_DP && widthDp > heightDp)

    /** 左右に並べるときの右のパネルの幅（幅の 4 割ほど。[widthDp] は地図とパネルで分け合う幅） */
    fun timelinePaneWidth(widthDp: Float): Float =
        (widthDp * 0.4f)
            .coerceAtLeast(minOf(TIMELINE_PANE_COMFORTABLE_DP, widthDp * 0.5f))
            .coerceIn(TIMELINE_PANE_MIN_DP, TIMELINE_PANE_MAX_DP)

    /** これより低ければ、1日のサマリーを大きな数字の段ではなく1行にする（横向きのスマートフォン） */
    const val COMPACT_SUMMARY_MAX_HEIGHT_DP = 480f

    /** 1日のサマリーを1行にするか */
    fun useCompactSummary(heightDp: Float): Boolean = heightDp < COMPACT_SUMMARY_MAX_HEIGHT_DP

    /** 一覧・読み物の幅の上限（1行が長くなりすぎないよう、超えた分は左右の余白にする） */
    const val READABLE_MAX_WIDTH_DP = 840f

    /** 統計のカードを2列に並べる幅（1列が 340dp ほど取れる） */
    const val STATS_TWO_COLUMN_MIN_DP = 720f

    /** 統計の全体の幅の上限（2列でもこれより広げない） */
    const val STATS_MAX_WIDTH_DP = 1120f

    /** 幅 [widthDp] の中で中身を [maxDp] までに収めるときの、片側の余白 */
    fun sideGutter(widthDp: Float, maxDp: Float = READABLE_MAX_WIDTH_DP): Float = ((widthDp - maxDp) / 2).coerceAtLeast(0f)
}

/**
 * ウィンドウ（アプリの表示領域）の大きさ・端末の折り方と、それで決まる並べ方
 *
 * AppNavigation がレールを置く前に測って配る。中の画面はレールの幅を引いた残りしか測れないので、
 * 並べ方はこれで決め、パネルの幅などの寸法だけ自分の幅で決める。
 *
 * @property verticalHinges 画面を左右に分けている折り目（ウィンドウの座標、px。平らに開いているときは空）
 * @property tabletopFoldDp 半分に折って立てているとき（テーブルトップ）の、ウィンドウの上端から折り目の下端まで
 *   （そのほかの折り方では null）
 */
@Immutable
data class WindowLayout(
    val widthDp: Float,
    val heightDp: Float,
    val verticalHinges: List<Rect> = emptyList(),
    val tabletopFoldDp: Float? = null
) {
    val useNavigationRail: Boolean get() = AdaptiveLayout.useNavigationRail(widthDp)

    /** 折り目で左右に分かれている（本のように半分開いている）なら、幅の区切りに届かなくても左右に並べる */
    private val splitByHinge: Boolean get() = useNavigationRail && verticalHinges.isNotEmpty()

    /** 地図と一覧を左右に並べるか。立てて置いているときは、折り目の上に地図、下に一覧を置く */
    val useTwoPane: Boolean
        get() = tabletopFoldDp == null && (splitByHinge || AdaptiveLayout.useTwoPane(widthDp, heightDp))

    /** 設定の一覧と詳細を左右に並べるか（地図がないので、立てて置いているときも変えない） */
    val useListDetail: Boolean get() = splitByHinge || AdaptiveLayout.useTwoPane(widthDp, heightDp)

    companion object {
        /** 端末の折り方 [posture] から作る（[density] は px と dp の比） */
        fun of(widthDp: Float, heightDp: Float, posture: Posture, density: Float) = WindowLayout(
            widthDp = widthDp,
            heightDp = heightDp,
            verticalHinges = posture.separatingVerticalHingeBounds.sortedBy { it.left },
            tabletopFoldDp = if (!posture.isTabletop) null
            else posture.separatingHorizontalHingeBounds.firstOrNull()?.let { it.bottom / density }
        )
    }
}

/** ウィンドウの大きさ（AppNavigation の外で表示したときは null。そのときは自分の大きさで決める） */
val LocalWindowLayout = staticCompositionLocalOf<WindowLayout?> { null }
