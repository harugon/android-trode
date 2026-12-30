package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.components.ReadableLazyColumn

/**
 * プライバシーポリシー（docs/privacy-policy.md・privacy-policy.en.md と同じ内容。変えるときはすべて直す）
 */
object PrivacyPolicy {

    val UPDATED: String get() = txt(R.string.december_30_2026)

    val sections: List<Pair<String, String>> by localized {
        listOf(
            txt(R.string.about_this_app) to
                    txt(R.string.trode_this_app_automatically_records_the),
            txt(R.string.what_is_saved_on_your_device) to
                    txt(R.string.locations_latitude_longitude_accuracy),
            txt(R.string.what_is_sent_out) to
                    txt(R.string.showing_maps_the_map_of_the_area_shown),
            txt(R.string.how_permissions_are_used) to
                    txt(R.string.location_including_allow_all_the_time),
            txt(R.string.backup) to
                    txt(R.string.files_created_with_backup_and_restore),
            txt(R.string.delete_2) to
                    txt(R.string.you_can_delete_records_by_place_place),
            txt(R.string.contact) to
                    txt(R.string.report_problems_or_ask_questions_in_the),
            txt(R.string.changes_2) to
                    txt(R.string.when_this_policy_changes_this_text_is, UPDATED)
        )
    }
}

/**
 * プライバシーポリシーの画面
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.privacy_policy)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
                }
            )
        }
    ) { padding ->
        ReadableLazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            items(PrivacyPolicy.sections) { (heading, body) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
