package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.MunicipalityEvent
import com.harugon.trode.timeline.MunicipalityMap
import com.harugon.trode.timeline.MunicipalityRecords
import com.harugon.trode.timeline.MunicipalityRepository
import com.harugon.trode.timeline.MunicipalityVisits
import com.harugon.trode.timeline.PlacesPeriod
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 市区町村の塗り分けの表示
 *
 * @property map 境界（読み込むまで null）
 * @property prefecture 見ている都道府県（全国なら null）
 * @property progress 通過した市区町村を調べている途中なら、その進み具合
 * @property failed 境界か経路を読めなかった
 */
data class MunicipalitiesUiState(
    val map: MunicipalityMap? = null,
    val records: MunicipalityRecords = MunicipalityRecords(),
    val prefecture: Int? = null,
    val progress: String? = null,
    val failed: Boolean = false
)

/**
 * 場所タブの「市区町村」（訪れた市区町村の塗り分け）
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
    private val clock: AppClock
) : ViewModel() {

    private data class Passes(val events: List<MunicipalityEvent> = emptyList(), val progress: String? = null, val failed: Boolean = false)

    private val scope = savedStateHandle.getStateFlow(KEY_SCOPE, SCOPE_AUTO)
    private val retry = MutableStateFlow(0)

    /** 前に調べた結果。開いた日から戻って調べ直す間も出しておく（空に戻すと、一覧の位置が失われる） */
    @Volatile private var found: List<MunicipalityEvent>? = null

    private val passes: Flow<Passes> = channelFlow {
        val before = found
        fun report(progress: String) { if (before == null) trySend(Passes(progress = progress)) }
        if (before == null) report(CHECKING) else send(Passes(before))
        val days = heatmaps.load(PlacesPeriod.ALL) { done, total -> report("$CHECKING　${done}日 / ${total}日") }
        send(Passes(municipalities.passes(days) { done, total -> report("$CHECKING　${done}日 / ${total}日") }.also { found = it }))
    }.catch { e ->
        if (e is CancellationException) throw e
        android.util.Log.w("MunicipalitiesViewModel", "通過した市区町村を調べられませんでした", e)
        emit(Passes(found.orEmpty(), failed = true))
    }

    val uiState: StateFlow<MunicipalitiesUiState> = retry.flatMapLatest {
        flow {
            val map = municipalities.map()
            val stays = combine(placeDao.observeVisitsSince(0), placeDao.observePlaces()) { visits, places ->
                MunicipalityVisits.stays(visits, places, map, clock.zone())
            }.distinctUntilChanged()
            // 通過の進み具合が変わるだけなら、まとめ直さない
            var last: Triple<List<MunicipalityEvent>, List<MunicipalityEvent>, MunicipalityRecords>? = null
            combine(stays, passes, scope) { stayed, passed, scope ->
                val records = last?.takeIf { it.first === stayed && it.second === passed.events }?.third
                    ?: MunicipalityVisits.records(stayed + passed.events)
                last = Triple(stayed, passed.events, records)
                MunicipalitiesUiState(
                    map = map,
                    records = records,
                    prefecture = when (scope) {
                        SCOPE_AUTO -> MunicipalityVisits.homePrefecture(records)
                        SCOPE_NATION -> null
                        else -> scope
                    },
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

    /** 見る都道府県を選ぶ（null なら全国） */
    fun select(prefecture: Int?) { savedStateHandle[KEY_SCOPE] = prefecture ?: SCOPE_NATION }

    fun retry() { retry.value++ }

    /** その日のタイムラインを開く（もとになった滞在・移動の詳細を出す） */
    fun openEvent(event: MunicipalityEvent, onOpened: (TimelineTarget) -> Unit) {
        val kind = if (event.placeId != null) TimelineItem.Kind.VISIT else TimelineItem.Kind.TRIP
        onOpened(TimelineTarget(event.date, TimelineFocus(kind, event.start, event.end, event.placeId)))
    }

    private companion object {
        const val KEY_SCOPE = "municipality_scope"
        const val SCOPE_AUTO = -1
        const val SCOPE_NATION = 0
        const val CHECKING = "通過した市区町村を調べています"
    }
}
