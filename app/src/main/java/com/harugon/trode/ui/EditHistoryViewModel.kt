package com.harugon.trode.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.UndoResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 編集の履歴の画面の ViewModel（名前を変えた・滞在や移動手段を直した・写真を外した、を新しい順に出し、取り消す）
 */
@HiltViewModel
class EditHistoryViewModel @Inject constructor(
    private val timelineRepository: TimelineRepository
) : ViewModel() {

    /** 編集の記録（新しい順。null なら読み込み中） */
    val edits: StateFlow<List<EditHistoryEntity>?> = timelineRepository.observeEditHistory()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _messages = MutableSharedFlow<UndoResult>(extraBufferCapacity = 4)
    val messages: SharedFlow<UndoResult> = _messages.asSharedFlow()

    fun undo(edit: EditHistoryEntity) {
        viewModelScope.launch {
            _messages.emit(timelineRepository.undo(edit.editId))
        }
    }
}
