package com.harugon.trode.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionSuggestion
import com.harugon.trode.region.RegionTexts
import com.harugon.trode.region.countryName
import com.harugon.trode.timeline.PoiSource

/** 勧められた地域データのうち、どれをどの回線で入れるかの選択 */
class RegionChoice(private val suggestion: RegionSuggestion?, val metered: Boolean) {
    val packs: List<RegionPack> = (suggestion as? RegionSuggestion.Install)?.packs.orEmpty()

    private val certain = (suggestion as? RegionSuggestion.Install)?.certain == true

    /** パックを選ぶ欄を出すか。どれが要るか分からなければ初めは何も選ばないので、候補が1つでも出す */
    val selectable: Boolean = packs.size > 1 || (packs.isNotEmpty() && !certain)

    var selected by mutableStateOf(if (certain) packs.map { it.id }.toSet() else emptySet())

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
        if (choice.selectable) choice.packs.forEach { pack ->
            CheckRow(txt(R.string.pack_and_size, RegionTexts.name(pack), RegionTexts.size(pack.size)), pack.id in choice.selected, RegionTexts.areas(pack)) {
                choice.selected = if (it) choice.selected + pack.id else choice.selected - pack.id
            }
        }
        if (choice.metered) CheckRow(txt(R.string.also_download_on_mobile_data), choice.allowMetered) { choice.allowMetered = it }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, detail: String? = null, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Column(Modifier.padding(vertical = 6.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

internal fun regionSuggestionTitle(suggestion: RegionSuggestion?): String = when (suggestion) {
    is RegionSuggestion.UseOpenStreetMap -> txt(R.string.find_shop_and_station_names_with)
    else -> txt(R.string.data_for_finding_shop_and_station_names)
}

internal fun regionSuggestionBody(suggestion: RegionSuggestion?): String = when (suggestion) {
    is RegionSuggestion.Install -> {
        // どれが要るか分からなければ、候補が1つでも選んでもらう（容量と入っている地方は、選ぶ欄に出る）
        val single = suggestion.packs.singleOrNull().takeIf { suggestion.certain }
        // 国の一部のデータを勧めるときは、国全体のデータに見えないよう、どこかと、入っている州や地方も書く
        txt(R.string.with_the_venue_data_for_trode_finds_the, single?.let { RegionTexts.name(it, suggestion.country) } ?: countryName(suggestion.country)) +
                (single?.let(RegionTexts::mainAreas)?.let { txt(R.string.the_data_covers, it) } ?: "") +
                (if (single != null) txt(R.string.the_download_is, RegionTexts.size(single.size)) else txt(R.string.choose_the_areas_you_go_to)) +
                txt(R.string.it_downloads_in_the_background_so_you)
    }
    is RegionSuggestion.UseOpenStreetMap ->
        txt(R.string.venue_data_for_isnt_available_yet_you, countryName(suggestion.country)) +
                locationConsentText(PoiSource.OPEN_STREET_MAP.label, automatic = true, settingsTitle = txt(R.string.region_data))
    null -> ""
}

internal fun regionSuggestionAction(suggestion: RegionSuggestion?): String =
    if (suggestion is RegionSuggestion.UseOpenStreetMap) txt(R.string.agree_and_use) else txt(R.string.download)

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
        dismissButton = { TextButton(onClick = onDecline) { Text(txt(R.string.later_2)) } }
    )
}
