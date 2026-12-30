package com.harugon.trode.ui

import android.app.Activity
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.region.RegionAdvisor
import com.harugon.trode.region.RegionPack
import com.harugon.trode.region.RegionPacks
import com.harugon.trode.region.RegionStatus
import com.harugon.trode.timeline.FsqDataInfo
import com.harugon.trode.timeline.FsqImportResult
import com.harugon.trode.timeline.FsqPlacesStore
import com.harugon.trode.timeline.TimelineSettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 設定 → 地域データ */
@HiltViewModel
class RegionViewModel @Inject constructor(
    private val regions: RegionPacks,
    private val advisor: RegionAdvisor,
    private val store: FsqPlacesStore,
    private val settings: TimelineSettingsStore
) : ViewModel() {

    val packs: List<RegionPack> = regions.catalog.packs
    val states: StateFlow<Map<String, RegionStatus>> = regions.states

    private val _nearby = MutableStateFlow<Set<String>>(emptySet())

    /** ふだんの国・行った国のパック（一覧の上に出す） */
    val nearby: StateFlow<Set<String>> = _nearby.asStateFlow()

    val osmFallback: StateFlow<Boolean> = settings.osmFallback

    /** 自分で作って取り込んだデータ（SQLite） */
    val manual: StateFlow<FsqDataInfo?> = store.manual

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val isMetered: Boolean get() = regions.isMetered

    init {
        regions.refresh()
        viewModelScope.launch {
            _nearby.value = advisor.presences(advisor.lastKnownPosition()).flatMap { (country, longitudes) ->
                if (longitudes.isEmpty()) packs.filter { it.covers(country, null) }
                else packs.filter { pack -> longitudes.any { pack.covers(country, it) } }
            }.map { it.id }.toSet()
        }
    }

    fun download(pack: RegionPack, allowMetered: Boolean) = regions.download(pack, allowMetered)
    fun cancel(pack: RegionPack) = regions.cancel(pack)
    fun remove(pack: RegionPack) = regions.remove(pack)
    fun confirm(activity: Activity) = regions.confirm(activity)
    fun setOsmFallback(enabled: Boolean) = settings.setOsmFallback(enabled)

    /** 選んだファイルを FSQ OS Places のデータとして取り込む（前のデータと入れ替える） */
    fun importFile(uri: Uri) {
        if (_importing.value) return
        _importing.value = true
        viewModelScope.launch {
            try {
                when (val result = store.import(uri)) {
                    is FsqImportResult.Imported -> {
                        // 取り込む前に見つからなかった場所を調べ直す
                        settings.markPoiSourceChanged()
                        _messages.tryEmit(txt(R.string.imported_venue_data_venues, result.info.rowCount))
                    }
                    is FsqImportResult.Invalid -> _messages.tryEmit(txt(R.string.couldnt_import, result.reason))
                }
            } finally {
                _importing.value = false
            }
        }
    }

    fun deleteImported() {
        viewModelScope.launch {
            store.delete()
            _messages.tryEmit(txt(R.string.deleted_the_imported_venue_data))
        }
    }
}
