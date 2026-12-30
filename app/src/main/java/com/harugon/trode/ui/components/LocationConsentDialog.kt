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
    settingsTitle: String = "場所と移動"
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.TravelExplore, contentDescription = null) },
        title = { Text("場所の座標を外部に送ります") },
        text = {
            Text(
                text = locationConsentText(destination, automatic, settingsTitle),
                modifier = Modifier.verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("同意して使う") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } }
    )
}

/** @param settingsTitle やめるときに開く設定の項目 */
internal fun locationConsentText(destination: String, automatic: Boolean, settingsTitle: String = "場所と移動"): String {
    val server = if (destination == PoiSource.OPEN_STREET_MAP.label) {
        "$destination の公開 Overpass サーバー（運営する団体はプライバシーの説明に載せています）"
    } else destination
    return if (automatic) {
        "近くの店や駅の名前を調べるために、滞在した場所の座標を、$server に送ります。\n\n" +
                "・自宅と推定した場所と、夜に長く過ごした場所は送りません\n" +
                "・時刻や端末を識別する情報は送りません\n" +
                "・送った座標は、あとから取り消せません\n\n" +
                "いつでも、設定 → $settingsTitle でやめられます。"
    } else {
        "近くの施設を探すために、この場所の座標と範囲を、$server に送ります。\n\n" +
                "・この画面で探したときだけ送ります\n" +
                "・時刻や端末を識別する情報は送りません\n" +
                "・送った座標は、あとから取り消せません\n\n" +
                "次からは、確かめずに送ります。"
    }
}
