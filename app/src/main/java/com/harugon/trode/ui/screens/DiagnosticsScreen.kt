package com.harugon.trode.ui.screens

import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.ui.components.ReadableLazyColumn
import com.harugon.trode.ui.screens.settings.SettingsCard
import com.harugon.trode.ui.screens.settings.SettingsSection
import com.harugon.trode.ui.screens.settings.SettingsCategory
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import com.harugon.trode.ui.screens.settings.SettingsDivider
import com.harugon.trode.ui.screens.settings.SettingsToggleItem
import com.harugon.trode.ui.screens.settings.SettingsClickableItem
import com.harugon.trode.ui.screens.settings.SettingsInfoItem
import com.harugon.trode.ui.screens.settings.SettingsSectionHeader
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.HourglassBottom
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.diagnostics.AltitudeDiagnostics
import com.harugon.trode.diagnostics.GnssDiagnostics
import com.harugon.trode.diagnostics.ExitReasons
import com.harugon.trode.diagnostics.PowerLabels
import com.harugon.trode.diagnostics.PowerState
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.diagnostics.RawSpeedAnalysis
import com.harugon.trode.diagnostics.SegmentOutline
import com.harugon.trode.diagnostics.SpeedTrustRule
import com.harugon.trode.diagnostics.TimelineDelta
import com.harugon.trode.service.filter.RejectReason
import com.harugon.trode.diagnostics.StepComparisonRow
import com.harugon.trode.tracker.StepSensorAvailability
import com.harugon.trode.ui.DiagnosticsViewModel
import com.harugon.trode.ui.PowerNow
import com.harugon.trode.ui.SpeedDiagnostics
import com.harugon.trode.ui.StepDiagnostics
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val diagTime = DateTimeFormatter.ofPattern("M/d(E) H:mm", Locale.JAPANESE)

/** 記録制御のログは数秒単位の前後関係を見るので秒まで出す */
private val traceTime = DateTimeFormatter.ofPattern("M/d(E) H:mm:ss", Locale.JAPANESE)
private val diagDay = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPANESE)
private val clockTime = DateTimeFormatter.ofPattern("H:mm", Locale.JAPANESE)

/**
 * 診断情報（端末の中にだけある情報。記録が途切れたときの手がかり）
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiagnosticsScreen(
    onBack: (() -> Unit)?,
    onOpenQuality: (() -> Unit)? = null,
    section: SettingsSection? = null,
    viewModel: DiagnosticsViewModel = hiltViewModel()
) {
    val technical = onOpenQuality == null
    LaunchedEffect(viewModel, technical) {
        if (technical) viewModel.selectDate(viewModel.date.value) else viewModel.refresh()
    }
    val appClock = LocalAppClock.current
    val zone = appClock.zone()
    val crashes by viewModel.crashes.collectAsStateWithLifecycle()
    val battery by viewModel.battery.collectAsStateWithLifecycle()
    val power by viewModel.power.collectAsStateWithLifecycle()
    val events = if (technical) emptyList() else viewModel.events.collectAsStateWithLifecycle().value
    val traceEvents = if (technical) viewModel.traceEvents.collectAsStateWithLifecycle().value else emptyList()
    val steps by viewModel.steps.collectAsStateWithLifecycle()
    val speed by viewModel.speed.collectAsStateWithLifecycle()
    val gnss by viewModel.gnss.collectAsStateWithLifecycle()
    val altitude by viewModel.altitude.collectAsStateWithLifecycle()
    val pressureSensor by viewModel.pressureSensor.collectAsStateWithLifecycle()
    val date by viewModel.date.collectAsStateWithLifecycle()
    val stepSensorEnabled by viewModel.stepSensorEnabled.collectAsStateWithLifecycle()
    var showTrace by remember { mutableStateOf(false) }
    val remoteEnabled by viewModel.remoteEnabled.collectAsStateWithLifecycle()
    val recordingDiagnostics by viewModel.recordingDiagnostics.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 不具合の報告を開いているときの初めの日（epochDay）。クラッシュログから開いたときは、その日
    var reportDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewingDay by remember { mutableStateOf<Long?>(null) }

    reportDay?.let { day ->
        DebugReportDialog(initialDate = LocalDate.ofEpochDay(day), onDismiss = { reportDay = null })
    }
    var confirmRemote by remember { mutableStateOf(false) }
    var confirmGaps by remember { mutableStateOf(false) }

    viewing?.let { (title, text) ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(title) },
            text = {
                SelectionContainer {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                Row {
                    viewingDay?.let { day ->
                        TextButton(onClick = {
                            viewing = null
                            reportDay = day
                        }) { Text("報告する") }
                    }
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Trode のクラッシュログ")
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(send, "クラッシュログを共有"))
                }) { Text("共有") }
                }
            },
            dismissButton = { TextButton(onClick = { viewing = null }) { Text("閉じる") } }
        )
    }
    if (confirmRemote) {
        AlertDialog(
            onDismissRequest = { confirmRemote = false },
            icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
            title = { Text("クラッシュを${viewModel.remoteServiceName}に送る") },
            text = {
                Text(
                    "アプリが異常終了したり応答しなくなったりしたときに、エラーの内容（例外の種類・発生した箇所・アプリと端末の機種とAndroidのバージョン）と、" +
                            "そのときの電池まわりの状態（省電力モード・システムによるアプリの制限・スリープ）を" +
                            "${viewModel.remoteServiceName}に送り、不具合を直すのに使います。\n\n" +
                            "位置・場所・タイムライン・画面の操作は送りません。エラーの文面にまぎれた座標・URL・トークンも消してから送ります。" +
                            "いつでもオフにできます。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setRemoteEnabled(true)
                    confirmRemote = false
                }) { Text("送る") }
            },
            dismissButton = { TextButton(onClick = { confirmRemote = false }) { Text("やめる") } }
        )
    }
    if (confirmGaps) {
        AlertDialog(
            onDismissRequest = { confirmGaps = false },
            icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
            title = { Text("記録の途切れも${viewModel.remoteServiceName}に送る") },
            text = {
                Text(
                    "記録が30分以上途切れたとき（記録を止めていたとき・アプリの更新を除く）に、" +
                            "途切れの理由・長さ・始まりの電池まわりの状態と、その前後の記録の出来事" +
                            "（記録の開始と停止、端末の起動、アプリの終了の理由、記録を止める設定、省電力モードとスリープの切り替え）とその時刻を" +
                            "${viewModel.remoteServiceName}に送ります。異常終了のときも、直前の記録の出来事を添えます。\n\n" +
                            "記録が止まる原因を端末の機種ごとに調べるのに使います。" +
                            "位置・場所・タイムラインは送りません。オンにする前の途切れは送りません。いつでもオフにできます。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setRecordingDiagnostics(true)
                    confirmGaps = false
                }) { Text("送る") }
            },
            dismissButton = { TextButton(onClick = { confirmGaps = false }) { Text("やめる") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (technical) "技術診断" else SettingsCategory.QUALITY.title) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る") }
                }
            )
        }
    ) { padding ->
        val start = when (section) {
            SettingsSection.CRASHES -> 6
            SettingsSection.EVENTS -> 8
            else -> 0
        }
        ReadableLazyColumn(
            state = rememberLazyListState(start),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (onOpenQuality == null) {
                // 判定の見比べ（試験中。判定は変えず、歩数・速度の精度と今の判定を並べるだけ）
                item { SettingsSectionHeader("判定の見比べ（試験中・判定は変えません）") }
                item { DayNavigator(date = date, onDate = viewModel::selectDate) }
                item { SettingsSectionHeader("歩数センサー") }
                item {
                    StepSensorCard(
                        steps = steps?.takeIf { it.date == date },
                        enabled = stepSensorEnabled,
                        onDelete = viewModel::deleteStepSamples
                    )
                }
                item { SettingsSectionHeader("速度の精度") }
                item { SpeedAccuracyCard(speed?.takeIf { it.date == date }) }
                item { SettingsSectionHeader("衛星の受信") }
                item { GnssCard(gnss?.takeIf { it.date == date }) }
                item { SettingsSectionHeader("高さと気圧") }
                item {
                    // センサーの状態は記録の開始・停止のたびに変わるので、開いている間も追う
                    AltitudeCard(altitude?.takeIf { it.date == date }, pressureSensor.sensorName, pressureSensor.recording)
                }

                // 記録制御のログ（出発直後の経路の欠けを調べるため。数が多いので開いたときだけ出す）
                item { SettingsSectionHeader("記録制御のログ（新しい順・14日分）") }
                item {
                    Column {
                        Text(
                            "行動認識の受信、動き出しの検知（プローブ）の開始・終了と取得点数・精度、" +
                                    "モーションセンサーの反応を無視した理由、位置の取得の間隔を残します",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { showTrace = !showTrace }) {
                            Text(if (showTrace) "閉じる" else "表示する（${traceEvents.size}件）")
                        }
                    }
                }
                if (showTrace) {
                    items(traceEvents, key = { "trace-${it.eventId}" }) { event ->
                        Column(modifier = Modifier.padding(vertical = 2.dp)) {
                            Text(
                                traceTime.format(Instant.ofEpochMilli(event.time).atZone(zone)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(eventLabel(event), style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
                return@ReadableLazyColumn
            }
            item {
                Text(
                    "ここにある情報は端末の中にだけあり、外へは送りません（下のクラッシュの送信をオンにしたときを除く）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                SettingsCard {
                    SettingsClickableItem(
                        icon = Icons.AutoMirrored.Filled.FactCheck, title = "記録の品質",
                        subtitle = "記録の途切れや移動手段・滞在の判定を確認", onClick = onOpenQuality
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.BugReport, title = "不具合を報告する",
                        subtitle = "日付を選び、その期間の記録（DB・JSON）とログをまとめてメールで送ります",
                        onClick = { reportDay = appClock.today().toEpochDay() }
                    )
                }
            }

            // 電池
            item { SettingsSectionHeader("電池の減り方（充電していない間）") }
            item {
                SettingsCard {
                    if (battery.isEmpty()) {
                        Text(
                            "まだ測れていません。15分ごとに電池残量を記録し、充電していない時間が2時間以上ある日から表示します",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        val avg = battery.take(7).map { it.drainPerDay }.average()
                        SettingsInfoItem(Icons.Default.BatteryStd, "直近の平均", "1日あたり 約${avg.toInt()}%")
                        battery.forEach { day ->
                            SettingsDivider()
                            Text(
                                "${diagDay.format(day.date)}　1時間あたり ${"%.1f".format(day.drainPerHour)}%" +
                                        "（1日なら約${day.drainPerDay.toInt()}%・${day.coveredMs / 3_600_000}時間で測定" +
                                        if (day.recordingShare < 0.5) "・記録を止めていた時間が多い）" else "）",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }

            // 電池まわりの状態（記録が止まる・遅れる手がかり）
            item { SettingsSectionHeader("電池の制限と省電力（今の状態）") }
            item { PowerStateCard(power) }

            // クラッシュ
            item { SettingsSectionHeader("アプリの異常終了（クラッシュログ）") }
            item {
                SettingsCard {
                    if (viewModel.remoteAvailable) {
                        SettingsToggleItem(
                            icon = Icons.Default.CloudUpload,
                            title = "クラッシュを${viewModel.remoteServiceName}に送る",
                            subtitle = "不具合を直すため、異常終了の内容だけを送ります（位置は送りません）",
                            checked = remoteEnabled,
                            onCheckedChange = { if (it) confirmRemote = true else viewModel.setRemoteEnabled(false) }
                        )
                        SettingsDivider()
                        SettingsToggleItem(
                            icon = Icons.Default.LocationOff,
                            title = "記録の途切れも送る",
                            subtitle = if (remoteEnabled) {
                                "記録が止まる原因を調べるため、途切れの理由と前後の記録の出来事を送ります（位置は送りません）"
                            } else {
                                "クラッシュの送信をオンにすると選べます"
                            },
                            checked = recordingDiagnostics,
                            enabled = remoteEnabled,
                            onCheckedChange = { if (it) confirmGaps = true else viewModel.setRecordingDiagnostics(false) }
                        )
                        SettingsDivider()
                    }
                    if (crashes.isEmpty()) {
                        Text("異常終了はありません", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
                    } else {
                        crashes.forEach { log ->
                            SettingsClickableItem(
                                showChevron = false,
                                icon = Icons.Default.BugReport,
                                title = diagTime.format(Instant.ofEpochMilli(log.time).atZone(zone)),
                                subtitle = log.title,
                                onClick = {
                                    scope.launch {
                                        viewingDay = Instant.ofEpochMilli(log.time).atZone(zone).toLocalDate().toEpochDay()
                                        viewing = "クラッシュログ" to viewModel.crashText(log)
                                    }
                                }
                            )
                            SettingsDivider()
                        }
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.DeleteSweep,
                            title = "クラッシュログを消す",
                            onClick = viewModel::deleteCrashLogs,
                            isDestructive = true
                        )
                    }
                }
            }

            // 出来事
            item { SettingsSectionHeader("記録の出来事（新しい順）") }
            if (events.isEmpty()) {
                item {
                    Text(
                        "まだありません。記録の開始・停止、端末の再起動、アプリの終了などをここに残します",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(events, key = { it.eventId }) { event ->
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    Text(
                        diagTime.format(Instant.ofEpochMilli(event.time).atZone(zone)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(eventLabel(event), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

private fun eventLabel(event: RecordingEventEntity): String = when (runCatching { RecordingEventType.valueOf(event.type) }.getOrNull()) {
    RecordingEventType.RECORDING_STARTED -> "記録を始めました"
    RecordingEventType.RECORDING_STOPPED -> "記録を止めました"
    RecordingEventType.DEVICE_BOOT -> "端末が起動しました"
    RecordingEventType.PROCESS_EXIT -> {
        val code = ExitReasons.codeOf(event.detail)
        "アプリが終了しました: " + (code?.let(ExitReasons::label) ?: "理由不明") +
                event.detail?.substringAfter('|', "")?.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()
    }
    RecordingEventType.SETTING_ISSUE -> "記録を止める設定: ${event.detail.orEmpty()}"
    RecordingEventType.SERVICE_RECOVERED -> "止まっていた記録を再開しました"
    RecordingEventType.POWER_STATE -> "電池まわりの状態: " + (PowerState.decode(event.detail)?.describe() ?: event.detail.orEmpty())
    RecordingEventType.DEVICE_IDLE ->
        if (PowerLabels.isIdle(event.detail)) "端末がスリープ（Doze）に入りました" else "端末がスリープ（Doze）から戻りました"
    RecordingEventType.AR_REGISTERED -> "行動認識: ${event.detail.orEmpty()}"
    RecordingEventType.AR_FIRST_RESULT -> "行動認識を受信: ${event.detail.orEmpty()}"
    RecordingEventType.AR_NO_RESULT -> "行動認識の受信に失敗: ${event.detail.orEmpty()}"
    RecordingEventType.MOTION_TRIGGER -> "動きの検知: ${event.detail.orEmpty()}"
    RecordingEventType.PROBE_STARTED -> "高頻度の測位を開始: ${event.detail.orEmpty()}"
    RecordingEventType.PROBE_ENDED -> "高頻度の測位を終了: ${event.detail.orEmpty()}"
    RecordingEventType.GPS_PROMOTION -> "位置から移動に切り替え: ${event.detail.orEmpty()}"
    RecordingEventType.LOCATION_REQUEST -> "位置の取得: ${event.detail.orEmpty()}"
    RecordingEventType.STEP_SENSOR -> "歩数センサー: ${event.detail.orEmpty()}"
    null -> event.type
}

/**
 * 今の電池まわりの状態（アプリの制限の段階・省電力モード・省電力時の位置情報・スリープ）
 *
 * 変わったときの記録は「記録の出来事」（スリープは技術診断の記録制御のログ）に残り、記録の途切れの理由にも使う。
 */
@Composable
private fun PowerStateCard(power: PowerNow?) {
    SettingsCard {
        if (power == null) {
            Text("読み込み中", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
        } else {
            val state = power.state
            SettingsInfoItem(
                Icons.Default.HourglassBottom, "アプリの制限の段階", PowerLabels.bucket(state.standbyBucket),
                supporting = "使う頻度でシステムが決めます。「まれに使う」「制限」では、15分ごとの見回りや記録の再開が大きく遅れることがあります"
            )
            SettingsDivider()
            SettingsInfoItem(
                Icons.Default.BatterySaver, "省電力モード", if (state.powerSave) "オン" else "オフ",
                supporting = "オンのときは、下の位置情報の扱いによって記録が止まることがあります"
            )
            SettingsDivider()
            SettingsInfoItem(
                Icons.Default.LocationOff, "省電力モードのときの位置情報", PowerLabels.locationMode(state.locationPowerSaveMode),
                supporting = "省電力モードがオフのときは、いつも「変えない」になります"
            )
            SettingsDivider()
            SettingsInfoItem(
                Icons.Default.Bedtime, "端末のスリープ（Doze）", if (power.idle) "スリープ中" else "起きている",
                supporting = "画面を見ている間は起きています。スリープに入った・戻った時刻は、技術診断の記録制御のログに残します"
            )
            val problems = state.problems
            Text(
                if (problems.isEmpty()) {
                    "Android から分かる範囲では、記録を止める状態ではありません。" +
                            "メーカー独自の省電力機能（Galaxy の「スリープ中のアプリ」など）は Android から読めないので、端末の設定で確かめてください"
                } else {
                    "記録が止まる・遅れるおそれがあります: " + problems.joinToString("、")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (problems.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

/**
 * 歩数センサーの状態と、1日のタイムラインの区間ごとの歩数
 *
 * 移動なのに歩数が多い・滞在なのに歩いているなど、今の判定と歩数が食い違うところを見つけるためのもの。
 */
@Composable
private fun StepSensorCard(
    steps: StepDiagnostics?,
    enabled: Boolean,
    onDelete: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("歩数の記録を消す") },
            text = { Text("これまでに記録した歩数をすべて消します。位置の記録・タイムラインは消えません。") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    confirmDelete = false
                }) { Text("消す") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("やめる") } }
        )
    }
    SettingsCard {
        Text(
            "この端末の歩数センサーの値だけを使います。接続したウォッチ・歩数計や、ヘルスケアのアプリに保存された歩数は使いません。" +
                    "歩数はタイムラインの判定には使いません。移動の詳細に出すほか、ここで滞在・移動と見比べられます（端末の外へは送りません）",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
        if (steps == null) {
            Text("読み込み中…", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            return@SettingsCard
        }
        val status = steps.status
        SettingsInfoItem(
            Icons.AutoMirrored.Filled.DirectionsWalk,
            "状態",
            when {
                status.availability != StepSensorAvailability.AVAILABLE -> status.availability.label
                !enabled -> "オフ（設定 → 記録とセンサー でオンにできます）"
                status.recording -> "記録中"
                else -> "位置の記録中だけ記録します"
            }
        )
        status.sensorName?.let { name ->
            Text(
                "センサー: $name",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Text(
            when {
                steps.failed -> "この日のタイムラインか歩数を読めませんでした"
                else -> "合計 ${steps.total.counted.toInt()}歩" +
                        (if (steps.total.unattributed > 0) "（ほかに時刻の分からない ${steps.total.unattributed}歩）" else "") +
                        (if (steps.total.anomalies > 0) "・異常な値 ${steps.total.anomalies}件（数えていません）" else "")
            },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        steps.rows.forEach { row ->
            SettingsDivider()
            StepComparisonLine(row)
        }
        if (!steps.failed && steps.rows.isEmpty()) {
            Text(
                "この日のタイムラインはありません",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.DeleteSweep,
            title = "歩数の記録を消す",
            onClick = { confirmDelete = true },
            isDestructive = true
        )
    }
}

@Composable
private fun StepComparisonLine(row: StepComparisonRow) {
    val zone = LocalAppClock.current.zone()
    val range = "${clockTime.format(Instant.ofEpochMilli(row.start).atZone(zone))}〜" +
            clockTime.format(Instant.ofEpochMilli(row.end).atZone(zone))
    val detail = buildString {
        append("${row.steps.toInt()}歩")
        if (row.end > row.start) append("・毎分${"%.0f".format(row.stepsPerMinute)}歩")
        row.medianSpeedMps?.let { append("・GPS ${"%.1f".format(it * 3.6)}km/h") }
    }
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("$range　${row.label}", style = MaterialTheme.typography.bodySmall)
        Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 見比べる日の切り替え（歩数・速度の精度で共通） */
@Composable
private fun DayNavigator(date: LocalDate, onDate: (LocalDate) -> Unit) {
    val today = LocalAppClock.current.today()
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { onDate(date.minusDays(1)) }) { Text("前の日") }
            Text(
                diagDay.format(date),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            TextButton(onClick = { onDate(date.plusDays(1)) }, enabled = date < today) { Text("次の日") }
        }
    }
}

/**
 * 速度の精度の付き方と、条件ごとに精度の悪い速度を外したときに判定がどう変わるか
 *
 * 屋内のずれで出た偽の速度が、偽の出発・偽の移動を作っていないかを確かめるためのもの。
 * 差は「変わった」ことを示すだけなので、良くなったかは本当の出発・到着の時刻と照らして判断する。
 */
@Composable
private fun SpeedAccuracyCard(speed: SpeedDiagnostics?) {
    SettingsCard {
        Text(
            "位置に付く「速度の精度」（真の速さが 速度±精度 に入る確率が68%の幅）を記録しています。" +
                    "条件ごとに精度の悪い速度を使わずに判定し直し、今の判定との差を並べます。" +
                    "どれも今の設定で計算し直したもので、表示中のタイムラインは変えません。差が良い方向かは、実際の出発・到着の時刻と照らしてください",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
        val report = speed?.report
        if (speed == null || report == null) {
            Text(
                if (speed == null) "読み込み中…" else "この日の位置を読めませんでした",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            return@SettingsCard
        }
        val comparison = report.comparison
        val stats = comparison.stats
        Text(
            "採用した位置 ${stats.total}点のうち、速度あり ${stats.withSpeed}点・速度の精度あり ${stats.withSpeedAccuracy}点" +
                    (stats.medianSpeedAccuracy?.let { "（中央値 ${"%.1f".format(it)}m/s）" } ?: "") + "\n" +
                    "精度 ≥ 速度の速度 ${stats.untrusted}点（うち動いているとみなされる速さ ${stats.untrustedMoving}点）\n" +
                    "ベアリングの精度あり ${stats.withBearingAccuracy}点・高度の精度あり ${stats.withVerticalAccuracy}点",
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        if (stats.withSpeedAccuracy == 0) {
            Text(
                "この日は速度の精度が付いた位置がありません（記録した端末・測位の方法によっては付きません）",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        } else {
            val trips = comparison.current.count { it.kind == SegmentOutline.Kind.TRIP }
            Text(
                "今の判定: 移動 ${trips}件・合計 ${comparison.current.filter { it.kind == SegmentOutline.Kind.TRIP }.sumOf { it.durationMs } / 60_000}分",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            comparison.variants.forEach { (rule, delta) -> TimelineDeltaBlock(rule, delta) }
        }
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        RawSpeedBlock(report.raw)
        Spacer(modifier = Modifier.height(8.dp))
    }
}

/**
 * 衛星の受信の診断（1日分）
 *
 * 受信の強さの帯ごとに、申告された精度と却下の割合を並べる。
 */
@Composable
private fun GnssCard(gnss: GnssDiagnostics?) {
    SettingsCard {
        Text(
            "位置に、そのときの衛星の受信の状態（使った衛星の数・電波の強さ・L5 帯）を記録しています。" +
                    "電波の強さ（上位4機の平均 C/N0）ごとに、申告された精度と保存時に却下した点を並べます。" +
                    "弱い帯で精度の申告が小さいままなら、精度の申告を信じすぎています",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
        when {
            gnss == null -> GnssLine("読み込み中…")
            gnss.failed -> GnssLine("この日の位置を読めませんでした")
            gnss.total == 0 -> GnssLine("この日の位置はありません")
            gnss.withStatus == 0 -> GnssLine(
                "この日は衛星の状態が付いた位置がありません（この機能を入れる前の記録、おおよその位置だけの権限、" +
                        "衛星の状態を出さない端末では付きません）"
            )
            else -> {
                GnssLine(
                    "位置 ${gnss.total}点のうち、衛星の状態あり ${gnss.withStatus}点・L5 帯を使った点 ${gnss.withL5}点\n" +
                            "使った衛星の数の中央値 ${gnss.medianUsed?.let { "${it}機" } ?: "—"}・" +
                            "電波の強さの中央値 ${gnss.medianCn0?.let { "%.1fdB-Hz".format(it) } ?: "—"}"
                )
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                gnss.bands.forEach { b ->
                    GnssLine(
                        "${b.band.label}: ${b.count}点・精度の中央値 ${b.medianAccuracy?.let { "%.0fm".format(it) } ?: "—"}・" +
                                "却下 ${b.rejected}点（${b.rejected * 100 / b.count}%）"
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

/**
 * 高さと気圧の診断（1日分）
 *
 * 海面からの高さが位置に付いているか、気圧を残しているかを見る（気圧は地下鉄の推定の証拠にだけ使う）。
 */
@Composable
private fun AltitudeCard(altitude: AltitudeDiagnostics?, sensorName: String?, recording: Boolean) {
    SettingsCard {
        Text(
            "位置の高さを、GPS の楕円体からの高さとは別に、海面からの高さ（標高）でも記録しています。" +
                    "移動の高さのグラフと GPX はこちらを使います。気圧センサーのある端末では、記録中の気圧も残します",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
        )
        GnssLine(
            when {
                sensorName == null -> "気圧センサー: この端末にはありません"
                recording -> "気圧センサー: 記録中（$sensorName）"
                else -> "気圧センサー: 記録していません（$sensorName。位置の記録中だけ動かします）"
            }
        )
        when {
            altitude == null -> GnssLine("読み込み中…")
            altitude.failed -> GnssLine("この日の位置を読めませんでした")
            else -> {
                GnssLine(
                    if (altitude.total == 0) "この日の位置はありません"
                    else "位置 ${altitude.total}点のうち、高度あり ${altitude.withAltitude}点・海面からの高さあり ${altitude.withMsl}点" +
                            (altitude.medianSeparation?.let { "\n楕円体からの高さとの差の中央値 ${"%.1f".format(it)}m（日本ではおよそ 30〜40m）" } ?: "")
                )
                GnssLine(
                    if (altitude.pressureCount == 0) "この日の気圧の記録はありません"
                    else "気圧 ${altitude.pressureCount}件・${"%.2f".format(altitude.pressureMin)}〜${"%.2f".format(altitude.pressureMax)}hPa" +
                            "（高さにしておよそ ${"%.0f".format(altitude.pressureRangeMeters)}m の幅。天気の変化も入ります）"
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun GnssLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
}

/** 1つの条件で速度を外したときの、今の判定との差 */
@Composable
private fun TimelineDeltaBlock(rule: SpeedTrustRule, delta: TimelineDelta) {
    val zone = LocalAppClock.current.zone()
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text("${rule.label}（${rule.description}）", style = MaterialTheme.typography.labelMedium)
        if (!delta.changed) {
            Text("判定は変わりません", style = MaterialTheme.typography.bodySmall)
            return@Column
        }
        Text(
            "移動 ${delta.tripsBefore}→${delta.tripsAfter}件・合計 ${signedMinutes(delta.tripMsAfter - delta.tripMsBefore)}・" +
                    "滞在 ${delta.visitsBefore}→${delta.visitsAfter}件" +
                    (if (delta.modeChanges > 0) "・移動手段が変わる ${delta.modeChanges}件" else ""),
            style = MaterialTheme.typography.bodySmall
        )
        delta.shifted.forEach { shift ->
            Text(
                "${outlineLabel(shift.current, zone)}: 出発 ${signedSeconds(shift.startShiftMs)}・到着 ${signedSeconds(shift.endShiftMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        delta.removedTrips.forEach {
            Text("消える: ${outlineLabel(it, zone)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        delta.addedTrips.forEach {
            Text("増える: ${outlineLabel(it, zone)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 却下した点も含めた、保存時の判定ごとの速度の精度 */
@Composable
private fun RawSpeedBlock(raw: RawSpeedAnalysis) {
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text("保存時の判定ごと（却下した点も含む）", style = MaterialTheme.typography.labelMedium)
        raw.groups.forEach { group ->
            Text(
                "${rejectLabel(group.reason)} ${group.count}点: 速度の精度あり ${group.withSpeedAccuracy}点・" +
                        "動きを裏付ける速度 ${group.trustedMoving}点・精度の悪い動く速さの速度 ${group.untrustedMoving}点",
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (raw.fastConfirmed > 0) {
            Text(
                "GPS の速度が速い移動を裏付けたとして採用した点 ${raw.fastConfirmed}点（うち精度 ≥ 速度 ${raw.fastConfirmedUntrusted}点）",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun rejectLabel(reason: String?): String = when (reason) {
    null -> "採用"
    else -> runCatching { RejectReason.valueOf(reason) }.getOrNull()?.let { "却下（${it.description}）" } ?: "却下（$reason）"
}

private fun outlineLabel(outline: SegmentOutline, zone: ZoneId): String {
    val kind = when (outline.kind) {
        SegmentOutline.Kind.VISIT -> "滞在"
        SegmentOutline.Kind.TRIP -> "移動（${outline.mode?.label.orEmpty()}）"
        SegmentOutline.Kind.GAP -> "記録なし"
    }
    return "${clockTime.format(Instant.ofEpochMilli(outline.start).atZone(zone))}〜" +
            "${clockTime.format(Instant.ofEpochMilli(outline.end).atZone(zone))}の$kind"
}

private fun signedSeconds(ms: Long): String = when {
    ms == 0L -> "ずれなし"
    ms > 0 -> "${ms / 1000}秒遅く"
    else -> "${-ms / 1000}秒早く"
}

private fun signedMinutes(ms: Long): String = when {
    ms == 0L -> "移動時間は同じ"
    ms > 0 -> "移動時間 +${ms / 60_000}分"
    else -> "移動時間 -${-ms / 60_000}分"
}
