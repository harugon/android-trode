package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.region.HomeCountry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録した場所のある国
 *
 * 日本だけの機能（鉄道・市区町村の塗り分け）と、国の塗り分けの、どちらを出すかを決めるのに使う。
 *
 * @property codes 国の符号（まだ記録がなければ空）
 * @property home ふだんの国（分からなければ null）
 */
data class Visited(val codes: Set<String>, val home: String?) {
    /** 日本の記録がある（まだ記録がなければ、ふだんの国で見る。分からなければ日本とみなす） */
    val japan: Boolean get() = if (codes.isEmpty()) home == null || home == CountryMap.JAPAN else CountryMap.JAPAN in codes

    /** 日本の外の記録がある（まだ記録がなければ、ふだんの国で見る） */
    val abroad: Boolean get() = if (codes.isEmpty()) !japan else codes.any { it != CountryMap.JAPAN }
}

@Singleton
class VisitedCountries @Inject constructor(
    private val placeDao: PlaceDao,
    private val countries: CountryFinder,
    private val home: HomeCountry
) {
    /** 記録を調べる前の仮の値 */
    fun initial(): Visited = Visited(emptySet(), home.code())

    fun observe(): Flow<Visited> = placeDao.observePlaces()
        .map { places -> Visited(places.mapNotNullTo(HashSet()) { countries.at(it.latitude, it.longitude) }, home.code()) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
}
