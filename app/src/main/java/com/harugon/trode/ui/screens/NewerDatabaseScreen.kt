package com.harugon.trode.ui.screens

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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/** 新しい版の APK を置いている場所（.github/workflows/apk.yml） */
private const val RELEASES_URL = "https://github.com/harugon/android-trode/releases"

/**
 * 端末の記録の DB が、このアプリより新しい版で保存されているときの画面
 *
 * 新しい版のアプリを入れたあとに、古い版（古いブランチのプルリクエストの APK など）を上書きで入れるとこうなる。
 * Room は DB の版を下げられないので、このまま開くと落ちる。記録はそのまま残っているので、
 * 開かずに止め、新しい版を入れ直すよう案内する（アンインストールすると記録が消える）。
 *
 * @param storedVersion 端末の DB の版
 * @param appVersion このアプリの DB の版
 * @param appVersionName このアプリの版の名前（どの APK を入れたかを確かめる）
 */
@Composable
fun NewerDatabaseScreen(
    storedVersion: Int,
    appVersion: Int,
    appVersionName: String
) {
    val uriHandler = LocalUriHandler.current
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
            Text(txt(R.string.this_app_is_older_than_your_records), style = MaterialTheme.typography.titleLarge)
            Text(
                txt(R.string.your_records_were_saved_by_a_newer),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                txt(R.string.install_a_newer_version_over_this_one_to),
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                txt(R.string.records_version_app_version, storedVersion, appVersion, appVersionName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = { uriHandler.openUri(RELEASES_URL) }) { Text(txt(R.string.look_for_a_newer_version)) }
        }
    }
}
