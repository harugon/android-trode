package com.harugon.trode.timeline

import com.harugon.trode.R
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.i18n.txt

/**
 * 通過した移動の手段（表示の名前とアイコンに使う）
 *
 * @property title 例: 横須賀線・車・歩行
 */
data class PassName(val title: String, val mode: MovementMode, val vehicleKind: VehicleKind? = null, val detail: ImportedTripTypes.Detail? = null)

/**
 * 移動の手段・路線の名前を、保存した記録から引く
 *
 * 優先順はタイムラインの表示と同じ（手で直した乗り物 > 飛行機・船とみなした判定 > Android Auto の接続 > 地図と照らし合わせた結果 > 取り込み元の種類 > 同じ区間の移動からの推定 > 移動手段）。
 *
 * @param estimates 同じ区間の移動からの推定（移動の始まりの時刻ごと。[SectionKinds.estimates]）
 */
class PassNames(
    private val routes: List<TripRouteEntity>,
    private val corrections: List<VehicleKindCorrectionEntity>,
    private val imported: List<ImportedSegmentEntity>,
    private val estimates: Map<Long, SectionEstimate> = emptyMap(),
    private val carLinks: CarLinks = CarLinks.NONE
) {
    fun of(pass: HerePass): PassName {
        if (pass.mode != MovementMode.VEHICLE) return PassName(pass.mode.label, pass.mode)
        val chosen = TripRoutes.correctedVehicle(corrections, pass.start, pass.end)
        val sure = chosen?.kind ?: pass.craft ?: carLinks.kindOf(pass.start, pass.end)
        val route = TripRoutes.findRecord(routes, pass.start, pass.end)?.let(TripRoutes::routeOf)
            ?.takeIf { sure == null || it.kind == sure }
        val source = imported.firstOrNull { it.startTime < pass.end && it.endTime > pass.start }
        // 手段・乗り物を手で直したら、タイムライン・統計と同じく、取り込み元の種類には戻さない
        val type = source?.takeIf { !pass.isModeCorrected && chosen == null }?.let { ImportedTripTypes.of(it.sourceType) }?.takeIf { sure == null || it.vehicleKind == sure }
        val known = sure ?: route?.kind ?: type?.vehicleKind
        // 取り込んだ移動は、乗り物を取り込み元が決めている（飛行機・船などを電車や車と推定しない）
        val estimated = if (known == null && source == null) estimates[pass.start]?.kind else null
        // 通った路線が1つに決まる電車だけ、路線の名前を出す（乗り換えのある移動は、どの路線で通ったか分からない）
        val line = route?.takeIf { it.kind == VehicleKind.TRAIN }?.names?.singleOrNull()
        val detail = chosen?.detail ?: type?.detail
        val title = line ?: detail?.label ?: known?.label ?: estimated?.let { txt(R.string.estimated, it.label) } ?: txt(R.string.vehicle)
        return PassName(title, pass.mode, known ?: estimated, detail)
    }

    companion object {
        /** 1日の通過を1行で表す（例: 横須賀線で通過・車で2回通過・横須賀線ほかで3回通過） */
        fun summary(names: List<PassName>): String {
            val titles = names.map { it.title }.distinct()
            val how = titles.first() + if (titles.size > 1) txt(R.string.and_others_2) else ""
            return if (names.size == 1) txt(R.string.passed_by, how) else txt(R.string.passed_times_by, how, names.size)
        }
    }
}
