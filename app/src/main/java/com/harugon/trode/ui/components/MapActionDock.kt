package com.harugon.trode.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * 地図を広げる操作はタイムラインとの境界で行う。ここには経路を見る操作だけを置く。
 * 「全体」は地図を動かしたときだけ再生の左に出し、右端の再生の位置を保つ。
 * 文字は出さず、48dpのタップ領域と読み上げを保つ。
 */
@Composable
internal fun MapActionDock(
    onFitClick: (() -> Unit)?,
    onReplayClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    if (onFitClick == null && onReplayClick == null) return

    Box(modifier = modifier) {
        // 地図の文字や線が透けない小さな面を1枚だけ敷く
        Box(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                .shadow(1.dp, CircleShape)
                .background(mapControlContainerColor(), CircleShape)
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onFitClick != null) {
                MapActionButton("全体表示", Icons.Default.ZoomOutMap, onFitClick)
            }
            if (onFitClick != null && onReplayClick != null) {
                Box(Modifier.size(width = 1.dp, height = 18.dp).background(MaterialTheme.colorScheme.outlineVariant))
            }
            if (onReplayClick != null) {
                MapActionButton("この日を再生", Icons.Default.PlayArrow, onReplayClick)
            }
        }
    }
}

@Composable
private fun MapActionButton(description: String, icon: ImageVector, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        modifier = Modifier.size(48.dp)
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}
