package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.MunicipalityEvent
import com.harugon.trode.timeline.MunicipalityMap
import com.harugon.trode.timeline.MunicipalityRecords
import com.harugon.trode.timeline.MunicipalityRepository
import com.harugon.trode.timeline.MunicipalityVisits
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.VisitedCountries
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 国の塗り分け
 *
 * @property map 国の境界（1つの国を、市区町村の地図の1つと同じように扱う）
 */
data class WorldPaint(val map: MunicipalityMap, val records: MunicipalityRecords = MunicipalityRecords())

/**
 * 市区町村と国の塗り分けの表示
 *
 * @property map 境界（読み込むまで null）
 * @property prefecture 見ている都道府県（全国なら null）
 * @property world 国の塗り分け（日本の外の記録がなければ null で、これまでどおり市区町村だけを出す）
 * @property showWorld 国の塗り分けを見ている
 * @property japan 日本の市区町村の塗り分けに切り替えられる。ほかの国の州や県も塗れるようにするときは、
 *   ここを「詳しい地図のある国」に広げる
 * @property progress 通過した市区町村を調べている途中なら、その進み具合
 * @property failed 境界か経路を読めなかった
 */
data class MunicipalitiesUiState(
    val map: MunicipalityMap? = null,
    val records: MunicipalityRecords = MunicipalityRecords(),
    val prefecture: Int? = null,
    val world: WorldPaint? = null,
    val showWorld: Boolean = false,
    val japan: Boolean = true,
    val progress: String? = null,
    val failed: Boolean = false
)

/**
 * 場所タブの「市区町村」（訪れた市区町村の塗り分け。日本の外の記録があれば、国の塗り分けも）
 *
 * 滞在から分かる分を先に塗り、通過した市区町村は、すべての日の経路を調べ終えてから足す。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MunicipalitiesViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val municipalities: MunicipalityRepository,
    private val heatmaps: HeatmapRepository,
    placeDao: PlaceDao,
    private val visited: VisitedCountries,
    private val clock: AppClock
) : ViewModel() {

    private data class Passes(val found: Found = NOTHING, val progress: String? = null, val failed: Boolean = false)

    /** 通過した市区町村と国 */
    private data class Found(val municipalities: List<MunicipalityEvent> = emptyList(), val countries: List<MunicipalityEvent> = emptyList())

    private val scope = savedStateHandle.getStateFlow(KEY_SCOPE, SCOPE_AUTO)
    private val retry = MutableStateFlow(0)

    /** 前に調べた結果。開いた日から戻って調べ直す間も出しておく（空に戻すと、一覧の位置が失われる） */
    @Volatile private var found: Found? = null

    private val passes: Flow<Passes> = channelFlow {
        val before = found
        val visited = visited.observe().first()
        val checking = if (visited.abroad) CHECKING_COUNTRIES else CHECKING
        fun report(progress: String) { if (before == null) trySend(Passes(progress = progress)) }
        if (before == null) report(checking) else send(Passes(before))
        val days = heatmaps.load(PlacesPeriod.ALL) { done, total -> report(txt(R.string.days, checking, done, total)) }
        fun count(done: Int, total: Int) = report(txt(R.string.days, checking, done, total))
        val result = Found(
            municipalities = if (visited.japan) municipalities.passes(days, ::count) else emptyList(),
            countries = if (visited.abroad) municipalities.countryPasses(days, ::count) else emptyList()
        )
        found = result
        send(Passes(result))
    }.catch { e ->
        if (e is CancellationException) throw e
        android.util.Log.w("MunicipalitiesViewModel", "通過した市区町村を調べられませんでした", e)
        emit(Passes(found ?: NOTHING, failed = true))
    }

    val uiState: StateFlow<MunicipalitiesUiState> = retry.flatMapLatest {
        flow {
            val map = municipalities.map()
            val stays = combine(placeDao.observeVisitsSince(0), placeDao.observePlaces(), visited.observe()) { visits, places, visited ->
                Stays(
                    MunicipalityVisits.stays(visits, places, map, clock.zone()),
                    municipalities.takeIf { visited.abroad }?.world()?.let { world ->
                        world to MunicipalityVisits.stays(visits, places, world, clock.zone(), CountryMap.COAST_M)
                    },
                    visited.japan
                )
            }.distinctUntilChanged()
            // 通過の進み具合が変わるだけなら、まとめ直さない
            var last: Triple<Stays, Found, Painted>? = null
            combine(stays, passes, scope) { stayed, passed, scope ->
                val painted = last?.takeIf { it.first === stayed && it.second === passed.found }?.third ?: Painted(
                    MunicipalityVisits.records(stayed.municipalities + passed.found.municipalities),
                    stayed.countries?.let { (world, events) -> WorldPaint(world, MunicipalityVisits.records(events + passed.found.countries)) }
                )
                last = Triple(stayed, passed.found, painted)
                MunicipalitiesUiState(
                    map = map,
                    records = painted.records,
                    prefecture = when {
                        scope > SCOPE_NATION -> scope
                        scope == SCOPE_NATION -> null
                        else -> MunicipalityVisits.homePrefecture(painted.records)
                    },
                    world = painted.world,
                    showWorld = painted.world != null && (!stayed.japan || scope == SCOPE_AUTO || scope == SCOPE_WORLD),
                    japan = stayed.japan,
                    progress = passed.progress,
                    failed = passed.failed
                )
            }.collect { emit(it) }
        }.catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("MunicipalitiesViewModel", "市区町村を読めませんでした", e)
            emit(MunicipalitiesUiState(failed = true))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MunicipalitiesUiState())

    private data class Stays(val municipalities: List<MunicipalityEvent>, val countries: Pair<MunicipalityMap, List<MunicipalityEvent>>?, val japan: Boolean)
    private data class Painted(val records: MunicipalityRecords, val world: WorldPaint?)

    /** 国の塗り分けを見る */
    fun selectWorld() { savedStateHandle[KEY_SCOPE] = SCOPE_WORLD }

    /** 見る都道府県を選ぶ（null なら全国） */
    fun select(prefecture: Int?) { savedStateHandle[KEY_SCOPE] = prefecture ?: SCOPE_NATION }

    fun retry() { retry.value++ }

    /** その日のタイムラインを開く（もとになった滞在・移動の詳細を出す） */
    fun openEvent(event: MunicipalityEvent, onOpened: (TimelineTarget) -> Unit) {
        val kind = if (event.placeId != null) TimelineItem.Kind.VISIT else TimelineItem.Kind.TRIP
        onOpened(TimelineTarget(event.date, TimelineFocus(kind, event.start, event.end, event.placeId)))
    }

    private companion object {
        val NOTHING = Found()
        const val KEY_SCOPE = "municipality_scope"
        const val SCOPE_AUTO = -1
        const val SCOPE_NATION = 0
        const val SCOPE_WORLD = -2
        val CHECKING: String get() = txt(R.string.checking_the_municipalities_you_passed)
        val CHECKING_COUNTRIES: String get() = txt(R.string.checking_the_areas_you_passed_through)
    }
}
