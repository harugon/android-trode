package com.harugon.trode.ui

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.EditHistory
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineRepository

/**
 * 滞在先の選び直し（タイムラインと「記録の確認」の、どちらから直しても同じ動きにする）
 *
 * 滞在は [TimelineItem] で受け取る。お知らせと元に戻す操作の見せ方は、画面ごとの ViewModel が決める。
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

    /**
     * 滞在先を選び直す（[placeId] が null なら、滞在の位置に新しい場所を作る）
     *
     * @return 編集の ID（場所が消されていれば null）
     */
    suspend fun assignPlace(item: TimelineItem, placeId: Long?): Long? {
        val target = placeId ?: item.position?.let { (lat, lon) -> timeline.createPlaceAt(lat, lon, stayStart = item.startTime).placeId } ?: return null
        return correct(item, timeline.getPlace(target) ?: return null)
    }

    /**
     * 滞在先を、近くの施設 [facility] にする（その施設の場所がなければ作る）
     *
     * @return 編集の ID（すべて元に戻すと、付けた名前も外れる）
     */
    suspend fun assignFacility(item: TimelineItem, facility: PoiCandidate): List<Long> {
        val (latitude, longitude) = item.position ?: return emptyList()
        val (place, naming) = timeline.placeForFacility(latitude, longitude, item.startTime, facility)
        return listOfNotNull(correct(item, place), naming)
    }

    private suspend fun correct(item: TimelineItem, place: PlaceEntity): Long = timeline.correctVisits(
        TimeRange(item.startTime, item.endTime),
        listOf(VisitCorrectionEntity(startTime = item.startTime, endTime = item.endTime, placeId = place.placeId, openEnd = item.isOngoing, createdAt = 0)),
        "${EditHistory.timeRangeLabel(item.startTime, item.endTime, clock.zone())}　${item.placeName ?: PlaceEntity.UNKNOWN_PLACE_NAME} → ${place.displayName}"
    )

    private val TimelineItem.position: Pair<Double, Double>?
        get() = centerLatitude?.let { lat -> centerLongitude?.let { lon -> lat to lon } }

    private companion object {
        const val CHOICE_RADIUS_M = 1000.0
    }
}
