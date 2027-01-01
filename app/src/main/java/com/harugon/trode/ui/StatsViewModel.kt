package com.harugon.trode.ui

import com.harugon.trode.timeline.RecordSource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.DaySummaries
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.VisitSegment
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.PeriodSummary
import com.harugon.trode.timeline.StatsPeriod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * 日の統計の状態
 *
 * @property date 表示している日（前後の日へ移れる。最初は今日）
 * @property today 今日（年間のまとめの案内・「今日に戻る」を出すかに使う）
 * @property isImported Google タイムラインから取り込んだ日か
 * @property places その日に滞在した場所（滞在時間の長い順、上位 [StatsViewModel.TOP_PLACES] 件）
 */
data class StatsUiState(
    val date: LocalDate,
    val today: LocalDate = date,
    val summary: DaySummary = DaySummary(),
    val places: List<PlaceTime> = emptyList(),
    val trips: List<TripSegment> = emptyList(),
    val day: TimelineDay? = null,
    val isImported: Boolean = false
) {
    val isToday: Boolean get() = date == today
}

/**
 * 場所と滞在時間
 *
 * @property placeId 場所の ID（タップで場所の詳細を開く）。場所が決まっていない滞在をまとめた行は null
 */
data class PlaceTime(val name: String, val durationMs: Long, val placeId: Long? = null, val look: PlaceLook = PlaceLook.PLACE)

/**
 * 週・月・年の統計の状態
 *
 * @property summary 集計（null なら集計中）
 */
data class PeriodUiState(
    val period: StatsPeriod = StatsPeriod.DAY,
    val anchor: LocalDate,
    val first: LocalDate,
    val last: LocalDate,
    val summary: PeriodSummary? = null
)

/**
 * 統計画面の ViewModel
 *
 * 日の統計は、今日と前後の日（今日より先には進まない）のタイムラインを集計する。
 * 集計はタイムライン画面・Webhook と同じ DaySummaries を使う。
 */
@HiltViewModel
class StatsViewModel @Inject constructor(
    private val timelineRepository: TimelineRepository,
    private val clock: AppClock
) : ViewModel() {

    companion object {
        /** 「訪問した場所」に出す件数 */
        const val TOP_PLACES = 5

        /**
         * 1日の滞在を場所ごとにまとめる（滞在時間の長い順、上位 [TOP_PLACES] 件）
         *
         * 場所が決まっていない滞在は「名称未設定の場所」の1行にまとめる（その行は場所の詳細を開けない）。
         */
        internal fun placeTimes(entries: List<TimelineEntry>): List<PlaceTime> = entries
            .filter { it.segment is VisitSegment }
            .groupBy { it.place?.placeId }
            .map { (placeId, visits) ->
                PlaceTime(
                    name = visits.first().place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME,
                    durationMs = visits.sumOf { it.segment.durationMs },
                    placeId = placeId,
                    look = PlaceLook.of(visits.first().place)
                )
            }
            .sortedByDescending { it.durationMs }
            .take(TOP_PLACES)

        /**
         * [anchor]（null なら今日）から [n] 期間ずらした日。今日を含む期間より先へは進まず、そのときは今のまま
         *
         * 今日を含む期間に戻ったら null（今日に追従する。表示したまま0時を過ぎたら新しい今日になる）を返す。
         */
        internal fun shiftedAnchor(period: StatsPeriod, anchor: LocalDate?, today: LocalDate, n: Long): LocalDate? {
            val next = period.shift(anchor ?: today, n)
            val (first, last) = period.range(next)
            return when {
                first.isAfter(today) -> anchor
                !last.isBefore(today) -> null
                else -> next
            }
        }

        private const val FREQUENT_PLACES_WINDOW_MS = 30L * 24 * 60 * 60 * 1000L
        private const val FREQUENT_PLACES_LIMIT = 10

        /**
         * 日付が変わったかを確かめる最長の間隔
         *
         * 次の0時まで待つだけだと、端末がスリープしている間は delay が進まず、タイムゾーンの変更にも気づかない。
         * 画面を表示している間だけ（WhileSubscribed）1分ごとに確かめる。日付が変わらなければ何も起きない。
         */
        private const val DATE_CHECK_INTERVAL_MS = 60 * 1000L

        /** 記録中に期間の統計を集計し直す最短の間隔（まだ確定していない日は集計のたびに計算するため） */
        private const val LIVE_RECALC_INTERVAL_MS = 30 * 1000L
    }

    /** 今日と、その日付を決めたタイムゾーン */
    private data class Today(val day: TimelineDay, val zone: ZoneId)

    /**
     * 今日の日付（日付・タイムゾーンが変わったら、表示したままでも新しい日付を流す）
     */
    private fun today(): Flow<Today> = flow {
        while (true) {
            val zone = clock.zone()
            // 今日はタイムラインと同じく、今の時刻を含む日（区切りも保存した日に合わせる）
            val day = timelineRepository.resolveDay(timelineRepository.today(zone), zone)
            emit(Today(day, zone))
            val untilNextDay = day.nextDayStart - clock.millis()
            delay(untilNextDay.coerceIn(1L, DATE_CHECK_INTERVAL_MS))
        }
    }.distinctUntilChanged()

    private val _period = MutableStateFlow(StatsPeriod.DAY)
    val period: StateFlow<StatsPeriod> = _period.asStateFlow()

    /** 表示する期間を含む日（日の統計ではその日。null なら今日） */
    private val _anchor = MutableStateFlow<LocalDate?>(null)

    /**
     * 日の統計
     *
     * 日の統計で選んだ日を集計する（週・月・年を表示している間は今日）。今日を表示しているなら、
     * 画面を開いたまま0時を過ぎても新しい今日を読み直す（前日の統計のままにしない）。
     * 日の区切りはタイムラインと同じく保存した日に合わせる（observeDayWithRange）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val uiState: StateFlow<StatsUiState> = combine(_period, _anchor, today()) { period, anchor, today ->
        (if (period == StatsPeriod.DAY) anchor else null) to today
    }
        .distinctUntilChanged()
        .flatMapLatest { (anchor, today) ->
            timelineRepository.observeDayWithRange(anchor ?: today.day.date, today.zone).map { (day, entries) ->
                StatsUiState(
                    date = day.date,
                    today = today.day.date,
                    summary = DaySummaries.of(entries, day.nextDayStart),
                    places = placeTimes(DaySummaries.forStats(entries, day.nextDayStart)),
                    trips = entries.mapNotNull { it.segment as? TripSegment },
                    day = day,
                    isImported = timelineRepository.isImported(day)
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StatsUiState(date = clock.today()))

    fun openTrip(date: LocalDate, trip: TripSegment, onOpened: (TimelineTarget) -> Unit) {
        onOpened(TimelineTarget(date, TimelineFocus(TimelineItem.Kind.TRIP, trip.startTime, trip.endTime)))
    }

    /**
     * 内訳を開いたときだけ、日付境界で時刻と移動手段が一致する隣の区間をたどる。
     * Trode の記録と取り込んだ記録は、時刻が続いていても足し合わせない（RecordSources）。
     */
    suspend fun wholeDistance(day: TimelineDay, trip: TripSegment): Double? {
        var total = trip.distanceMeters
        var joined = false
        for (direction in listOf(-1L, 1L)) {
            var current = day
            var part = trip
            val previous = direction < 0
            while (if (previous) part.startTime == current.start else part.endTime == current.end) {
                val date = current.date.plusDays(direction)
                val entries = timelineRepository.daysForStats(date, date).single().second
                val adjacent = (if (previous) entries.lastOrNull() else entries.firstOrNull())?.segment as? TripSegment ?: break
                val continuous = if (previous) adjacent.endTime + 1 == part.startTime else part.endTime + 1 == adjacent.startTime
                if (!continuous || adjacent.mode != trip.mode) break
                val neighbor = timelineRepository.resolveDay(date, clock.zone())
                if (timelineRepository.isImported(neighbor) != timelineRepository.isImported(day)) break
                total += adjacent.distanceMeters
                joined = true
                current = neighbor
                part = adjacent
            }
        }
        return total.takeIf { joined }
    }

    fun setPeriod(period: StatsPeriod) {
        // 同じ日を週・月・年で見比べられるよう、現在へ戻すのは goToCurrent だけにする。
        _period.value = period
    }

    /** 前の期間（-1）・次の期間（+1）へ。今日を含む期間より先には進まない */
    fun shift(n: Long) {
        _anchor.value = shiftedAnchor(_period.value, _anchor.value, uiState.value.today, n)
    }

    /** 今日を含む期間（今日・今週・今月・今年）に戻る */
    fun goToCurrent() {
        _anchor.value = null
    }

    private val _source = MutableStateFlow(RecordSource.TRODE)

    /** Trode の記録と取り込んだ記録の両方がある期間で、どちらを集計するか（足し合わせない） */
    fun setSource(source: RecordSource) {
        _source.value = source
    }

    /**
     * 週・月・年の統計
     *
     * 期間を変えたとき・日付が変わったとき（表示したまま0時を過ぎた）と、期間の記録・確定・修正・場所の名前が
     * 変わったときに集計し直す。保存した日は読むだけなので速い。集計し直す間は、前の集計を出したままにする。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val periodState: StateFlow<PeriodUiState> = combine(_period, _anchor, today()) { period, anchor, today -> Triple(period, anchor, today.day.date) }
        .flatMapLatest { (period, anchor, today) ->
            val a = anchor ?: today
            val (first, last) = period.range(a)
            val base = PeriodUiState(period, a, first, last)
            if (period == StatsPeriod.DAY) return@flatMapLatest flowOf(base)
            val end = minOf(last, today)
            timelineRepository.observeStatsChanges(first, end, LIVE_RECALC_INTERVAL_MS)
                .combine(_source) { _, source -> source }
                .mapLatest { source -> base.copy(summary = timelineRepository.periodSummary(period, first, end, source)) }
                .onStart { emit(base) }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), clock.today().let { PeriodUiState(anchor = it, first = it, last = it) })

    /** 直近30日のよく行く場所 */
    val frequentPlaces: StateFlow<List<FrequentPlace>> = timelineRepository
        .observeFrequentPlaces(FREQUENT_PLACES_WINDOW_MS)
        .map { it.take(FREQUENT_PLACES_LIMIT) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}
