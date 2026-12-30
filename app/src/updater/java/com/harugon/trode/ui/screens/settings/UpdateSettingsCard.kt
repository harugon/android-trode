package com.harugon.trode.ui.screens.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkWifi
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.updater.UpdateError
import com.harugon.updater.UpdateManager
import com.harugon.updater.UpdateState
import com.harugon.updater.UpdateStatus
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/**
 * 設定 → アプリについて → アップデート（自動アップデートの状態と設定）
 *
 * 配信コントローラーの URL を渡してビルドしたときだけ出す（AboutSettingsScreen）。
 * デバッグ版では自動アップデートが動かないので、そのことだけを出す。
 */
@Composable
fun UpdateSettingsCard(m: UpdateManager) {
    if (!m.isEnabled) {
        SettingsCard {
            SettingsInfoItem(
                icon = Icons.Default.SystemUpdate,
                title = txt(R.string.automatic_updates_arent_available),
                value = txt(R.string.debug_builds_dont_update_automatically)
            )
        }
        return
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by m.state.collectAsStateWithLifecycle()
    val settings by m.settings.collectAsStateWithLifecycle(initialValue = null)
    val lastChecked by m.lastCheckedAt.collectAsStateWithLifecycle(initialValue = null)
    val hasToken by m.hasAccessToken.collectAsStateWithLifecycle(initialValue = false)
    val history by m.history.collectAsStateWithLifecycle(initialValue = emptyList())
    var canInstall by remember { mutableStateOf(m.canRequestPackageInstalls()) }
    var notificationsOk by remember { mutableStateOf(notificationsGranted(context)) }
    var showTokenDialog by remember { mutableStateOf(false) }
    // 端末の設定から戻ったときに、許可の状態を読み直す
    LifecycleResumeEffect(m) {
        canInstall = m.canRequestPackageInstalls()
        notificationsOk = notificationsGranted(context)
        onPauseOrDispose { }
    }
    val notificationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notificationsOk = it }
    val s = settings ?: return
    val busy = state.status.isBusy

    // 一覧の1項目の中に2枚のカードを縦に並べる（項目の中身は重ねて置かれるため、Column で並べる）
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SettingsHorizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(statusText(state, m.installedVersionCode), style = MaterialTheme.typography.titleSmall)
                state.target?.let { t ->
                    Text(
                        txt(R.string.new_version, t.versionName, t.versionCode),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (t.releaseNotes.isNotBlank()) {
                        Text(t.releaseNotes.take(600), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (state.status == UpdateStatus.DOWNLOADING) {
                    val p = state.progress
                    if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    txt(R.string.last_checked) + (lastChecked?.let { formatTime(it) } ?: txt(R.string.not_checked_yet)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                when (state.status) {
                    UpdateStatus.UPDATE_AVAILABLE, UpdateStatus.READY_TO_INSTALL ->
                        Button(onClick = { scope.launch { m.downloadAndInstall() } }, enabled = !busy) { Text(txt(R.string.update_now)) }
                    UpdateStatus.FAILED, UpdateStatus.PENDING_USER_ACTION ->
                        Button(onClick = { scope.launch { m.retryInstall() } }, enabled = !busy) { Text(txt(R.string.try_again)) }
                    else ->
                        OutlinedButton(onClick = { scope.launch { m.checkNow() } }, enabled = !busy) { Text(txt(R.string.check_for_updates)) }
                }
            }
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.Update,
                title = txt(R.string.automatic_updates),
                subtitle = txt(R.string.downloads_and_installs_new_versions_in),
                checked = s.autoUpdate,
                onCheckedChange = { v -> scope.launch { m.updateSettings { it.copy(autoUpdate = v) } } }
            )
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.PlayCircle,
                title = txt(R.string.check_when_the_app_opens),
                checked = s.checkOnLaunch,
                onCheckedChange = { v -> scope.launch { m.updateSettings { it.copy(checkOnLaunch = v) } } }
            )
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.NetworkWifi,
                title = txt(R.string.download_only_on_wi_fi),
                subtitle = txt(R.string.on_metered_connections_such_as_mobile),
                checked = s.unmeteredOnly,
                onCheckedChange = { v -> scope.launch { m.updateSettings { it.copy(unmeteredOnly = v) } } }
            )
            SettingsDivider()
            SettingsToggleItem(
                icon = Icons.Default.CloudDownload,
                title = txt(R.string.install_without_asking),
                subtitle = txt(R.string.when_android_allows_it_installs_updates),
                checked = s.silentUpdate,
                onCheckedChange = { v -> scope.launch { m.updateSettings { it.copy(silentUpdate = v) } } }
            )
            SettingsDivider()
            SettingsClickableItem(
                icon = Icons.Default.Key,
                title = txt(R.string.access_token_optional),
                subtitle = if (hasToken) txt(R.string.registered_tap_to_replace_or_delete_it) else txt(R.string.not_registered_enter_one_only_if),
                onClick = { showTokenDialog = true },
                showChevron = false
            )
            if (!canInstall) {
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.InstallMobile,
                    title = txt(R.string.allow_installing_updates),
                    subtitle = txt(R.string.turn_on_allow_from_this_source_so_that),
                    onClick = { context.startActivity(m.unknownSourcesSettingsIntent()) },
                    hasWarning = true
                )
            }
            if (!notificationsOk) {
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Notifications,
                    title = txt(R.string.allow_notifications_2),
                    subtitle = txt(R.string.tells_you_when_an_update_is_ready_or),
                    onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                    showChevron = false
                )
            }
        }
        if (history.isNotEmpty()) {
            SettingsCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SettingsHorizontalPadding, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(txt(R.string.update_history), style = MaterialTheme.typography.titleSmall)
                    history.take(5).forEach { h ->
                        Text(
                            txt(R.string.update_history_row, formatTime(h.atEpochMillis), h.versionName, h.versionCode, h.result),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showTokenDialog) {
        AccessTokenDialog(
            hasToken = hasToken,
            onDismiss = { showTokenDialog = false },
            onSave = { token ->
                scope.launch { m.setAccessToken(token) }
                showTokenDialog = false
            }
        )
    }
}

/** アクセストークンの入力（配信サーバー が ACCESS_TOKEN で限定しているときだけ使う。入力中の文字は伏せる） */
@Composable
private fun AccessTokenDialog(hasToken: Boolean, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(txt(R.string.access_token)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.trim() },
                label = { Text(txt(R.string.token)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(text) }, enabled = text.isNotEmpty()) { Text(txt(R.string.save)) }
        },
        dismissButton = {
            if (hasToken) TextButton(onClick = { onSave(null) }) { Text(txt(R.string.delete_token)) }
            else TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) }
        }
    )
}

private fun statusText(st: UpdateState, installed: Long): String = when (st.status) {
    UpdateStatus.IDLE, UpdateStatus.UP_TO_DATE -> txt(R.string.up_to_date_version_code, installed)
    UpdateStatus.CHECKING -> txt(R.string.checking_for_updates)
    UpdateStatus.DISABLED -> txt(R.string.this_device_cant_receive_updates_right)
    UpdateStatus.UPDATE_AVAILABLE -> txt(R.string.a_new_version_is_available)
    UpdateStatus.DOWNLOADING -> txt(R.string.downloading_3)
    UpdateStatus.VERIFYING -> txt(R.string.checking_the_downloaded_file)
    UpdateStatus.READY_TO_INSTALL -> txt(R.string.ready_to_install)
    UpdateStatus.INSTALLING -> txt(R.string.installing)
    UpdateStatus.PENDING_USER_ACTION -> txt(R.string.waiting_for_you_to_confirm_the)
    UpdateStatus.SUCCESS -> txt(R.string.updated)
    UpdateStatus.ERROR, UpdateStatus.FAILED -> errorText(st.error)
}

private fun errorText(e: UpdateError?): String = when (e) {
    UpdateError.NETWORK -> txt(R.string.couldnt_connect_to_the_update_server)
    UpdateError.SERVER -> txt(R.string.the_update_server_returned_an_error_try)
    UpdateError.UNAUTHORIZED -> txt(R.string.the_access_token_wasnt_accepted_register)
    UpdateError.STORAGE -> txt(R.string.not_enough_free_space_to_download_the)
    UpdateError.VERIFICATION -> txt(R.string.the_downloaded_file_didnt_pass_the_check)
    UpdateError.INSTALL -> txt(R.string.couldnt_install_the_update)
    UpdateError.PERMISSION -> txt(R.string.this_app_doesnt_have_permission_to)
    UpdateError.UNKNOWN, null -> txt(R.string.the_update_failed)
}

private fun notificationsGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

private fun formatTime(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ms))
