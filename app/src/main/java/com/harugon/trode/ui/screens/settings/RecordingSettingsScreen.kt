package com.harugon.trode.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.tracker.StepSensorAvailability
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
    val stepSensorEnabled by viewModel.stepSensorEnabled.collectAsStateWithLifecycle()
    val wifiTrialEnabled by viewModel.wifiTrialEnabled.collectAsStateWithLifecycle()
    // 歩数センサーを使えるか（権限は設定アプリで変えられるので、画面に戻るたびに読み直す）
    var stepAvailability by remember { mutableStateOf(viewModel.stepSensorAvailability()) }
    LifecycleResumeEffect(Unit) {
        stepAvailability = viewModel.stepSensorAvailability()
        onPauseOrDispose { }
    }
    var confirmDeleteWifi by remember { mutableStateOf(false) }
    if (confirmDeleteWifi) DeleteWifiDialog(onDelete = viewModel::deleteWifiRecords) { confirmDeleteWifi = false }
    var confirmStepSensor by remember { mutableStateOf(false) }
    if (confirmStepSensor) {
        StepSensorConfirmDialog(
            onConfirm = {
                viewModel.setStepSensorEnabled(true)
                confirmStepSensor = false
            },
            onDismiss = { confirmStepSensor = false }
        )
    }

    val snackbarHostState = rememberSettingsSnackbar(viewModel.messages)
    SettingsScaffold(title = SettingsCategory.RECORDING.title, onBack = onBack, snackbarHostState = snackbarHostState) {
        item {
            SettingsCard {
                SettingsClickableItem(
                    icon = Icons.Default.Checklist,
                    title = "記録の権限とバッテリー",
                    subtitle = "位置情報・身体活動の許可と省電力設定を確認します",
                    onClick = { onNavigate(Routes.ONBOARDING) }
                )
                SettingsDivider()
                // 初期値はオン。使えない端末（センサーがない・接続した機器のもの・権限がない）では記録しないので、
                // オンのままでも警告にはせず、オフに見せて理由を出す（権限を許可すれば、設定どおり記録を始める）
                val stepUsable = stepAvailability == StepSensorAvailability.AVAILABLE
                SettingsToggleItem(
                    icon = Icons.AutoMirrored.Filled.DirectionsWalk,
                    title = "歩数を記録",
                    subtitle = when {
                        stepAvailability == StepSensorAvailability.NO_PERMISSION ->
                            "${stepAvailability.label}。端末の設定でこのアプリに許可すると記録できます"
                        !stepUsable -> "${stepAvailability.label}。そのため記録しません"
                        stepSensorEnabled -> "この端末のセンサーで測った歩数を移動の詳細に表示します"
                        else -> "オンにすると、移動の詳細に歩数を出します（この端末の歩数センサーだけを使います）"
                    },
                    checked = stepSensorEnabled && stepUsable,
                    enabled = stepUsable,
                    onCheckedChange = { enabled ->
                        if (!enabled) viewModel.setStepSensorEnabled(false)
                        else confirmStepSensor = true
                    }
                )
                SettingsDivider()
                SettingsToggleItem(
                    icon = Icons.Default.Wifi,
                    title = "Wi-Fi で店と滞在を見分ける",
                    subtitle = "まわりの Wi-Fi を端末の中にだけ残し、ビルや地下街の店の見分けと、出発の検知に使います。Wi-Fi の名前は残しません",
                    checked = wifiTrialEnabled,
                    onCheckedChange = viewModel::setWifiTrialEnabled
                )
                SettingsDivider()
                SettingsClickableItem(
                    icon = Icons.Default.DeleteSweep,
                    title = "これまでの Wi-Fi の記録を消す",
                    subtitle = "オフにしても、それまでの記録は残ります。位置の記録とタイムラインは消えません",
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
    val context = LocalContext.current
    SettingsScaffold(SettingsCategory.NOTIFICATIONS.title, onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item {
            SettingsCard {
                // 通知の重要度・ロック画面での表示は OS の設定で変える（アプリからは変えない）
                SettingsClickableItem(
                    icon = Icons.Default.Notifications,
                    title = "通知の設定",
                    subtitle = "「位置情報の記録」（記録中の通知）と「記録の警告」は、端末の設定で別々にオン・オフできます",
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
                    title = "ウィジェットに場所の名前を出す",
                    subtitle = if (showWidgetPlaceNames) "ホーム画面のウィジェットに、今いる場所の名前を出します"
                    else "場所の名前は出さず「滞在中」とだけ出します（ホーム画面を人に見られても場所が分からないように）",
                    checked = showWidgetPlaceNames,
                    onCheckedChange = viewModel::setShowWidgetPlaceNames
                )
            }
        }
        item {
            SettingsFootnote(
                "記録中の通知とウィジェットには、記録の状態と最後に位置が届いた時刻を出します。" +
                        "通知には場所の名前を出さず、ロック画面では状態だけを出します。"
            )
        }
    }
}

@Composable
private fun DeleteWifiDialog(onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.DeleteSweep, contentDescription = null) },
        title = { Text("Wi-Fi の記録を消す") },
        text = { Text("これまでに残した、まわりの Wi-Fi の一覧と、つないだ Wi-Fi の記録をすべて消します。位置の記録・タイムラインは消えません。") },
        confirmButton = { TextButton(onClick = { onDelete(); onDismiss() }) { Text("消す") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } }
    )
}

@Composable
private fun StepSensorConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.AutoMirrored.Filled.DirectionsWalk, contentDescription = null) },
        title = { Text("歩数を記録する") },
        text = {
            Text(
                "位置の記録中に、この端末の歩数センサーの値を記録します。この端末を持って歩いた歩数だけを使い、" +
                        "接続したウォッチ・歩数計の歩数や、ヘルスケアのアプリ（Health Connect など）に保存された運動の記録は使いません。\n\n" +
                        "記録した歩数は移動の詳細に出します。タイムラインの判定（滞在・移動の見分け）には使いません。" +
                        "歩数は端末の中にだけ残し、Webhook・エクスポートでは送りません。\n\n" +
                        "端末によっては、接続したウォッチの歩数が本体の歩数に混ざる可能性があります。" +
                        "端末を置いたままウォッチだけで歩いて歩数が増えるときは、オフにしてください。"
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("記録する") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } }
    )
}
