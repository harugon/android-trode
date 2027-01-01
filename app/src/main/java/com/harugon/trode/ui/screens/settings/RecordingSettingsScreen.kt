package com.harugon.trode.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.navigation.Routes

/**
 * 設定 → 記録とセンサー
 */
@Composable
fun RecordingSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?,
    onNavigate: (route: String) -> Unit
) {
    val wifiTrialEnabled by viewModel.wifiTrialEnabled.collectAsStateWithLifecycle()
    var confirmDeleteWifi by remember { mutableStateOf(false) }
    if (confirmDeleteWifi) DeleteWifiDialog(onDelete = viewModel::deleteWifiRecords) { confirmDeleteWifi = false }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(title = SettingsCategory.RECORDING.title, onBack = onBack, snackbarHostState = snackbarHostState) {
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Checklist,
                    title = txt(R.string.recording_permissions_and_battery),
                    subtitle = txt(R.string.check_location_and_physical_activity),
                    onClick = { onNavigate(Routes.ONBOARDING) }
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Wifi,
                    title = txt(R.string.use_wi_fi_to_tell_shops_and_stays_apart),
                    subtitle = txt(R.string.keeps_nearby_wi_fi_only_on_your_device),
                    checked = wifiTrialEnabled,
                    onCheckedChange = viewModel::setWifiTrialEnabled
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = txt(R.string.delete_wi_fi_records_so_far),
                    subtitle = txt(R.string.turning_this_off_keeps_earlier_records),
                    showChevron = false,
                    onClick = { confirmDeleteWifi = true }
                )
            }
        }
    }
}

@Composable
fun NotificationSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?
) {
    val showWidgetPlaceNames by viewModel.showWidgetPlaceNames.collectAsStateWithLifecycle()
    val appLock by viewModel.appLockEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    SettingsScaffold(SettingsCategory.NOTIFICATIONS.title, onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item {
            SettingsCard {
                // 通知の重要度・ロック画面での表示は OS の設定で変える（アプリからは変えない）
                SettingsClickableItem(
                    icon = Icons.Default.Notifications,
                    title = txt(R.string.notification_settings),
                    subtitle = txt(R.string.location_recording_the_notification),
                    onClick = {
                        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        try {
                            context.startActivity(intent)
                        } catch (e: ActivityNotFoundException) {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                            )
                        }
                    }
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Widgets,
                    title = txt(R.string.show_place_names_in_widgets),
                    subtitle = when {
                        appLock -> txt(R.string.hidden_while_app_lock_is_on)
                        showWidgetPlaceNames -> txt(R.string.shows_the_name_of_the_place_where_you)
                        else -> txt(R.string.shows_only_staying_without_the_place)
                    },
                    checked = showWidgetPlaceNames && !appLock,
                    enabled = !appLock,
                    onCheckedChange = viewModel::setShowWidgetPlaceNames
                )
            }
        }
        item {
            SettingsFootnote(
                txt(R.string.the_recording_notification_and_widgets)
            )
        }
    }
}

@Composable
private fun DeleteWifiDialog(onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
        title = { Text(txt(R.string.delete_wi_fi_records)) },
        text = { Text(txt(R.string.deletes_all_saved_lists_of_nearby_wi_fi)) },
        confirmButton = { TextButton(onClick = { onDelete(); onDismiss() }) { Text(txt(R.string.delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel)) } }
    )
}
