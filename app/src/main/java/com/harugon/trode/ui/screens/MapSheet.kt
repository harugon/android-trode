package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.ui.components.rememberAboveFold

/**
 * 全面の地図の下に、引き上げられるシートを重ねる（「ここにいつ来た」と「市区町村」）
 *
 * シートの角の丸みの後ろにも地図を見せる。いっぱいに引き上げても、上に [topGap] だけ地図を残す。
 *
 * @param map 地図（下端がシートに隠れる高さを受け取る）
 * @param sheet シートの中身（自分でスクロールする）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapSheetScaffold(
    modifier: Modifier = Modifier,
    topGap: Dp = 0.dp,
    map: @Composable (Dp) -> Unit,
    sheet: @Composable (Modifier) -> Unit
) {
    val fold = rememberAboveFold()
    BoxWithConstraints(modifier.fillMaxSize().then(fold.modifier)) {
        // 半分に折って立てているときは、折り目の上に地図、下にシートを置く
        val peek = fold.height?.let { (maxHeight - it).coerceIn(maxHeight * 0.3f, maxHeight * 0.8f) } ?: (maxHeight * SHEET_FRACTION)
        val full = (maxHeight - topGap - HANDLE_HEIGHT - MIN_MAP_HEIGHT).coerceAtLeast(1.dp)
        BottomSheetScaffold(
            sheetPeekHeight = peek,
            sheetShape = MaterialTheme.shapes.extraLarge.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp)),
            sheetContainerColor = MaterialTheme.colorScheme.surface,
            // 既定のつまみは上下の余白が広く、行が1つ隠れるので低くする（シートの開け閉めの読み上げは Scaffold が付ける）
            sheetDragHandle = {
                Box(Modifier.height(HANDLE_HEIGHT), contentAlignment = Alignment.Center) {
                    Surface(Modifier.size(width = 34.dp, height = 4.dp), shape = CircleShape, color = MaterialTheme.colorScheme.outline) {}
                }
            },
            sheetContent = { sheet(Modifier.fillMaxWidth().height(full)) }
        ) {
            Box(Modifier.fillMaxSize()) { map(peek) }
        }
    }
}

/** 初めに出すシートの高さ（地図とシートを合わせた高さに対する割合） */
private const val SHEET_FRACTION = 0.56f

private val HANDLE_HEIGHT = 24.dp

/** シートをいっぱいに引き上げても、上に残す地図の高さ */
private val MIN_MAP_HEIGHT = 64.dp

/** 通過した分をあとから足すときの、進み具合か失敗の1行（どちらでもなければ何も出さない） */
@Composable
internal fun PassProgress(progress: String?, failed: Boolean, failedText: String, onRetry: () -> Unit) {
    if (progress == null && !failed) return
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (progress != null) {
            AppLoadingIndicator(Modifier.size(24.dp))
            Text(progress, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(
                failedText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }
            )
            TextButton(onClick = onRetry) { Text(txt(R.string.try_again)) }
        }
    }
}
