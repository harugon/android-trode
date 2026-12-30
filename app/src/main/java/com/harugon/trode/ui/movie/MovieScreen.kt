package com.harugon.trode.ui.movie

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import android.app.DatePickerDialog
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MovieScreen(onBack: () -> Unit, model: MovieViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val today = model.today
    val options = state.options
    val format = options.format
    val enabled = state.exporting == null
    var seconds by rememberSaveable { mutableIntStateOf(15) }
    var confirm by remember { mutableStateOf(false) }
    var playing by remember(state.track) { mutableStateOf(false) }
    var fraction by remember(state.track) { mutableFloatStateOf(0f) }
    LaunchedEffect(playing, seconds, state.track) {
        if (!playing) return@LaunchedEffect
        val start = withFrameNanos { it }
        val from = fraction
        while (fraction < 1f) {
            fraction = withFrameNanos { (from + (it - start) / (seconds * 1e9f)).coerceAtMost(1f) }
        }
        playing = false
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(txt(R.string.movie_title)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, txt(R.string.back)) }
        })
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, start) in listOf(txt(R.string.today) to today, txt(R.string.movie_week) to today.minusDays(6),
                    txt(R.string.this_month) to today.withDayOfMonth(1), txt(R.string.this_year) to today.withDayOfYear(1))) {
                    FilterChip(state.first == start && state.last == today,
                        { model.load(start, today) }, { Text(name) }, enabled = enabled)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                fun pick(date: LocalDate, apply: (LocalDate) -> Unit) {
                    DatePickerDialog(context, { _, y, m, d ->
                        apply(minOf(today, LocalDate.of(y, m + 1, d)))
                    }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                }
                OutlinedButton(enabled = enabled, onClick = {
                    pick(state.first) { model.load(it, maxOf(it, state.last)) }
                }) { Text(state.first.toString()) }
                Text(" – ")
                OutlinedButton(enabled = enabled, onClick = {
                    pick(state.last) { model.load(minOf(state.first, it), it) }
                }) { Text(state.last.toString()) }
            }
            val track = state.track
            val map = state.map
            if (track == null || map == null) {
                Spacer(Modifier.height(40.dp))
                if (state.loading) CircularProgressIndicator()
                Text(state.message)
                if (!state.loading) TextButton({ model.load(state.first, state.last) }) { Text(txt(R.string.reload)) }
                if (!state.loading) MovieSettings(options, enabled, model::configure)
                return@Column
            }
            val frame = remember(track, map, options) { MovieFrame(track, map, options) }
            Canvas(Modifier.widthIn(max = if (format == MovieFormat.TALL) 256.dp else 640.dp).fillMaxWidth().aspectRatio(format.width.toFloat() / format.height).clip(RoundedCornerShape(20.dp))) {
                val canvas = drawContext.canvas.nativeCanvas
                canvas.save()
                canvas.scale(size.width / format.width, size.height / format.height)
                frame.draw(canvas, fraction)
                canvas.restore()
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(enabled = enabled, onClick = {
                    if (fraction >= 1f) fraction = 0f
                    playing = !playing
                }) { Text(if (playing) txt(R.string.pause) else txt(R.string.play)) }
                Slider(fraction, { playing = false; fraction = it }, Modifier.weight(1f), enabled = enabled)
                Text(txt(R.string.movie_time, (fraction * seconds).toInt(), seconds))
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(txt(R.string.movie_duration))
                for (n in listOf(5, 15, 30, 60, 90, 120)) {
                    FilterChip(seconds == n, { seconds = n }, { Text(txt(R.string.movie_seconds, n)) }, enabled = enabled)
                }
            }
            Text(state.privacy, style = MaterialTheme.typography.bodyMedium)
            MovieSettings(options, enabled) {
                playing = false
                model.configure(it)
            }
            val progress = state.exporting
            if (progress == null) {
                Button(onClick = { playing = false; confirm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(txt(R.string.movie_export))
                }
            } else {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                TextButton(model::cancel) { Text(txt(R.string.movie_stop, (100 * progress).toInt())) }
            }
            if (state.message.isNotEmpty()) Text(state.message)
            state.saved?.let { uri ->
                TextButton({
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, txt(R.string.movie_share)))
                }) { Text(txt(R.string.movie_share_saved)) }
            }
            Text(options.custom?.let { txt(R.string.cm_active, it.name, it.credit) } ?: txt(if (options.style == MovieMap.ATLAS) R.string.movie_atlas_info else R.string.movie_info), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(20.dp))
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(txt(R.string.movie_confirm)) },
        text = { Text(state.privacy + "\n\n" + txt(R.string.movie_warning, format.videoWidth, format.videoHeight, seconds)) },
        confirmButton = { TextButton({ confirm = false; model.save(seconds) }) { Text(txt(R.string.save)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(txt(R.string.cancel)) } }
    )
}

@Composable
private fun MovieSettings(o: MovieOptions, enabled: Boolean, change: (MovieOptions) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(txt(R.string.movie_settings), style = MaterialTheme.typography.titleMedium)
            Choices(R.string.movie_format, MovieFormat.entries.map { it.ratio }, o.format.ordinal, enabled) {
                change(o.copy(format = MovieFormat.entries[it]))
            }
            val custom = com.harugon.trode.ui.components.LocalMapSettings.current.customMaps.filter { it.allowMovie }
            val styles = listOf(txt(R.string.dark), txt(R.string.light), txt(R.string.movie_color), txt(R.string.movie_atlas))
            val selected = o.custom?.let { styles.size + custom.indexOf(it) } ?: o.style.ordinal
            Choices(R.string.movie_theme, styles + custom.map { it.name }, selected, enabled) {
                if (it < styles.size) change(o.copy(style = MovieMap.entries[it], custom = null))
                else change(o.copy(style = MovieMap.DARK, custom = custom[it - styles.size]))
            }
            Choices(R.string.movie_range, listOf(txt(R.string.movie_range_prefecture), txt(R.string.movie_range_country), txt(R.string.movie_range_route)), o.range.ordinal, enabled) {
                change(o.copy(range = MovieRange.entries[it]))
            }
            if (o.range == MovieRange.ROUTE) Text(txt(R.string.movie_range_warning), style = MaterialTheme.typography.bodySmall)
            Choices(R.string.movie_camera, listOf(txt(R.string.movie_auto), txt(R.string.movie_follow), txt(R.string.movie_overview)), o.camera.ordinal, enabled) {
                change(o.copy(camera = CameraMode.entries[it]))
            }
            Choices(R.string.movie_trail, listOf(txt(R.string.travel_mode), txt(R.string.month), txt(R.string.movie_pink)), o.color.ordinal, enabled) {
                change(o.copy(color = TrailColor.entries[it]))
            }
            val radii = listOf(0, 500, 1000, 2000)
            Choices(R.string.movie_mask, listOf(txt(R.string.movie_off), "500 m", "1 km", "2 km"), radii.indexOf(o.radius), enabled) {
                change(o.copy(radius = radii[it]))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(txt(R.string.movie_work), Modifier.weight(1f))
                Switch(o.hideWork && o.radius > 0, { change(o.copy(hideWork = it)) }, enabled = enabled && o.radius > 0)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(txt(R.string.movie_ending), Modifier.weight(1f))
                Switch(o.ending, { change(o.copy(ending = it)) }, enabled = enabled)
            }
        }
    }
}

@Composable
private fun Choices(title: Int, labels: List<String>, selected: Int, enabled: Boolean, pick: (Int) -> Unit) {
    Text(txt(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            FilterChip(selected == i, { pick(i) }, { Text(label) }, enabled = enabled)
        }
    }
}
