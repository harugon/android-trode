package com.harugon.trode.diagnostics

import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteDao
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.CarLinks
import com.harugon.trode.timeline.FacilityChooser
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceContext
import com.harugon.trode.timeline.PlaceDecision
import com.harugon.trode.timeline.PlaceHold
import com.harugon.trode.timeline.PlaceMatcher
import com.harugon.trode.timeline.PlaceMatching
import com.harugon.trode.timeline.PlacePoiNamer
import com.harugon.trode.timeline.PlacePriors
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.RouteEvidence
import com.harugon.trode.timeline.SectionKindRepository
import com.harugon.trode.timeline.SectionKinds
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.timeline.TripRoutes
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.VehicleKinds
import com.harugon.trode.timeline.VisitSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.TimeZone
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 自動の判定のうち、確かめてほしいもの（場所・電車か車か・路線）と、そう判定した理由を作る純粋なロジック
 *
 * すべての滞在・移動を並べると毎日たくさん溜まるので、取り違えていそうなもの・決めきれなかったものだけを出す。
 */
object Judgements {
    private const val MINUTE = 60_000L

    /** ほかの場所との点の差がこれより小さければ、取り違えやすいとみなす（対数。「正しい」を1度付ければ、同じ位置の滞在は超える） */
    const val CLOSE_MARGIN = 2.0

    /** ふだんの長さがこれ以上の場所で、その [SHORT_RATIO] 分の1以下なら、短すぎるとみなす */
    const val USUAL_MIN_MS = 30 * MINUTE
    const val SHORT_RATIO = 3

    /** 理由に挙げる距離の差（メートル。これより小さい差は、測位のずれと見分けられない） */
    private const val NEARER_M = 10.0

    private const val MIN_MS = 3 * MINUTE

    /** カードに出す理由の数 */
    private const val MAX_REASONS = 2

    /** 決めなかった施設のうち、名前を挙げる数 */
    private const val MAX_HELD = 2

    /** ほかの訪問の長さの中央値（[visit] 自身は除く。訪問がなければ null） */
    fun usualMs(visit: VisitSegment, placeId: Long, visits: List<VisitEntity>): Long? =
        visits.filter { it.placeId == placeId && (it.endTime <= visit.startTime || it.startTime >= visit.endTime) }
            .map { it.endTime - it.startTime }.sorted().let { it.getOrNull(it.size / 2) }

    /**
     * 滞在 [visit] の場所を確かめてほしいわけ（なければ null）
     *
     * 場所を特定できていない（住所しか出せない）ときは、選べる候補が近くにあるときだけ聞く。
     *
     * @param held 名前のない場所の近くにあり、どれか自動では決めなかった施設の名前（近い順。なければ空）
     */
    fun placeDoubt(visit: VisitSegment, decision: PlaceDecision, usualMs: Long?, held: List<String> = emptyList()): String? {
        val rival = decision.rival?.place?.displayName
        if (!decision.chosen.place.isIdentified) return unknownPlaceDoubt(decision, held)
        val category = decision.chosen.place.effectiveCategory
        val everyday = category == PlaceEntity.CATEGORY_HOME || category == PlaceEntity.CATEGORY_WORK
        return when {
            decision.margin < 0 -> txt(R.string.based_on_the_current_records_the_nearby, rival)
            decision.hold == PlaceHold.HEIGHT -> txt(R.string.you_were_at_a_different_height_floor)
            decision.hold == PlaceHold.WIFI -> txt(R.string.the_wi_fi_networks_seen_are_completely)
            // 自宅や職場には、少しだけ戻ることも多い
            !everyday && usualMs != null && usualMs >= USUAL_MIN_MS && visit.durationMs * SHORT_RATIO <= usualMs ->
                txt(R.string.this_is_much_shorter_than_your_usual, duration(usualMs))
            decision.hold == PlaceHold.CROWDED -> txt(R.string.it_is_near_a_station_or_among_many_shops)
            decision.skipped != null -> skippedReason(decision.skipped.place)
            decision.margin < CLOSE_MARGIN -> txt(R.string.this_may_be_mixed_up_with_the_nearby, rival)
            else -> null
        }
    }

    /** 特定できていない場所の滞在で、どこにいたかを選んでほしいわけ（名前の分かる候補がなければ、聞いても選べないので null） */
    private fun unknownPlaceDoubt(decision: PlaceDecision, held: List<String>): String? {
        val rival = decision.rival?.place?.takeIf { it.isIdentified }?.displayName
        return when {
            rival != null && decision.margin < CLOSE_MARGIN -> txt(R.string.you_may_have_been_at_the_nearby, rival)
            decision.skipped != null -> skippedReason(decision.skipped.place)
            // このままでよいと答えてあれば、聞き直さない
            held.isNotEmpty() && decision.timesChosen == 0 ->
                txt(
                    R.string.are_nearby_so_trode_didnt_decide_where,
                    held.take(MAX_HELD).joinToString("") { txt(R.string.quoted_prefix, it) },
                    if (held.size > MAX_HELD) txt(R.string.and_others) else "",
                )
            else -> null
        }
    }

    private fun skippedReason(place: PlaceEntity) =
        txt(R.string.is_nearby_but_it_is_near_a_station_or, place.displayName)

    /** 場所を自動で選んだ理由（強いものから [MAX_REASONS] つ。タイムラインの詳細と記録の確認で同じものを出す） */
    fun placeReasons(decision: PlaceDecision): List<String> {
        val chosen = decision.chosen
        // 特定できていない場所には、そこを選んだわけもない
        if (!chosen.place.isIdentified) return emptyList()
        val rival = decision.rival
        // ほかの場所のほうがありそうなとき（placeDoubt で知らせる）は、選んだ場所のほうがよいわけを並べない
        val better = rival?.takeIf { decision.margin >= 0 }?.let {
            listOfNotNull(
                txt(R.string.it_is_closer).takeIf { chosen.distance + NEARER_M <= rival.distance },
                txt(R.string.you_go_there_often).takeIf { chosen.visits > rival.visits },
                txt(R.string.you_often_go_there_at_this_time_of_day).takeIf { chosen.timeRatio > rival.timeRatio + 0.1 }
            ).firstOrNull()?.let { better -> txt(R.string.chosen_over_the_nearby_because, rival.place.displayName, better) }
        }
        return listOfNotNull(
            txtCount(R.plurals.you_confirmed_this_place_times_before, decision.timesChosen, decision.timesChosen).takeIf { decision.timesChosen > 0 },
            txt(R.string.the_wi_fi_networks_seen_are_similar_to).takeIf { decision.sameWifi },
            better,
            txtCount(R.plurals.visited_times_on_other_days, chosen.visits, chosen.visits).takeIf { chosen.visits > 0 },
            txt(R.string.about_m_from_the_center_of_the_place, chosen.distance.roundToInt())
        ).take(MAX_REASONS)
    }

    fun modeReasons(trip: TripSegment): List<String> =
        listOf(txt(R.string.average_km_h_top_km_h, trip.averageSpeedKmh.roundToInt(), (trip.maxSpeedMps * 3.6).roundToInt()))

    /**
     * 電車か車か・路線の候補（なければ null）
     *
     * @param kind 分かっている乗り物（手直し・地図との照合・同じ区間からの推定。分からなければ null）
     * @param evidence 地図と照らし合わせた手がかり（まだ照らし合わせていなければ null）
     */
    fun tripIssue(trip: TripSegment, kind: VehicleKind?, evidence: RouteEvidence?, rail: RailCheck?): QualityIssue? {
        if (trip.mode != MovementMode.VEHICLE || trip.inference != null || trip.isOngoing || trip.durationMs < MIN_MS) return null
        fun issue(kind: QualityKind, title: String, reason: String, rail: RailCheck? = null) =
            QualityIssue(kind, trip.startTime, trip.endTime, reason, mode = trip.mode.name, title = title, reasons = modeReasons(trip), rail = rail)
        return when {
            rail?.confirmed == true || rail?.removed == true || rail?.wrong == true -> null
            kind == null && evidence != null -> issue(
                QualityKind.VEHICLE, trip.mode.label, evidence.undecidedSummary()
            )
            kind == VehicleKind.TRAIN && rail != null && rail.current == null && rail.choices.size >= 2 -> issue(
                QualityKind.RAIL, VehicleKind.TRAIN.label,
                if (rail.wrongBefore) txt(R.string.you_said_not_this_line_for_this_section)
                else txt(R.string.both_and_fit_the_path_you_took_so_trode, rail.choices[0].first, rail.choices[1].first), rail
            )
            else -> null
        }
    }

    private fun duration(ms: Long): String {
        val minutes = ms / MINUTE
        return listOfNotNull(txt(R.string.h, minutes / 60).takeIf { minutes >= 60 }, txt(R.string.min, minutes % 60).takeIf { minutes % 60 > 0 }).joinToString("")
    }

    /**
     * 今の候補 [issues] に [found] を足す（同じ滞在・移動の「正しいか」は1つにまとめ、今の候補のほうを残す）
     *
     * 選んで決めるもの（電車か車か・路線）は別の問いなので残す。聞く順番は [Confirmations.inOrder] で決める。
     */
    fun merge(issues: List<QualityIssue>, found: List<QualityIssue>): List<QualityIssue> {
        val asked = issues.filter { it.kind.isJudgement }.mapTo(HashSet()) { it.start }
        return (issues + found.filterNot { it.kind.hasAnswer && it.start in asked }).sortedByDescending { it.start }
    }
}

/** 自動の判定の候補と理由を、保存した記録から作る（読むだけで、何も保存せず、何も送らない） */
class JudgementRepository @Inject constructor(
    private val places: PlaceDao,
    private val routes: TripRouteDao,
    private val corrections: VehicleKindCorrectionDao,
    private val imported: ImportedSegmentDao,
    private val sections: SectionKindRepository,
    private val rails: RailRepository,
    private val settings: TimelineSettingsStore,
    private val clock: AppClock,
    private val matching: PlaceMatching
) {
    suspend fun sections(): SectionKinds = sections.load()

    /**
     * [day] の候補 [issues] に、場所・電車か車か・路線の候補と、判定の理由を足す
     *
     * @param loadSections 同じ区間からの推定の根拠（読むのが重いので、要るときだけ呼ぶ）
     */
    suspend fun addTo(
        issues: List<QualityIssue>, day: TimelineDay, entries: List<TimelineEntry>, zone: ZoneId,
        loadSections: suspend () -> SectionKinds
    ): List<QualityIssue> {
        val all = places.getPlaces()
        val places = placeIssues(issues, day, entries, all, zone)
        val withReasons = issues.map { issue -> places.asking[issue.start]?.takeIf { issue.kind == QualityKind.VISIT }?.let { found ->
            issue.copy(title = found.title, reasons = found.reasons, position = found.position)
        } ?: issue.withMode(entries) }
        return Judgements.merge(withReasons, places.asked + tripIssues(day, entries, loadSections))
    }

    private fun QualityIssue.withMode(entries: List<TimelineEntry>): QualityIssue {
        if (kind != QualityKind.MODE) return this
        val trip = entries.firstNotNullOfOrNull { entry -> (entry.segment as? TripSegment)?.takeIf { it.startTime == start } } ?: return this
        return copy(title = trip.mode.label, reasons = Judgements.modeReasons(trip))
    }

    /** 時刻 [start] に始まる滞在の場所を、自動で選んだ理由（自分で選んだ・直した滞在や、続いている滞在では空） */
    suspend fun placeReasons(day: TimelineDay, entries: List<TimelineEntry>, start: Long, zone: ZoneId): List<String> {
        val stay = automatic(entries.filter { it.segment.startTime == start }).ifEmpty { return emptyList() }
        return compare(day, stay, places.getPlaces(), zone).decisions.single().let { (_, decision) -> Judgements.placeReasons(decision) }
    }

    /** 自動で場所を当てはめた滞在と、その場所 */
    private fun automatic(entries: List<TimelineEntry>): List<Pair<VisitSegment, PlaceEntity>> = entries.mapNotNull { entry ->
        val visit = entry.segment as? VisitSegment ?: return@mapNotNull null
        val place = entry.place ?: return@mapNotNull null
        (visit to place).takeIf { visit.placeId == null && !visit.isCorrected && !visit.isOngoing && !visit.latitude.isNaN() && !visit.longitude.isNaN() }
    }

    private class Comparison(val priors: PlacePriors, val decisions: List<Pair<VisitSegment, PlaceDecision>>)

    /** 滞在 [stays] に当てはめた場所を、近くのほかの場所と比べる */
    private suspend fun compare(day: TimelineDay, stays: List<Pair<VisitSegment, PlaceEntity>>, all: List<PlaceEntity>, zone: ZoneId): Comparison {
        val priors = PlacePriors.load(places, clock.millis(), zone, day.start, day.end)
        val context = matching.context(stays.map { it.first }, all, priors)
        return withContext(Dispatchers.Default) {
            Comparison(priors, stays.map { (visit, place) -> visit to PlaceMatcher.compare(visit, place, all, priors, context) })
        }
    }

    /** @property asking 今の候補に添える、場所の名前と理由（始まりの時刻ごと） */
    private class PlaceIssues(val asked: List<QualityIssue>, val asking: Map<Long, QualityIssue>)

    private suspend fun placeIssues(
        issues: List<QualityIssue>, day: TimelineDay, entries: List<TimelineEntry>, all: List<PlaceEntity>, zone: ZoneId
    ): PlaceIssues {
        val stays = automatic(entries)
        if (stays.isEmpty()) return PlaceIssues(emptyList(), emptyMap())
        val compared = compare(day, stays, all, zone)
        val priors = compared.priors
        val visits = places.getVisitsSince(minOf(clock.millis() - PlacePriors.HISTORY_MS, day.start))
        val named = places.getNamedSingleVisits(day.start)
        val asked = issues.filter { it.kind == QualityKind.VISIT }.mapTo(HashSet()) { it.start }
        val held = compared.decisions.map { it.second.chosen.place }.distinctBy { it.placeId }
            .associate { it.placeId to heldFacilities(it, visits, zone) }
        return withContext(Dispatchers.Default) {
            val found = mutableListOf<QualityIssue>()
            val asking = HashMap<Long, QualityIssue>()
            for ((visit, decision) in compared.decisions) {
                val place = decision.chosen.place
                // 同じくらい短い滞在を何度も「正しい」としていれば、短いことでは聞かない
                val range = TimeRange(visit.startTime, visit.endTime)
                val answered = priors.chosen(place.placeId, range).count { PlaceContext.isSimilar(it, range, ongoing = false) } >= PlaceContext.MIN_CHOSEN
                val doubt = Judgements.placeDoubt(visit, decision, if (answered) null else Judgements.usualMs(visit, place.placeId, visits), held[place.placeId].orEmpty())
                if (doubt == null && visit.startTime !in asked) continue
                val issue = QualityIssue(
                    QualityKind.PLACE, visit.startTime, visit.endTime, doubt.orEmpty(), placeId = place.placeId,
                    title = place.displayName, reasons = Judgements.placeReasons(decision), position = visit.latitude to visit.longitude,
                    isPlaceUnknown = !place.isIdentified
                )
                asking[visit.startTime] = issue
                val isNamed = named.any { it.placeId == place.placeId && it.startTime < visit.endTime && it.endTime > visit.startTime }
                if (doubt != null && !isNamed) found += issue
            }
            PlaceIssues(found, asking)
        }
    }

    /** 場所 [place] の近くにあり、どれか自動では決めなかった施設の名前（自宅かもしれない場所・自動取得がオフなら空） */
    private fun heldFacilities(place: PlaceEntity, visits: List<VisitEntity>, zone: ZoneId): List<String> {
        val held = FacilityChooser.heldFacilities(place)
        if (held.isEmpty() || !settings.poiLookupEnabled.value) return emptyList()
        if (PlacePoiNamer.isHomeCandidate(visits.filter { it.placeId == place.placeId }, TimeZone.getTimeZone(zone))) return emptyList()
        return held.map { it.name }
    }

    private suspend fun tripIssues(day: TimelineDay, entries: List<TimelineEntry>, loadSections: suspend () -> SectionKinds): List<QualityIssue> {
        val trips = entries.mapNotNull { it.segment as? TripSegment }.filter { it.mode == MovementMode.VEHICLE }
        if (trips.isEmpty()) return emptyList()
        // 取り込んだ日の乗り物は、取り込み元が決めている
        val external = imported.getBetween(day.start, day.end)
        if (external.isNotEmpty()) return emptyList()
        // 設定がオフの間は、画面と同じく、前に照らし合わせた結果も使わない
        val records: List<TripRouteEntity> = if (settings.routeLookupEnabled.value) routes.getOverlapping(day.start, day.end) else emptyList()
        val fixed: List<VehicleKindCorrectionEntity> = corrections.getOverlapping(day.start, day.end)
        val carLinks = CarLinks(corrections.getCarLinks(day.start, day.end))
        val checks = rails.checks(entries, VehicleKinds(records, fixed, external, carLinks), rails.observeDecisions().first())
        var estimates: Map<Long, VehicleKind>? = null
        return trips.mapNotNull { trip ->
            val record = TripRoutes.findRecord(records, trip.startTime, trip.endTime)
            val known = TripRoutes.correctedKind(fixed, trip.startTime, trip.endTime)
                ?: carLinks.kindOf(trip.startTime, trip.endTime) ?: record?.let(TripRoutes::routeOf)?.kind
            val evidence = RouteEvidence.decode(record?.evidence)
            val rail = checks[trip.startTime]
            val kind = known ?: if (evidence == null && rail == null) null else {
                val loaded = estimates ?: loadSections().estimates(entries).mapValues { it.value.kind }.also { estimates = it }
                loaded[trip.startTime]
            }
            Judgements.tripIssue(trip, kind, evidence, rail)
        }
    }
}
