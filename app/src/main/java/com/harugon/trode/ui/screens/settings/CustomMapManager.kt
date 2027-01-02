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
internal fun CustomMapManager(settings: MapSettings, store: MapSettingsStore, onSetToken: () -> Unit) {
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
                    // トークンがなくて表示できない間も、選んでいたことは見せ、やめられるようにする
                    val chosen = settings.custom == map || settings.locked == map
                    FilterChip(chosen, {
                        store.selectCustom(map.takeUnless { chosen }, false)
                    }, { Text(txt(R.string.cm_normal)) }, enabled = chosen || map.studio == null || settings.mapboxToken != null)
                    FilterChip(settings.movieMap == map, {
                        store.selectCustom(map.takeUnless { settings.movieMap == map }, true)
                    }, { Text(txt(R.string.movie_title)) }, enabled = map.allowMovie)
                    TextButton({ removing = map }) { Text(txt(R.string.cm_delete)) }
                }
                if (map.studio != null && settings.mapboxToken == null) {
                    TextButton(onSetToken) { Text(txt(R.string.available_after_you_set_a_token)) }
                }
            }
            FilledTonalButton({ adding = true }) { Text(txt(R.string.cm_add)) }
        }
    }
    if (adding) AddMap(
        mapboxToken = settings.mapboxToken,
        onAdd = { map ->
            store.addCustom(map)
            // スタイルの URL を貼った人は、その地図を使いたいので、すぐ切り替える
            if (map.studio != null) store.selectCustom(map, false)
        },
        onSetToken = onSetToken,
        close = { adding = false }
    )
    removing?.let { map ->
        AlertDialog(onDismissRequest = { removing = null },
            title = { Text(txt(R.string.cm_remove, map.name)) },
            confirmButton = { TextButton({ store.removeCustom(map); removing = null }) { Text(txt(R.string.cm_delete)) } },
            dismissButton = { TextButton({ removing = null }) { Text(txt(R.string.cancel)) } })
    }
}

@Composable
internal fun AddMap(mapboxToken: String?, onAdd: (CustomMap) -> Unit, onSetToken: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf(if (mapboxToken != null) MapInput.STUDIO else MapInput.STYLE) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var layer by remember { mutableStateOf("") }
    var credit by remember { mutableStateOf("") }
    var movie by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var document by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) document = it }
    val ready = if (input == MapInput.STUDIO) value.isNotBlank() && mapboxToken != null
    else name.isNotBlank() && credit.isNotBlank() && when (input) {
        MapInput.PMTILES -> document != null
        MapInput.VECTOR -> value.isNotBlank() && layer.isNotBlank()
        else -> value.isNotBlank()
    }
    AlertDialog(onDismissRequest = close, title = { Text(txt(R.string.cm_add)) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(txt(R.string.cm_notice), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val names = listOf("Mapbox Studio", "Style JSON", "XYZ", "MVT", "PMTiles")
                MapInput.entries.forEach {
                    FilterChip(input == it, {
                        input = it
                        error = null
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
                    error = null
                }) { Text(txt(R.string.cm_sample)) }
            }
            if (input == MapInput.STUDIO) {
                Text(txt(R.string.studio_help), style = MaterialTheme.typography.bodySmall)
                if (mapboxToken == null) TextButton(onSetToken) { Text(txt(R.string.available_after_you_set_a_token)) }
            }
            OutlinedTextField(name, { name = it.take(48) }, enabled = !busy, singleLine = true,
                label = { Text(txt(if (input == MapInput.STUDIO) R.string.studio_name else R.string.cm_name)) })
            if (input == MapInput.PMTILES) {
                OutlinedButton({ pick.launch(arrayOf("*/*")) }, enabled = !busy) {
                    Text(txt(if (document == null) R.string.cm_pick else R.string.cm_picked))
                }
                Text(txt(R.string.cm_file), style = MaterialTheme.typography.bodySmall)
            } else {
                OutlinedTextField(value, {
                    value = it
                    // 「Style JSON」に Mapbox Studio の URL を貼ったときも、そのまま使えるようにする
                    if (input == MapInput.STYLE && MapboxStudio.parse(it) != null) input = MapInput.STUDIO
                }, enabled = !busy, maxLines = 4, label = {
                    Text(when (input) {
                        MapInput.STUDIO -> "mapbox://styles/…"
                        MapInput.STYLE -> txt(R.string.cm_json)
                        else -> "https://…/{z}/{x}/{y}"
                    })
                })
            }
            if (input == MapInput.VECTOR || input == MapInput.PMTILES) {
                OutlinedTextField(layer, { layer = it }, enabled = !busy, singleLine = true,
                    label = { Text(txt(R.string.cm_layer)) })
            }
            if (input != MapInput.STUDIO) {
                OutlinedTextField(credit, { credit = it.take(80) }, enabled = !busy, singleLine = true,
                    label = { Text(txt(R.string.cm_credit)) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(movie, { movie = it }, enabled = !busy)
                    Text(txt(R.string.cm_license), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (busy) LinearProgressIndicator()
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton(enabled = ready && !busy, onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val map = if (input == MapInput.STUDIO) MapboxStudio.prepare(name, value, mapboxToken)
                    else MapImporter.prepare(context, input, name, credit, movie, value, layer, document)
                    onAdd(map)
                    close()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: MapImportException) {
                    error = e.reason
                } catch (_: Exception) {
                    error = txt(R.string.cm_error)
                } finally {
                    busy = false
                }
            }
        }) { Text(txt(R.string.save)) }
    }, dismissButton = { TextButton(close) { Text(txt(R.string.cancel)) } })
}
