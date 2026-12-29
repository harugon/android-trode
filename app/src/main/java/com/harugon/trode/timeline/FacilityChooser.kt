package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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
 * 決められなかったときの候補は、場所と一緒に保存して確かめるときに出す（[encode]・[heldFacilities]）。
 * 検索先ごとに載っている施設が違い、外の検索先なら調べ直すたびに位置を送ることになるので、後から求め直さない。
 *
 * ここから位置を端末の外へは送らない（店の数は、端末内の FSQ OS Places で数える）。
 */
@Singleton
class FacilityChooser @Inject constructor(private val density: ShopDensity) {

    /** 検索先が返した [candidates]（優先する順）から、[latitude]・[longitude] を中心とする場所の名前を選ぶ */
    suspend fun choose(candidates: List<PoiCandidate>, latitude: Double, longitude: Double): FacilityChoice =
        choose(candidates) { density.isCrowded(latitude, longitude) }

    companion object {
        /**
         * 一番近い施設とほかの施設の、もっともらしさの差（対数）がこれより小さければ、見分けられないとみなす
         *
         * 約2.7倍の差。例: 一番近い施設が 10m なら、ほかの施設が 30m 以上離れているときだけ名前を付ける。
         *
         * 端末内の施設データの店にいたことにして、測位を 8〜20m ずらすと、80m 以内の店が4件以下のところでは、2.0 だと3分の1ほどにしか
         * 名前が付かない。1.0 なら約半分に付き、間違いは5%まで。店の多いところでは、どちらでもほとんど付かない。
         */
        const val CLOSE_MARGIN = 1.0

        /**
         * 決めなかったときに残しておく候補の数（選ぶ画面で続きを開くと、ここまで出せる）
         *
         * 駅前や繁華街では、いた店が近い順の数件に入らないことが多いので、多めに残す。
         */
        const val MAX_KEPT = 30

        private val json = Json { ignoreUnknownKeys = true }

        /** 決めなかった候補 [facilities] を、場所に保存する形にする（検索先は施設の種類の書式で分かる。[PoiSource.ofType]） */
        internal fun encode(facilities: List<PoiCandidate>): String = json.encodeToString(facilities.take(MAX_KEPT))

        /** 自動では名前を決めなかった場所 [place] の、そのときの候補（優先する順。決めなかったのでなければ空） */
        internal fun heldFacilities(place: PlaceEntity): List<PoiCandidate> {
            val saved = place.poiHeld?.takeIf { isUndecided(place) } ?: return emptyList()
            return try {
                json.decodeFromString<List<PoiCandidate>>(saved).map { it.copy(isHeld = true) }
            } catch (_: SerializationException) {
                emptyList()
            }
        }

        internal suspend fun choose(candidates: List<PoiCandidate>, isCrowded: suspend () -> Boolean): FacilityChoice {
            val best = candidates.firstOrNull() ?: return FacilityChoice.None
            if (isStation(best.type)) return FacilityChoice.Named(best)
            val rivals = candidates.drop(1).filterNot { isSameFacility(it, best) }
            return if (rivals.any { isClose(best, it) } || isCrowded()) FacilityChoice.Held(candidates) else FacilityChoice.Named(best)
        }

        /** 名前も種別もないままの場所か（自動の施設名を断った場所・取り込んだだけの場所は除く） */
        private fun isUndecided(place: PlaceEntity): Boolean =
            place.name.isNullOrBlank() && place.poiName.isNullOrBlank() && place.effectiveCategory == PlaceEntity.CATEGORY_NONE &&
                    place.poiDismissedAt == null && place.importedAt == null

        /** 滞在の中心のずれ（2次元の正規分布）を考えると、[best] と [other] のどちらにいたか見分けられないか */
        private fun isClose(best: PoiCandidate, other: PoiCandidate): Boolean {
            val sigma = PlaceMatcher.DEFAULT_VISIT_SIGMA_M
            return (other.distanceM * other.distanceM - best.distanceM * best.distanceM) / (2 * sigma * sigma) < CLOSE_MARGIN
        }

        /**
         * 同じ施設が2つ入っているか（同じ名前か、「見本カフェ」と「見本カフェ 駅前店」のように、支店名が付いただけのもの）
         *
         * 名前の一部が同じだけでは決めない。「見本スーパー」と「見本スーパー銀行」は別の施設なので、
         * 支店名を除いて同じ名前で、施設の種類も同じときだけ同じとみなす。別の支店どうしは別の施設とする。
         * 施設の ID は、同じ施設が2つ入っていても別々に付くので、手がかりにならない。
         * 迷うときは別の施設とみなす（名前を付けずに確かめるだけで、間違った名前は残らない）。
         */
        private fun isSameFacility(a: PoiCandidate, b: PoiCandidate): Boolean {
            val x = normalize(a.name)
            val y = normalize(b.name)
            if (x.isEmpty() || y.isEmpty()) return false
            if (x == y) return true
            val (short, long) = if (x.length < y.length) x to y else y to x
            return a.type == b.type && !a.type.endsWith(UNKNOWN_TYPE) && long.startsWith(short) && long.endsWith(BRANCH_SUFFIX)
        }

        /** 支店名の終わり（駅前店・本町支店など） */
        private const val BRANCH_SUFFIX = "店"

        /** 検索先が種類を返さなかった施設（fsq:unknown・openpoi:unknown） */
        private const val UNKNOWN_TYPE = ":unknown"

        private fun normalize(name: String): String =
            Normalizer.normalize(name, Normalizer.Form.NFKC).lowercase().filter { it.isLetterOrDigit() }

        private fun isStation(type: String): Boolean =
            type.endsWith("=station") || type == OpenPoiApi.TYPE_PREFIX + "station" ||
                    type.startsWith(FsqOsPlaces.TYPE_PREFIX) && FsqOsPlaces.isStation(type)
    }
}
