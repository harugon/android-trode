package com.harugon.trode.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.timeline.FrequentPlace
import com.harugon.trode.timeline.PlaceSearchResult
import com.harugon.trode.timeline.TimelineRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

/**
 * 検索の結果と、それがどの言葉で探した結果か
 *
 * 入力してから探し終わるまでの間に「見つかりませんでした」を出さないよう、
 * 画面は [query] が今の入力と同じときだけ結果を確定したものとして扱う。
 */
data class SearchResults(val query: String, val places: List<PlaceSearchResult>)

/**
 * 訪問履歴の検索（場所の名前・施設名・住所で探す）の ViewModel
 */
@HiltViewModel
class SearchViewModel @Inject constructor(
    private val timelineRepository: TimelineRepository
) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    /** 検索の結果（最後に行った日の新しい順） */
    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val results: StateFlow<SearchResults> = _query
        .debounce(250)
        .mapLatest { q -> SearchResults(q.trim(), timelineRepository.searchPlaces(q)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchResults("", emptyList()))

    /** 入力する前に出す候補（直近の「よく行く場所」。滞在時間の長い順） */
    val suggestions: StateFlow<List<FrequentPlace>> = timelineRepository
        .observeFrequentPlaces(SUGGESTION_WINDOW_MS)
        .map { it.take(SUGGESTION_LIMIT) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setQuery(value: String) {
        _query.value = value
    }

    companion object {
        /** 候補を選ぶ期間（直近90日） */
        const val SUGGESTION_WINDOW_DAYS = 90
        private const val SUGGESTION_WINDOW_MS = SUGGESTION_WINDOW_DAYS * 24L * 60 * 60 * 1000L
        private const val SUGGESTION_LIMIT = 8
    }
}
