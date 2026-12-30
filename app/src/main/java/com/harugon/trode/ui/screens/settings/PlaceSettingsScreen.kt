package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Train
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.LocationConsentDialog

/**
 * 設定 → 場所と移動（自宅・職場・施設名の自動取得と検索先）
 */
@Composable
internal fun PlaceSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?,
    onNavigate: (String) -> Unit,
    section: SettingsSection? = null
) {
    val homeWork by viewModel.homeWork.collectAsStateWithLifecycle()
    val placeCandidates by viewModel.placeCandidates.collectAsStateWithLifecycle()
    val isLocating by viewModel.isLocating.collectAsStateWithLifecycle()
    val poiLookupEnabled by viewModel.poiLookupEnabled.collectAsStateWithLifecycle()
    val routeLookupEnabled by viewModel.routeLookupEnabled.collectAsStateWithLifecycle()
    val poiSource by viewModel.poiSource.collectAsStateWithLifecycle()
    val dataInstalled by viewModel.regionDataInstalled.collectAsStateWithLifecycle()

    var showRouteDetails by rememberSaveable { mutableStateOf(section == SettingsSection.TRIP) }
    var showPoiSourceDialog by remember { mutableStateOf(false) }
    var showRouteConsent by remember { mutableStateOf(false) }
    if (showRouteConsent) {
        RouteLookupConsentDialog(
            onConfirm = {
                viewModel.setRouteLookupEnabled(true)
                showRouteConsent = false
            },
            onDismiss = { showRouteConsent = false }
        )
    }
    // 座標を外へ送る検索先は、送る内容を説明してから使う
    var consentFor by rememberSaveable { mutableStateOf<PoiSource?>(null) }
    consentFor?.let { source ->
        LocationConsentDialog(
            source.label, automatic = true,
            onConfirm = {
                viewModel.setPoiSource(source)
                consentFor = null
            },
            onDismiss = { consentFor = null }
        )
    }
    if (showPoiSourceDialog) {
        OptionPickerDialog(
            title = txt(R.string.search_source_for_venue_names),
            description = PoiSource.AUTO_LOOKUP.joinToString("\n") { "${it.label}: ${it.description}" } +
                    txt(R.string.if_you_switch_places_where_no_venue_was) +
                    (if (!dataInstalled) txt(R.string.to_use_fsq_os_places_add_venue_data_in) else "") +
                    txt(R.string.on_the_editing_screen_you_can_switch_the, PoiSource.WIKIPEDIA.label),
            options = PoiSource.AUTO_LOOKUP.map { it to it.label + if (it == PoiSource.DEFAULT) txt(R.string.standard_2) else "" },
            selected = poiSource,
            onSelect = {
                if (viewModel.isPoiSourceAllowed(it)) viewModel.setPoiSource(it) else consentFor = it
                showPoiSourceDialog = false
            },
            onDismiss = { showPoiSourceDialog = false }
        )
    }

    // 自宅・職場の選択ダイアログ（表示中の種別、null なら非表示）
    var pickingCategory by remember { mutableStateOf<String?>(null) }
    pickingCategory?.let { category ->
        val isHome = category == PlaceEntity.CATEGORY_HOME
        HomeWorkPickerDialog(
            label = if (isHome) txt(R.string.home) else txt(R.string.work),
            current = if (isHome) homeWork.home else homeWork.work,
            isManual = if (isHome) homeWork.homeIsManual else homeWork.workIsManual,
            candidates = placeCandidates,
            isLocating = isLocating,
            onPick = { placeId ->
                viewModel.setPlaceCategory(placeId, category)
                pickingCategory = null
            },
            onUseCurrentLocation = {
                viewModel.setCategoryAtCurrentLocation(category, if (isHome) txt(R.string.home) else txt(R.string.work))
                pickingCategory = null
            },
            onClearManual = {
                viewModel.clearManualCategory(category)
                pickingCategory = null
            },
            onDismiss = { pickingCategory = null }
        )
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    val start = when (section) {
        SettingsSection.POI -> 2
        SettingsSection.TRIP -> 4
        else -> 0
    }
    SettingsScaffold(SettingsCategory.PLACES.title, onBack, snackbarHostState, rememberLazyListState(start)) {
        item { SettingsSectionHeader(txt(R.string.home_and_work)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Home,
                    title = txt(R.string.home),
                    subtitle = homeWorkSubtitle(homeWork.home, homeWork.homeIsManual),
                    onClick = { pickingCategory = PlaceEntity.CATEGORY_HOME },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Work,
                    title = txt(R.string.work),
                    subtitle = homeWorkSubtitle(homeWork.work, homeWork.workIsManual),
                    onClick = { pickingCategory = PlaceEntity.CATEGORY_WORK },
                    showChevron = false
                )
            }
        }
        item { SettingsSectionHeader(txt(R.string.venue_names)) }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Storefront,
                    title = txt(R.string.get_venue_names_automatically),
                    subtitle = txt(R.string.finds_the_names_of_shops_and_stations, poiSource.label) +
                            if (poiSource == PoiSource.FSQ_OS_PLACES) txt(R.string.searches_on_this_device_locations_arent) else txt(R.string.locations_of_your_home_and_places_where),
                    checked = poiLookupEnabled,
                    onCheckedChange = { viewModel.setPoiLookupEnabled(it) }
                )
                if (poiLookupEnabled || section == SettingsSection.POI) {
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.TravelExplore,
                        title = txt(R.string.search_source_for_venue_names),
                        subtitle = txt(R.string.label_with_description, poiSource.label, poiSource.description) +
                                if (poiSource == PoiSource.FSQ_OS_PLACES && !dataInstalled) txt(R.string.no_venue_names_are_set_until_you_add) else "",
                        onClick = { showPoiSourceDialog = true },
                        showChevron = false
                    )
                } else {
                    TextButton(onClick = { showPoiSourceDialog = true }) { Text(txt(R.string.change_search_source)) }
                }
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Public,
                    title = SettingsCategory.REGIONS.title,
                    subtitle = txt(R.string.add_data_by_country_for_finding_venue),
                    onClick = { onNavigate(SettingsCategory.REGIONS.route) }
                )
            }
        }
        item { SettingsSectionHeader(txt(R.string.trip_2)) }
        item {
            SettingsCard {
                SettingsToggleItem(
                    icon = Icons.Default.Train,
                    title = txt(R.string.automatic_train_or_car_detection),
                    subtitle = txt(R.string.sends_your_routes_to_openstreetmap),
                    checked = routeLookupEnabled,
                    // オンにするときは、外へ送る内容を説明してから
                    onCheckedChange = { if (it) showRouteConsent = true else viewModel.setRouteLookupEnabled(false) }
                )
                TextButton(onClick = { showRouteDetails = !showRouteDetails }) {
                    Text(if (showRouteDetails) txt(R.string.close_explanation) else txt(R.string.learn_more))
                }
                if (showRouteDetails) {
                    SettingsFootnote(
                        txt(R.string.compares_your_route_with_railways_and)
                    )
                }
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = txt(R.string.delete_results),
                    subtitle = txt(R.string.keeps_your_trips_and_deletes_only_the),
                    onClick = { viewModel.clearTripRoutes() },
                    showChevron = false
                )
            }
        }
    }
}

/**
 * 自宅・職場の設定状態の説明文
 */
private fun homeWorkSubtitle(place: PlaceEntity?, isManual: Boolean): String {
    if (place == null) return txt(R.string.not_set_estimated_from_your_stays)
    val where = place.name ?: place.poiName ?: place.addressShort ?: place.address ?: txt(R.string.getting_the_address)
    return if (isManual) txt(R.string.set_by_you, where) else txt(R.string.estimated_2, where)
}

/**
 * 自宅・職場を選ぶダイアログ
 *
 * - 現在地をそのまま設定
 * - よく行く場所（直近90日）から選択
 * - 手動設定を解除して自動推定に戻す
 */
@Composable
fun HomeWorkPickerDialog(
    label: String,
    current: PlaceEntity?,
    isManual: Boolean,
    candidates: List<FrequentPlace>,
    isLocating: Boolean,
    onPick: (Long) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onClearManual: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (label == txt(R.string.home)) Icons.Default.Home else Icons.Default.Work,
                contentDescription = null
            )
        },
        title = { Text(txt(R.string.set_3, label)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = onUseCurrentLocation,
                    enabled = !isLocating,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isLocating) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(txt(R.string.set_current_location_as, label))
                }

                Text(
                    text = txt(R.string.choose_from_places_you_go_often),
                    style = MaterialTheme.typography.labelMedium
                )

                if (candidates.isEmpty()) {
                    Text(
                        text = txt(R.string.there_are_no_stays_yet_use_your_current),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp).selectableGroup()) {
                        items(candidates, key = { it.place.placeId }) { candidate ->
                            val place = candidate.place
                            val selected = current?.placeId == place.placeId
                            val detail = listOfNotNull(
                                place.addressShort?.takeIf { it != place.displayName },
                                txt(R.string.scan_count, candidate.stats.visitCount),
                                formatHours(candidate.stats.totalDurationMs)
                            ).joinToString(txt(R.string.dot_separator_wide))
                            ListItem(
                                modifier = Modifier.selectable(
                                    selected = selected,
                                    role = Role.RadioButton,
                                    onClick = { onPick(place.placeId) }
                                ),
                                headlineContent = {
                                    Text(place.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                supportingContent = {
                                    Text(detail, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                },
                                leadingContent = { RadioButton(selected = selected, onClick = null) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(txt(R.string.close)) }
        },
        dismissButton = if (isManual) {
            {
                TextButton(onClick = onClearManual) { Text(txt(R.string.back_to_automatic_estimate)) }
            }
        } else null
    )
}

private fun formatHours(durationMs: Long): String {
    val minutes = durationMs / 60_000
    return if (minutes < 60) txt(R.string.min, minutes) else txt(R.string.h, minutes / 60)
}

/**
 * 「電車・車の自動判別」をオンにする前に、外へ送る内容を説明する
 */
@Composable
private fun RouteLookupConsentDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Train, contentDescription = null) },
        title = { Text(txt(R.string.routes_will_be_sent_to_an_outside)) },
        text = {
            Text(
                text = txt(R.string.for_car_train_trips_on_days_you_open),
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(txt(R.string.turn_on)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel)) } }
    )
}
