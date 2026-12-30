package com.harugon.trode.ui.movie

import android.content.Context
import com.harugon.trode.map.MapSettingsStore
import com.harugon.trode.map.MapStyle
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import javax.inject.Inject

internal data class MovieState(
    val first: LocalDate, val last: LocalDate,
    val message: String = "経路を読み込み中…",
    val loading: Boolean = true,
    val track: MovieTrack? = null, val map: Bitmap? = null,
    val exporting: Float? = null, val saved: Uri? = null
)

@HiltViewModel
internal class MovieViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: HeatmapRepository,
    private val timeline: TimelineRepository,
    settings: MapSettingsStore,
    clock: AppClock
) : ViewModel() {
    private val zone = clock.zone()
    val today = clock.today(zone)
    val style = if (settings.settings.value.effective == MapStyle.OPENFREEMAP_LIBERTY)
        MapStyle.OPENFREEMAP_LIBERTY else MapStyle.GSI_PALE
    val state = MutableStateFlow(MovieState(today.minusDays(6), today))
    private var loading: Job? = null
    private var export: Job? = null

    init { load(state.value.first, today) }

    fun load(first: LocalDate, last: LocalDate) {
        if (first > last || state.value.exporting != null) return
        loading?.cancel()
        val initial = MovieState(first, last)
        state.value = initial
        loading = viewModelScope.launch {
            try {
                val track = withContext(Dispatchers.Default) {
                    val earliest = timeline.firstRecordedDate(zone) ?: return@withContext null
                    val days = repository.loadRange(maxOf(earliest, first), minOf(last, timeline.today(zone)), zone) { n, total ->
                        ensureActive()
                        this@launch.launch { state.value = initial.copy(message = "経路を読み込み中… $n / $total 日") }
                    }
                    MovieTrack.build(days.flatMap { it.paths }, zone)
                }
                if (track == null) {
                    state.value = initial.copy(message = "この期間には描ける移動経路がありません", loading = false)
                    return@launch
                }
                state.value = initial.copy(message = "地図を準備中…")
                val map = loadMap(context, track, style)
                state.value = initial.copy(track = track, map = map, loading = false, message = "")
            } catch (e: Exception) {
                ensureActive()
                state.value = initial.copy(loading = false, message = "経路または地図を読み込めません。通信状態を確認してください")
            }
        }
    }

    fun save(seconds: Int) {
        val s = state.value.copy(saved = null, message = "")
        val track = s.track ?: return
        val map = s.map ?: return
        if (export?.isActive == true) return
        export = viewModelScope.launch {
            state.value = s.copy(exporting = 0f)
            try {
                val uri = saveMovie(context.contentResolver, MovieFrame(track, map, style), seconds, "Trode_${s.first}_${s.last}") {
                    state.value = s.copy(exporting = it)
                }
                state.value = s.copy(saved = uri, message = "Movies/Trode に保存しました")
            } catch (e: CancellationException) {
                state.value = s.copy(message = "書き出しを中止しました")
                throw e
            } catch (e: Exception) {
                state.value = s.copy(message = "書き出せませんでした。空き容量をご確認ください")
            }
        }
    }

    fun cancel() { export?.cancel() }
}
