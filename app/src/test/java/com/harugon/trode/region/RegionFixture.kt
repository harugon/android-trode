package com.harugon.trode.region

import android.app.Activity
import android.content.Context
import androidx.room.Room
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.region.RegionDownload.Step
import com.harugon.trode.time.FakeClock
import com.harugon.trode.timeline.CountryFinder
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.TimelineSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDateTime

/** 地域データの受け取り元の見本（受け取り始めたことだけを覚える） */
class FakePackSource(initial: Map<String, RegionStatus> = emptyMap()) : RegionPackSource {
    override val states = MutableStateFlow(initial)
    val requests = mutableListOf<Pair<String, Boolean>>()

    override fun refresh() = Unit
    override fun download(pack: RegionPack, allowMetered: Boolean) {
        requests += pack.id to allowMetered
        states.value += pack.id to RegionStatus(download = RegionDownload(0, pack.size, Step.WAITING))
    }
    override fun cancel(pack: RegionPack) { states.value -= pack.id }
    override fun remove(pack: RegionPack) { states.value -= pack.id }
    override fun confirm(activity: Activity) = Unit
}

/**
 * @param lookup 施設名を自動で取得するか（false なら、何も勧めない）
 * @param catalog 用意しているパック（同梱の一覧はデータを作り直すたびに変わるので、テストでは固定する）
 */
class RegionFixture(
    context: Context,
    val source: FakePackSource = FakePackSource(),
    lookup: Boolean = true,
    val catalog: RegionCatalog = RegionCatalog(listOf(JP))
) {
    val settings = TimelineSettingsStore(context, FakeClock.at(LocalDateTime.of(2026, 12, 14, 12, 0))).apply { setPoiLookupEnabled(lookup) }
    val packs = RegionPacks(catalog, source, context, settings, CoroutineScope(Dispatchers.Default))
    val store = FsqPlacesStore(context, packs, catalog)
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    val advisor = RegionAdvisor(context, catalog, packs, settings, store, db.placeDao(), CountryFinder(), HomeCountry(context))

    companion object {
        val JP = RegionPack("jp", listOf("JP"), tag = "t", sha256 = "s", size = 147_158_529, places = 1, release = "2026-12-17")
    }
}
