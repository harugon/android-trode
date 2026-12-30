package com.harugon.trode.ui

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.photos.CommonsImage
import com.harugon.trode.photos.PlaceImageFetcher
import com.harugon.trode.photos.wantsImage
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.HeatFilter
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.City
import com.harugon.trode.timeline.CityListing
import com.harugon.trode.timeline.MovementLines
import com.harugon.trode.timeline.PlaceCities
import com.harugon.trode.timeline.PlaceDirectory
import com.harugon.trode.timeline.PlaceFilter
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceListing
import com.harugon.trode.timeline.PlaceSort
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.Visited
import com.harugon.trode.timeline.VisitedCountries
import com.harugon.trode.ui.components.MovementOverlay
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class HeatState(
    val period: PlacesPeriod,
    val filter: HeatFilter = HeatFilter.ALL,
    val overlay: MovementOverlay? = null,
    val progress: String? = txt(R.string.calculating),
    val failed: Boolean = false
)

/**
 * 場所タブの表示
 *
 * @property listings 期間に訪れたすべての場所（絞り込む前。地図の範囲と絞り込みの数に使う）。読み込み中は null
 * @property shown 絞り込んで並べた場所（一覧と地図に出す）
 * @property kinds 期間の場所にある種類と、その場所の数（絞り込みの候補）
 * @property cities 期間に訪れた市区町村（訪問の多い順）
 * @property cityImages 市区町村（[com.harugon.trode.timeline.City.key]）ごとの画像（見つかったものだけ）
 */
data class PlacesUiState(
    val period: PlacesPeriod = PlacesPeriod.MONTH,
    val sort: PlaceSort = PlaceSort.RECENT,
    val filter: PlaceFilter = PlaceFilter(),
    val listings: List<PlaceListing>? = null,
    val shown: List<PlaceListing> = emptyList(),
    val unnamedCount: Int = 0,
    val kinds: List<Pair<PlaceKind, Int>> = emptyList(),
    val cities: List<CityListing> = emptyList(),
    val cityImages: Map<String, CommonsImage> = emptyMap()
) {
    val loading: Boolean get() = listings == null

    companion object {
        /** 「都市」に並べる数 */
        const val MAX_CITIES = 20
    }
}

/** 場所タブで見るもの（鉄道は日本だけなので、日本の記録がない人には出さない） */
enum class PlacesMode(@param:StringRes private val labelRes: Int) {
    PLACES(R.string.places),
    LINES(R.string.trips),
    RAILWAYS(R.string.rail),
    MUNICIPALITIES(R.string.municipalities_mode);

    val label: String get() = txt(labelRes)

    /** 切り替えのボタンに出す名前（日本の外の記録があれば、国の塗り分けが先に出る） */
    fun label(visited: Visited): String = if (this == MUNICIPALITIES && visited.abroad) txt(R.string.countries) else label

    companion object {
        fun available(visited: Visited): List<PlacesMode> = entries.filter { it != RAILWAYS || visited.japan }
    }
}

/**
 * 場所タブ（これまでに訪れた場所の地図と一覧）
 *
 * 期間・並べ方・絞り込みは、プロセスを作り直しても保つ。
 */
@HiltViewModel
class PlacesViewModel @Inject constructor(
    private val timelineRepository: TimelineRepository,
    private val heatmaps: HeatmapRepository,
    private val savedStateHandle: SavedStateHandle,
    private val clock: AppClock,
    private val placeImages: PlaceImageFetcher,
    private val cityImages: CityImageFetcher,
    visitedCountries: VisitedCountries
) : ViewModel() {

    private val period = savedStateHandle.getStateFlow(KEY_PERIOD, PlacesPeriod.MONTH.name)
        .map { name -> PlacesPeriod.entries.firstOrNull { it.name == name } ?: PlacesPeriod.MONTH }
    private val retry = MutableStateFlow(0)
    private val heatFilter = savedStateHandle.getStateFlow("heat_filter", HeatFilter.ALL)

    /** 記録のある国（日本だけの機能を出すかを決める） */
    val visited: StateFlow<Visited> =
        visitedCountries.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), visitedCountries.initial())
    val mode = savedStateHandle.getStateFlow(KEY_MODE, PlacesMode.PLACES)

    fun setMode(mode: PlacesMode) { savedStateHandle[KEY_MODE] = mode }
    fun selectHeatFilter(filter: HeatFilter) { savedStateHandle["heat_filter"] = filter }
    fun retryHeat() { retry.value++ }

    // 移動の地図を開いたときだけ読む。手段の変更は日別の経路を使って選び直す。
    @OptIn(ExperimentalCoroutinesApi::class)
    val heat = combine(period, retry) { p, _ -> p }.flatMapLatest { p ->
        channelFlow {
            send(HeatState(p, heatFilter.value))
            val days = heatmaps.load(p) { done, total ->
                trySend(HeatState(p, heatFilter.value, progress = txt(R.string.calculating_days, done, total)))
            }
            heatFilter.mapLatest { filter ->
                val lines = MovementLines.lines(days, filter)
                HeatState(p, filter, lines.takeUnless { it.isEmpty }?.let(::MovementOverlay), progress = null)
            }.collect { send(it) }
        }.catch { emit(HeatState(p, heatFilter.value, progress = null, failed = true)) }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), HeatState(PlacesPeriod.MONTH))

    private val sort = savedStateHandle.getStateFlow(KEY_SORT, PlaceSort.RECENT.name)
        .map { name -> PlaceSort.entries.firstOrNull { it.name == name } ?: PlaceSort.RECENT }
    private val filter = combine(
        savedStateHandle.getStateFlow(KEY_UNNAMED, false),
        savedStateHandle.getStateFlow<String?>(KEY_KIND, null),
        savedStateHandle.getStateFlow<String?>(KEY_CITY, null)
    ) { unnamed, kind, city -> PlaceFilter(unnamed, PlaceKind.entries.firstOrNull { it.name == kind }, city) }

    /** 期間の場所（期間を変えたら読み直す。読み直す間は null にして、前の期間の数を出さない） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val listings = period.flatMapLatest { p ->
        val since = p.days?.let { clock.millis() - it * DAY_MS } ?: 0L
        timelineRepository.observePlaceListings(since).map<List<PlaceListing>, List<PlaceListing>?> { it }
            .onStart { emit(null) }
    }

    // 画面を開いている間だけ、場所と都市の画像を探す（位置は送らない。都市は名前だけ、施設は Wikidata の ID だけ。
    // 見つからなければ30日は探し直さない）。一覧が変わったら探し直す
    private val directory = channelFlow {
        var placeJob: Job? = null
        var cityJob: Job? = null
        var previousCities = emptyList<City>()
        listings.map { it to PlaceCities.cities(it.orEmpty()) }
            .flowOn(Dispatchers.Default)
            .collect { (list, cities) ->
                // ブロッキング通信の終了を待たず、新しい期間の一覧を表示する。
                placeJob?.cancel()
                val wanted = cities.take(PlacesUiState.MAX_CITIES).map { it.city }
                // 施設の画像が保存されて一覧が更新されても、同じ都市を再度問い合わせない。
                if (wanted != previousCities) {
                    cityJob?.cancel()
                    previousCities = wanted
                    if (wanted.isNotEmpty()) cityJob = launch { cityImages.ensureImages(wanted) }
                }
                send(list to cities)
                if (list != null) placeJob = launch {
                    for (listing in list) {
                        ensureActive()
                        val place = listing.place
                        if (place.wantsImage) placeImages.ensureImage(place)
                    }
                }
            }
    }

    val uiState: StateFlow<PlacesUiState> = combine(
        combine(period, sort, filter, ::Triple),
        directory,
        cityImages.images
    ) { (period, sort, filter), (listings, cities), images ->
        val all = listings.orEmpty()
        PlacesUiState(
            period = period,
            sort = sort,
            filter = filter,
            listings = listings,
            shown = PlaceDirectory.sort(PlaceDirectory.filter(all, filter), sort),
            unnamedCount = all.count { it.unnamed },
            kinds = PlaceDirectory.kindsIn(all),
            cities = cities,
            cityImages = images.orEmpty().mapNotNull { (key, e) -> e.image?.let { key to it } }.toMap()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), PlacesUiState())


    fun setPeriod(period: PlacesPeriod) {
        savedStateHandle[KEY_PERIOD] = period.name
    }

    fun setSort(sort: PlaceSort) {
        savedStateHandle[KEY_SORT] = sort.name
    }

    /** 絞り込みを変える（「名前なし」と種類は同時に1つだけ。すべてに戻すときは [PlaceFilter] の既定） */
    fun setFilter(filter: PlaceFilter) {
        savedStateHandle[KEY_UNNAMED] = filter.unnamedOnly
        savedStateHandle[KEY_KIND] = filter.kind?.name
        savedStateHandle[KEY_CITY] = filter.city
    }

    private companion object {
        const val KEY_MODE = "places_mode"
        const val KEY_PERIOD = "places_period"
        const val KEY_SORT = "places_sort"
        const val KEY_UNNAMED = "places_unnamed"
        const val KEY_KIND = "places_kind"
        const val KEY_CITY = "places_city"

        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}
