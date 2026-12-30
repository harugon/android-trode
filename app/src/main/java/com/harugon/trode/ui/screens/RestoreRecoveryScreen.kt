package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
            Text(txt(R.string.your_data_hasnt_been_put_back_yet), style = MaterialTheme.typography.titleLarge)
            Text(
                txt(R.string.restoring_from_a_backup_failed_and_it),
                style = MaterialTheme.typography.bodyMedium
            )
            if (failedAgain) {
                Text(
                    txt(R.string.it_was_tried_again_but_couldnt_be_put),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (retrying) {
                AppLoadingIndicator()
            } else {
                Button(onClick = onRetry) { Text(txt(R.string.try_again)) }
            }
        }
    }
}
