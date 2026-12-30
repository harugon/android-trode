package com.harugon.trode.ui.movie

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlinx.coroutines.delay
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** 再生中に、これだけ先の地図まで読んでおく（秒） */
private const val READ_AHEAD = 4.0

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MovieScreen(onBack: () -> Unit, model: MovieViewModel = hiltViewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val enabled = state.exporting == null
    var confirm by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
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
            Periods(state, model.today, enabled, model::load) { picking = true }
            val frame = state.frame
            if (frame == null) {
                Spacer(Modifier.height(40.dp))
                if (state.loading) CircularProgressIndicator()
                Text(state.message)
                if (!state.loading) TextButton({ model.load(state.first, state.last) }) { Text(txt(R.string.reload)) }
                return@Column
            }
            Player(frame, enabled)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (format in MovieFormat.entries) {
                    FilterChip(state.format == format, { model.setFormat(format) }, { Text(format.ratio) }, enabled = enabled)
                }
            }
            val progress = state.exporting
            if (progress == null) {
                Button(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth()) { Text(txt(R.string.movie_export)) }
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
            for (note in state.notes) {
                Text(note, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
        }
    }
    if (picking) PeriodPicker(state, model.today, { picking = false }, model::load)
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(txt(R.string.movie_confirm)) },
        text = {
            Text((state.notes + txt(R.string.movie_warning, state.format.videoWidth, state.format.videoHeight,
                state.frame?.track?.total?.toInt() ?: 0)).joinToString("\n\n"))
        },
        confirmButton = { TextButton({ confirm = false; model.save() }) { Text(txt(R.string.save)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(txt(R.string.cancel)) } }
    )
}

@Composable
private fun Periods(state: MovieState, today: LocalDate, enabled: Boolean, load: (LocalDate, LocalDate) -> Unit, pick: () -> Unit) {
    val january = today.withDayOfYear(1)
    val presets = listOf(
        txt(R.string.year_number, today.year) to (january to today),
        txt(R.string.year_number, today.year - 1) to (january.minusYears(1) to january.minusDays(1)),
        txt(R.string.this_month) to (today.withDayOfMonth(1) to today),
        txt(R.string.n7_days) to (today.minusDays(6) to today)
    )
    val selected = presets.indexOfFirst { it.second == state.first to state.last }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        presets.forEachIndexed { i, (name, period) ->
            FilterChip(i == selected, { load(period.first, period.second) }, { Text(name) }, enabled = enabled)
        }
        FilterChip(selected < 0, pick, {
            Text(if (selected < 0) "${state.first} – ${state.last}" else txt(R.string.movie_pick_dates))
        }, enabled = enabled)
    }
}

@Composable
private fun Player(frame: MovieFrame, enabled: Boolean) {
    val format = frame.format
    val total = frame.track.total
    var playing by remember(frame) { mutableStateOf(false) }
    // 初めは、描き終えた全体の図を見せておく。再生すると先頭から始まる
    var seconds by remember(frame) { mutableDoubleStateOf(total) }
    var loaded by remember(frame) { mutableIntStateOf(0) }
    LaunchedEffect(frame, enabled) {
        if (!enabled) {
            playing = false
            return@LaunchedEffect
        }
        while (true) {
            val next = frame.nextTile(if (seconds >= total) 0.0 else seconds, READ_AHEAD)
            if (next == null) delay(100) else {
                try {
                    frame.tiles.load(next)
                } catch (_: IOException) {
                    // 粗い地図のまま続ける
                }
                loaded++
            }
        }
    }
    LaunchedEffect(playing) {
        var last = withFrameNanos { it }
        while (playing) {
            val now = withFrameNanos { it }
            // この先すぐに使う地図がそろうまでは、進めずに待つ
            if (frame.nextTile(seconds, 0.0) == null) seconds = (seconds + (now - last).coerceAtMost(100_000_000) / 1e9).coerceAtMost(total)
            last = now
            if (seconds >= total) playing = false
        }
    }
    Canvas(
        Modifier.widthIn(max = if (format == MovieFormat.TALL) 300.dp else 640.dp).fillMaxWidth()
            .aspectRatio(format.width.toFloat() / format.height).clip(RoundedCornerShape(16.dp))
    ) {
        loaded
        val canvas = drawContext.canvas.nativeCanvas
        canvas.save()
        canvas.scale(size.width / format.width, size.height / format.height)
        frame.draw(canvas, seconds)
        canvas.restore()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalButton(enabled = enabled, onClick = {
            if (seconds >= total) seconds = 0.0
            playing = !playing
        }) { Text(if (playing) txt(R.string.pause) else txt(R.string.play)) }
        Slider((seconds / total).toFloat(), { playing = false; seconds = it * total }, Modifier.weight(1f), enabled = enabled)
        Text(txt(R.string.movie_time, seconds.toInt(), total.toInt()))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodPicker(state: MovieState, today: LocalDate, dismiss: () -> Unit, load: (LocalDate, LocalDate) -> Unit) {
    fun millis(date: LocalDate) = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = millis(state.first), initialSelectedEndDateMillis = millis(state.last),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= millis(today)
        }
    )
    DatePickerDialog(
        onDismissRequest = dismiss,
        confirmButton = {
            TextButton(enabled = picker.selectedStartDateMillis != null, onClick = {
                val first = date(picker.selectedStartDateMillis!!)
                load(first, picker.selectedEndDateMillis?.let(::date) ?: first)
                dismiss()
            }) { Text(txt(R.string.ok)) }
        },
        dismissButton = { TextButton(dismiss) { Text(txt(R.string.cancel)) } }
    ) {
        DateRangePicker(state = picker, modifier = Modifier.heightIn(max = 520.dp))
    }
}
