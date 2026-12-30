package com.harugon.trode.ui.movie

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapSettingsStore
import com.harugon.trode.map.MapStyle
import com.harugon.trode.region.countryName
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.MunicipalityRepository
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * @property notes 確かめてほしいこと（隠した場所、地図を読み込めなかったこと）
 * @property message 読み込みや書き出しの様子
 */
internal data class MovieState(
    val first: LocalDate, val last: LocalDate,
    val format: MovieFormat = MovieFormat.SQUARE,
    val notes: List<String> = emptyList(),
    val message: String = txt(R.string.movie_loading),
    val loading: Boolean = true,
    val frame: MovieFrame? = null,
    val exporting: Float? = null, val saved: Uri? = null
)

/** 初めに開く期間。今年のまとめにする（1月のうちは、終わったばかりの去年） */
internal fun defaultPeriod(today: LocalDate): Pair<LocalDate, LocalDate> =
    if (today.monthValue == 1) today.minusYears(1).withDayOfYear(1) to today.withDayOfYear(1).minusDays(1)
    else today.withDayOfYear(1) to today

@HiltViewModel
internal class MovieViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: HeatmapRepository,
    private val timeline: TimelineRepository,
    private val places: PlaceDao,
    private val boundaries: MunicipalityRepository,
    private val countries: CountryFinder,
    private val maps: MapSettingsStore,
    clock: AppClock
) : ViewModel() {
    private val zone: ZoneId = clock.zone()
    val today: LocalDate = clock.today(zone)
    val state = MutableStateFlow(defaultPeriod(today).let { (first, last) -> MovieState(first, last) })
    private var loading: Job? = null
    private var export: Job? = null

    /** 期間の経路から作ったもの（画面比だけを変えるときは、読み直さない） */
    private class Trip(val track: MovieTrack, val visits: MovieVisits)

    private var trip: Trip? = null
    private var tiles: MovieTiles? = null

    init { load(state.value.first, state.value.last) }

    fun load(first: LocalDate, last: LocalDate) {
        if (first > last || state.value.exporting != null) return
        trip = null
        prepare(MovieState(first, last, state.value.format))
    }

    fun setFormat(format: MovieFormat) {
        val s = state.value
        if (s.exporting != null || s.format == format) return
        prepare(MovieState(s.first, s.last, format, s.notes))
    }

    private fun prepare(initial: MovieState) {
        loading?.cancel()
        state.value = initial
        loading = viewModelScope.launch {
            try {
                val hidden = places.getPlaces().filter {
                    it.effectiveCategory == PlaceEntity.CATEGORY_HOME || it.effectiveCategory == PlaceEntity.CATEGORY_WORK
                }
                val masked = txt(
                    if (hidden.any { it.effectiveCategory == PlaceEntity.CATEGORY_HOME }) R.string.movie_hidden else R.string.movie_no_home,
                    HIDDEN_RADIUS
                )
                val trip = trip ?: withContext(Dispatchers.Default) { read(initial, hidden) }.also { trip = it }
                if (trip == null) {
                    state.value = initial.copy(message = txt(R.string.movie_empty), loading = false)
                    return@launch
                }
                state.value = initial.copy(message = txt(R.string.movie_map))
                val custom = maps.settings.value.movieMap
                val names = maps.settings.value.language.nameFields(MapStyle.OPENFREEMAP_LIBERTY, textLocale())
                suspend fun open(source: TileSource, dark: Boolean, credit: String): MovieFrame {
                    tiles?.close()
                    val own = MovieTiles(source).also { tiles = it }
                    val frame = withContext(Dispatchers.Default) {
                        MovieFrame(trip.track, initial.format, own, trip.visits, dark, "$credit · $BORDER_CREDIT")
                    }
                    // 描き終えた全体の図を先に見せるので、その分だけは待つ
                    frame.prepare(trip.track.total)
                    return frame
                }
                var notes = listOf(masked)
                val frame = try {
                    open(OnlineTiles(context, custom, names), custom?.dark ?: true, custom?.credit ?: OPENFREEMAP_CREDIT)
                } catch (_: IOException) {
                    notes = notes + txt(R.string.movie_offline)
                    open(AtlasTiles(boundaries.world(), boundaries.map()), true, "Natural Earth")
                }
                state.value = initial.copy(frame = frame, notes = notes, loading = false, message = "")
            } catch (e: Exception) {
                ensureActive()
                state.value = initial.copy(loading = false, message = txt(R.string.movie_failed))
            }
        }
    }

    private suspend fun read(s: MovieState, hidden: List<PlaceEntity>): Trip? {
        val first = maxOf(timeline.firstRecordedDate(zone) ?: return null, s.first)
        val last = minOf(s.last, timeline.today(zone))
        if (first > last) return null
        val days = repository.loadRange(first, last, zone) { done, total ->
            state.update { if (it.loading) it.copy(message = txt(R.string.movie_progress, done, total)) else it }
        }
        val japan = boundaries.map()
        val cities = HashMap<Int, MovieArea>()
        val nations = HashMap<String, MovieArea>()
        fun area(latitude: Double, longitude: Double): MovieArea? {
            val city = japan.at(latitude, longitude)
            if (city != null) return cities.getOrPut(city.code) { MovieArea(city.name, japan.prefectureName(city.prefecture)) }
            val country = countries.at(latitude, longitude)?.takeIf { it != com.harugon.trode.timeline.CountryMap.JAPAN } ?: return null
            return nations.getOrPut(country) { countryName(country).let { MovieArea(it, it) } }
        }
        val track = MovieTrack.build(visiblePaths(days.flatMap { it.paths }, hidden, HIDDEN_RADIUS), zone, first, last, ::area) ?: return null

        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val all = places.getPlaces()
        val regions = all.associate { it.placeId to area(it.latitude, it.longitude)?.region }
        val names = nations.values.mapTo(mutableSetOf()) { it.region }
        val stays = places.getVisitsSince(start).filter { it.startTime < end }.mapNotNull { visit ->
            val region = regions[visit.placeId] ?: return@mapNotNull null
            MovieStay(region, maxOf(start, visit.startTime), minOf(end, visit.endTime), region in names)
        }
        val home = all.firstOrNull { it.effectiveCategory == PlaceEntity.CATEGORY_HOME }?.let { regions[it.placeId] }
        return Trip(track, MovieVisits.count(stays, home))
    }

    fun save() {
        val s = state.value.copy(saved = null, message = "")
        val frame = s.frame ?: return
        if (export?.isActive == true) return
        export = viewModelScope.launch {
            state.value = s.copy(exporting = 0f)
            try {
                val uri = saveMovie(context.contentResolver, frame, "Trode_${s.first}_${s.last}") {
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

    override fun onCleared() { tiles?.close() }

    private companion object {
        const val OPENFREEMAP_CREDIT = "OpenFreeMap © OpenMapTiles © OpenStreetMap contributors"
        const val BORDER_CREDIT = "MLIT Japan N03 (modified, CC BY 4.0)"
    }
}
