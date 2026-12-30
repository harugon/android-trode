package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.TripRouteDao
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.HereArea
import com.harugon.trode.timeline.HereDay
import com.harugon.trode.timeline.MovementLines
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.PassNames
import com.harugon.trode.timeline.CarLinks
import com.harugon.trode.timeline.SectionEstimate
import com.harugon.trode.timeline.SectionKindRepository
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.VisitsHere
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** 円の半径の選択肢 */
enum class HereRadius(val label: String, val meters: Double) {
    NEAR("100m", 100.0),
    MIDDLE("500m", 500.0),
    WIDE("2km", 2000.0)
}

/**
 * 「ここにいつ来た」の1行
 *
 * @property passNames 通過した移動の手段（滞在した日は空）
 */
data class HereRow(val day: HereDay, val passNames: List<PassName> = emptyList())

/**
 * 「ここにいつ来た」の表示
 *
 * @property rows 来た日（新しい順）。滞在を読み込むまでは null
 * @property label 円のあたりを表す名前（例: 鎌倉駅のまわり。分からなければ null）
 * @property progress 通過した日を調べている途中なら、その進み具合
 * @property failed 通過した日を調べられなかった
 */
data class HereUiState(
    val area: HereArea,
    val radius: HereRadius = HereRadius.MIDDLE,
    val staysOnly: Boolean = false,
    val rows: List<HereRow>? = null,
    val label: String? = null,
    val progress: String? = null,
    val failed: Boolean = false
) {
    val passCount: Int get() = rows.orEmpty().count { !it.day.isStay }
}

/**
 * ここにいつ来た？（地図を長押しした円の中に来た日を、新しい順に並べる）
 *
 * 滞在した日はすぐに分かるので先に出し、通り過ぎただけの日は、すべての日の経路を調べ終えてから足す
 * （経路は移動の線の地図と同じもので、端末には残さずメモリだけに持つ）。
 */
@HiltViewModel
class HereViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val timelineRepository: TimelineRepository,
    private val heatmaps: HeatmapRepository,
    private val placeDao: PlaceDao,
    private val tripRouteDao: TripRouteDao,
    private val correctionDao: VehicleKindCorrectionDao,
    private val importedSegmentDao: ImportedSegmentDao,
    private val sectionKinds: SectionKindRepository,
    private val clock: AppClock
) : ViewModel() {

    /** 調べ終えた移動の経路と、その手段の名前 */
    private class Paths(val days: List<MovementLines.Day>, val names: PassNames)

    private sealed interface Loading {
        data class Running(val progress: String) : Loading
        class Ready(val paths: Paths) : Loading
        data object Failed : Loading
    }

    private val latitude = savedStateHandle.getStateFlow(ARG_LATITUDE, "0")
    private val longitude = savedStateHandle.getStateFlow(ARG_LONGITUDE, "0")
    private val radius = savedStateHandle.getStateFlow(KEY_RADIUS, HereRadius.MIDDLE)
    private val staysOnly = savedStateHandle.getStateFlow(KEY_STAYS_ONLY, false)
    private val paths = MutableStateFlow<Loading>(Loading.Running(txt(R.string.checking_the_days_you_passed)))

    private val query = combine(latitude, longitude, radius, staysOnly) { lat, lon, r, only ->
        HereUiState(HereArea(lat.toDoubleOrNull() ?: 0.0, lon.toDoubleOrNull() ?: 0.0, r.meters), r, only)
    }

    val uiState: StateFlow<HereUiState> = combine(
        query, placeDao.observeVisitsSince(0), placeDao.observePlaces(), paths
    ) { query, visits, places, loading ->
        val zone = clock.zone()
        val stays = VisitsHere.stays(visits, places, query.area, zone)
        val ready = (loading as? Loading.Ready)?.paths?.takeUnless { query.staysOnly }
        val days = if (ready == null) stays else VisitsHere.merge(stays, VisitsHere.passes(ready.days, query.area), zone)
        query.copy(
            rows = days.map { day -> HereRow(day, day.passes.map { ready?.names?.of(it) ?: PassName(it.mode.label, it.mode) }) },
            label = VisitsHere.label(places, query.area),
            progress = (loading as? Loading.Running)?.progress?.takeUnless { query.staysOnly },
            failed = loading is Loading.Failed && !query.staysOnly
        )
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5000),
        HereUiState(HereArea(latitude.value.toDoubleOrNull() ?: 0.0, longitude.value.toDoubleOrNull() ?: 0.0, radius.value.meters), radius.value, staysOnly.value)
    )

    init { loadPaths() }

    private var loadingPaths: Job? = null

    /**
     * すべての日の移動の経路を読む（移動の線の地図で読んだ日は、メモリに残っていればすぐ終わる）
     *
     * 前に読んだ経路があれば、読み直す間も出したままにする（一覧の位置を保つ）。
     */
    fun loadPaths() {
        val before = paths.value as? Loading.Ready
        if (before == null) paths.value = Loading.Running(txt(R.string.checking_the_days_you_passed))
        loadingPaths?.cancel()
        loadingPaths = viewModelScope.launch {
            paths.value = try {
                withContext(Dispatchers.Default) {
                    val days = heatmaps.load(PlacesPeriod.ALL) { done, total ->
                        if (before == null) paths.value = Loading.Running(txt(R.string.checking_the_days_you_passed_days, done, total))
                    }
                    val names = PassNames(
                        tripRouteDao.getAllNames(),
                        correctionDao.getOverlapping(0, Long.MAX_VALUE),
                        importedSegmentDao.getAllTrips(),
                        sectionEstimates(),
                        CarLinks(correctionDao.getCarLinks(0, Long.MAX_VALUE))
                    )
                    Loading.Ready(Paths(days, names))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("HereViewModel", "移動の経路を読めませんでした", e)
                Loading.Failed
            }
        }
    }

    /** すべての日の移動の、同じ区間の移動からの推定（根拠がなければ、日ごとのタイムラインを読まない） */
    private suspend fun sectionEstimates(): Map<Long, SectionEstimate> {
        val sections = sectionKinds.load()
        val first = timelineRepository.firstRecordedDate(clock.zone())
        if (sections.isEmpty || first == null) return emptyMap()
        val days = timelineRepository.daysForStats(first, timelineRepository.today(clock.zone()))
        return buildMap { days.forEach { (_, entries) -> putAll(sections.estimates(entries)) } }
    }

    /** 円の中心を移す（この画面の地図の長押し） */
    fun moveTo(latitude: Double, longitude: Double) {
        savedStateHandle[ARG_LATITUDE] = latitude.toString()
        savedStateHandle[ARG_LONGITUDE] = longitude.toString()
    }

    fun setRadius(radius: HereRadius) { savedStateHandle[KEY_RADIUS] = radius }

    fun setStaysOnly(only: Boolean) { savedStateHandle[KEY_STAYS_ONLY] = only }

    private var opening = false

    /** 日を開いて見ている間か */
    private var away = false

    /** 開いた日から戻った（そこで直したことを、一覧の位置を保ったまま反映する） */
    fun returned() {
        if (!away) return
        away = false
        loadPaths()
    }

    /** その日のタイムラインを開く（長くいた滞在か、通過した移動の詳細を出す） */
    fun openDay(day: HereDay, onOpened: (TimelineTarget) -> Unit) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            try {
                val stay = day.stays.firstOrNull()
                val pass = day.passes.firstOrNull()
                val focus = when {
                    stay != null -> TimelineFocus(TimelineItem.Kind.VISIT, stay.start, stay.end, stay.place.placeId)
                    pass != null -> TimelineFocus(TimelineItem.Kind.TRIP, pass.start, pass.end)
                    else -> null
                }
                val date = focus?.let { timelineRepository.dateContaining(it.start, clock.zone()) } ?: day.date
                away = true
                onOpened(TimelineTarget(date, focus))
            } finally {
                opening = false
            }
        }
    }

    companion object {
        const val ARG_LATITUDE = "latitude"
        const val ARG_LONGITUDE = "longitude"
        private const val KEY_RADIUS = "here_radius"
        private const val KEY_STAYS_ONLY = "here_stays_only"
    }
}
