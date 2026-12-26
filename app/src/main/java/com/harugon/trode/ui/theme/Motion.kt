package com.harugon.trode.ui.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry

/**
 * 画面の動きの決まり（時間と加速の仕方）
 *
 * - 出てくる・消える動きは、動き出しが速くて止まり際がゆっくりな曲線（ease-out）にする。
 *   動き出しが遅い曲線（ease-in）は、押してから反応するまでが遅く感じるので UI には使わない
 * - ふつうの UI の動きは 300ms 未満。消える方は出る方より短くする（見る必要がないので）
 * - よく使う操作ほど短くする（日付の切り替え・画面の行き来は 1 日に何度も行う）
 *
 * ばねで動かすもの（地図とタイムラインの境界・地図のボタンの出し入れ）はテーマの [androidx.compose.material3.MotionScheme] を使う。
 */
object AppMotion {
    /** 出てくる動き（強めの ease-out。最初の数フレームで大きく動き、すぐ落ち着く） */
    val EaseOut: Easing = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)

    /** 画面に入る */
    const val ENTER_MS = 220

    /** 画面から消える（入る方より短く） */
    const val EXIT_MS = 120

    /** 画面を行き来するときに横へずらす量（幅に対する割合。全幅で滑らせると重く見えるので少しだけ） */
    const val SLIDE_FRACTION = 12
}

/** 下のバー（レール）の行き先。行き来は横並びの移動なので、左右に滑らせずに入れ替える */
private fun isTopLevel(entry: NavBackStackEntry, topLevelRoutes: Set<String>): Boolean =
    entry.destination.route in topLevelRoutes

/**
 * 画面の行き来の動き（Navigation の既定は 700ms のフェードで、何度も行き来すると重い）
 *
 * - 下のバーの行き先どうし: 短いフェードだけ（横並びの移動なので、方向を持たせない）
 * - 奥の画面へ進む: 右から少しだけ滑らせて出す。戻る: 逆向き（予測型「戻る」の操作にもそのまま追従する）
 *
 * @param inPane 2つの行き先が、左右に並べた画面の右側だけを入れ替えるものか（広い画面の設定）。
 *   一覧まで動いて見えないよう画面全体は動かさず、右側だけを [paneEnter]・[paneExit] で動かす
 */
class AppNavTransitions(
    private val topLevelRoutes: Set<String>,
    private val inPane: (from: String?, to: String?) -> Boolean = { _, _ -> false }
) {
    private fun AnimatedContentTransitionScope<NavBackStackEntry>.isInPane() =
        inPane(initialState.destination.route, targetState.destination.route)

    private fun AnimatedContentTransitionScope<NavBackStackEntry>.isLateral() =
        isTopLevel(initialState, topLevelRoutes) && isTopLevel(targetState, topLevelRoutes)

    val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (isInPane()) EnterTransition.None
        else if (isLateral()) fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut))
        else forwardEnter
    }

    val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (isInPane()) ExitTransition.None
        else fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))
    }

    val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (isInPane()) EnterTransition.None
        else if (isLateral()) fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut))
        else fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
            slideInHorizontally(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { -it / AppMotion.SLIDE_FRACTION }
    }

    val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (isInPane()) ExitTransition.None
        else if (isLateral()) fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))
        else fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut)) +
            slideOutHorizontally(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut)) { it / AppMotion.SLIDE_FRACTION }
    }

    companion object {
        /** 左右に並べた画面の右側だけを入れ替えるときの動き */
        val paneEnter: EnterTransition = fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut))
        val paneExit: ExitTransition = fadeOut(tween(AppMotion.EXIT_MS, easing = AppMotion.EaseOut))

        private val forwardEnter = fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
            slideInHorizontally(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { it / AppMotion.SLIDE_FRACTION }
    }
}

/** 端末の「アニメーションを削除」（ユーザー補助）が有効か。開発者向けオプションでアニメーションの速度を「オフ」にしたときも含む */
internal fun animationsDisabled(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

/**
 * 端末でアニメーションが止められているか（設定を変えたら追従する）
 *
 * Compose の時間で動くアニメーションは、この設定では自動で最後の状態へ飛ぶ。繰り返しの動き（進行中の印など）は
 * 何も見えなくなるので、これを見て、動かない印に置き換える。
 */
@Composable
fun rememberAnimationsDisabled(): Boolean {
    val context = LocalContext.current
    var disabled by remember(context) { mutableStateOf(animationsDisabled(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                disabled = animationsDisabled(context)
            }
        }
        context.contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer
        )
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return disabled
}
