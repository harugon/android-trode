package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.ui.SettingsViewModel.Deletion
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.navigation.Routes

@Composable
fun DataSettingsScreen(onBack: (() -> Unit)?, onNavigate: (String) -> Unit) {
    SettingsScaffold(SettingsCategory.DATA.title, onBack) {
        item { SettingsSectionHeader("記録の管理") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.History,
                    title = "編集の履歴",
                    subtitle = "場所の名前・滞在・移動手段・写真の修正を取り消す",
                    onClick = { onNavigate(Routes.EDIT_HISTORY) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Backup,
                    title = "バックアップと復元",
                    subtitle = "記録・場所・設定を1つのファイルに保存し、機種変更や消えたときに戻す",
                    onClick = { onNavigate(Routes.BACKUP) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.MoveToInbox,
                    title = "Google タイムラインを取り込む",
                    subtitle = "Google マップが書き出したファイルから、昔の滞在と移動を加える",
                    onClick = { onNavigate(Routes.IMPORT) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Download,
                    title = "データをエクスポート",
                    subtitle = "GPX・CSV・JSON形式で出力（期間を選択）",
                    onClick = { onNavigate(Routes.EXPORT) }
                )
            }
        }

        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = "データの削除",
                    subtitle = "すべての記録を削除",
                    onClick = { onNavigate(SettingsCategory.DELETE_ROUTE) },
                    isDestructive = true
                )
            }
        }
    }
}

/**
 * 画面を離れたら、見終えた削除の結果を消す（新しい記録が増えた後に「削除しました」と出し続けない）
 *
 * 端末の回転などで作り直すときは、まだ見ているので消さない。
 */
@Composable
internal fun ClearDeletionResultOnLeave(onClear: () -> Unit) {
    val activity = LocalActivity.current
    val currentOnClear by rememberUpdatedState(onClear)
    DisposableEffect(activity) {
        onDispose { if (activity?.isChangingConfigurations != true) currentOnClear() }
    }
}

@Composable
fun DeleteSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val recording by viewModel.isServiceEnabled.collectAsStateWithLifecycle()
    val deletion by viewModel.deletion.collectAsStateWithLifecycle()
    val running = deletion == Deletion.RUNNING
    ClearDeletionResultOnLeave(viewModel::clearDeletionResult)

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            icon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("全記録を削除しますか？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("端末内の場所、移動、メモ、編集履歴、写真の紐付けなどをすべて削除します。元には戻せません。\n\n" +
                            "アプリの設定、写真本体、保存済みのバックアップ、Dropbox や Webhook の送信先にあるデータは残ります。")
                    if (recording) {
                        Text("\n記録はオンです。削除後も新しい記録が追加されます。")
                        TextButton(onClick = { viewModel.setServiceEnabled(false) }) { Text("先に記録を停止") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteAllData()
                    showDeleteConfirm = false
                }) { Text("記録をすべて削除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("キャンセル") } }
        )
    }

    SettingsScaffold("データの削除", onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item { SettingsFootnote("削除は取り消せません。必要な記録は先にバックアップしてください。") }
        if (deletion != Deletion.IDLE) item {
            SettingsFootnote(when (deletion) {
                Deletion.RUNNING -> "記録を削除しています…"
                Deletion.COMPLETE -> "端末内の記録を削除しました。"
                Deletion.FAILED -> "削除を完了できませんでした。記録を確認して、もう一度お試しください。"
                Deletion.IDLE -> ""
            })
        }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DeleteForever,
                    title = "端末内の記録をすべて削除",
                    enabled = !running,
                    onClick = { showDeleteConfirm = true },
                    isDestructive = true,
                    showChevron = false
                )
            }
        }
    }
}
