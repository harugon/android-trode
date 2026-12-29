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
            title = "精度フィルター",
            description = "精度が悪い位置（Wi-Fi・基地局の推定など）を除外します。" +
                    "厳しくすると滞在地点が正確になりますが、屋内では記録が減ることがあります。",
            options = TimelineSettingsStore.MAX_ACCURACY_OPTIONS.map { it to "${it}m以内" + if (it == 100) "（標準）" else "" },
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
            title = "滞在とみなす時間",
            description = "短くするとコンビニなどの短い立ち寄りも記録し、長くすると渋滞や電車待ちを滞在にしにくくなります。",
            options = TimelineSettingsStore.STAY_MIN_MINUTES_OPTIONS.map { it to "${it}分以上" + if (it * 60_000L == TimelineConfig.STAY_MIN_DURATION_MS) "（標準）" else "" },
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
            title = { Text("過去の日にも適用") },
            text = {
                Text(
                    "確定した日（日付が変わって4時間たった日）は、その時点の判定のまま保存されています。" +
                            "今の判定の設定で作り直しますか？\n\n" +
                            "作り直しはバックグラウンドで少しずつ行います。手で直した移動手段は残ります。" +
                            "外部連携（Webhook）を使っている場合は、判定が変わった日を送り直します。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.applyParamsToFinalizedDays()
                    showRebuildConfirm = false
                }) { Text("作り直す") }
            },
            dismissButton = { TextButton(onClick = { showRebuildConfirm = false }) { Text("キャンセル") } }
        )
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(title = SettingsCategory.ADVANCED.title, onBack = onBack, snackbarHostState = snackbarHostState) {
        item { SettingsSectionHeader("タイムラインの判定") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.FilterAlt,
                    title = "精度フィルター",
                    subtitle = "精度${timelineParams.maxAccuracyM.toInt()}m以内の位置だけを使う",
                    onClick = { showAccuracyDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.Timer,
                    title = "滞在とみなす時間",
                    subtitle = "同じ場所に${timelineParams.stayMinDurationMs / 60_000}分以上いたら滞在として記録",
                    onClick = { showStayDialog = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Timeline,
                    title = "経路のなめらか補正",
                    subtitle = "GPS誤差によるジグザグを補正し、移動距離も正確にします",
                    checked = timelineParams.smoothing,
                    onCheckedChange = { viewModel.setSmoothing(it) }
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.History,
                    title = "過去の日にも適用",
                    subtitle = "設定の変更は、まだ確定していない日（今日など）にすぐ反映されます。確定した日は、その時点の判定のまま保存されています",
                    onClick = { showRebuildConfirm = true },
                    showChevron = false
                )
                SettingsDivider()
                SettingsInfoItem(
                    icon = Icons.Default.Speed,
                    title = "速度フィルター",
                    value = "自動",
                    supporting = "ありえない速度の跳び（ワープ）は自動で除外します。" +
                            "GPS速度で裏付けが取れる新幹線などの高速移動は除外しません。"
                )
            }
        }
        item { SettingsSectionHeader("診断") }
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.MonitorHeart,
                    title = "技術診断",
                    subtitle = "歩数センサー・速度の精度の比較、記録制御のログ",
                    onClick = { onNavigate(Routes.DIAGNOSTICS) }
                )
            }
        }
    }
}
