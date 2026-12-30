package com.harugon.trode.region

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import com.harugon.trode.timeline.TimelineSettingsStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** 地域データの一覧と、受け取り元（[RegionPackSource]）をまとめたもの */
@Singleton
class RegionPacks @Inject constructor(
    val catalog: RegionCatalog,
    private val source: RegionPackSource,
    @ApplicationContext private val context: Context,
    private val settings: TimelineSettingsStore,
    scope: CoroutineScope
) : RegionFiles {

    val states: StateFlow<Map<String, RegionStatus>> = source.states

    override val installed: List<InstalledRegion>
        get() = states.value.let { states -> catalog.packs.mapNotNull { pack -> states[pack.id]?.file?.let { InstalledRegion(pack, it) } } }

    init {
        source.refresh()
        scope.launch {
            var known: Set<Pair<String, Boolean>>? = null
            states.collect { states ->
                val now = states.filterValues { it.file != null }.map { it.key to it.value.outdated }.toSet()
                // 新しく入ったら、それまでに見つからなかった場所を調べ直す（起動したときに入っていた分は数えない）
                if (known?.let { (now - it).isNotEmpty() } == true) settings.markPoiSourceChanged()
                known = now
            }
        }
    }

    fun status(pack: RegionPack): RegionStatus = states.value[pack.id] ?: RegionStatus()

    /** いまの回線が従量制（モバイル回線など）か */
    val isMetered: Boolean get() = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered != false

    fun refresh() = source.refresh()
    fun download(pack: RegionPack, allowMetered: Boolean) = source.download(pack, allowMetered)
    fun cancel(pack: RegionPack) = source.cancel(pack)
    fun remove(pack: RegionPack) = source.remove(pack)
    fun confirm(activity: Activity) = source.confirm(activity)
}
