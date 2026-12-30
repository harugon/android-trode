package com.harugon.trode.ui.movie

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import android.content.Context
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
    val message: String = txt(R.string.movie_loading),
    val loading: Boolean = true,
    val track: MovieTrack? = null, val map: Bitmap? = null,
    val exporting: Float? = null, val saved: Uri? = null
)

@HiltViewModel
internal class MovieViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: HeatmapRepository,
    private val timeline: TimelineRepository,
    clock: AppClock
) : ViewModel() {
    private val zone = clock.zone()
    val today = clock.today(zone)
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
                        this@launch.launch { state.value = initial.copy(message = txt(R.string.movie_progress, n, total)) }
                    }
                    MovieTrack.build(days.flatMap { it.paths }, zone)
                }
                if (track == null) {
                    state.value = initial.copy(message = txt(R.string.movie_empty), loading = false)
                    return@launch
                }
                state.value = initial.copy(message = txt(R.string.movie_map))
                val map = loadMap(context, track)
                state.value = initial.copy(track = track, map = map, loading = false, message = "")
            } catch (e: Exception) {
                ensureActive()
                state.value = initial.copy(loading = false, message = txt(R.string.movie_failed))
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
                val uri = saveMovie(context.contentResolver, MovieFrame(track, map), seconds, "Trode_${s.first}_${s.last}") {
                    state.value = s.copy(exporting = it)
                }
                state.value = s.copy(saved = uri, message = txt(R.string.movie_saved))
            } catch (e: CancellationException) {
                state.value = s.copy(message = txt(R.string.movie_canceled))
                throw e
            } catch (e: Exception) {
                state.value = s.copy(message = txt(R.string.movie_error))
            }
        }
    }

    fun cancel() { export?.cancel() }
}
