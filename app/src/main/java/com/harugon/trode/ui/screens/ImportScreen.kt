package com.harugon.trode.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSummary
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.importer.ImportFile
import com.harugon.trode.importer.ImportPreview
import com.harugon.trode.importer.ImportState
import com.harugon.trode.importer.YearDays
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.ImportViewModel
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.components.TintedIcon
import com.harugon.trode.ui.screens.settings.SettingsCard
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsDivider
import com.harugon.trode.ui.screens.settings.SettingsInfoItem
import com.harugon.trode.ui.screens.settings.SettingsSectionHeader
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** 数を3桁ごとに区切る（例: 2,418） */
private fun count(n: Int): String = String.format(Locale.US, "%,d", n)

private fun month(date: LocalDate) = txt(R.string.year_month, date.year, monthText(date.monthValue))

/** ファイルの大きさ（例: 84.2 MB。数と単位の間では折り返さない） */
internal fun fileSize(bytes: Long): String = when {
    bytes < 1024 * 1024 -> "${maxOf(1, bytes / 1024)}\u00A0KB"
    else -> String.format(Locale.US, "%.1f\u00A0MB", bytes / (1024.0 * 1024.0))
}

/** Google タイムラインを取り込む画面 */
@Composable
fun ImportScreen(onBack: () -> Unit, viewModel: ImportViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val unnamed by viewModel.unnamedPlaces.collectAsStateWithLifecycle()
    // JSON を別の種類として渡すファイルアプリがあるので、種類で絞らず、開いてから中身で確かめる
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::read) }
    ImportContent(
        state = state,
        summary = summary,
        unnamedPlaces = unnamed,
        zone = LocalAppClock.current.zone(),
        today = Instant.ofEpochMilli(LocalAppClock.current.millis()).atZone(LocalAppClock.current.zone()).toLocalDate(),
        onBack = onBack,
        onPick = { picker.launch(arrayOf("*/*")) },
        onImport = viewModel::import,
        onDismiss = viewModel::dismiss,
        onRemove = viewModel::removeAll,
        onLookUpAddresses = viewModel::lookUpAddresses
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportContent(
    state: ImportState,
    summary: ImportedSummary?,
    unnamedPlaces: Int,
    zone: ZoneId,
    today: LocalDate,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onImport: (nameOffline: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRemove: () -> Unit,
    onLookUpAddresses: () -> Unit
) {
    var nameOffline by rememberSaveable { mutableStateOf(true) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    var confirmAddresses by rememberSaveable { mutableStateOf(false) }

    if (confirmRemove && summary != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(txt(R.string.delete_the_imported_records)) },
            text = {
                Text(
                    txt(R.string.deletes_the_imported_days_of_stays_and, count(summary.days))
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmRemove = false; onRemove() }) { Text(txt(R.string.delete_2), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(txt(R.string.cancel_2)) } }
        )
    }
    if (confirmAddresses) {
        AlertDialog(
            onDismissRequest = { confirmAddresses = false },
            icon = { Icon(Icons.Default.LocationSearching, contentDescription = null) },
            title = { Text(txtCount(R.plurals.look_up_the_addresses_of_places, unnamedPlaces, count(unnamedPlaces))) },
            text = { Text(txt(R.string.sends_the_coordinates_of_places_to_your)) },
            confirmButton = { TextButton(onClick = { confirmAddresses = false; onLookUpAddresses() }) { Text(txt(R.string.look_up)) } },
            dismissButton = { TextButton(onClick = { confirmAddresses = false }) { Text(txt(R.string.cancel_2)) } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.import_timeline)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
                }
            )
        },
        bottomBar = {
            when (state) {
                is ImportState.Preview -> BottomAction(txt(R.string.import_text), Icons.Default.Download, state.preview.importableDays > 0) { onImport(nameOffline) }
                ImportState.Idle -> BottomAction(if (summary == null) txt(R.string.choose_file) else txt(R.string.import_another_file), Icons.Default.FolderOpen) { onPick() }
                is ImportState.Failed -> BottomAction(txt(R.string.choose_another_file), Icons.Default.FolderOpen) { onPick() }
                is ImportState.Done, is ImportState.Removed -> BottomAction(txt(R.string.close), null) { onDismiss() }
                else -> Unit
            }
        }
    ) { padding ->
        ReadableLazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when (state) {
                ImportState.Idle -> {
                    if (summary != null) {
                        importedItems(summary, unnamedPlaces, zone, { confirmRemove = true }, { confirmAddresses = true })
                    }
                    guideItems()
                }
                is ImportState.Reading -> {
                    item { FileCard(state.file, txt(R.string.cancel), onDismiss) }
                    item { Progress(txt(R.string.reading_the_file), state.progress) }
                }
                is ImportState.Preview -> previewItems(state.preview, nameOffline, today, { nameOffline = it }, onPick)
                is ImportState.Importing -> {
                    item { Progress(state.step, state.progress) }
                    item { Note(txt(R.string.it_continues_even_if_you_leave_this)) }
                }
                ImportState.Removing -> item { Progress(txt(R.string.deleting_imported_records), null) }
                is ImportState.Done -> doneItems(state, unnamedPlaces) { confirmAddresses = true }
                is ImportState.Removed -> item {
                    Result(Icons.Default.CheckCircle, txtCount(R.plurals.deleted_days, state.days, count(state.days)), txt(R.string.days_recorded_with_this_app_are))
                }
                is ImportState.Failed -> item { Result(Icons.Default.ErrorOutline, txt(R.string.couldnt_import_2), state.message, isError = true) }
            }
        }
    }
}

/** 下に置く、幅いっぱいのボタン */
@Composable
private fun BottomAction(label: String, icon: ImageVector?, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = ButtonDefaults.shape,
            modifier = Modifier.widthIn(max = 808.dp).fillMaxWidth().heightIn(min = 52.dp)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(label, style = MaterialTheme.typography.titleMedium)
        }
    }
}

// ============================================================
// 中身の確認
// ============================================================

private fun LazyListScope.previewItems(
    preview: ImportPreview,
    nameOffline: Boolean,
    today: LocalDate,
    onNameOffline: (Boolean) -> Unit,
    onPick: () -> Unit
) {
    item(key = "file") { FileCard(preview.file, txt(R.string.change), onPick) }
    item(key = "found") {
        Column(modifier = Modifier.padding(horizontal = 4.dp).semantics(mergeDescendants = true) { heading() }) {
            Text(txt(R.string.records_found), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(txtCount(R.plurals.days_2, preview.days, count(preview.days)), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(
                if (month(preview.first) == month(preview.last)) month(preview.first) else txt(R.string.date_range, month(preview.first), month(preview.last)),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    item(key = "years") { YearBars(preview.years, today.year) }
    item(key = "counts") {
        Card(
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                listOf(txt(R.string.stay_3) to preview.visits, txt(R.string.trip_2) to preview.trips, txt(R.string.places) to preview.places).forEach { (label, value) ->
                    Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(count(value), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    item(key = "options") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (preview.importableDays == 0) {
                OptionRow(Icons.Default.Schedule, txt(R.string.no_days_can_be_imported), txt(R.string.every_day_already_has_records_from_this))
            }
            if (preview.recordedDays > 0) {
                OptionRow(Icons.Default.Layers, txt(R.string.trode_takes_priority_on_overlapping_days, count(preview.recordedDays)), txt(R.string.existing_records_arent_changed))
            } else {
                OptionRow(Icons.Default.Layers, txt(R.string.no_overlap_with_trode_records), txt(R.string.existing_records_arent_changed))
            }
            OptionRow(
                icon = Icons.Default.Storefront,
                title = txt(R.string.name_places_using_data_on_this_device),
                note = if (preview.canNameOffline) txt(R.string.coordinates_arent_sent_anywhere) else txt(R.string.available_after_you_add_venue_data_in),
                checked = nameOffline && preview.canNameOffline,
                enabled = preview.canNameOffline,
                onCheckedChange = onNameOffline
            )
            OptionRow(Icons.AutoMirrored.Filled.Undo, txt(R.string.you_can_undo_the_whole_import_later), txt(R.string.deletes_only_what_was_imported))
        }
    }
}

/** 選んだファイル */
@Composable
private fun FileCard(file: ImportFile, action: String, onAction: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp, end = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Description, contentDescription = null)
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    listOfNotNull(txt(R.string.google_maps_timeline), file.size?.let(::fileSize)).joinToString(txt(R.string.dot_separator)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}

/** 棒の高さの上限 */
private val BarMaxHeight = 76.dp

/** 1年の棒の幅の下限（これより狭くなるほど年が多いときは、横にスクロールする） */
private val BarMinWidth = 32.dp

/**
 * 年ごとの、記録のある日数の棒グラフ（今年は途中なので淡い色にする）
 */
@Composable
private fun YearBars(years: List<YearDays>, thisYear: Int) {
    val most = years.maxOfOrNull { it.days }?.coerceAtLeast(1) ?: return
    val full = MaterialTheme.colorScheme.primary
    val partial = lerp(MaterialTheme.colorScheme.surface, full, 0.4f)
    val description = txt(R.string.days_by_year) + years.joinToString(txt(R.string.list_separator)) { txt(R.string.days_4, it.year, it.days) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description }) {
        val gap: Dp = 7.dp
        val width = ((maxWidth - gap * (years.size - 1)) / years.size).coerceAtLeast(BarMinWidth).let { if (it > 64.dp) 64.dp else it }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Bottom
        ) {
            years.forEach { (year, days) ->
                Column(modifier = Modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("$days", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Spacer(modifier = Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((BarMaxHeight * days / most).coerceAtLeast(2.dp))
                            .background(if (year == thisYear) partial else full, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("$year", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/** アイコンの角丸四角を添えた、取り込み方の説明（[checked] を渡すとスイッチの行になる） */
@Composable
private fun OptionRow(
    icon: ImageVector,
    title: String,
    note: String,
    checked: Boolean? = null,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (checked == null) Modifier.semantics(mergeDescendants = true) {}
                else Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            )
            .heightIn(min = 56.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TintedIcon(icon)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (checked != null) {
            Spacer(modifier = Modifier.width(12.dp))
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

// ============================================================
// 進み具合・結果
// ============================================================

@Composable
private fun Progress(label: String, progress: Float?) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row {
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (progress != null) {
                Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun Result(icon: ImageVector, title: String, note: String, isError: Boolean = false) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            icon, contentDescription = null, modifier = Modifier.size(48.dp),
            tint = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
        )
        Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun LazyListScope.doneItems(state: ImportState.Done, unnamedPlaces: Int, onLookUpAddresses: () -> Unit) {
    val count = state.count
    item {
        Result(
            Icons.Default.CheckCircle,
            txtCount(R.plurals.imported_days, count.days, count(count.days)),
            txt(R.string.stays_trips, count(count.visits), count(count.trips)) +
                    if (state.namedPlaces > 0) txt(R.string.named_places, count(state.namedPlaces)) else ""
        )
    }
    if (count.recordedDays > 0) item { Note(txtCount(R.plurals.days_with_trode_records_were_left_as, count.recordedDays, count(count.recordedDays))) }
    if (unnamedPlaces > 0) item { AddressCard(unnamedPlaces, onLookUpAddresses) }
}

@Composable
private fun AddressCard(unnamedPlaces: Int, onClick: () -> Unit) {
    SettingsCard {
        SettingsClickableItem(
            icon = Icons.Default.LocationSearching,
            title = txt(R.string.look_up_place_addresses),
            subtitle = txtCount(R.plurals.places_have_no_name_or_address_sends, unnamedPlaces, count(unnamedPlaces)),
            showChevron = false,
            onClick = onClick
        )
    }
}

// ============================================================
// 始める前（書き出し方の案内と、取り込んだ記録）
// ============================================================

private fun LazyListScope.importedItems(
    summary: ImportedSummary,
    unnamedPlaces: Int,
    zone: ZoneId,
    onRemove: () -> Unit,
    onLookUpAddresses: () -> Unit
) {
    fun date(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
    item { SettingsSectionHeader(txt(R.string.imported_records)) }
    item {
        SettingsCard {
            SettingsInfoItem(
                icon = Icons.Default.History,
                title = txtCount(R.plurals.days_3, summary.days, count(summary.days)),
                value = txt(R.string.date_range, month(date(summary.firstTime)), month(date(summary.lastTime))),
                supporting = txt(R.string.stays_trips, count(summary.visits), count(summary.trips))
            )
            if (unnamedPlaces > 0) {
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.LocationSearching,
                    title = txt(R.string.look_up_place_addresses),
                    subtitle = txtCount(R.plurals.places_have_no_name_or_address_sends, unnamedPlaces, count(unnamedPlaces)),
                    showChevron = false,
                    onClick = onLookUpAddresses
                )
            }
            SettingsDivider()
            SettingsClickableItem(
                icon = Icons.Default.DeleteForever,
                title = txt(R.string.delete_imported_records),
                subtitle = txt(R.string.deletes_only_what_was_imported_2),
                showChevron = false,
                isDestructive = true,
                onClick = onRemove
            )
        }
    }
}

private fun LazyListScope.guideItems() {
    item {
        Text(
            txt(R.string.imports_past_stays_and_trips_from_a_file),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
    }
    item { SettingsSectionHeader(txt(R.string.how_to_export_the_file)) }
    item {
        SettingsCard {
            SettingsInfoItem(
                icon = Icons.Default.PhoneAndroid,
                title = "Android",
                value = txt(R.string.settings_location_location_services),
                supporting = txt(R.string.timeline_json_is_saved)
            )
            SettingsDivider()
            SettingsInfoItem(
                icon = Icons.Default.PhoneIphone,
                title = "iPhone",
                value = txt(R.string.google_maps_settings_personal_content),
                supporting = txt(R.string.send_location_history_json_to_this)
            )
        }
    }
    item { Note(txt(R.string.menu_names_may_differ_by_device_and)) }
    item {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OptionRow(Icons.Default.Layers, txt(R.string.days_with_trode_records_arent_imported), txt(R.string.existing_records_arent_changed))
            OptionRow(Icons.Default.PhoneAndroid, txt(R.string.the_file_is_read_only_on_this_device), txt(R.string.nothing_is_sent_anywhere))
        }
    }
}
