package com.harugon.trode.ask

import com.harugon.trode.ask.HistoryWord.Companion.containsWord
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.DayIndex
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.Notes
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.PlaceHistories
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.isSameCarrier
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 調べるための移動の記録（日ごとに切ったもの）
 *
 * @property date この移動が入っている、タイムラインの日
 * @property name 手段・路線の名前（タイムラインの表示と同じもの）
 * @property to 行き先（この移動のあとに最初に滞在した場所。乗り換えの間の移動でも、着いた場所になる。分からなければ null）
 * @property carrier 手で直した・自動で見分けた・取り込み元の乗り物（0時で切れた続きかを、統計と同じ決まりで見る。TripSegment.carrier）
 */
data class HistoryTrip(
    val date: LocalDate, val start: Long, val end: Long, val mode: MovementMode, val meters: Double, val name: PassName, val to: PlaceEntity?,
    val carrier: VehicleKind? = null
)

/**
 * 調べるための記録
 *
 * @property visits 訪問（日ごとに切ったもの。全期間）
 * @property trips 移動（日ごとに切ったもの。調べる期間の分。古い順）
 * @property days 保存した日の区切り（時刻をタイムラインと同じ日付に直す。タイムゾーンが変わっても、記録したときの日付で数える）
 */
class HistoryRecords(
    val days: DayIndex,
    val places: List<PlaceEntity>,
    val visits: List<VisitEntity>,
    val trips: List<HistoryTrip>,
    val notes: List<NoteEntity>
)

/** 記録のうち、その日に入る分（[date] はタイムラインの日付） */
data class HistoryPortion(val date: LocalDate, val durationMs: Long, val meters: Double = 0.0)

/**
 * 条件に合った記録の1件
 *
 * @property portions 日ごとの分（期間・曜日の条件に入る日だけを、1日に1つずつ。0時をまたぐ記録は、日ごとに分ける）
 * @property place 訪問した場所。移動なら行き先
 * @property trip 移動の手段と名前（0時をまたぐ移動は、つなげた1回）
 */
data class HistoryHit(
    val start: Long,
    val end: Long,
    val portions: List<HistoryPortion>,
    val place: PlaceEntity? = null,
    val trip: HistoryTrip? = null,
    val note: NoteEntity? = null
) {
    /** 記録のある（始まった）日 */
    val date: LocalDate get() = portions.first().date
    val durationMs: Long get() = portions.sumOf { it.durationMs }
    val meters: Double get() = portions.sumOf { it.meters }
}

/** 場所ごと・日ごとの合計（「よく行く場所」「いちばん歩いた日」） */
data class HistoryRank(val place: PlaceEntity?, val date: LocalDate?, val count: Int, val durationMs: Long, val meters: Double, val latest: HistoryHit)

/**
 * 言語モデルに見せる場所の候補
 *
 * @property kind 場所の種類（確かなものだけ。分からなければ null）
 */
data class HistoryCandidate(val name: String, val kind: PlaceKind?)

/**
 * @property target 探しているもの（例: 歯科）
 * @property kind 探しているものの種類（分からなければ null）
 * @property facility 探しているものが、店や施設の種類か（人の家などの名前なら false）
 * @property rest 探しているものを除いた条件
 * @property counts [rest] に合う記録の、場所ごとの数
 */
class HistoryCandidates(
    val target: String,
    val kind: PlaceKind?,
    val facility: Boolean,
    val rest: HistoryQuery,
    val places: List<HistoryCandidate>,
    private val counts: Map<PlaceEntity, Int>
) {
    /** [place] を選んだときの条件と、その条件で見つかる数（名前の一部が同じ、別の場所も数に入る） */
    fun suggestion(place: HistoryCandidate): HistorySuggestion {
        val word = HistoryWord(place.name, address = false)
        return HistorySuggestion(place.name, counts.entries.sumOf { (found, count) -> if (word.matches(found)) count else 0 }, rest.copy(words = rest.words + word))
    }
}

/** 見つからなかったとき、言語モデルが名前から選んだ似た場所（[query] で調べると [count] 件見つかる） */
@Serializable
data class HistorySuggestion(val name: String, val count: Int, val query: HistoryQuery)

/** 0件のとき、外すと見つかる条件 */
data class HistoryRelax(val part: HistoryPart, val count: Int)

/**
 * 答え（数字はすべて、[hits] から計算したもの）
 *
 * @property today 答えたときの今日（タイムラインの今日と同じ）
 * @property hits 条件に合った記録（条件の並び順）
 * @property ranks 場所・日の順位（それを聞かれたときだけ）
 * @property thisYear 今年の件数（期間を決めずに「最後はいつ」と聞かれたときだけ）
 * @property since 記録が始まった日（それより前を聞かれたとき、「行っていない」のではなく記録がないことを伝える）
 * @property unknownVehicles 乗り物の種類が分からず、数えていない移動の数（「電車で」のように種類を決めたときだけ）
 */
data class HistoryAnswer(
    val query: HistoryQuery,
    val today: LocalDate,
    val hits: List<HistoryHit>,
    val ranks: List<HistoryRank> = emptyList(),
    val thisYear: Int? = null,
    val unknownVehicles: Int = 0,
    val relax: List<HistoryRelax> = emptyList(),
    val since: LocalDate? = null
) {
    val totalMs: Long get() = hits.sumOf { it.durationMs }
    val totalMeters: Double get() = hits.sumOf { it.meters }
}

/**
 * 条件に合う記録を集めて答えを作る（android.* に依存しない。JVMユニットテストで検証できる）
 */
object HistoryAnswers {

    private const val MAX_RELAX = 3

    /** 「よく行く場所」から除く種別 */
    private val BASES = setOf(PlaceEntity.CATEGORY_HOME, PlaceEntity.CATEGORY_WORK)

    fun answer(query: HistoryQuery, records: HistoryRecords, today: LocalDate, zone: ZoneId): HistoryAnswer {
        val hits = sorted(query, search(query, records, zone))
        return HistoryAnswer(
            query = query,
            today = today,
            hits = hits,
            ranks = ranks(query, hits),
            thisYear = if (query.ask == HistoryAsk.LATEST && query.period.isAll) hits.count { it.date.year == today.year } else null,
            unknownVehicles = if (query.vehicle == null && query.ride == null) 0
            else search(query.copy(vehicle = null, ride = null), records, zone).count { it.trip?.name?.vehicleKind == null }
        )
    }

    /** 0件のとき、どの条件を外せば見つかるか（見つかる件数の少ない＝元の質問に近い順） */
    fun relax(query: HistoryQuery, records: HistoryRecords, zone: ZoneId): List<HistoryRelax> =
        query.parts().map { HistoryRelax(it, search(it.without, records, zone).size) }
            .filter { it.count > 0 }.sortedBy { it.count }.take(MAX_RELAX)

    private fun search(query: HistoryQuery, records: HistoryRecords, zone: ZoneId): List<HistoryHit> = when (query.subject) {
        HistorySubject.VISIT -> visits(query, records, zone)
        HistorySubject.TRIP -> trips(query, records, zone)
        HistorySubject.NOTE -> notes(query, records)
    }

    private fun sorted(query: HistoryQuery, hits: List<HistoryHit>): List<HistoryHit> = when (query.order) {
        HistoryOrder.NEWEST -> hits.sortedByDescending { it.start }
        HistoryOrder.OLDEST -> hits.sortedBy { it.start }
        HistoryOrder.LONGEST -> hits.sortedByDescending { it.durationMs }
    }

    private fun visits(query: HistoryQuery, records: HistoryRecords, zone: ZoneId): List<HistoryHit> {
        // 「よく行く場所」では、聞かれないかぎり自宅・職場を除く（毎日いる場所は答えにならない。「その他」を選んだ場所は除かない）
        val skipBase = query.category == null && query.words.isEmpty() && (query.ask == HistoryAsk.TOP_COUNT || query.ask == HistoryAsk.TOP_DURATION)
        val places = records.places.filter { matches(it, query) && !(skipBase && it.effectiveCategory in BASES) }.associateBy { it.placeId }
        val rows = records.visits.filter { it.placeId in places && it.endTime > it.startTime }
        val tagged = if (query.tags.isEmpty()) null else TagMatcher(query.tags, records, rows.map { Notes.Segment(NoteEntity.VISIT, it.startTime, it.endTime, it.placeId) })
        return rows.withIndex().groupBy { it.value.placeId }.flatMap { (placeId, own) ->
            val place = places.getValue(placeId)
            join(own.sortedBy { it.value.startTime }).mapNotNull { whole ->
                val start = whole.first().value.startTime
                if (query.bands.isNotEmpty() && ArrivalBand.of(Instant.ofEpochMilli(start).atZone(zone).hour) !in query.bands) return@mapNotNull null
                if (tagged != null && whole.none { (index, row) -> tagged.matches(index, row.startTime, placeId) }) return@mapNotNull null
                // 日ごとに切った行で、期間と曜日を見る（金曜の夜から月曜の朝までの滞在でも、土日の分だけを数える）
                val parts = whole.map { records.days.dateOf(it.value.startTime) to it.value }.filter { (date, _) -> dateFits(query, date) }
                if (parts.isEmpty()) null
                else HistoryHit(
                    parts.first().second.startTime, parts.last().second.endTime,
                    portions(parts.map { (date, row) -> HistoryPortion(date, row.endTime - row.startTime) }), place
                )
            }
        }
    }

    /** 0時で切れた訪問を、続いた1回の滞在にまとめる（場所の詳細の回数と同じ決まり） */
    private fun join(rows: List<IndexedValue<VisitEntity>>): List<List<IndexedValue<VisitEntity>>> {
        val result = mutableListOf<MutableList<IndexedValue<VisitEntity>>>()
        for (row in rows) {
            val last = result.lastOrNull()
            if (last != null && row.value.startTime - last.maxOf { it.value.endTime } <= PlaceHistories.CONTINUOUS_GAP_MS) last += row
            else result += mutableListOf(row)
        }
        return result
    }

    private fun trips(query: HistoryQuery, records: HistoryRecords, zone: ZoneId): List<HistoryHit> {
        val hasPlace = query.category != null || query.kind != null || query.words.isNotEmpty()
        val tagged = if (query.tags.isEmpty()) null else TagMatcher(query.tags, records, records.trips.map { Notes.Segment(NoteEntity.TRIP, it.start, it.end, null) })
        return joinTrips(records.trips).mapNotNull { parts ->
            // 名前（電車・路線）は日ごとの分のどれかに、行き先は着いた日の分に付いている
            val trip = parts.first().value.copy(
                end = parts.last().value.end, meters = parts.sumOf { it.value.meters }, to = parts.last().value.to,
                name = (parts.firstOrNull { it.value.name.vehicleKind != null } ?: parts.first()).value.name
            )
            val fits = (query.mode == null || trip.mode == query.mode) &&
                (query.vehicle == null || trip.name.vehicleKind == query.vehicle) &&
                (query.ride == null || rideFits(trip.name, query.ride)) &&
                (!hasPlace || trip.to != null && matches(trip.to, query)) &&
                (query.bands.isEmpty() || ArrivalBand.of(Instant.ofEpochMilli(trip.start).atZone(zone).hour) in query.bands) &&
                (tagged == null || parts.any { (index, part) -> tagged.matches(index, part.start, null) })
            val inside = if (fits) parts.map { it.value }.filter { dateFits(query, it.date) } else emptyList()
            if (inside.isEmpty()) null
            else HistoryHit(inside.first().start, inside.last().end, portions(inside.map { HistoryPortion(it.date, it.end - it.start, it.meters) }), trip.to, trip)
        }
    }

    /** 同じ日の分を1つにまとめる */
    private fun portions(rows: List<HistoryPortion>): List<HistoryPortion> =
        rows.groupBy { it.date }.map { (date, own) -> HistoryPortion(date, own.sumOf { it.durationMs }, own.sumOf { it.meters }) }

    /** 0時で切れた移動を、続いた1回の移動にまとめる（統計・年間のまとめの回数と同じ決まり） */
    private fun joinTrips(trips: List<HistoryTrip>): List<List<IndexedValue<HistoryTrip>>> {
        val result = mutableListOf<MutableList<IndexedValue<HistoryTrip>>>()
        for (row in trips.withIndex()) {
            val last = result.lastOrNull()?.last()?.value
            val trip = row.value
            if (last != null && last.date != trip.date && last.mode == trip.mode && isSameCarrier(last.carrier, trip.carrier) && trip.start - last.end <= PlaceHistories.CONTINUOUS_GAP_MS) result.last() += row
            else result += mutableListOf(row)
        }
        return result
    }

    private fun rideFits(name: PassName, ride: String): Boolean =
        name.title.containsWord(ride) || name.detail?.label?.containsWord(ride) == true

    private fun notes(query: HistoryQuery, records: HistoryRecords): List<HistoryHit> {
        val places = records.places.associateBy { it.placeId }
        return records.notes.mapNotNull { note ->
            // 場所のメモには日付がないので、日を答える「メモ」の対象にしない
            val start = note.startTime?.takeIf { note.target != NoteEntity.PLACE } ?: return@mapNotNull null
            val place = note.placeId?.let(places::get)
            val tags = NoteTags.decode(note.tags)
            val day = note.localDate?.let(LocalDate::ofEpochDay) ?: records.days.dateOf(start)
            val fits = query.tags.all { tag -> tags.any { NoteTags.same(it, tag) } } &&
                (query.noteText == null || note.text.containsWord(query.noteText) || tags.any { it.containsWord(query.noteText) }) &&
                query.words.all { word -> word.matchesText(note.text) || word.matchesText(note.label.orEmpty()) || place != null && word.matches(place) } &&
                dateFits(query, day)
            if (fits) HistoryHit(start, note.endTime ?: start, listOf(HistoryPortion(day, 0)), place, note = note) else null
        }
    }

    /**
     * 名前と種類の条件に合う場所が記録に1つもないとき、言語モデルに見せて似た場所を選ばせる候補（選ばせても仕方がなければ null）
     *
     * 候補は、名前と種類のほかの条件（期間・曜日・手段など）に合う記録のある場所だけにする。
     * 種類の分かる場所は、聞かれた種類と違えば除く（歯医者を探しているのに、カフェを見せない）。
     */
    fun candidates(query: HistoryQuery, records: HistoryRecords, zone: ZoneId): HistoryCandidates? {
        if (!lacksPlace(query, records.places)) return null
        // 「渋谷の歯医者」の渋谷のように、記録にある地名・店名の条件は残す。残りが2つ以上なら、記録にない地名の店などなので探さない
        val fixed = query.words.filter { word -> !word.isNoun && records.places.any(word::matches) }
        val missing = query.words - fixed.toSet()
        val target = if (missing.isEmpty()) query.kind?.label else missing.singleOrNull()?.label
        val rest = query.copy(kind = null, words = fixed)
        val counts = search(rest, records, zone).mapNotNull { it.place }.groupingBy { it }.eachCount()
        // 同じ名前の場所（チェーン店など）は1つにまとめ、よく行く場所から順に見せる
        val places = counts.entries.sortedByDescending { it.value }.mapNotNull { (place, _) ->
            val name = listOf(place.name, place.poiName).firstOrNull { !it.isNullOrBlank() }?.trim()
            val kind = PlaceKinds.trustedKind(place)
            if (name == null || place.effectiveCategory in BASES || query.kind != null && kind != null && kind != query.kind) null else HistoryCandidate(name, kind)
        }.distinctBy { it.name }
        if (target == null || places.isEmpty()) return null
        return HistoryCandidates(target, query.kind, query.kind != null || missing.any { it.isNoun }, rest, places, counts)
    }

    /** 場所の名前か種類の条件があり、それに合う場所が記録に1つもないか */
    fun lacksPlace(query: HistoryQuery, places: List<PlaceEntity>): Boolean =
        query.subject != HistorySubject.NOTE && query.category == null && (query.kind != null || query.words.isNotEmpty()) && places.none { matches(it, query) }

    private fun matches(place: PlaceEntity, query: HistoryQuery): Boolean =
        (query.category == null || place.effectiveCategory == query.category) &&
            (query.kind == null || HistoryWords.matchesKind(place, query.kind)) &&
            query.words.all { it.matches(place) }

    /** タイムラインの日付 [date] が、期間と曜日の条件に入るか */
    private fun dateFits(query: HistoryQuery, date: LocalDate): Boolean =
        date in query.period && (query.weekdays.isEmpty() || date.dayOfWeek.value in query.weekdays)

    private fun ranks(query: HistoryQuery, hits: List<HistoryHit>): List<HistoryRank> {
        fun rank(place: PlaceEntity?, date: LocalDate?, rows: List<HistoryHit>, portions: List<HistoryPortion> = rows.flatMap { it.portions }) =
            HistoryRank(place, date, rows.size, portions.sumOf { it.durationMs }, portions.sumOf { it.meters }, rows.maxBy { it.start })
        return when (query.ask) {
            HistoryAsk.TOP_COUNT, HistoryAsk.TOP_DURATION -> hits.groupBy { it.place?.placeId }.values.map { rank(it.first().place, null, it) }
                .sortedWith(
                    if (query.ask == HistoryAsk.TOP_COUNT) compareByDescending<HistoryRank> { it.count }.thenByDescending { it.durationMs }
                    else compareByDescending { it.durationMs }
                )
            // 0時をまたぐ記録は、それぞれの日に入る分だけを足す（前の日にまとめない）
            HistoryAsk.TOP_DAY -> hits.flatMap { hit -> hit.portions.map { it to hit } }.groupBy { it.first.date }
                .map { (date, rows) -> rank(null, date, rows.map { it.second }, rows.map { it.first }) }
                .sortedByDescending { if (query.subject == HistorySubject.TRIP) it.meters else it.durationMs.toDouble() }
            else -> emptyList()
        }
    }

    /** 訪問・移動に、そのタグが付いているか（その訪問・移動のメモ、その日のメモ、その場所のメモのどれか） */
    private class TagMatcher(private val tags: List<String>, records: HistoryRecords, segments: List<Notes.Segment>) {
        private val days = records.days
        private val own = mutableMapOf<Int, MutableSet<String>>()
        private val byDay: Map<Long, List<String>>
        private val byPlace: Map<Long, List<String>>

        init {
            val tagged = records.notes.filter { note -> NoteTags.decode(note.tags).any(::wanted) }
            byDay = tagged.filter { it.target == NoteEntity.DAY && it.localDate != null }.associate { it.localDate!! to NoteTags.decode(it.tags) }
            byPlace = tagged.filter { it.target == NoteEntity.PLACE && it.placeId != null }.associate { it.placeId!! to NoteTags.decode(it.tags) }
            tagged.filter { it.target == segments.firstOrNull()?.target }.forEach { note ->
                Notes.find(note, segments)?.let { own.getOrPut(it) { mutableSetOf() } += NoteTags.decode(note.tags) }
            }
        }

        private fun wanted(tag: String) = tags.any { NoteTags.same(it, tag) }

        fun matches(index: Int, start: Long, placeId: Long?): Boolean {
            val found = own[index].orEmpty() + byDay[days.dateOf(start).toEpochDay()].orEmpty() + placeId?.let(byPlace::get).orEmpty()
            return tags.all { tag -> found.any { NoteTags.same(it, tag) } }
        }
    }
}
