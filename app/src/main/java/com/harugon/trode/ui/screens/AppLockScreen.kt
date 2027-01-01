package com.harugon.trode.ui.screens

import com.harugon.trode.ui.theme.animationsDisabled
import com.harugon.trode.ui.theme.LocalDarkTheme
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Animatable
import android.content.Context
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.lock.AuthResult
import com.harugon.trode.lock.DeviceAuth
import kotlin.math.atan
import kotlin.math.tan

/**
 * アプリのロックの画面（記録は何も出さない）
 *
 * 開いたらすぐに確認を出す。本人がやめたら、ボタンを押すまで出し直さない（閉じても閉じても出てくるのを避ける）。
 *
 * @param authenticate 本人の確認を出す（テストで差し替える）
 */
@Composable
fun AppLockScreen(
    onUnlock: () -> Unit,
    authenticate: (Context, String, (AuthResult) -> Unit) -> CancellationSignal = DeviceAuth::show
) {
    val context = LocalContext.current
    var signal by remember { mutableStateOf<CancellationSignal?>(null) }
    var declined by remember { mutableStateOf(false) }
    // 確認の画面が出ている間に画面が隠れて戻っても、出し直さない（端末によっては PIN の画面が全画面で重なる）
    var asking by remember { mutableStateOf(false) }
    val ask = {
        signal?.cancel()
        asking = true
        signal = authenticate(context, txt(R.string.unlock_trode)) { result ->
            asking = false
            declined = result == AuthResult.DECLINED
            if (result == AuthResult.OK) onUnlock()
        }
    }
    LifecycleStartEffect(Unit) {
        if (!declined && !asking) ask()
        onStopOrDispose { }
    }
    DisposableEffect(Unit) { onDispose { signal?.cancel() } }
    AppLockCover(onUnlock = ask)
}

/**
 * ロック画面の見た目（アプリの表紙。docs/brand/hero.svg と同じく、ロゴの横を足あとが右上へ歩いていく）
 *
 * 明るいテーマでは地をテープのピンクにし、暗いテーマでは夜にまぶしくないよう、ピンクはボタンだけにする。
 */
@Composable
internal fun AppLockCover(onUnlock: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    val ground = if (dark) colors.background else colors.primaryContainer
    val ink = if (dark) colors.primary else colors.onPrimaryContainer
    Surface(modifier = Modifier.fillMaxSize(), color = ground, contentColor = ink) {
        BoxWithConstraints {
            val action: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text(txt(R.string.screen_is_locked), style = MaterialTheme.typography.headlineMediumEmphasized)
                    Button(
                        onClick = onUnlock,
                        modifier = Modifier.widthIn(max = 400.dp).fillMaxWidth().heightIn(min = 56.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (dark) colors.primaryContainer else ink,
                            contentColor = if (dark) colors.onPrimaryContainer else ground
                        )
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(txt(R.string.unlock))
                    }
                }
            }
            val wordmark: @Composable () -> Unit = {
                Icon(painterResource(R.drawable.ic_wordmark), contentDescription = "Trode", modifier = Modifier.width(184.dp).aspectRatio(343f / 101f))
            }
            if (maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(32.dp)
                    ) {
                        wordmark()
                        action(Modifier)
                    }
                    Footsteps(ink, Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        Footsteps(ink, Modifier.fillMaxSize())
                        Box(Modifier.safeDrawingPadding().padding(24.dp)) { wordmark() }
                    }
                    action(Modifier.navigationBarsPadding().padding(24.dp))
                }
            }
        }
    }
}

/** 足あとの1歩（位置と向き。docs/brand/hero.svg の値） */
private class Step(val x: Float, val y: Float, val degrees: Float)

private val STEPS = listOf(
    Step(696f, 641f, 42.4f), Step(867f, 586f, 39.3f), Step(874f, 418f, 30.8f), Step(1012f, 344f, 21.4f),
    Step(965f, 197f, 18.7f), Step(1096f, 117f, 25.3f), Step(1084f, -45f, 35.2f)
)

/** 足あとの図の右端・幅・高さ（[STEPS] の単位。最後の1歩は上の端で切れ、画面の外へ歩いていく） */
private const val STEPS_RIGHT = 1180f
private const val STEPS_WIDTH = 570f
private const val STEPS_HEIGHT = 740f
private const val SOLE_SCALE = 2.9f

/** 縦に長い画面で、歩幅を縦へ伸ばす上限（足の大きさは変えない） */
private const val MAX_STRETCH = 1.5f

/** 1歩ごとの間 */
private const val STEP_MS = 90

/** 左右の靴底（ic_launcher_foreground と同じ形） */
private fun soles(): List<Path> = listOf(
    "M-10 -12.4C-10 -17.923 -5.523 -22.4 0 -22.4S10 -17.923 10 -12.4L9.4 -0.9Q9.2 1.1 7.4 1.6L-7.4 5.6Q-9.4 6.5 -9.6 4.1Z" +
        "M-8.8 11.25Q-8.8 9.65 -7 9.15L7 5.65Q9 5.15 9 7.15L9 13.4C9 18.3707 4.9707 22.4 0 22.4S-9 18.3707 -9 13.4Z",
    "M-10 -12.4C-10 -17.923 -5.523 -22.4 0 -22.4S10 -17.923 10 -12.4L9.4 4.1Q9.2 6.1 7.4 5.6L-7.4 1.6Q-9.4 1.5 -9.6 -0.9Z" +
        "M-8.8 6.75Q-8.8 5.15 -7 5.65L7 9.15Q9 9.65 9 11.65L9 13.4C9 18.3707 4.9707 22.4 0 22.4S-9 18.3707 -9 13.4Z"
).map { PathParser().parsePathString(it).toPath() }

/** 右上へ歩いていく足あと（開いたときに1歩ずつ付く。端末でアニメーションを消していれば、初めから全部出す） */
@Composable
private fun Footsteps(color: Color, modifier: Modifier) {
    val context = LocalContext.current
    val paths = remember { soles() }
    val walked = remember { Animatable(if (animationsDisabled(context)) STEPS.size.toFloat() else 0f) }
    LaunchedEffect(Unit) { walked.animateTo(STEPS.size.toFloat(), tween(STEPS.size * STEP_MS, easing = LinearEasing)) }
    Canvas(modifier.clipToBounds()) {
        val k = minOf(size.width / STEPS_WIDTH, size.height / STEPS_HEIGHT)
        val ky = (size.height / STEPS_HEIGHT).coerceAtMost(k * MAX_STRETCH)
        STEPS.forEachIndexed { i, step ->
            val alpha = (walked.value - i).coerceIn(0f, 1f)
            if (alpha > 0f) withTransform({
                translate(size.width - (STEPS_RIGHT - step.x) * k, (step.y + 20f) * ky)
                // 縦に伸ばした分だけ、足の向きも進む向きに合わせて起こす
                rotate(Math.toDegrees(atan(tan(Math.toRadians(step.degrees.toDouble())) * k / ky)).toFloat(), Offset.Zero)
                scale(SOLE_SCALE * k, SOLE_SCALE * k, Offset.Zero)
            }) { drawPath(paths[i % 2], color, alpha = alpha) }
        }
    }
}

/**
 * ロック中は [content] の代わりに [lockScreen] だけを出す
 *
 * ダイアログは別のウィンドウなので、上に重ねるだけでは隠せない。中身ごと外し、開いていた画面・入力は覚えておいて、
 * 外したら続きから出す（画面を回転したときと同じ扱い）。
 */
@Composable
fun AppLockGate(locked: Boolean, lockScreen: @Composable () -> Unit, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    if (locked) lockScreen() else holder.SaveableStateProvider("app", content)
}
