package com.harugon.trode.ui.components

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.PoiSource

/**
 * 座標を外へ送る検索先を初めて使う前に、送る内容を説明する
 *
 * @param destination 送り先の名前（検索先の表示名）
 * @param automatic 自動取得で送るのか（false なら、編集画面で探すときだけ）
 */
@Composable
fun LocationConsentDialog(
    destination: String,
    automatic: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    settingsTitle: String = txt(R.string.places_and_trips)
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.TravelExplore, contentDescription = null) },
        title = { Text(txt(R.string.place_coordinates_will_be_sent_to_an)) },
        text = {
            Text(
                text = locationConsentText(destination, automatic, settingsTitle),
                modifier = Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(txt(R.string.agree_and_use)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel)) } }
    )
}

/** @param settingsTitle やめるときに開く設定の項目 */
internal fun locationConsentText(destination: String, automatic: Boolean, settingsTitle: String = txt(R.string.places_and_trips)): String {
    val server = if (destination == PoiSource.OPEN_STREET_MAP.label) {
        txt(R.string.the_public_overpass_servers_of_the, destination)
    } else destination
    return if (automatic) {
        txt(R.string.to_find_the_names_of_nearby_shops_and, server, settingsTitle)
    } else {
        txt(R.string.to_find_nearby_venues_trode_sends_the, server)
    }
}
