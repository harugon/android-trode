package com.harugon.trode.ui.screens.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
        item { SettingsSectionHeader(txt(R.string.manage_records)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.History,
                    title = txt(R.string.edit_history),
                    subtitle = txt(R.string.undo_edits_to_place_names_stays_travel),
                    onClick = { onNavigate(Routes.EDIT_HISTORY) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Backup,
                    title = txt(R.string.backup_and_restore),
                    subtitle = txt(R.string.save_records_places_and_settings_to_one),
                    onClick = { onNavigate(Routes.BACKUP) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.MoveToInbox,
                    title = txt(R.string.import_google_timeline),
                    subtitle = txt(R.string.add_past_stays_and_trips_from_a_file),
                    onClick = { onNavigate(Routes.IMPORT) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Download,
                    title = txt(R.string.export_data),
                    subtitle = txt(R.string.export_as_gpx_csv_or_json_choose_a),
                    onClick = { onNavigate(Routes.EXPORT) }
                )
            }
        }

        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = txt(R.string.delete_data),
                    subtitle = txt(R.string.delete_all_records),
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
            title = { Text(txt(R.string.delete_all_records_2)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(txt(R.string.deletes_all_locations_places_trips_notes))
                    if (recording) {
                        Text(txt(R.string.recording_is_on_new_records_will_be))
                        TextButton(onClick = { viewModel.setServiceEnabled(false) }) { Text(txt(R.string.stop_recording_first)) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteAllData()
                    showDeleteConfirm = false
                }) { Text(txt(R.string.delete_all_records_3), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text(txt(R.string.cancel_2)) } }
        )
    }

    SettingsScaffold(txt(R.string.delete_data), onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item { SettingsFootnote(txt(R.string.deleting_cant_be_undone_back_up_any)) }
        if (deletion != Deletion.IDLE) item {
            SettingsFootnote(when (deletion) {
                Deletion.RUNNING -> txt(R.string.deleting_records)
                Deletion.COMPLETE -> txt(R.string.deleted_the_records_on_this_device)
                Deletion.FAILED -> txt(R.string.couldnt_finish_deleting_check_your)
                Deletion.IDLE -> ""
            })
        }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.DeleteForever,
                    title = txt(R.string.delete_all_records_on_this_device),
                    enabled = !running,
                    onClick = { showDeleteConfirm = true },
                    isDestructive = true,
                    showChevron = false
                )
            }
        }
    }
}
