package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.HeatmapRepository
import com.harugon.trode.timeline.PlacesPeriod
import com.harugon.trode.timeline.RailLineRecord
import com.harugon.trode.timeline.RailNetwork
import com.harugon.trode.timeline.RailOption
import com.harugon.trode.timeline.RailQuestion
import com.harugon.trode.timeline.RailRecords
import com.harugon.trode.timeline.RailRejection
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.RailRide
import com.harugon.trode.timeline.RailRides
import com.harugon.trode.timeline.RailSection
import com.harugon.trode.timeline.RailTripMatch
import com.harugon.trode.timeline.RailVerdict
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.ui.components.RailOverlay
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 選んだ路線の詳細
 *
 * @property ridden 乗った区間（長い順）
 * @property rest まだ乗っていない区間（長い順）
 */
data class RailLineDetail(val record: RailLineRecord, val ridden: List<RailSection>, val rest: List<RailSection>)

/**
 * 鉄道の乗りつぶしの表示
 *
 * @property network 線路（読み込むまで null）
 * @property overlay 地図に描く線
 * @property detail 路線を選んでいるとき、その詳細
 * @property progress 乗った移動を調べている途中なら、その進み具合
 * @property failed 線路か経路を読めなかった
 */
data class RailwaysUiState(
    val network: RailNetwork? = null,
    val records: RailRecords = RailRecords(),
    val overlay: RailOverlay? = null,
    val detail: RailLineDetail? = null,
    val progress: String? = null,
    val failed: Boolean = false
)

/** 決めたことの知らせ（[undoIds] の決定を消すと元に戻る） */
data class RailMessage(val text: String, val undoIds: List<Long>)

/**
 * 場所タブの「鉄道」（乗った路線の塗り分け）
 *
 * すべての日の移動を、同梱した線路と端末の中で照らし合わせる。はっきりしない移動だけをユーザーに確かめる。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RailwaysViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val timeline: TimelineRepository,
    private val rails: RailRepository,
    private val heatmaps: HeatmapRepository
) : ViewModel() {

    private data class Matches(val found: List<RailTripMatch> = emptyList(), val progress: String? = null, val failed: Boolean = false)

    private val selected = savedStateHandle.getStateFlow(KEY_LINE, NO_LINE)
    private val retry = MutableStateFlow(0)

    private val _messages = MutableSharedFlow<RailMessage>(extraBufferCapacity = 1)
    val messages: SharedFlow<RailMessage> = _messages.asSharedFlow()

    /** 前に調べた結果。開いた日から戻って調べ直す間も出しておく（空に戻すと、一覧の位置と選んだ路線の詳細が失われる） */
    @Volatile private var found: List<RailTripMatch>? = null

    private val matches: Flow<Matches> = channelFlow {
        val before = found
        fun report(progress: String) { if (before == null) trySend(Matches(progress = progress)) }
        if (before == null) report(CHECKING) else send(Matches(before))
        val days = heatmaps.load(PlacesPeriod.ALL) { done, total -> report(txt(R.string.days, CHECKING, done, total)) }
        send(Matches(rails.match(days) { done, total -> report(txt(R.string.days, CHECKING, done, total)) }.also { found = it }))
    }.catch { e ->
        if (e is CancellationException) throw e
        android.util.Log.w("RailwaysViewModel", "乗った鉄道を調べられませんでした", e)
        emit(Matches(found.orEmpty(), failed = true))
    }

    val uiState: StateFlow<RailwaysUiState> = retry.flatMapLatest {
        flow {
            val network = rails.network()
            // 進み具合や選んだ路線が変わるだけなら、まとめ直さない
            var last: Triple<List<RailTripMatch>, List<RailDecisionEntity>, RailRecords>? = null
            var shown: Triple<RailRecords, Int, RailwaysUiState>? = null
            combine(matches, rails.observeDecisions(), selected) { matches, decisions, line ->
                val records = last?.takeIf { it.first === matches.found && it.second === decisions }?.third
                    ?: RailRides.records(network, matches.found, decisions)
                last = Triple(matches.found, decisions, records)
                val base = shown?.takeIf { it.first === records && it.second == line }?.third ?: state(network, records, line)
                shown = Triple(records, line, base)
                base.copy(progress = matches.progress, failed = matches.failed)
            }.collect { emit(it) }
        }.catch { e ->
            if (e is CancellationException) throw e
            android.util.Log.w("RailwaysViewModel", "線路を読めませんでした", e)
            emit(RailwaysUiState(failed = true))
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RailwaysUiState())

    private fun state(network: RailNetwork, records: RailRecords, selected: Int): RailwaysUiState {
        val ridden = records.lines.flatMapTo(HashSet()) { it.edges }
        val record = records.lines.firstOrNull { it.line.id == selected }
        return RailwaysUiState(
            network = network,
            records = records,
            overlay = RailOverlay(network, ridden, record),
            detail = record?.let {
                RailLineDetail(
                    it, RailRides.sections(network, it.line.id, it.edges),
                    RailRides.rest(network, it.line.id, it.edges)
                )
            }
        )
    }

    /** 路線を選ぶ（null なら一覧に戻る） */
    fun select(line: Int?) { savedStateHandle[KEY_LINE] = line ?: NO_LINE }

    fun retry() { retry.value++ }

    /** この道のりに乗った、と決める（同じ区間のほかの移動にも当てはめる） */
    fun confirm(question: RailQuestion, option: RailOption) {
        val network = uiState.value.network ?: return
        decide(question.rides.first(), RailRides.correct(network, option), txt(R.string.colored_in, name(network, option)))
    }

    /** 自動で塗った路線で合っている、と決める（次からの選び方にも生かす） */
    fun markCorrect(ride: RailRide) {
        val network = uiState.value.network ?: return
        decide(ride, RailRides.correct(network, RailOption(ride.legs)), txt(R.string.confirmed_the_rail_line_as_correct))
    }

    /** この路線ではない、と決める（[instead] は本当に乗った路線。分からなければ null で、確かめてほしい移動に戻す） */
    fun markWrong(ride: RailRide, instead: RailOption?) {
        val network = uiState.value.network ?: return
        decide(
            ride, RailRides.wrong(network, RailOption(ride.legs), instead),
            if (instead == null) txt(R.string.noted_that_it_wasnt_this_line) else txt(R.string.changed_to_3, name(network, instead))
        )
    }

    private fun name(network: RailNetwork, option: RailOption) = RailRides.labels(network, listOf(option)).first()

    /** 鉄道ではない（残りの区間には乗っていない）、と決める（同じ区間のほかの移動にも当てはめる） */
    fun reject(question: RailQuestion) {
        decide(question.rides.first(), listOf(RailVerdict(false, question.key)), if (question.partial) txt(R.string.the_remaining_section_wont_be_colored_in) else txt(R.string.marked_the_trip_as_not_by_rail))
    }

    /** この移動だけを外す */
    fun remove(ride: RailRide) = decide(ride, RailRides.NOT_RAIL, txt(R.string.removed_this_trip))

    private fun decide(ride: RailRide, verdicts: List<RailVerdict>, text: String) {
        viewModelScope.launch { _messages.emit(RailMessage(text, timeline.decideRail(ride.start, ride.end, verdicts))) }
    }

    /** 「合っている」を消して、自動の判定に戻す（同じ区間に付けた「合っている」もまとめて消す） */
    fun askAgain(ride: RailRide) = clear(ride.decisionIds)

    fun restore(rejection: RailRejection) = clear(rejection.decisionIds)

    fun undo(message: RailMessage) = clear(message.undoIds)

    private fun clear(ids: List<Long>) {
        viewModelScope.launch { timeline.clearRailDecisions(ids) }
    }

    /** その日のタイムラインを開く（もとになった移動の詳細を出す） */
    fun openRide(ride: RailRide, onOpened: (TimelineTarget) -> Unit) {
        onOpened(TimelineTarget(ride.date, TimelineFocus(TimelineItem.Kind.TRIP, ride.start, ride.end, null)))
    }

    private companion object {
        const val KEY_LINE = "railway_line"
        const val NO_LINE = -1
        val CHECKING: String get() = txt(R.string.checking_the_railways_you_rode)
    }
}
