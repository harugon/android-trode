package com.harugon.trode.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * タイムラインの地図で、動かした地図をその日の全体の表示に戻すボタン（地図を動かしたときだけ出す）
 *
 * 地図に置く操作はこれだけにする（広さはタイムラインとの境界で変え、1日の再生は日付の右のメニューから始める）。
 * 文字は出さず、48dpのタップ領域と読み上げを保つ。
 */
@Composable
internal fun MapFitButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        // 地図の文字や線が透けない小さな面を敷く
        Box(
            Modifier
                .matchParentSize()
                .padding(4.dp)
                .shadow(1.dp, CircleShape)
                .background(mapControlContainerColor(), CircleShape)
        )
        IconButton(
            onClick = onClick,
            colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(48.dp)
        ) {
            Icon(Icons.Default.ZoomOutMap, contentDescription = txt(R.string.show_all), modifier = Modifier.size(20.dp))
        }
    }
}
