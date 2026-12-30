package com.harugon.trode.ui.movie

import android.app.DatePickerDialog
import android.content.Intent
import androidx.compose.foundation.Canvas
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
        TopAppBar(title = { Text("旅のムービー") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "戻る") }
        })
    }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((name, start) in listOf("今日" to today, "7日間" to today.minusDays(6),
                    "今月" to today.withDayOfMonth(1), "今年" to today.withDayOfYear(1))) {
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
                Text(" 〜 ")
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
                if (!state.loading) TextButton({ model.load(state.first, state.last) }) { Text("再読み込み") }
                return@Column
            }
            val frame = remember(track, map) { MovieFrame(track, map, model.style) }
            Canvas(Modifier.widthIn(max = 520.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(20.dp))) {
                val canvas = drawContext.canvas.nativeCanvas
                canvas.save()
                canvas.scale(size.width / SIZE, size.height / SIZE)
                frame.draw(canvas, fraction)
                canvas.restore()
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(enabled = enabled, onClick = {
                    if (fraction >= 1f) fraction = 0f
                    playing = !playing
                }) { Text(if (playing) "停止" else "再生") }
                Slider(fraction, { playing = false; fraction = it }, Modifier.weight(1f), enabled = enabled)
                Text("${(fraction * seconds).toInt()} / ${seconds}秒")
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("長さ")
                for (n in listOf(5, 15, 30, 60)) {
                    FilterChip(seconds == n, { seconds = n }, { Text("${n}秒") }, enabled = enabled)
                }
            }
            val progress = state.exporting
            if (progress == null) {
                Button(onClick = { playing = false; confirm = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("MP4に書き出す")
                }
            } else {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                TextButton(model::cancel) { Text("書き出しを中止（${(100 * progress).toInt()}%）") }
            }
            if (state.message.isNotEmpty()) Text(state.message)
            state.saved?.let { uri ->
                TextButton({
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(send, "動画を共有"))
                }) { Text("保存した動画を共有") }
            }
            Text("実測経路のみ表示します。地図は「${model.style.label}」を使用します。", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(20.dp))
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("動画を保存しますか？") },
        text = { Text("自宅や職場を含む経路と日付がそのまま映ります。共有前に内容をご確認ください。\n\n720 × 720 ・ ${seconds}秒 ・ 音声なし") },
        confirmButton = { TextButton({ confirm = false; model.save(seconds) }) { Text("保存") } },
        dismissButton = { TextButton({ confirm = false }) { Text("キャンセル") } }
    )
}
