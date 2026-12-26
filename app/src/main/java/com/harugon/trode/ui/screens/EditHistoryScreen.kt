package com.harugon.trode.ui.screens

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
                is UndoResult.Done -> snackbarHostState.showSnackbar("取り消しました　${result.summary}")
                is UndoResult.Blocked -> {
                    val target = result.conflictId
                    val action = snackbarHostState.showSnackbar(result.reason, target?.let { "編集へ" }, withDismissAction = true)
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
            title = { Text("この編集を取り消しますか？") },
            text = { Text(edit.summary) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.undo(edit)
                    confirming = null
                }) { Text("取り消す") }
            },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("キャンセル") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("編集の履歴") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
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
                    "まだ編集はありません。場所の名前を変える・滞在や移動手段を直す・写真を外すと、ここから取り消せます（記録の削除は取り消せません）",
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
                        "新しい順に並んでいます。後の編集が同じものを直しているときは、新しい方から取り消してください",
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
                            " ・ " + editTimeFormat.format(Instant.ofEpochMilli(edit.createdAt).atZone(zone)),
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
                        "取り消し済み",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            if (!undone && undoable) {
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(onClick = onUndo) { Text("取り消す") }
            }
        }
    }
}

internal fun EditHistoryEntity.changeLine(zone: java.time.ZoneId): String? {
    fun category(value: String) = when (value) {
        PlaceEntity.CATEGORY_NONE -> "自動判定"
        else -> PlaceEntity.categoryLabel(value) ?: "その他"
    }
    if (kind != EditKind.EDIT_PLACE.name) return null
    val edited = editTimeFormat.format(Instant.ofEpochMilli(createdAt).atZone(zone))
    return when (val change = EditHistory.decode(this)) {
        is EditPayload.EditPlace -> when {
            change.beforeName != change.afterName ->
                "$edited　${change.beforeName ?: "名称未設定"} → ${change.afterName ?: "名称未設定"}"
            change.beforeCategory != change.afterCategory ->
                "$edited　${category(change.beforeCategory)} → ${category(change.afterCategory)}"
            change.autoPoi?.dismissed == true -> "$edited　施設名を使用 → 不使用"
            change.autoPoi != null -> "$edited　施設名を不使用 → 使用"
            else -> null
        }
        else -> null
    }
}
