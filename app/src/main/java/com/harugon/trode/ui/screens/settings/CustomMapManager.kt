package com.harugon.trode.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CustomMapManager(settings: MapSettings, store: MapSettingsStore) {
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CustomMap?>(null) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(txt(R.string.cm_title), style = MaterialTheme.typography.titleMedium)
            Text(txt(R.string.cm_intro), style = MaterialTheme.typography.bodySmall)
            settings.customMaps.forEach { map ->
                HorizontalDivider()
                Text(map.name, style = MaterialTheme.typography.titleSmall)
                Text(map.credit, style = MaterialTheme.typography.bodySmall)
                Text(map.hosts.joinToString().ifEmpty { txt(R.string.cm_local) }, style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(settings.custom == map, {
                        store.selectCustom(map.takeUnless { settings.custom == map }, false)
                    }, { Text(txt(R.string.cm_normal)) })
                    FilterChip(settings.movieMap == map, {
                        store.selectCustom(map.takeUnless { settings.movieMap == map }, true)
                    }, { Text(txt(R.string.movie_title)) }, enabled = map.allowMovie)
                    TextButton({ removing = map }) { Text(txt(R.string.cm_delete)) }
                }
            }
            FilledTonalButton({ adding = true }) { Text(txt(R.string.cm_add)) }
        }
    }
    if (adding) AddMap(store) { adding = false }
    removing?.let { map ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(txt(R.string.cm_remove, map.name)) },
            confirmButton = { TextButton({ store.removeCustom(map); removing = null }) { Text(txt(R.string.cm_delete)) } },
            dismissButton = { TextButton({ removing = null }) { Text(txt(R.string.cancel)) } })
    }
}

@Composable
private fun AddMap(store: MapSettingsStore, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf(MapInput.STYLE) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var layer by remember { mutableStateOf("") }
    var credit by remember { mutableStateOf("") }
    var movie by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var document by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) document = it }
    val ready = name.isNotBlank() && credit.isNotBlank() && when (input) {
        MapInput.PMTILES -> document != null
        MapInput.VECTOR -> value.isNotBlank() && layer.isNotBlank()
        else -> value.isNotBlank()
    }
    AlertDialog(onDismissRequest = close, title = { Text(txt(R.string.cm_add)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(txt(R.string.cm_notice), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val names = listOf("Style JSON", "XYZ", "MVT", "PMTiles")
                MapInput.entries.forEach {
                    FilterChip(input == it, {
                        input = it
                        failed = false
                        value = ""
                        layer = ""
                        movie = false
                    }, { Text(names[it.ordinal]) }, enabled = !busy)
                }
            }
            if (input == MapInput.STYLE) {
                TextButton(enabled = !busy, onClick = {
                    name = "Trode Midnight"
                    value = context.assets.open("trode-midnight.json").bufferedReader().use { it.readText() }
                    credit = "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
                    movie = false
                    failed = false
                }) { Text(txt(R.string.cm_sample)) }
            }
            OutlinedTextField(name, { name = it.take(48) }, label = { Text(txt(R.string.cm_name)) }, enabled = !busy, singleLine = true)
            if (input == MapInput.PMTILES) {
                OutlinedButton({ pick.launch(arrayOf("*/*")) }, enabled = !busy) {
                    Text(txt(if (document == null) R.string.cm_pick else R.string.cm_picked))
                }
                Text(txt(R.string.cm_file), style = MaterialTheme.typography.bodySmall)
            } else {
                OutlinedTextField(value, { value = it }, enabled = !busy, maxLines = 4, label = {
                    Text(if (input == MapInput.STYLE) txt(R.string.cm_json) else "https://…/{z}/{x}/{y}")
                })
            }
            if (input == MapInput.VECTOR || input == MapInput.PMTILES) {
                OutlinedTextField(layer, { layer = it }, enabled = !busy, singleLine = true,
                    label = { Text(txt(R.string.cm_layer)) })
            }
            OutlinedTextField(credit, { credit = it.take(80) }, enabled = !busy, singleLine = true,
                label = { Text(txt(R.string.cm_credit)) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(movie, { movie = it }, enabled = !busy)
                Text(txt(R.string.cm_license), style = MaterialTheme.typography.bodySmall)
            }
            if (busy) LinearProgressIndicator()
            if (failed) Text(txt(R.string.cm_error), color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        TextButton(enabled = ready && !busy, onClick = {
            busy = true
            failed = false
            scope.launch {
                try {
                    val map = MapImporter.prepare(context, input, name, credit, movie, value, layer, document)
                    store.addCustom(map)
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                } finally {
                    busy = false
                }
            }
        }) { Text(txt(R.string.save)) }
    }, dismissButton = { TextButton(close) { Text(txt(R.string.cancel)) } })
}
