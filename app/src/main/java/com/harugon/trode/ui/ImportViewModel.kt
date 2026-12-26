package com.harugon.trode.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.ImportedSummary
import com.harugon.trode.importer.ImportState
import com.harugon.trode.importer.TimelineImporter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Google タイムラインの取り込みの ViewModel（進めるのは [TimelineImporter]。画面を離れても続く） */
@HiltViewModel
class ImportViewModel @Inject constructor(private val importer: TimelineImporter) : ViewModel() {

    val state: StateFlow<ImportState> = importer.state

    /** 取り込んだ記録の概要（なければ null） */
    val summary: StateFlow<ImportedSummary?> =
        importer.observeSummary().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** 取り込んだ場所のうち、名前も住所もないものの数 */
    val unnamedPlaces: StateFlow<Int> =
        importer.observeUnnamedPlaces().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun read(uri: Uri) = importer.read(uri)

    fun import(nameOffline: Boolean) = importer.import(nameOffline)

    fun dismiss() = importer.dismiss()

    fun removeAll() = importer.removeAll()

    fun lookUpAddresses() {
        viewModelScope.launch { importer.lookUpAddresses() }
    }
}
