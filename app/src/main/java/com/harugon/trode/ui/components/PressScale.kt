package com.harugon.trode.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.harugon.trode.ui.theme.rememberAnimationsDisabled

/**
 * 押している間だけ少し縮める（指で押し込んだ手応え。離すとばねで戻る）
 *
 * 押したかどうかは、同じ部品の clickable に渡した [interactionSource] から読む。
 * ばねはテーマの動き（MotionScheme.expressive）の速い空間の動きを使う。
 * 端末でアニメーションを止めているときは縮めない（押した印は波紋だけにする）。
 *
 * @param pressedScale 押している間の大きさ（1 が元の大きさ）。行のように幅の広いものほど 1 に近くする
 */
@Composable
fun Modifier.pressScale(interactionSource: InteractionSource, pressedScale: Float = PRESSED_SCALE): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val disabled = rememberAnimationsDisabled()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !disabled) pressedScale else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "pressScale"
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 押している間の大きさの既定（ボタンやカードの大きさ向け） */
const val PRESSED_SCALE = 0.96f

/** タイムラインの行の中身のように幅の広いものの、押している間の大きさ（縮みすぎると左右の余白が目立つ） */
const val PRESSED_SCALE_WIDE = 0.97f
