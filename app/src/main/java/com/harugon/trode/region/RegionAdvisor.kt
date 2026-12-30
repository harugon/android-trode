package com.harugon.trode.region

import android.content.Context
import android.location.LocationManager
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.CountryMap
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.PoiSource
import com.harugon.trode.timeline.TimelineSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** 施設名を調べるために勧めること */
sealed interface RegionSuggestion {
    val country: String

    /**
     * 地域データを入れる
     *
     * @property packs その国のパック（経度で分けた国は、まだ行った場所が分からなければ全部を挙げ、ユーザーに選んでもらう）
     * @property certain どれが要るか分かっているか（false なら、初めは何も選んでおかない）
     */
    data class Install(override val country: String, val packs: List<RegionPack>, val certain: Boolean) : RegionSuggestion

    /** データを用意していない国なので、OpenStreetMap で調べる（座標を送ることへの同意を取る） */
    data class UseOpenStreetMap(override val country: String) : RegionSuggestion
}

/**
 * ユーザーのふだんの国と、記録した場所のある国から、要る地域データを決める
 *
 * 勧めるだけで、受け取りも送信も始めない。「あとで」と答えたものは、もう勧めない（設定 → 地域データ からいつでも選べる）。
 */
@Singleton
class RegionAdvisor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: RegionCatalog,
    private val packs: RegionPacks,
    private val settings: TimelineSettingsStore,
    private val store: FsqPlacesStore,
    private val placeDao: PlaceDao,
    private val countries: CountryFinder,
    private val home: HomeCountry
) {
    /** ある国にいたことと、その経度（分からなければ空） */
    data class Presence(val country: String, val longitudes: List<Double>)

    private val prefs = context.getSharedPreferences("region_prompt", Context.MODE_PRIVATE)

    /**
     * いま勧めること（なければ null）
     *
     * @param here 端末の最後の位置（緯度・経度。初回の案内で、まだ記録がないときに使う）
     */
    suspend fun suggest(here: Pair<Double, Double>? = null): RegionSuggestion? = withContext(Dispatchers.Default) {
        // 自分で外の検索先を選んだ人・施設名を付けない人には勧めない
        if (!settings.poiLookupEnabled.value || settings.poiSource.value != PoiSource.FSQ_OS_PLACES) return@withContext null
        val manual = store.manual.value?.let { it.country ?: CountryMap.JAPAN }
        suggest(
            presences(here), catalog,
            has = { pack -> packs.status(pack).let { it.file != null || it.download != null } },
            skip = { country -> country == manual },
            declined = declined(),
            osmAllowed = settings.osmFallback.value
        )
    }

    /** ふだんの国を先頭に、行った国を場所の多い順に並べる */
    suspend fun presences(here: Pair<Double, Double>? = null): List<Presence> = withContext(Dispatchers.Default) {
        val points = placeDao.getPlaces().filter { it.importedAt == null }.map { it.latitude to it.longitude } + listOfNotNull(here)
        val visited = points.mapNotNull { (lat, lng) -> countries.at(lat, lng)?.let { it to lng } }.groupBy({ it.first }, { it.second })
        val homeCode = home.code()
        buildList {
            homeCode?.let { add(Presence(it, visited[it].orEmpty())) }
            visited.entries.filter { it.key != homeCode }.sortedByDescending { it.value.size }.forEach { add(Presence(it.key, it.value)) }
        }
    }

    /**
     * 勧めたことを受け入れた
     *
     * @param chosen 入れるパック（[RegionSuggestion.Install] のとき）
     */
    fun accept(suggestion: RegionSuggestion, chosen: Collection<RegionPack>, allowMetered: Boolean) {
        when (suggestion) {
            is RegionSuggestion.Install -> chosen.forEach { packs.download(it, allowMetered) }
            is RegionSuggestion.UseOpenStreetMap -> settings.setOsmFallback(true)
        }
        answered(suggestion)
    }

    /** 端末の最後の位置（許可がない・分からなければ null。新しく測らない） */
    fun lastKnownPosition(): Pair<Double, Double>? = try {
        context.getSystemService(LocationManager::class.java)?.getLastKnownLocation(LocationManager.FUSED_PROVIDER)?.let { it.latitude to it.longitude }
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** 「あとで」と答えた、またはもう選んだ */
    fun answered(suggestion: RegionSuggestion) {
        val keys = when (suggestion) {
            is RegionSuggestion.Install -> suggestion.packs.map { it.id }
            is RegionSuggestion.UseOpenStreetMap -> listOf(OSM)
        }
        prefs.edit().putStringSet(KEY_DECLINED, declined() + keys).apply()
    }

    private fun declined(): Set<String> = prefs.getStringSet(KEY_DECLINED, null).orEmpty().toSet()

    companion object {
        private const val KEY_DECLINED = "answered"
        private const val OSM = "osm"

        internal fun suggest(
            presences: List<Presence>,
            catalog: RegionCatalog,
            has: (RegionPack) -> Boolean,
            skip: (String) -> Boolean,
            declined: Set<String>,
            osmAllowed: Boolean
        ): RegionSuggestion? {
            var osm: RegionSuggestion? = null
            for ((country, longitudes) in presences) {
                if (skip(country)) continue
                val available = catalog.packsFor(country)
                if (available.isEmpty()) {
                    if (osm == null && !osmAllowed && OSM !in declined) osm = RegionSuggestion.UseOpenStreetMap(country)
                    continue
                }
                val certain = longitudes.isNotEmpty() || available.size == 1
                val needed = if (longitudes.isEmpty()) available else available.filter { pack -> longitudes.any { pack.covers(country, it) } }
                // どれが要るか分からないときは、1つでも入れていれば勧めない
                if (!certain && needed.any(has)) continue
                val missing = needed.filter { !has(it) && it.id !in declined }
                if (missing.isNotEmpty()) return RegionSuggestion.Install(country, missing, certain)
            }
            return osm
        }
    }
}
