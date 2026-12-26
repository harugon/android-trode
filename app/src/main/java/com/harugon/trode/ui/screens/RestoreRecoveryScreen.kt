package com.harugon.trode.ui.screens

import com.harugon.trode.ui.components.AppLoadingIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 復元に失敗して、元のデータにも戻しきれなかったときの画面
 *
 * このあいだは記録の DB を開かない（DB 本体と WAL が揃っていないまま開くと、記録を失うおそれがある）。
 * 「もう一度試す」で元に戻し、戻せたらアプリを再起動する。
 *
 * @param retrying 元に戻している途中
 * @param failedAgain もう一度試しても戻せなかった
 */
@Composable
fun RestoreRecoveryScreen(
    retrying: Boolean,
    failedAgain: Boolean,
    onRetry: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                Icons.Default.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
            Text("復元前のデータに戻せていません", style = MaterialTheme.typography.titleLarge)
            Text(
                "バックアップからの復元に失敗し、復元前の記録を元の場所に戻す途中で止まりました。" +
                    "記録はアプリの中に退避したまま残っています。記録を守るため、戻せるまで記録の表示と新しい記録を止めています。",
                style = MaterialTheme.typography.bodyMedium
            )
            if (failedAgain) {
                Text(
                    "もう一度試しましたが、戻せませんでした。端末の空き容量を増やしてから、もう一度試してください。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (retrying) {
                AppLoadingIndicator()
            } else {
                Button(onClick = onRetry) { Text("もう一度試す") }
            }
        }
    }
}
