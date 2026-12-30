package com.harugon.trode.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.export.ExportFormat
import com.harugon.trode.export.ExportRange
import com.harugon.trode.export.ExportResult
import com.harugon.trode.export.ExportSummary
import com.harugon.trode.export.TimelineExportManager
import com.harugon.trode.i18n.txt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ExportViewModel @Inject constructor(
    private val exportManager: TimelineExportManager
) : ViewModel() {

    // UIの状態（ローディング中か、完了メッセージなど）
    private val _uiState = MutableStateFlow<ExportUiState>(ExportUiState.Idle)
    val uiState = _uiState.asStateFlow()

    /**
     * 書き出す前に、期間に滞在・移動があるか確かめる
     *
     * あれば [ExportUiState.ChooseDestination] にして保存先を選ばせ、なければ保存先を選ぶ前にそう伝える
     * （保存先に空のファイルを作らない）。
     */
    fun requestExport(format: ExportFormat, range: ExportRange) {
        if (_uiState.value != ExportUiState.Idle) return
        _uiState.value = ExportUiState.Loading
        viewModelScope.launch {
            _uiState.value = exportManager.check(range)?.let(::stateOf) ?: ExportUiState.ChooseDestination(format, range)
        }
    }

    fun exportData(uri: Uri, format: ExportFormat, range: ExportRange) {
        _uiState.value = ExportUiState.Loading

        viewModelScope.launch {
            _uiState.value = stateOf(exportManager.export(uri, format, range))
        }
    }

    private fun stateOf(result: ExportResult): ExportUiState = when (result) {
        is ExportResult.Success -> ExportUiState.Success(result.summary)
        ExportResult.NoRecords -> ExportUiState.Error(txt(R.string.there_are_no_records))
        ExportResult.NothingInRange -> ExportUiState.Error(txt(R.string.there_are_no_stays_or_trips_in_this))
        ExportResult.CannotOpenDestination -> ExportUiState.Error(txt(R.string.couldnt_open_the_output_file))
        is ExportResult.Failed -> ExportUiState.Error(result.message ?: txt(R.string.unknown_error))
    }

    fun resetState() {
        _uiState.value = ExportUiState.Idle
    }
}

// 状態定義
sealed interface ExportUiState {
    data object Idle : ExportUiState
    data object Loading : ExportUiState

    /** 書き出すものがあるので、保存先を選ばせる */
    data class ChooseDestination(val format: ExportFormat, val range: ExportRange) : ExportUiState
    data class Success(val summary: ExportSummary) : ExportUiState
    data class Error(val message: String) : ExportUiState
}
