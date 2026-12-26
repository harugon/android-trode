package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 淡い地の色（[tint] をその場の背景に少しだけ混ぜ、ライト・ダークとも同じ淡さにする） */
@Composable
internal fun tintedContainer(tint: Color): Color = lerp(MaterialTheme.colorScheme.surface, tint, 0.13f)

/**
 * 角丸四角の淡い地に置いたアイコン（取り込みの説明・「ここにいつ来た」の行）
 *
 * 地の色は [tint] をその場の背景に少しだけ混ぜて作り、ライト・ダークとも同じ淡さにする。
 * 隣の文字と同じ意味なので読み上げない。
 */
@Composable
internal fun TintedIcon(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.primary,
    size: Dp = 38.dp
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = tintedContainer(tint),
        contentColor = tint,
        modifier = modifier.size(size)
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, modifier = Modifier.size(size * 0.53f)) }
    }
}
