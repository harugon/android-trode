package com.harugon.trode.ui.screens.settings

import android.icu.text.SimpleDateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.service.WarningType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.RecordingWarningBanner
import com.harugon.trode.ui.components.ServiceRecoveryDialog
import com.harugon.trode.ui.components.color
import com.harugon.trode.ui.components.icon
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/**
 * 記録の状態のまとまり（警告のバナー・記録のオン/オフ・最後に位置を取った時刻）
 *
 * 記録のスイッチは設定トップのこの1か所にまとめる。
 */
@Composable
fun RecordingStatusBlock(viewModel: SettingsViewModel, onPermissions: () -> Unit, onDiagnostics: () -> Unit) {
    val context = LocalContext.current
    LifecycleResumeEffect(Unit) {
        if (viewModel.locationWarning.value?.type == WarningType.PERMISSION_DENIED && RecordingPermissions.allGranted(context)) {
            viewModel.clearWarning()
        }
        onPauseOrDispose { }
    }
    val isServiceEnabled by viewModel.isServiceEnabled.collectAsStateWithLifecycle()
    val recordingStatus by viewModel.recordingStatus.collectAsStateWithLifecycle()
    val locationWarning by viewModel.locationWarning.collectAsStateWithLifecycle()
    val lastLocationTime by viewModel.lastLocationTime.collectAsStateWithLifecycle()
    var showRecoveryDialog by remember { mutableStateOf(false) }

    if (showRecoveryDialog) {
        ServiceRecoveryDialog(
            warning = locationWarning,
            onRecover = {
                viewModel.tryRecoverService()
                showRecoveryDialog = false
            },
            onLater = {
                viewModel.clearWarning()
                showRecoveryDialog = false
            },
            onDismiss = { showRecoveryDialog = false }
        )
    }

    // 警告のバナーを「後で」で閉じても、問題が続いていれば状態の表示は変わらない
    val state = recordingStatus.status
    val clock = LocalAppClock.current
    val tracking by viewModel.trackerState.collectAsStateWithLifecycle()
    val retrying by viewModel.retryingLocation.collectAsStateWithLifecycle()
    val since = maxOf(tracking.trackingStartedMs, tracking.lastGpsElapsedMs)
    val minutes by produceState(0L, since, tracking.isTracking) {
        value = 0L
        while (tracking.isTracking) {
            val age = (clock.elapsedRealtime() - since).coerceAtLeast(0L)
            value = age / 60_000L
            delay(60_000L - age % 60_000L)
        }
    }
    val lastFix by produceState("", lastLocationTime, isServiceEnabled) {
        value = ""
        while (isServiceEnabled && lastLocationTime > 0L) {
            val age = (clock.millis() - lastLocationTime).coerceAtLeast(0L)
            value = txt(R.string.last_fix_2) + formatLastLocation(lastLocationTime, age, clock.zone())
            if (age >= 3_600_000L) break
            delay(if (age < 60_000L) 1_000L else 60_000L - age % 60_000L)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val warning = locationWarning
        if (warning != null && isServiceEnabled) {
            RecordingWarningBanner(warning = warning, onRecoveryClick = { showRecoveryDialog = true })
        }
        SettingsCard {
            SettingsToggleItem(
                icon = state.icon,
                title = txt(R.string.location_recording),
                subtitle = state.label + lastFix,
                checked = isServiceEnabled,
                onCheckedChange = viewModel::setServiceEnabled,
                hasWarning = state.isProblem,
                iconTint = state.color()
            )
            if (!isServiceEnabled && warning != null) {
                val denied = warning.type == WarningType.PERMISSION_DENIED
                if (denied || warning.type == WarningType.SERVICE_START_FAILED) {
                    SettingsDivider()
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(warning.message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { if (denied) onPermissions() else viewModel.setServiceEnabled(true) }) {
                            Text(if (denied) txt(R.string.check_permissions) else txt(R.string.retry))
                        }
                    }
                }
            }
            if (isServiceEnabled && tracking.isTracking && (minutes >= 3 || retrying)) {
                SettingsDivider()
                SettingsClickableItem(
                    icon = state.icon,
                    title = txt(R.string.no_location_for_min, minutes),
                    subtitle = if (retrying) txt(R.string.trying_to_register_again_open) else txt(R.string.open_recording_diagnostics),
                    hasWarning = true,
                    onClick = onDiagnostics
                )
            }
        }
    }
}

internal fun formatLastLocation(time: Long, ageMs: Long, zone: ZoneId): String = when {
    ageMs < 60_000 -> txt(R.string.s_ago, ageMs / 1_000)
    ageMs < 3_600_000 -> txt(R.string.min_ago, ageMs / 60_000)
    else -> SimpleDateFormat(txt(R.string.mmm_d_h_mm), Locale.getDefault()).inZone(zone).format(Date(time))
}

/**
 * 画面に一時表示するメッセージ（ViewModel の messages）をスナックバーに出す
 */
@Composable
fun rememberSettingsSnackbar(vararg messages: Flow<String>): SnackbarHostState {
    val state = remember { SnackbarHostState() }
    messages.forEach { flow ->
        LaunchedEffect(flow) { flow.collect { state.showSnackbar(it) } }
    }
    return state
}
