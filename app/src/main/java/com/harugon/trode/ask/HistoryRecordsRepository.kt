package com.harugon.trode.ask

import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.TripInference
import com.harugon.trode.timeline.PassName
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.NoteDao
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteDao
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.CarLinks
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.HerePass
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.PassNames
import com.harugon.trode.timeline.SectionKindRepository
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * 「履歴に聞く」の答えに使う記録を読む
 *
 * 訪問は場所の詳細と同じ訪問の表から、移動は統計と同じ読み方（確定した日は保存した判定をそのまま使い、
 * まだの日だけ計算する。経路の形は読まない）で読む。
 */
class HistoryRecordsRepository @Inject constructor(
    private val timeline: TimelineRepository,
    private val placeDao: PlaceDao,
    private val noteDao: NoteDao,
    private val tripRouteDao: TripRouteDao,
    private val correctionDao: VehicleKindCorrectionDao,
    private val importedDao: ImportedSegmentDao,
    private val sectionKinds: SectionKindRepository,
    private val clock: AppClock
) {
    suspend fun vocabulary(): HistoryVocabulary {
        val notes = noteDao.observeAll().first()
        fun tags(place: Boolean) = notes.filter { (it.target == NoteEntity.PLACE) == place }.flatMap { NoteTags.decode(it.tags) }.toSet()
        return HistoryVocabulary(placeDao.getPlaces(), noteTags = tags(false), placeTags = tags(true))
    }

    suspend fun answer(query: HistoryQuery): HistoryAnswer = withContext(Dispatchers.Default) {
        val zone = clock.zone()
        val today = timeline.today(zone)
        val records = load(query, query.period)
        val answer = HistoryAnswers.answer(query, records, today, zone).copy(since = timeline.firstRecordedDate(zone))
        if (answer.hits.isNotEmpty()) return@withContext answer
        // 見つからなければ、外すと見つかる条件を案内する（期間を外した移動は、全期間を読み直して数える）
        val all = if (query.subject == HistorySubject.TRIP && !query.period.isAll) load(query, HistoryPeriod.ALL) else records
        answer.copy(relax = HistoryAnswers.relax(query, all, zone))
    }

    /** 名前と種類に合う場所が1つもないとき、言語モデルに見せて似た場所を選ばせる候補（選ばせても仕方がなければ null） */
    suspend fun candidates(query: HistoryQuery): HistoryCandidates? = withContext(Dispatchers.Default) {
        if (!HistoryAnswers.lacksPlace(query, placeDao.getPlaces())) null
        else HistoryAnswers.candidates(query, load(query, query.period), clock.zone())
    }

    /** [query] の答え（記録・場所の名前・メモが変わったら、答え直す） */
    fun observeAnswer(query: HistoryQuery): Flow<HistoryAnswer> = flow {
        val dates = dates(query.period)
        val days = if (dates == null) flowOf(Unit) else timeline.observeStatsChanges(dates.first, dates.second, LIVE_INTERVAL_MS)
        emitAll(combine(days, noteDao.observeAll()) { _, _ -> }.conflate().map { answer(query) })
    }

    /** 質問の「今日」「先週」などを数える今日（タイムラインの今日と同じ） */
    suspend fun today(): LocalDate = timeline.today(clock.zone())

    /** 付けたことのあるタグ（条件を直すときの候補） */
    fun observeTags(): Flow<List<String>> = noteDao.observeAll()
        .map { notes -> notes.flatMap { NoteTags.decode(it.tags) }.distinct().sorted() }.distinctUntilChanged()

    private suspend fun load(query: HistoryQuery, period: HistoryPeriod): HistoryRecords {
        val places = placeDao.getPlaces()
        val notes = if (query.subject == HistorySubject.NOTE || query.tags.isNotEmpty()) noteDao.observeAll().first() else emptyList()
        return HistoryRecords(
            days = timeline.dayIndex(clock.zone()),
            places = places,
            visits = if (query.subject == HistorySubject.VISIT) placeDao.getVisitsSince(0) else emptyList(),
            trips = if (query.subject == HistorySubject.TRIP) trips(period) else emptyList(),
            notes = notes
        )
    }

    private suspend fun trips(period: HistoryPeriod): List<HistoryTrip> {
        // 0時をまたぐ移動は続きまで読まないと、出た時刻や行き先が分からないので、前後の日も読む（答えに入れるのは期間の分だけ）
        val (first, last) = dates(period, margin = 1) ?: return emptyList()
        val days = timeline.daysForStats(first, last)
        val sections = sectionKinds.load()
        val estimates = buildMap { days.forEach { (_, entries) -> putAll(sections.estimates(entries)) } }
        val names = PassNames(
            tripRouteDao.getAllNames(), correctionDao.getOverlapping(0, Long.MAX_VALUE), importedDao.getAllTrips(), estimates,
            CarLinks(correctionDao.getCarLinks(0, Long.MAX_VALUE))
        )
        return days.flatMap { (date, entries) -> tripsOf(date, entries, names) }
    }

    /** 記録のある日と [period] の重なり（重ならなければ null。[margin] は前後に足す日数） */
    private suspend fun dates(period: HistoryPeriod, margin: Long = 0): Pair<LocalDate, LocalDate>? {
        val zone = clock.zone()
        val earliest = timeline.firstRecordedDate(zone) ?: return null
        val today = timeline.today(zone)
        val first = period.first?.let { maxOf(LocalDate.ofEpochDay(it), earliest) } ?: earliest
        val last = period.last?.let { minOf(LocalDate.ofEpochDay(it), today) } ?: today
        return if (first.isAfter(last)) null else maxOf(first.minusDays(margin), earliest) to minOf(last.plusDays(margin), today)
    }

    companion object {
        /** 記録中の日の更新で答え直す間隔（質問の答えは、数秒ごとに変わらなくてよい） */
        private const val LIVE_INTERVAL_MS = 60_000L

        /** 移動の手段の名前（自動で飛行機とみなした移動は、手で直していなければ飛行機） */
        private fun nameOf(trip: TripSegment, names: PassNames): PassName {
            val name = names.of(HerePass(trip.startTime, trip.endTime, trip.mode, emptyList()))
            return if (trip.inference != TripInference.FLIGHT || name.vehicleKind != null) name
            else PassName(VehicleKind.PLANE.label, trip.mode, VehicleKind.PLANE)
        }

        /** 1日の区間から移動を取り出し、行き先（そのあと最初に滞在した場所）を付ける。記録のない区間の先は、行き先とみなさない */
        internal fun tripsOf(date: LocalDate, entries: List<TimelineEntry>, names: PassNames): List<HistoryTrip> {
            var next: PlaceEntity? = null
            val result = mutableListOf<HistoryTrip>()
            for (entry in entries.asReversed()) {
                when (val segment = entry.segment) {
                    is VisitSegment -> next = entry.place
                    is GapSegment -> next = null
                    is TripSegment -> result += HistoryTrip(
                        date, segment.startTime, segment.endTime, segment.mode, segment.distanceMeters,
                        nameOf(segment, names), next
                    )
                }
            }
            return result.asReversed()
        }
    }
}
