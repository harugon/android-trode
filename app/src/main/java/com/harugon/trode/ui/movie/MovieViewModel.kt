package com.harugon.trode.ui.movie

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.region.countryName
import com.harugon.trode.timeline.MunicipalityRepository
import com.harugon.trode.timeline.CountryFinder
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
    val options: MovieOptions = MovieOptions(),
    val privacy: String = "",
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
    private val places: PlaceDao,
    private val boundaries: MunicipalityRepository,
    private val countries: CountryFinder,
    private val maps: com.harugon.trode.map.MapSettingsStore,
    clock: AppClock
) : ViewModel() {
    private val zone = clock.zone()
    val today = clock.today(zone)
    val state = MutableStateFlow(MovieState(today.minusDays(6), today, MovieOptions(custom = maps.settings.value.movieMap)))
    private var loading: Job? = null
    private var export: Job? = null

    init { load(state.value.first, today) }

    fun configure(options: MovieOptions) {
        val s = state.value
        if (s.exporting != null || options == s.options) return
        if (s.options.custom != options.custom) maps.selectCustom(options.custom, movie = true)
        val previous = s.options
        if (options.copy(camera = previous.camera, color = previous.color, ending = previous.ending) == previous && !s.loading) {
            state.value = s.copy(options = options, saved = null, message = if (s.track != null) "" else s.message)
        } else load(s.first, s.last, options)
    }

    fun load(first: LocalDate, last: LocalDate, options: MovieOptions = state.value.options) {
        if (first > last || state.value.exporting != null) return
        loading?.cancel()
        var initial = MovieState(first, last, options)
        state.value = initial
        loading = viewModelScope.launch {
            try {
                val hiddenPlaces = if (options.radius == 0) emptyList() else places.getPlaces().filter {
                    it.effectiveCategory == PlaceEntity.CATEGORY_HOME ||
                        (options.hideWork && it.effectiveCategory == PlaceEntity.CATEGORY_WORK)
                }
                val missing = buildList {
                    if (options.radius > 0 && hiddenPlaces.none { it.effectiveCategory == PlaceEntity.CATEGORY_HOME }) add(txt(R.string.home))
                    if (options.radius > 0 && options.hideWork && hiddenPlaces.none { it.effectiveCategory == PlaceEntity.CATEGORY_WORK }) add(txt(R.string.work))
                }
                initial = initial.copy(privacy = when {
                    options.radius == 0 -> txt(R.string.movie_unmasked)
                    missing.isNotEmpty() -> txt(R.string.movie_missing, missing.joinToString(" / "))
                    else -> txt(R.string.movie_hidden, hiddenPlaces.size, options.radius)
                })
                val track = withContext(Dispatchers.Default) {
                    val earliest = timeline.firstRecordedDate(zone) ?: return@withContext null
                    val days = repository.loadRange(maxOf(earliest, first), minOf(last, timeline.today(zone)), zone) { n, total ->
                        ensureActive()
                        this@launch.launch { state.value = initial.copy(message = txt(R.string.movie_progress, n, total)) }
                    }
                    val visible = visiblePaths(days.flatMap { it.paths }, hiddenPlaces, options.radius)
                    ensureActive()
                    val japan = boundaries.map()
                    val labels = mutableMapOf<String, MovieArea>()
                    MovieTrack.build(visible, zone, options.format, options.range) { lat, lon ->
                        val city = japan.at(lat, lon)
                        if (city != null) labels.getOrPut(city.code.toString()) {
                            MovieArea(city.name, japan.prefectureName(city.prefecture))
                        } else countries.at(lat, lon)?.let { code ->
                            labels.getOrPut(code) { countryName(code).let { MovieArea(it, it) } }
                        }
                    }
                }
                if (track == null) {
                    state.value = initial.copy(message = txt(R.string.movie_empty), loading = false)
                    return@launch
                }
                state.value = initial.copy(message = txt(R.string.movie_map))
                val map = if (options.style == MovieMap.ATLAS) withContext(Dispatchers.Default) {
                    movieAtlas(track, boundaries.world(), boundaries.map())
                } else loadMap(context, track, options)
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
                val uri = saveMovie(context.contentResolver, MovieFrame(track, map, s.options), seconds, "Trode_${s.first}_${s.last}") {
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
