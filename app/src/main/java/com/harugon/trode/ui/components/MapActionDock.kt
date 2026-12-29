package com.harugon.trode.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp

/**
 * 地図の右下に置く補助操作。地図の経路を主役にするため、強調色や大きな影は使わず、
 * 再生と全画面を1つの小さな面に並べる。操作が1つだけなら丸になる。
 * 面は40dp、ボタンはそれぞれ48dpで、見た目を小さくしても押せる広さを保つ。
 */
@Composable
internal fun MapActionDock(
    onReplayClick: (() -> Unit)?,
    onFullscreenClick: (() -> Unit)?,
    isFullscreen: Boolean,
    modifier: Modifier = Modifier
) {
    if (onReplayClick == null && onFullscreenClick == null) return

    val colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
    Box(modifier = modifier) {
        // 地図の文字や線が透けない面を1枚だけ敷き、分かれて浮いているボタンに見せない
        Box(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                .shadow(1.dp, CircleShape)
                .background(mapControlContainerColor(), CircleShape)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onReplayClick != null) {
                IconButton(onClick = onReplayClick, colors = colors, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "この日を再生", modifier = Modifier.size(20.dp))
                }
            }
            if (onReplayClick != null && onFullscreenClick != null) {
                Box(Modifier.size(width = 1.dp, height = 18.dp).background(MaterialTheme.colorScheme.outlineVariant))
            }
            if (onFullscreenClick != null) {
                IconButton(onClick = onFullscreenClick, colors = colors, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (isFullscreen) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                        contentDescription = if (isFullscreen) "全画面を閉じる" else "全画面",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
