package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.components.AppLoadingIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarResult
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import com.harugon.trode.timeline.EditHistory
import com.harugon.trode.timeline.EditPayload
import com.harugon.trode.timeline.UndoResult
import com.harugon.trode.data.local.PlaceEntity
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.EditKind
import com.harugon.trode.ui.EditHistoryViewModel
import java.time.Instant
import java.time.format.DateTimeFormatter
import com.harugon.trode.ui.components.ReadableLazyColumn

private val editTimeFormat = DateTimeFormatter.ofPattern("yyyy/M/d H:mm")

/**
 * 編集の履歴（新しい順。取り消せる）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditHistoryScreen(
    onBack: () -> Unit,
    viewModel: EditHistoryViewModel = hiltViewModel()
) {
    val edits by viewModel.edits.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var confirming by remember { mutableStateOf<EditHistoryEntity?>(null) }

    val scroll = rememberLazyListState()
    var highlighted by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { result ->
            when (result) {
                is UndoResult.Done -> snackbarHostState.showSnackbar(txt(R.string.undone_2, result.summary))
                is UndoResult.Blocked -> {
                    val target = result.conflictId
                    val action = snackbarHostState.showSnackbar(result.reason, target?.let { txt(R.string.go_to_edit) }, withDismissAction = true)
                    if (action == SnackbarResult.ActionPerformed && target != null) {
                        val index = edits?.indexOfFirst { it.editId == target } ?: -1
                        if (index >= 0) {
                            highlighted = target
                            scroll.animateScrollToItem(index + 1)
                        }
                    }
                }
            }
        }
    }

    confirming?.let { edit ->
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(txt(R.string.undo_this_edit)) },
            text = { Text(edit.summary) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.undo(edit)
                    confirming = null
                }) { Text(txt(R.string.undo_2)) }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text(txt(R.string.cancel_2)) } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.edit_history)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val list = edits
        when {
            list == null -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) { AppLoadingIndicator() }
            list.isEmpty() -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.History, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
                Spacer(modifier = Modifier.padding(4.dp))
                Text(
                    txt(R.string.no_edits_yet_when_you_rename_a_place),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            else -> ReadableLazyColumn(
                state = scroll,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text(
                        txt(R.string.newest_first_if_a_later_edit_changed_the),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(list, key = { it.editId }) { edit ->
                    EditHistoryRow(edit = edit, highlighted = edit.editId == highlighted, onUndo = { confirming = edit })
                }
            }
        }
    }
}

@Composable
private fun EditHistoryRow(edit: EditHistoryEntity, highlighted: Boolean, onUndo: () -> Unit) {
    val zone = LocalAppClock.current.zone()
    val undone = edit.undoneAt != null
    // 記録の削除は取り消せない（履歴には、何をいつ消したかを残す）
    val undoable = runCatching { EditKind.valueOf(edit.kind).undoable }.getOrDefault(false)
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (highlighted) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = runCatching { EditKind.valueOf(edit.kind).label }.getOrDefault(edit.kind) +
                            txt(R.string.dot_separator_wide) + editTimeFormat.format(Instant.ofEpochMilli(edit.createdAt).atZone(zone)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = edit.summary,
                    modifier = if (undoable) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    maxLines = if (undoable) 1 else Int.MAX_VALUE,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (undone) 0.4f else 1f)
                )
                remember(edit, zone) { edit.changeLine(zone) }?.let {
                    Text(it, Modifier.horizontalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                if (undone) {
                    Text(
                        txt(R.string.undone_3),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            if (!undone && undoable) {
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(onClick = onUndo) { Text(txt(R.string.undo_2)) }
            }
        }
    }
}

internal fun EditHistoryEntity.changeLine(zone: java.time.ZoneId): String? {
    fun category(value: String) = when (value) {
        PlaceEntity.CATEGORY_NONE -> txt(R.string.automatic)
        else -> PlaceEntity.categoryLabel(value) ?: txt(R.string.other)
    }
    if (kind != EditKind.EDIT_PLACE.name) return null
    val edited = editTimeFormat.format(Instant.ofEpochMilli(createdAt).atZone(zone))
    return when (val change = EditHistory.decode(this)) {
        is EditPayload.EditPlace -> when {
            change.beforeName != change.afterName ->
                "$edited　${change.beforeName ?: txt(R.string.unnamed)} → ${change.afterName ?: txt(R.string.unnamed)}"
            change.beforeCategory != change.afterCategory ->
                "$edited　${category(change.beforeCategory)} → ${category(change.afterCategory)}"
            change.autoPoi?.dismissed == true -> txt(R.string.venue_name_used_not_used, edited)
            change.autoPoi != null -> txt(R.string.venue_name_not_used_used, edited)
            else -> null
        }
        else -> null
    }
}
