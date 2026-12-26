package com.harugon.trode.ui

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
    data class Ready(val recap: YearRecap) : YearRecapUiState
    data object Failed : YearRecapUiState
}

/**
 * 年間のまとめの ViewModel
 *
 * 1月1日から、今年なら今日まで（過ぎた年なら12月31日まで）を、統計と同じ daysForStats で読んで集計する。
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
        private const val TAG = "YearRecapViewModel"
    }

    val year: Int = savedStateHandle.get<Int>(ARG_YEAR) ?: clock.today().year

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
                val recap = if (last.isBefore(first)) {
                    YearRecaps.summarize(year, emptyList(), emptyMap(), yearStart)
                } else {
                    val days = timelineRepository.daysForStats(first, last)
                    val firstVisits = timelineRepository.placeFirstVisitTimes()
                    withContext(Dispatchers.Default) { YearRecaps.summarize(year, days, firstVisits, yearStart) }
                }
                YearRecapUiState.Ready(recap)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "年間のまとめを作れませんでした（$year 年）", e)
                YearRecapUiState.Failed
            }
        }
    }
}
