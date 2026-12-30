package com.harugon.trode.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 利用状況（Firebase。Google アナリティクスなど）を送ってよいかを、いちばん最初に聞く
 *
 * 「送ってもよい」「送らない」は同じ見た目・同じ大きさにして、どちらかへ誘導しない。答えるまでは何も送らない。
 * 送る内容の説明を変えたら [com.harugon.trode.analytics.Analytics.VERSION] を上げて、聞き直す
 */
@Composable
fun AnalyticsConsentScreen(onAnswer: (Boolean) -> Unit) {
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    if (showPrivacy) {
        BackHandler { showPrivacy = false }
        PrivacyScreen { showPrivacy = false }
        return
    }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(txt(R.string.share_usage_information), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    txt(R.string.to_find_and_fix_what_is_hard_to_use_gaps),
                    style = MaterialTheme.typography.bodyLarge
                )
                Section(
                    txt(R.string.what_is_sent),
                    txt(R.string.screens_you_open_and_the_kinds_of)
                )
                Section(
                    txt(R.string.what_isnt_sent),
                    txt(R.string.locations_routes_place_names_addresses)
                )
                Section(
                    txt(R.string.what_you_receive),
                    txt(R.string.announcements_from_the_developer_shown)
                )
                Text(
                    txt(R.string.nothing_is_sent_until_you_answer_you_can),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TextButton(onClick = { showPrivacy = true }) { Text(txt(R.string.read_the_privacy_policy)) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(onClick = { onAnswer(false) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text(txt(R.string.dont_share)) }
                FilledTonalButton(onClick = { onAnswer(true) }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text(txt(R.string.share)) }
            }
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(body, style = MaterialTheme.typography.bodyMedium)
    }
}
