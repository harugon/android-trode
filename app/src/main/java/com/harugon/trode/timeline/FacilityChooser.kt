package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton

/** 近くの施設から、場所に自動で付ける名前を選んだ結果 */
sealed interface FacilityChoice {
    /** この施設の名前を付ける */
    data class Named(val facility: PoiCandidate) : FacilityChoice

    /** 近くに施設はあるが、どこにいたか決められない（名前を付けず、住所で表示する。[facilities] は近い順） */
    data class Held(val facilities: List<PoiCandidate>) : FacilityChoice

    /** 近くに施設がない */
    data object None : FacilityChoice
}

/**
 * 近くの施設から、場所に自動で付ける名前を選ぶ
 *
 * 一番近い施設がはっきり近いときだけ名前を付け、位置だけでは見分けられないときは付けない。
 * 間違った店の名前を記録に残すより、住所で表示してユーザーに選んでもらうほうがよいため。
 *
 * - 駅: 駅の構内や駅前の滞在は駅名で表すのが自然なので、検索先が駅を一番に選んだら、そのまま付ける
 * - 店の集まる場所（[ShopDensity]）: 隣の店や上下の階と見分けられないので、付けない
 * - ほかの施設との距離の差が小さい（[isClose]）: 付けない
 *
 * 位置は端末の外へ送らない（店の数も候補も、端末内の FSQ OS Places で調べる）。
 */
@Singleton
class FacilityChooser @Inject constructor(private val store: FsqPlacesStore, private val density: ShopDensity) {

    /** 検索先が返した [candidates]（優先する順）から、[latitude]・[longitude] を中心とする場所の名前を選ぶ */
    suspend fun choose(candidates: List<PoiCandidate>, latitude: Double, longitude: Double): FacilityChoice =
        choose(candidates) { density.isCrowded(latitude, longitude) }

    /**
     * 自動では名前を決めなかった場所 [place] の、近くの施設（近い順。決めなかったのでなければ空）
     *
     * 決めなかったことは保存せず、端末内のデータから求め直す（データがなければ、選ぶ候補も出せないので空）。
     */
    suspend fun heldFacilities(place: PlaceEntity): List<PoiCandidate> {
        if (!isUndecided(place) || !store.isAvailable) return emptyList()
        val radius = PlacePoiNamer.searchRadius(place)
        val rows = store.queryNearby(place.latitude, place.longitude, radius) ?: return emptyList()
        val candidates = FsqOsPlaces.toCandidates(rows, place.latitude, place.longitude, radius)
        return (choose(candidates, place.latitude, place.longitude) as? FacilityChoice.Held)?.facilities.orEmpty()
    }

    companion object {
        /**
         * 一番近い施設とほかの施設の、もっともらしさの差（対数）がこれより小さければ、見分けられないとみなす
         *
         * 約7倍の差。よく行く場所どうしを取り違えやすいとみなす差（Judgements.CLOSE_MARGIN）と同じ。
         * 例: 一番近い施設が 10m なら、ほかの施設が約41m より遠いときだけ名前を付ける。
         */
        const val CLOSE_MARGIN = 2.0

        internal suspend fun choose(candidates: List<PoiCandidate>, isCrowded: suspend () -> Boolean): FacilityChoice {
            val best = candidates.firstOrNull() ?: return FacilityChoice.None
            if (isStation(best.type)) return FacilityChoice.Named(best)
            val rivals = candidates.drop(1).filterNot { isSameFacility(it.name, best.name) }
            return if (rivals.any { isClose(best, it) } || isCrowded()) FacilityChoice.Held(candidates) else FacilityChoice.Named(best)
        }

        /** 調べたが名前を付けなかった、名前も種別もない場所か（断った場所・取り込んだだけの場所は除く） */
        internal fun isUndecided(place: PlaceEntity): Boolean =
            place.name.isNullOrBlank() && place.poiName.isNullOrBlank() && place.effectiveCategory == PlaceEntity.CATEGORY_NONE &&
                    place.poiAttemptedAt != null && place.poiDismissedAt == null && place.importedAt == null

        /** 滞在の中心のずれ（2次元の正規分布）を考えると、[best] と [other] のどちらにいたか見分けられないか */
        private fun isClose(best: PoiCandidate, other: PoiCandidate): Boolean {
            val sigma = PlaceMatcher.DEFAULT_VISIT_SIGMA_M
            return (other.distanceM * other.distanceM - best.distanceM * best.distanceM) / (2 * sigma * sigma) < CLOSE_MARGIN
        }

        /**
         * 同じ施設が別の名前で2つ入っているか（「見本カフェ」と「見本カフェ 駅前店」。どちらかがもう一方を含む）
         *
         * 別の支店（「見本カフェ 駅前店」と「見本カフェ 本町店」）は、別の施設とみなす。
         */
        private fun isSameFacility(a: String, b: String): Boolean {
            val x = normalize(a)
            val y = normalize(b)
            return x.isNotEmpty() && y.isNotEmpty() && (x in y || y in x)
        }

        private fun normalize(name: String): String =
            Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase().filter { it.isLetterOrDigit() }

        private fun isStation(type: String): Boolean =
            type.endsWith("=station") || type == OpenPoiApi.TYPE_PREFIX + "station" ||
                    type.startsWith(FsqOsPlaces.TYPE_PREFIX) && FsqOsPlaces.isStation(type)
    }
}
