package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.PressureSampleStore
import javax.inject.Inject
import kotlin.math.abs

/** 近くにある店を、自動では当てはめない・当てはめても確かめるわけ */
enum class PlaceHold {
    /** 前にその店を選んだ滞在と、いた高さが違う（同じ建物の下で待っていただけ、など） */
    HEIGHT,

    /** 前にその店を選んだ滞在と、見えた Wi-Fi がまったく違う（これだけでは外さず、合っているかを聞く） */
    WIFI,

    /** 駅の近くや店の集まる場所で、その店にいたと決める手がかりが足りない */
    CROWDED
}

/**
 * 位置だけでは決められない滞在（駅ナカ・高層ビル・地下街）の場所を絞り込む純粋なロジック
 *
 * 候補の選び方（PlaceMatcher の点）はそのままにし、その前に候補から外すものだけを決める。自宅・職場と、店の名前の付いていない場所は
 * 高さや混み具合では外さない。ユーザーが決めた滞在（「正しい」・滞在先の選び直し）には使わない。
 *
 * - 高さ: 店を選んだ滞在の高さ（前後の気圧との差）が分かり、この滞在の高さと [HEIGHT_DIFF_HPA] 以上違えば外す。
 *   どちらも地上からはっきり離れた同じ高さなら、その店を優先する
 * - Wi-Fi: 店を選んだ滞在とこの滞在で見えた機器が、はっきり似ていて、ほかの場所とは似ていなければ、その場所を優先する。
 *   ほとんど重ならなくても外さず、合っているかを聞く
 * - 店の集まる場所: 決める手がかり（[isSupported]）がない店は外す。ほかに候補がなければ、名前のない場所（住所）になる
 * - 名前のない場所: 滞在先を直して作った場所などが、長さのまったく違う滞在を、ほかの候補から奪わないようにする
 *
 * @param stayHeights 滞在の高さ（始まりの時刻ごと。hPa。上にいるほど小さい）
 * @param placeHeights 店を選んだ、ほかの滞在の高さ（滞在の始まりの時刻ごと・場所ごと）
 * @param wifi 場所ごとに、選んだ滞在と見えた Wi-Fi がどれだけ似ているか（滞在の始まりの時刻ごと。0〜1。比べられた場所だけ）
 * @param crowded 店の集まる場所での滞在（始まりの時刻）
 */
class PlaceContext(
    private val stayHeights: Map<Long, Double> = emptyMap(),
    private val placeHeights: Map<Long, Map<Long, List<Double>>> = emptyMap(),
    private val crowded: Set<Long> = emptySet(),
    private val wifi: Map<Long, Map<Long, Double>> = emptyMap()
) {
    /** 滞在 [stay] の候補 [candidates] のうち、自動で当てはめてよいもの */
    fun narrow(candidates: List<PlaceEntity>, stay: TimeRange, ongoing: Boolean, priors: PlacePriors): List<PlaceEntity> {
        // 見えた Wi-Fi が違うだけでは外さない（確認の候補には出す。似かたの基準を、まだ実際の記録で確かめていないため）
        val open = candidates.filter { hold(it, stay, ongoing, priors).let { hold -> hold == null || hold == PlaceHold.WIFI } }
        val sameHeight = open.filter { isShop(it) && matchesHeight(it.placeId, stay) }
        // 同じ階の店どうしは高さでは見分けられないので、Wi-Fi が似ている場所を先にする
        val preferred = open.filter { matchesWifi(it.placeId, stay) }.ifEmpty { sameHeight }
        val rest = if (preferred.isEmpty()) open else open.filter { it in preferred || isEveryday(it) }
        return rest.filterNot { isStray(it, stay, ongoing, priors) }.ifEmpty { rest }
    }

    /** 場所 [place] を滞在 [stay] に自動では当てはめない（[PlaceHold.WIFI] なら、当てはめても確かめる）わけ（なければ null） */
    fun hold(place: PlaceEntity, stay: TimeRange, ongoing: Boolean, priors: PlacePriors): PlaceHold? = when {
        !isShop(place) -> null
        heightGap(place.placeId, stay)?.let { it >= HEIGHT_DIFF_HPA } == true -> PlaceHold.HEIGHT
        stay.start in crowded && !matchesHeight(place.placeId, stay) && !matchesWifi(place.placeId, stay) && !isSupported(place.placeId, stay, ongoing, priors) -> PlaceHold.CROWDED
        wifi[stay.start]?.get(place.placeId)?.let { it <= WIFI_DIFFERENT } == true -> PlaceHold.WIFI
        else -> null
    }

    /** その店を選んだ滞在のうち、いちばん近い高さとの差（hPa。どちらかの高さが分からなければ null） */
    fun heightGap(placeId: Long, stay: TimeRange): Double? {
        val height = stayHeights[stay.start] ?: return null
        return placeHeights[stay.start]?.get(placeId)?.minOfOrNull { abs(it - height) }
    }

    private fun matchesHeight(placeId: Long, stay: TimeRange): Boolean {
        val height = stayHeights[stay.start]?.takeIf { abs(it) >= DISTINCT_HPA } ?: return false
        return placeHeights[stay.start]?.get(placeId).orEmpty().any { abs(it) >= DISTINCT_HPA && abs(it - height) < HEIGHT_DIFF_HPA }
    }

    /** 見えた Wi-Fi が、その場所を選んだ滞在とはっきり似ていて、ほかのどの場所ともそれほど似ていないか */
    fun matchesWifi(placeId: Long, stay: TimeRange): Boolean {
        val found = wifi[stay.start] ?: return false
        val similarity = found[placeId] ?: return false
        return similarity >= WIFI_SAME && found.all { (id, other) -> id == placeId || other <= similarity - WIFI_MARGIN }
    }

    /** 同じくらいの長さの滞在で、その店を [MIN_CHOSEN] 回以上選んだか、[MIN_VISITS] 回以上訪れている */
    private fun isSupported(placeId: Long, stay: TimeRange, ongoing: Boolean, priors: PlacePriors): Boolean =
        priors.chosen(placeId, stay).count { isSimilar(it, stay, ongoing) } >= MIN_CHOSEN ||
                priors.stays(placeId).count { isSimilar(it, stay, ongoing) } >= MIN_VISITS

    /** 名前も種別もなく、同じくらいの長さの滞在が1つもない場所 */
    private fun isStray(place: PlaceEntity, stay: TimeRange, ongoing: Boolean, priors: PlacePriors): Boolean =
        place.name.isNullOrBlank() && place.poiName.isNullOrBlank() && !isEveryday(place) &&
                priors.stays(place.placeId).none { isSimilar(it, stay, ongoing) }

    companion object {
        /** 別の高さとみなす気圧の差（hPa。約17m。大きな店の中の階の違いでは外さない） */
        const val HEIGHT_DIFF_HPA = 2.0

        /** 地上からはっきり離れた高さとみなす気圧の差（hPa。約25m） */
        const val DISTINCT_HPA = 3.0

        /** 見えた Wi-Fi の似かたが、これ以上なら同じ場所・これ以下なら別の場所とみなす（間は、どちらとも決めない） */
        const val WIFI_SAME = 0.5
        const val WIFI_DIFFERENT = 0.1

        /** 同じ場所とみなすのに要る、ほかの場所との似かたの差 */
        const val WIFI_MARGIN = 0.2

        /** 長さの比がこれ以下なら、同じくらいの長さとみなす */
        const val SIMILAR_RATIO = 3
        const val MIN_CHOSEN = 2
        const val MIN_VISITS = 3

        /** この数以上の店が候補にあれば、店の集まる場所とみなす */
        const val CROWD_SHOPS = 2

        internal fun isEveryday(place: PlaceEntity) =
            place.effectiveCategory == PlaceEntity.CATEGORY_HOME || place.effectiveCategory == PlaceEntity.CATEGORY_WORK

        /** ユーザーが名前を付けた場所（自宅・職場と駅を除く） */
        fun isShop(place: PlaceEntity): Boolean =
            !place.name.isNullOrBlank() && !isEveryday(place) && !place.name.trim().endsWith("駅") &&
                    place.externalPlaceType?.contains("station") != true

        /** 続いている滞在はまだ伸びるので、短いことは違いとみなさない */
        internal fun isSimilar(other: TimeRange, stay: TimeRange, ongoing: Boolean): Boolean {
            val a = other.end - other.start
            val b = stay.end - stay.start
            return a <= b * SIMILAR_RATIO && b <= a * SIMILAR_RATIO || ongoing && b < a
        }
    }
}

/** [PlaceContext] を、気圧と Wi-Fi の記録・同梱の駅の一覧・端末内の施設データから作る（読むだけで、何も保存せず、何も送らない） */
class PlaceMatching @Inject constructor(
    private val pressure: PressureSampleStore,
    private val stations: StationIndex,
    private val density: ShopDensity,
    val wifi: WifiEvidenceSource
) {
    /** 滞在 [stays] の場所を選ぶのに使う手がかり（候補に店のない滞在では、何も読まない） */
    suspend fun context(stays: List<VisitSegment>, places: List<PlaceEntity>, priors: PlacePriors): PlaceContext {
        val stayHeights = HashMap<Long, Double>()
        val placeHeights = HashMap<Long, Map<Long, List<Double>>>()
        val crowded = HashSet<Long>()
        val similar = HashMap<Long, Map<Long, Double>>()
        for (stay in stays) {
            if (stay.placeId != null || stay.latitude.isNaN() || stay.longitude.isNaN()) continue
            val range = TimeRange(stay.startTime, stay.endTime)
            val near = PlaceMatcher.near(stay.latitude, stay.longitude, places).map { it.first }
            val shops = near.filter(PlaceContext::isShop)
            if (shops.isEmpty()) continue
            if (shops.size >= PlaceContext.CROWD_SHOPS || stations.isNear(stay.latitude, stay.longitude, STATION_M) ||
                shops.any { density.isCrowded(it.latitude, it.longitude) }
            ) crowded += stay.startTime
            // この滞在そのものは根拠にしない（同じ店の別の滞在が同じ日にあれば、そちらは使う）
            fun chosen(place: PlaceEntity) = priors.chosen(place.placeId, range).sortedByDescending { it.start }.take(MAX_CHOSEN)
            wifi.similarities(stay, near.filterNot(PlaceContext::isEveryday).associateWith(::chosen)).takeIf { it.isNotEmpty() }?.let { similar[stay.startTime] = it }
            val heights = shops.associate { shop -> shop.placeId to chosen(shop).mapNotNull { heightOf(it) } }.filterValues { it.isNotEmpty() }
            if (heights.isNotEmpty()) placeHeights[stay.startTime] = heights
            if (heights.isNotEmpty()) heightOf(range)?.let { stayHeights[stay.startTime] = it }
        }
        return PlaceContext(stayHeights, placeHeights, crowded, similar)
    }

    private suspend fun heightOf(range: TimeRange): Double? {
        if (range.end - range.start > PressureEvidence.MAX_HEIGHT_MS) return null
        val margin = PressureEvidence.BASELINE_MAX_AGE_MS
        return PressureEvidence.of(pressure.getBetween(range.start - margin, range.end + margin))?.heightDuring(range.start, range.end)
    }

    private companion object {
        /** 駅の近くとみなす距離（メートル。大きな駅では、駅ビルの店からホームの中心まで離れている） */
        const val STATION_M = 200.0

        /** 高さと Wi-Fi を比べる、店を選んだ滞在の数（新しい順） */
        const val MAX_CHOSEN = 5
    }
}
