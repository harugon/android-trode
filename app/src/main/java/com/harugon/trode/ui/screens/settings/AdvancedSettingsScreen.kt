package com.harugon.trode.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.TimelineConfig
import com.harugon.trode.timeline.TimelineSettingsStore
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.navigation.Routes

/**
 * 設定 → 詳細設定（タイムラインの判定・診断情報）
 *
 * 判定の変更はまだ確定していない日にすぐ反映する。確定した日は「過去の日にも適用」で作り直す。
 */
@Composable
internal fun AdvancedSettingsScreen(
    viewModel: SettingsViewModel = hiltViewModel(),
    onBack: (() -> Unit)?,
    onNavigate: (route: String) -> Unit,
    section: SettingsSection? = null
) {
    val timelineParams by viewModel.timelineParams.collectAsStateWithLifecycle()
    var showAccuracyDialog by rememberSaveable { mutableStateOf(section == SettingsSection.ACCURACY) }
    var showStayDialog by rememberSaveable { mutableStateOf(section == SettingsSection.STAY) }
    var showRebuildConfirm by remember { mutableStateOf(false) }

    if (showAccuracyDialog) {
        OptionPickerDialog(
            title = txt(R.string.accuracy_filter),
            description = txt(R.string.excludes_inaccurate_positions_estimates),
            options = TimelineSettingsStore.MAX_ACCURACY_OPTIONS.map { it to txt(R.string.within_m, it) + if (it == 100) txt(R.string.standard_2) else "" },
            selected = timelineParams.maxAccuracyM.toInt(),
            onSelect = {
                viewModel.setMaxAccuracy(it)
                showAccuracyDialog = false
            },
            onDismiss = { showAccuracyDialog = false }
        )
    }
    if (showStayDialog) {
        OptionPickerDialog(
            title = txt(R.string.time_to_count_as_a_stay),
            description = txt(R.string.a_shorter_time_also_records_brief_stops),
            options = TimelineSettingsStore.STAY_MIN_MINUTES_OPTIONS.map { it to txt(R.string.min_or_more, it) + if (it * 60_000L == TimelineConfig.STAY_MIN_DURATION_MS) txt(R.string.standard_2) else "" },
            selected = (timelineParams.stayMinDurationMs / 60_000).toInt(),
            onSelect = {
                viewModel.setStayMinMinutes(it)
                showStayDialog = false
            },
            onDismiss = { showStayDialog = false }
        )
    }
    if (showRebuildConfirm) {
        AlertDialog(
            onDismissRequest = { showRebuildConfirm = false },
            title = { Text(txt(R.string.apply_to_past_days_too)) },
            text = {
                Text(
                    txt(R.string.finished_days_4_hours_after_the_date)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.applyParamsToFinalizedDays()
                    showRebuildConfirm = false
                }) { Text(txt(R.string.rebuild)) }
            },
            dismissButton = { TextButton(onClick = { showRebuildConfirm = false }) { Text(txt(R.string.cancel_2)) } }
        )
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(title = SettingsCategory.ADVANCED.title, onBack = onBack, snackbarHostState = snackbarHostState) {
        item { SettingsSectionHeader(txt(R.string.timeline_detection)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.FilterAlt,
                    title = txt(R.string.accuracy_filter),
                    subtitle = txt(R.string.uses_only_positions_within_m_accuracy, timelineParams.maxAccuracyM.toInt()),
                    onClick = { showAccuracyDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Timer,
                    title = txt(R.string.time_to_count_as_a_stay),
                    subtitle = txt(R.string.records_a_stay_after_minutes_or_more_at, timelineParams.stayMinDurationMs / 60_000),
                    onClick = { showStayDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Timeline,
                    title = txt(R.string.smooth_routes),
                    subtitle = txt(R.string.corrects_zigzags_from_gps_errors_and),
                    checked = timelineParams.smoothing,
                    onCheckedChange = { viewModel.setSmoothing(it) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.History,
                    title = txt(R.string.apply_to_past_days_too),
                    subtitle = txt(R.string.changes_apply_right_away_to_days_that),
                    onClick = { showRebuildConfirm = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsInfoItem(
                    icon = Icons.Default.Speed,
                    title = txt(R.string.speed_filter),
                    value = txt(R.string.automatic_2),
                    supporting = txt(R.string.impossible_jumps_in_speed_are_always)
                )
            }
        }
        item { SettingsSectionHeader(txt(R.string.diagnostics_2)) }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.MonitorHeart,
                    title = txt(R.string.diagnostics),
                    subtitle = txt(R.string.compare_step_sensor_and_speed_accuracy),
                    onClick = { onNavigate(Routes.DIAGNOSTICS) }
                )
            }
        }
    }
}
