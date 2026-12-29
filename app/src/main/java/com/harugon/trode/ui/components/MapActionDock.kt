package com.harugon.trode.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * 地図を広げる操作はタイムラインとの境界で行う。ここには経路を見る操作だけを置く。
 * 「全体」は地図を動かしたときだけ再生の左に出し、右端の再生の位置を保つ。
 * 48dp以上のタップ領域と短いラベルは残し、塗りと影だけ控えめにする。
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
                MapActionButton("全体", "全体表示", Icons.Default.ZoomOutMap, onFitClick)
            }
            if (onFitClick != null && onReplayClick != null) {
                Box(Modifier.size(width = 1.dp, height = 18.dp).background(MaterialTheme.colorScheme.outlineVariant))
            }
            if (onReplayClick != null) {
                MapActionButton("再生", "この日を再生", Icons.Default.PlayArrow, onReplayClick)
            }
        }
    }
}

@Composable
private fun MapActionButton(label: String, description: String, icon: ImageVector, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .semantics { contentDescription = description }
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}
