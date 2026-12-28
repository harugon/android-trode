package com.harugon.trode.timeline

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 店の集まる場所か（駅から離れたビル・地下街・商店街も見分ける）
 *
 * 端末内の FSQ OS Places だけを数え、位置を外へ送らない。データがなければ、集まっていないとみなす（駅の近くか、名前を付けた店の数で決める）。
 */
@Singleton
class ShopDensity @Inject constructor(private val store: FsqPlacesStore) {
    /** 数えた結果（店の位置は変わらないので、タイムラインを計算し直すたびには数えない） */
    private val counted = ConcurrentHashMap<Triple<Double, Double, FsqDataInfo?>, Boolean>()

    /** 店のまわり [RADIUS_M] メートル以内に、飲食店・小売店が [MIN_SHOPS] 件以上あるか */
    suspend fun isCrowded(latitude: Double, longitude: Double): Boolean {
        if (!store.isAvailable) return false
        val key = Triple(latitude, longitude, store.info.value)
        counted[key]?.let { return it }
        val rows = store.queryNearby(latitude, longitude, RADIUS_M) ?: return false
        return isCrowded(rows, latitude, longitude).also { counted[key] = it }
    }

    companion object {
        /** 数える広さ（メートル。滞在の候補を探す広さと同じ） */
        const val RADIUS_M = 80.0

        /**
         * 店の集まる場所とみなす数
         *
         * 2026年11月版で数えると、銀座・渋谷・栄・商店街は72〜545件、地方都市の駅前・アーケードは17〜21件、住宅街と郊外の道沿いは2件以下。
         */
        const val MIN_SHOPS = 20

        internal fun isCrowded(rows: List<FsqOsPlaces.Row>, latitude: Double, longitude: Double): Boolean = rows.count { row ->
            FsqOsPlaces.topCategoryOf(FsqOsPlaces.typeOf(row.category?.substringBefore('>'))) in SHOPS &&
                    GeoMath.distance(latitude, longitude, row.latitude, row.longitude) <= RADIUS_M
        } >= MIN_SHOPS

        private val SHOPS = setOf("dining_and_drinking", "retail")
    }
}
