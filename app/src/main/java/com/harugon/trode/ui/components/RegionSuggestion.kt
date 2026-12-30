package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionSuggestion
import com.harugon.trode.region.RegionTexts
import com.harugon.trode.region.countryName
import com.harugon.trode.timeline.PoiSource

/** 勧められた地域データのうち、どれをどの回線で入れるかの選択 */
class RegionChoice(private val suggestion: RegionSuggestion?, val metered: Boolean) {
    val packs: List<RegionPack> = (suggestion as? RegionSuggestion.Install)?.packs.orEmpty()

    var selected by mutableStateOf(if ((suggestion as? RegionSuggestion.Install)?.certain == true) packs.map { it.id }.toSet() else emptySet())

    /** モバイル回線でも受け取ってよいか（初めは Wi-Fi を待つ） */
    var allowMetered by mutableStateOf(false)

    val chosen: List<RegionPack> get() = packs.filter { it.id in selected }
    val canAccept: Boolean get() = suggestion is RegionSuggestion.UseOpenStreetMap || chosen.isNotEmpty()
}

@Composable
fun rememberRegionChoice(suggestion: RegionSuggestion?, metered: Boolean): RegionChoice = remember(suggestion) { RegionChoice(suggestion, metered) }

/** 入れるパックと、モバイル回線で受け取るかを選ぶ欄（選ぶものがなければ何も出さない） */
@Composable
fun RegionChoiceFields(choice: RegionChoice) {
    if (choice.packs.isEmpty()) return
    Column {
        if (choice.packs.size > 1) choice.packs.forEach { pack ->
            CheckRow("${RegionTexts.name(pack)}・${RegionTexts.size(pack.size)}", pack.id in choice.selected) {
                choice.selected = if (it) choice.selected + pack.id else choice.selected - pack.id
            }
        }
        if (choice.metered) CheckRow("モバイル回線でもダウンロードする", choice.allowMetered) { choice.allowMetered = it }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

internal fun regionSuggestionTitle(suggestion: RegionSuggestion?): String = when (suggestion) {
    is RegionSuggestion.UseOpenStreetMap -> "店や駅の名前を OpenStreetMap で調べる"
    else -> "店や駅の名前を調べるデータ"
}

internal fun regionSuggestionBody(suggestion: RegionSuggestion?): String = when (suggestion) {
    is RegionSuggestion.Install -> {
        val single = suggestion.packs.singleOrNull()
        "「${countryName(suggestion.country)}」の施設データを入れると、滞在した場所の店や駅の名前を端末の中で調べます。位置は外に送りません。\n\n" +
                (if (single != null) "ダウンロードは ${RegionTexts.size(single.size)} です。" else "行く地域を選んでください。") +
                "裏で受け取るので、待たずに使い始められます。入れるまでは住所で表示し、入れたあとに調べ直します。\n\n" +
                "設定 → 地域データ で、いつでも入れたり消したりできます。"
    }
    is RegionSuggestion.UseOpenStreetMap ->
        "「${countryName(suggestion.country)}」の施設データは、まだ用意していません。代わりに OpenStreetMap で調べられます。調べなければ住所で表示します。\n\n" +
                locationConsentText(PoiSource.OPEN_STREET_MAP.label, automatic = true, settingsTitle = "地域データ")
    null -> ""
}

internal fun regionSuggestionAction(suggestion: RegionSuggestion?): String =
    if (suggestion is RegionSuggestion.UseOpenStreetMap) "同意して使う" else "ダウンロード"

/** 初回の案内のあとで、新しく要るようになった地域データを勧める（前から使っている人の更新後・別の国へ行ったとき） */
@Composable
fun RegionSuggestionDialog(
    suggestion: RegionSuggestion,
    metered: Boolean,
    onAccept: (chosen: List<RegionPack>, allowMetered: Boolean) -> Unit,
    onDecline: () -> Unit
) {
    val choice = rememberRegionChoice(suggestion, metered)
    AlertDialog(
        // 外側に触れただけで「あとで」にしない（もう勧めなくなるため、ボタンで選んでもらう）
        onDismissRequest = {},
        icon = { Icon(Icons.Default.Storefront, contentDescription = null) },
        title = { Text(regionSuggestionTitle(suggestion)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(regionSuggestionBody(suggestion), style = MaterialTheme.typography.bodyMedium)
                RegionChoiceFields(choice)
            }
        },
        confirmButton = {
            TextButton(enabled = choice.canAccept, onClick = { onAccept(choice.chosen, choice.allowMetered) }) { Text(regionSuggestionAction(suggestion)) }
        },
        dismissButton = { TextButton(onClick = onDecline) { Text("あとで") } }
    )
}
