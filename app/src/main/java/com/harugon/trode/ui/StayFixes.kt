package com.harugon.trode.ui

import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.EditHistory
import com.harugon.trode.timeline.PlaceHistories
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.UndoResult
import com.harugon.trode.timeline.VisitEdit
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** 新しく登録する場所（[name] が null なら、住所で表示する。[external] は、名前を候補から選んだ施設の出どころ） */
data class NewPlace(val name: String? = null, val category: String = PlaceEntity.CATEGORY_NONE, val external: ExternalPlaceRef? = null)

/**
 * 場所の直し方の結果（まとめて元に戻せるように持っておく）
 *
 * @property edits 編集の ID（元に戻す順）
 * @property mark 一緒に付けた「正しい」の印
 */
class PlaceFix(val edits: List<Long>, val mark: Long? = null)

/**
 * 場所の選び直し（タイムラインと「記録の確認」の、どちらから直しても同じ動きにする）
 *
 * 滞在は [TimelineItem] で受け取る。お知らせと元に戻す操作の見せ方は、画面ごとの ViewModel が決める。
 *
 * 直し方の everyVisit は、同じ場所へのほかの訪問も変えるか（「ほかの3回も？」への答え）。
 * - true: ほかの訪問も変える。新しい場所・施設なら今の場所の名前を変え、前に行った場所なら訪問をすべてそこへ移す
 * - false: 今回だけ変える
 * - null: 聞いていない。来たのが今回だけで、手で名前や種別を付けていない場所なら、今の場所の名前を変える
 *   （同じ位置に場所を2つ作ると、次に来たときの行き先が定まらないため）。それ以外は今回だけ変える
 */
class StayFixes(private val timeline: TimelineRepository, private val clock: AppClock) {

    /** 滞在先に選べる場所（近い順に、場所と距離。今の場所は除く） */
    suspend fun places(item: TimelineItem): List<Pair<PlaceEntity, Double>> {
        val (latitude, longitude) = item.position ?: return emptyList()
        return timeline.placesNear(latitude, longitude, CHOICE_RADIUS_M).filter { it.first.placeId != item.placeId }
    }

    /** 滞在先に選べる、近くの施設（自動で決められなかったときの候補と、端末内のデータから） */
    suspend fun facilities(item: TimelineItem): List<PoiCandidate> {
        val (latitude, longitude) = item.position ?: return emptyList()
        return timeline.nearbyFacilities(latitude, longitude, item.placeId)
    }

    /** 同じ場所へ、[item] のほかに来た回数（「ほかの3回も？」と聞くのに使う。読めなければ聞かず、直し方は保存するときに決める） */
    suspend fun otherVisits(item: TimelineItem): Int = try {
        countOthers(item)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("StayFixes", "ほかの訪問を数えられませんでした", e)
        0
    }

    /** 0時をまたいだ訪問は1回と数える（場所の詳細に出す回数と同じ数え方） */
    private suspend fun countOthers(item: TimelineItem): Int = countOthers(item, visits(item))

    private fun countOthers(item: TimelineItem, visits: Visits): Int =
        PlaceHistories.join(visits.all).count { !item.overlaps(it.startTime, it.endTime) }

    /** 同じ場所への訪問（[live] は、[all] のうち今も続いているもの） */
    private class Visits(val all: List<VisitEntity>, val live: VisitEntity?)

    /**
     * [item] と同じ場所への、すべての訪問（ほかに来た回数も、まとめて移す範囲も、ここから求める）
     *
     * 訪問の記録には続いているかどうかがなく、書き込みも遅れるので、今いる滞在だけは今日のタイムラインから求める。
     */
    private suspend fun visits(item: TimelineItem): Visits {
        val placeId = item.placeId ?: return Visits(emptyList(), null)
        val saved = timeline.visitsOf(placeId).filter { it.endTime > it.startTime }
        // 今いる滞在を直しているなら、ほかに続いているものはない
        val live = if (item.isOngoing) null else timeline.ongoingStay()?.takeIf { it.place?.placeId == placeId }?.segment?.let {
            VisitEntity(placeId = placeId, startTime = it.startTime, endTime = it.endTime, latitude = 0.0, longitude = 0.0)
        }
        return Visits(saved.filter { live == null || it.endTime <= live.startTime || it.startTime >= live.endTime } + listOfNotNull(live), live)
    }

    /**
     * 前に行った場所 [placeId] にする
     *
     * @return 場所が消されていれば null
     */
    suspend fun assignPlace(item: TimelineItem, placeId: Long, everyVisit: Boolean?): PlaceFix? {
        val target = timeline.getPlace(placeId) ?: return null
        return PlaceFix(listOf(if (everyVisit == true) moveVisits(item, target) else correct(item, target)))
    }

    /** 近くの施設 [facility] にする（その施設の場所があれば、それを使う。場所が消されていれば null） */
    suspend fun assignFacility(item: TimelineItem, facility: PoiCandidate, everyVisit: Boolean?, date: LocalDate): PlaceFix? {
        val (latitude, longitude) = item.position ?: return null
        val known = timeline.findFacilityPlace(latitude, longitude, facility)
        if (known != null) return assignPlace(item, known.placeId, everyVisit?.takeIf { known.placeId != item.placeId })
        val external = facility.externalRef(PoiSource.ofType(facility.type))
        renamable(item, everyVisit)?.let {
            val apart = it.poiName?.let { poi -> !PlaceKinds.isSameName(facility.name, poi) } == true
            return rename(item, it, NewPlace(facility.name, external = external), apart, date)
        }
        val (place, naming) = timeline.placeForFacility(latitude, longitude, item.startTime, facility)
        return PlaceFix(listOfNotNull(correct(item, place), naming))
    }

    /**
     * 新しい場所 [place] にする（滞在の位置が分からなければ null）
     *
     * 新しい場所を選んだのだから、自動で付いた施設とは別の場所。「〇〇の隣の家」のように施設の名前を含んでいても、名前からは推測しない。
     */
    suspend fun assignNew(item: TimelineItem, place: NewPlace, everyVisit: Boolean?, date: LocalDate): PlaceFix? {
        // 名前がなく、外す施設名もなければ、今の場所を直しても何も変わらないので、新しい場所を作る
        renamable(item, everyVisit)?.takeIf { place.name != null || it.poiName != null }?.let { return rename(item, it, place, apart = it.poiName != null, date) }
        val (latitude, longitude) = item.position ?: return null
        val made = timeline.createPlaceAt(latitude, longitude, stayStart = item.startTime)
        // 同じ位置なので、施設名を自動で調べさせると、違うと言われた施設がまた付いてしまう
        val apart = item.placeId?.let { timeline.getPlace(it) }?.let { it.poiDismissedAt != null || it.poiName != null } == true
        val naming = if (place == NewPlace() && !apart) null
        else timeline.renamePlace(made.placeId, place.name, place.category, place.external, true.takeIf { apart })
        return PlaceFix(listOfNotNull(correct(item, timeline.getPlace(made.placeId) ?: made), naming))
    }

    /** 元に戻す（戻せないものがあれば、そこで止めてわけを返す） */
    suspend fun revert(fix: PlaceFix): UndoResult.Blocked? {
        for (id in fix.edits) (timeline.undo(id) as? UndoResult.Blocked)?.let { return it }
        fix.mark?.let { timeline.clearConfirmations(listOf(it)) }
        return null
    }

    /** 名前を変えて済ませてよい、今の場所（今回だけ変えるなら null） */
    private suspend fun renamable(item: TimelineItem, everyVisit: Boolean?): PlaceEntity? {
        if (everyVisit == false) return null
        val place = item.placeId?.let { timeline.getPlace(it) } ?: return null
        if (everyVisit == true) return place
        if (place.name != null || place.category != PlaceEntity.CATEGORY_NONE) return null
        val visits = visits(item)
        // 訪問の記録に今回の滞在がなければ、ほかに来ていないとは言い切れない
        return place.takeIf { visits.all.any { item.overlaps(it.startTime, it.endTime) } && countOthers(item, visits) == 0 }
    }

    /** 今の場所 [place] の名前を変えて、別の場所として登録する（[apart] なら、自動取得した施設とは別の場所なので施設名を外す） */
    private suspend fun rename(item: TimelineItem, place: PlaceEntity, new: NewPlace, apart: Boolean, date: LocalDate): PlaceFix? {
        // 自宅・職場だった場所を別の場所にするなら、その種別も外す
        val category = when {
            new.category != PlaceEntity.CATEGORY_NONE -> new.category
            place.effectiveCategory == PlaceEntity.CATEGORY_HOME || place.effectiveCategory == PlaceEntity.CATEGORY_WORK -> PlaceEntity.CATEGORY_OTHER
            else -> place.category
        }
        val editId = timeline.renamePlace(place.placeId, new.name, category, new.external, true.takeIf { apart }) ?: return null
        // 場所を答えたのだから、この滞在の場所は確かめ終えた（自動で決めた場所として聞き直さない）
        val mark = if (item.isPlaceChosen) null else timeline.confirm(
            date, Confirmations.Target(ConfirmationEntity.VISIT, item.startTime, item.endTime, placeId = place.placeId)
        )
        return PlaceFix(listOf(editId), mark)
    }

    private suspend fun correct(item: TimelineItem, place: PlaceEntity): Long = timeline.correctVisits(
        correction(item, place), "${EditHistory.timeRangeLabel(item.startTime, item.endTime, clock.zone())}　${label(item)} → ${place.displayName}"
    )

    /** [item] と、同じ場所へのほかの訪問を、すべて [place] に移す（1件の編集になる。今もその場所にいるなら、これから伸びる分も移す） */
    private suspend fun moveVisits(item: TimelineItem, place: PlaceEntity): Long {
        val visits = visits(item)
        return timeline.correctVisits(
            visits.all.filterNot { item.overlaps(it.startTime, it.endTime) }.map { visit(it.startTime, it.endTime, place, openEnd = it === visits.live) } + correction(item, place),
            txt(R.string.moved_all_visits, label(item), countOthers(item, visits) + 1, place.displayName)
        )
    }

    private fun label(item: TimelineItem) = item.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME

    private fun correction(item: TimelineItem, place: PlaceEntity) = visit(item.startTime, item.endTime, place, item.isOngoing)

    private fun visit(start: Long, end: Long, place: PlaceEntity, openEnd: Boolean = false) = VisitEdit(
        TimeRange(start, end), listOf(VisitCorrectionEntity(startTime = start, endTime = end, placeId = place.placeId, openEnd = openEnd, createdAt = 0))
    )

    private fun TimelineItem.overlaps(start: Long, end: Long) = start < endTime && end > startTime

    private val TimelineItem.position: Pair<Double, Double>?
        get() = centerLatitude?.let { lat -> centerLongitude?.let { lon -> lat to lon } }

    private companion object {
        const val CHOICE_RADIUS_M = 1000.0
    }
}
