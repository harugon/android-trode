package com.harugon.trode.ui

import com.harugon.trode.timeline.RecordSource
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.YearRecap
import com.harugon.trode.timeline.YearRecaps
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import javax.inject.Inject

/**
 * 年間のまとめの状態
 */
sealed interface YearRecapUiState {
    data object Loading : YearRecapUiState
    /**
     * @property source どちらの記録をまとめたか（Trode の記録と取り込んだ記録は足し合わせない）
     * @property otherDays まとめに入れていない、もう片方の記録がある日の数
     */
    data class Ready(
        val recap: YearRecap,
        val source: RecordSource = RecordSource.TRODE,
        val otherDays: Int = 0
    ) : YearRecapUiState
    data object Failed : YearRecapUiState
}

/**
 * 年間のまとめの ViewModel
 *
 * 1月1日から、今年なら今日まで（過ぎた年なら12月31日まで）を、統計と同じ日ごとの区間（sourcedDaysForStats）で読んで集計する。
 * 開いたときに1回だけ集計する（まとめを見ている間に記録が増えても作り直さない。めくっている途中で数字が変わらないように）。
 */
@HiltViewModel
class YearRecapViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val timelineRepository: TimelineRepository,
    private val clock: AppClock
) : ViewModel() {

    companion object {
        const val ARG_YEAR = "year"
        const val ARG_SOURCE = "source"
        private const val TAG = "YearRecapViewModel"
    }

    val year: Int = savedStateHandle.get<Int>(ARG_YEAR) ?: clock.today().year

    /** 両方の記録がある年に、どちらをまとめるか（統計で選んでいた方） */
    private val preferred: RecordSource =
        RecordSource.entries.find { it.name == savedStateHandle.get<String>(ARG_SOURCE) } ?: RecordSource.TRODE

    private val _state = MutableStateFlow<YearRecapUiState>(YearRecapUiState.Loading)
    val state: StateFlow<YearRecapUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.value = YearRecapUiState.Loading
        viewModelScope.launch {
            _state.value = try {
                // 今日と年の始まりは、タイムライン・統計と同じ日の区切り（DayBoundaries）で決める
                val zone = clock.zone()
                val today = timelineRepository.today(zone)
                val first = LocalDate.of(year, 1, 1)
                val last = minOf(LocalDate.of(year, 12, 31), today)
                val yearStart = timelineRepository.resolveDay(first, zone).start
                if (last.isBefore(first)) {
                    YearRecapUiState.Ready(YearRecaps.summarize(year, emptyList(), emptyMap(), yearStart))
                } else {
                    val sourced = timelineRepository.sourcedDaysForStats(first, last, preferred)
                    val firstVisits = timelineRepository.placeFirstVisitTimes()
                    val recap = withContext(Dispatchers.Default) { YearRecaps.summarize(year, sourced.days, firstVisits, yearStart) }
                    YearRecapUiState.Ready(recap, sourced.source, sourced.otherDays)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "年間のまとめを作れませんでした（$year 年）", e)
                YearRecapUiState.Failed
            }
        }
    }
}
