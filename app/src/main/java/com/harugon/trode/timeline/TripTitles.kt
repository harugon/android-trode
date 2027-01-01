package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentDao
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionDao
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import javax.inject.Inject

/**
 * 移動の名前を、タイムラインの一覧に出ているもの（TimelineItem.tripTitle）とそろえる
 *
 * 優先順は一覧と同じ（手で直した乗り物 > 推定した移動 > 取り込み元の細かい種類 > Android Auto の接続 > 地図と照らし合わせた結果 >
 * 同じ区間の移動からの推定 > 移動手段）。
 */
object TripTitles {

    /** その日の、移動の乗り物を決める記録 */
    class Evidence(
        val routes: List<TripRouteEntity> = emptyList(),
        val corrections: List<VehicleKindCorrectionEntity> = emptyList(),
        val imported: List<ImportedSegmentEntity> = emptyList(),
        val carLinks: CarLinks = CarLinks.NONE
    )

    /** [trip] の名前（乗り物がまだ分からなければ null。[Evidence] だけでは決められず、同じ区間の移動からの推定を見る） */
    fun known(trip: TripSegment, evidence: Evidence): String? {
        val isVehicle = trip.mode == MovementMode.VEHICLE
        if (isVehicle && trip.inference != TripInference.UNDERGROUND) {
            TripRoutes.correctedVehicle(evidence.corrections, trip.startTime, trip.endTime)?.let { return it.label }
        }
        trip.inference?.let { return it.label }
        val type = ImportedTripTypes.of(ImportedTimeline.source(evidence.imported, trip.startTime, trip.endTime, isVisit = false)?.sourceType)
            ?.takeIf { !trip.isCorrected }
        if (!isVehicle) return type?.detail?.label ?: trip.mode.label
        // 飛行機・船は地図と照らし合わせない（前に調べた結果も使わない）
        val found = trip.craft ?: evidence.carLinks.kindOf(trip.startTime, trip.endTime)
            ?: TripRoutes.findRecord(evidence.routes, trip.startTime, trip.endTime)?.let(TripRoutes::routeOf)?.kind
        val usable = type?.takeIf { found == null || it.vehicleKind == found }
        return usable?.detail?.label ?: (found ?: usable?.vehicleKind)?.label
    }
}

/**
 * 書き出し・Webhook で、移動に一覧と同じ名前を付ける（[TripSegment.title]）
 *
 * 読むだけで、地図への問い合わせはしない（まだ調べていない移動は、一覧と同じく「車/電車」のまま）。
 */
class TripTitler @Inject constructor(
    private val sectionKinds: SectionKindRepository,
    private val correctionDao: VehicleKindCorrectionDao,
    private val importedSegmentDao: ImportedSegmentDao
) {
    /** 1回の書き出し・送信の間だけ使う（同じ区間の推定の根拠は何日分も読むので、要るときに1回だけ読んで使い回す） */
    inner class Session internal constructor() {
        private var sections: SectionKinds? = null

        /** 1日分の区間 [entries]（古い順。推定は前後の滞在を見るので、その日のすべて）の移動に名前を付ける */
        suspend fun title(entries: List<TimelineEntry>): List<TimelineEntry> {
            if (entries.none { it.segment is TripSegment }) return entries
            val start = entries.first().segment.startTime
            val end = entries.maxOf { it.segment.endTime }
            val evidence = TripTitles.Evidence(
                sectionKinds.savedRoutes(start, end),
                correctionDao.getOverlapping(start, end),
                importedSegmentDao.getBetween(start, end),
                CarLinks(correctionDao.getCarLinks(start, end))
            )
            val titles = entries.map { entry -> (entry.segment as? TripSegment)?.let { TripTitles.known(it, evidence) } }
            // 取り込んだ日の移動は、乗り物を取り込み元が決めている（電車や車と推定しない）
            val isOpen = evidence.imported.isEmpty() && entries.withIndex().any { (i, entry) -> entry.segment is TripSegment && titles[i] == null }
            val estimates = if (isOpen) (sections ?: sectionKinds.load().also { sections = it }).estimates(entries) else emptyMap()
            return entries.mapIndexed { i, entry ->
                val trip = entry.segment as? TripSegment ?: return@mapIndexed entry
                entry.copy(segment = trip.copy(title = titles[i] ?: estimates[trip.startTime]?.kind?.label ?: trip.mode.label))
            }
        }
    }

    fun session(): Session = Session()
}
