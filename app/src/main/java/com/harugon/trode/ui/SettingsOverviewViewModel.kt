package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.analytics.Analytics
import com.harugon.trode.backup.BackupSettingsStore
import com.harugon.trode.cloud.DropboxSettingsStore
import com.harugon.trode.diagnostics.DiagnosticsSettings
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.i18n.txt
import com.harugon.trode.integration.WebhookSettingsStore
import com.harugon.trode.region.RegionPacks
import com.harugon.trode.region.RegionStatus
import com.harugon.trode.region.RegionTexts
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** 設定トップとプライバシー画面用。送信や権限の変更は各設定画面でのみ行う（利用状況の送信だけは、プライバシー画面で切り替える）。 */
@HiltViewModel
class SettingsOverviewViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    backup: BackupSettingsStore,
    dropbox: DropboxSettingsStore,
    webhook: WebhookSettingsStore,
    diagnostics: DiagnosticsSettings,
    val analytics: Analytics,
    val health: RecordingHealthMonitor,
    private val quality: QualityRepository,
    private val timeline: TimelineRepository,
    private val clock: AppClock,
    regionPacks: RegionPacks
) : ViewModel() {
    val backup = backup.config
    val dropbox = dropbox.config
    val webhook = webhook.config
    val crashEnabled = diagnostics.remoteEnabled
    val gapReportsEnabled = diagnostics.recordingDiagnostics
    val crashAvailable = diagnostics.remoteAvailable

    /** 入れてある地域データの短いまとめ */
    val regions = regionPacks.states.map { regionSummary(regionPacks, it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), regionSummary(regionPacks, regionPacks.states.value))
    var menuIndex = 0
    var menuOffset = 0
    val query = saved.getStateFlow("settingsQuery", "")
    fun search(value: String) { saved["settingsQuery"] = value }

    // 2ペインでカテゴリを切り替えるたびに今日のタイムラインを作り直さない。
    val todayCount = flow {
        while (true) {
            emit(countToday())
            // 1日分の判定を作り直すので、間を空ける（開き直せば、その場で数え直す）
            delay(5 * 60_000L)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun regionSummary(packs: RegionPacks, states: Map<String, RegionStatus>): String {
        val downloading = packs.catalog.packs.filter { states[it.id]?.download != null }
        val installed = packs.catalog.packs.filter { states[it.id]?.file != null }
        return when {
            downloading.isNotEmpty() -> txt(R.string.downloading, downloading.joinToString(txt(R.string.dot_separator), transform = RegionTexts::name))
            installed.isNotEmpty() -> txt(R.string.pack_and_size, installed.joinToString(txt(R.string.dot_separator), transform = RegionTexts::name), RegionTexts.size(installed.sumOf { it.size }))
            else -> txt(R.string.data_for_finding_venue_names_on_your)
        }
    }

    private suspend fun countToday(): Int? =
        try {
            val zone = clock.zone()
            val today = timeline.today(zone)
            quality.report(today, 1, zone)[today].orEmpty().count { it.kind.isJudgement }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
}
