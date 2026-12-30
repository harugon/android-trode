package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.i18n.txt

/**
 * 場所タブの1行（期間の中の訪問の集計）
 *
 * @property visitCount 訪問の回数（0時で切れた訪問はつなげて1回に数える）
 * @property lastVisitAt 最後にいた時刻（訪問の終わり）
 * @property kind 施設の種類から決めた種類（分からない・自宅・職場は null）
 */
data class PlaceListing(
    val place: PlaceEntity,
    val visitCount: Int,
    val totalDurationMs: Long,
    val lastVisitAt: Long,
    val kind: PlaceKind?
) {
    /** 名前の分からない場所か（[PlaceDirectory.isUnnamed]） */
    val unnamed: Boolean get() = PlaceDirectory.isUnnamed(place)
}

/** 場所タブで集計する期間 */
enum class PlacesPeriod(@param:StringRes private val labelRes: Int, val days: Long?) {
    MONTH(R.string.n30_days, 30),
    YEAR(R.string.n1_year, 365),
    ALL(R.string.all_time, null);

    val label: String get() = txt(labelRes)
}

/** 場所タブの並べ方 */
enum class PlaceSort(@param:StringRes private val labelRes: Int) {
    RECENT(R.string.recent),
    VISITS(R.string.visits),
    DURATION(R.string.total_time);

    val label: String get() = txt(labelRes)
}

/**
 * 場所タブの絞り込み（どちらも null / false なら、すべて）
 *
 * @property unnamedOnly 名前の分からない場所だけ（名前を付けて回る用）
 * @property kind 施設の種類
 * @property city 市区町村（[City.key]。例: 岐阜県岐阜市）
 */
data class PlaceFilter(val unnamedOnly: Boolean = false, val kind: PlaceKind? = null, val city: String? = null) {
    val isAll: Boolean get() = !unnamedOnly && kind == null && city == null
}

/**
 * 場所タブの一覧を作る（集計・絞り込み・並べ替え）
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PlaceDirectory {

    /**
     * 名前の分からない場所か
     *
     * 自分で付けた名前・施設の名前（断っていないもの）がなく、自宅・職場でもない場所。住所しか出せない場所は
     * 名前を付ける候補にする。
     */
    fun isUnnamed(place: PlaceEntity): Boolean {
        if (!place.name.isNullOrBlank()) return false
        if (PlaceEntity.categoryLabel(place.effectiveCategory) != null) return false
        val poi = place.poiName?.takeIf { place.poiDismissedAt == null }
        return poi.isNullOrBlank()
    }

    /**
     * 場所ごとに訪問を集計する（期間に訪問のない場所は入れない）
     *
     * 期間の始まり [since] をまたぐ訪問は、期間の中の分だけを合計に入れる（1回とは数える）。
     * ちょうど [since] に終わった訪問は期間の外とする。
     *
     * @param visits 期間にかかる訪問（0時で切れたまま。場所ごとにつなげてから数える。期間の前の訪問が混じっていてもよい）
     * @param since 期間の始まり（全期間なら [Long.MIN_VALUE]）
     */
    fun listings(places: List<PlaceEntity>, visits: List<VisitEntity>, since: Long = Long.MIN_VALUE): List<PlaceListing> {
        val byId = places.associateBy { it.placeId }
        return visits.groupBy { it.placeId }.mapNotNull { (placeId, own) ->
            val place = byId[placeId] ?: return@mapNotNull null
            // つなげてから切る（0時で切れた訪問の後ろ半分だけが期間に入っても、1回の訪問として数える）
            val inPeriod = PlaceHistories.join(own).filter { it.endTime > since }
            if (inPeriod.isEmpty()) return@mapNotNull null
            PlaceListing(
                place = place,
                visitCount = inPeriod.size,
                totalDurationMs = inPeriod.sumOf { it.endTime - maxOf(it.startTime, since) },
                lastVisitAt = inPeriod.maxOf { it.endTime },
                kind = PlaceKinds.of(place)
            )
        }
    }

    /** 絞り込む */
    fun filter(listings: List<PlaceListing>, filter: PlaceFilter): List<PlaceListing> =
        listings.filter { l ->
            (!filter.unnamedOnly || l.unnamed) && (filter.kind == null || l.kind == filter.kind) &&
                    (filter.city == null || PlaceCities.cityOf(l.place.address)?.key == filter.city)
        }

    /** 並べ替える（同じなら名前の順） */
    fun sort(listings: List<PlaceListing>, sort: PlaceSort): List<PlaceListing> {
        val primary: Comparator<PlaceListing> = when (sort) {
            PlaceSort.RECENT -> compareByDescending { it.lastVisitAt }
            PlaceSort.VISITS -> compareByDescending<PlaceListing> { it.visitCount }.thenByDescending { it.totalDurationMs }
            PlaceSort.DURATION -> compareByDescending { it.totalDurationMs }
        }
        return listings.sortedWith(primary.thenBy { it.place.displayName }.thenBy { it.place.placeId })
    }

    /** 期間の場所にある種類と、その場所の数（多い順。絞り込みの候補） */
    fun kindsIn(listings: List<PlaceListing>): List<Pair<PlaceKind, Int>> =
        listings.mapNotNull { it.kind }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<PlaceKind, Int>> { it.value }.thenBy { it.key.ordinal })
            .map { it.key to it.value }
}
