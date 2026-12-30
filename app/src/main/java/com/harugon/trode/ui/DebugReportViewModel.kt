package com.harugon.trode.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.diagnostics.DebugReport
import com.harugon.trode.diagnostics.DebugReportBuilder
import com.harugon.trode.diagnostics.DebugReportRequest
import com.harugon.trode.i18n.txt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface DebugReportState {
    data object Idle : DebugReportState
    data object Building : DebugReportState
    data class Ready(val report: DebugReport) : DebugReportState
    data class Failed(val message: String) : DebugReportState
}

/** 不具合の報告を作る ViewModel */
@HiltViewModel
class DebugReportViewModel @Inject constructor(
    private val builder: DebugReportBuilder
) : ViewModel() {

    private val _state = MutableStateFlow<DebugReportState>(DebugReportState.Idle)
    val state: StateFlow<DebugReportState> = _state.asStateFlow()

    fun build(request: DebugReportRequest) {
        if (_state.value == DebugReportState.Building) return
        _state.value = DebugReportState.Building
        viewModelScope.launch {
            _state.value = try {
                DebugReportState.Ready(builder.build(request))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugReportState.Failed(txt(R.string.couldnt_create_the_report, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun dismiss() {
        _state.value = DebugReportState.Idle
    }
}
