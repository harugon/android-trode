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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import com.harugon.trode.diagnostics.AltitudeDiagnostics
import com.harugon.trode.diagnostics.EventLog
import com.harugon.trode.diagnostics.GnssDiagnostics
import com.harugon.trode.diagnostics.PowerLabels
import com.harugon.trode.diagnostics.RawSpeedAnalysis
import com.harugon.trode.diagnostics.SegmentOutline
import com.harugon.trode.diagnostics.SpeedTrustRule
import com.harugon.trode.diagnostics.TimelineDelta
import com.harugon.trode.diagnostics.TraceFilter
import com.harugon.trode.diagnostics.VehicleSignals
import com.harugon.trode.diagnostics.WifiTrialReader
import com.harugon.trode.diagnostics.WifiTrialReport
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
private val traceTime = DateTimeFormatter.ofPattern("H:mm:ss", Locale.JAPANESE)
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
    onOpenProblems: () -> Unit = {},
    section: SettingsSection? = null,
    viewModel: DiagnosticsViewModel = hiltViewModel()
) {
    val technical = onOpenQuality == null
    LaunchedEffect(viewModel, technical) {
        if (technical) viewModel.selectDate(viewModel.date.value) else viewModel.refresh()
    }
    val appClock = LocalAppClock.current
    val zone = appClock.zone()
    val answerCheck by viewModel.answerCheck.collectAsStateWithLifecycle()
    val crashes by viewModel.crashes.collectAsStateWithLifecycle()
    val battery by viewModel.battery.collectAsStateWithLifecycle()
    val power by viewModel.power.collectAsStateWithLifecycle()
    val events = if (technical) emptyList() else viewModel.events.collectAsStateWithLifecycle().value
    val traceEvents = if (technical) viewModel.traceEvents.collectAsStateWithLifecycle().value else emptyList()
    val steps by viewModel.steps.collectAsStateWithLifecycle()
    val speed by viewModel.speed.collectAsStateWithLifecycle()
    val gnss by viewModel.gnss.collectAsStateWithLifecycle()
    val vehicles by viewModel.vehicles.collectAsStateWithLifecycle()
    val altitude by viewModel.altitude.collectAsStateWithLifecycle()
    val pressureSensor by viewModel.pressureSensor.collectAsStateWithLifecycle()
    val date by viewModel.date.collectAsStateWithLifecycle()
    val stepSensorEnabled by viewModel.stepSensorEnabled.collectAsStateWithLifecycle()
    val wifiTrial by viewModel.wifiTrial.collectAsStateWithLifecycle()
    val wifiTrialEnabled by viewModel.wifiTrialEnabled.collectAsStateWithLifecycle()
    var showTrace by remember { mutableStateOf(false) }
    var traceFilter by rememberSaveable { mutableStateOf(TraceFilter.ALL) }
    val traceLines = remember(traceEvents, traceFilter) { EventLog.lines(traceEvents, traceFilter) }
    val eventLines = remember(events) { EventLog.lines(events) }
    fun dayOf(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()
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
                    "アプリが異常終了したり応答しなくなったりしたときに、エラーの内容（例外の種類・発生した箇所・アプリのバージョン・端末の機種・Androidのバージョン）と、" +
                            "そのときの電池まわりの状態（省電力モード・システムによるアプリの制限・スリープ）を" +
                            "${viewModel.remoteServiceName}に送り、不具合を直すのに使います。\n\n" +
                            "どの端末のものかをまとめるため、このアプリだけで使うランダムな ID も付きます。" +
                            "「利用状況を送る」もオンなら、直前に開いた画面と使った機能の種類も添えます。\n\n" +
                            "位置・場所・タイムラインは送りません。エラーの文面にまぎれた座標・URL・トークンも消してから送ります。" +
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
                item { SettingsSectionHeader("答え合わせ") }
                item { AnswerCheckCard(answerCheck, onCheck = viewModel::checkAnswers) }
                // 判定の見比べ（試験中。判定は変えず、歩数・速度の精度と今の判定を並べるだけ）
                item { SettingsSectionHeader("1日ごとの判定の材料") }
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
                item { SettingsSectionHeader("車か電車かの手がかり") }
                item { VehicleSignalsCard(vehicles?.takeIf { it.date == date }) }
                item { SettingsSectionHeader("高さと気圧") }
                item {
                    // センサーの状態は記録の開始・停止のたびに変わるので、開いている間も追う
                    AltitudeCard(altitude?.takeIf { it.date == date }, pressureSensor.sensorName, pressureSensor.recording)
                }

                item { SettingsSectionHeader("滞在中の Wi-Fi") }
                item {
                    LaunchedEffect(Unit) { viewModel.loadWifiTrial() }
                    WifiTrialCard(wifiTrial, wifiTrialEnabled)
                }

                // 記録制御のログ（出発直後の経路の欠けを調べるため。数が多いので開いたときだけ出す）
                item { SettingsSectionHeader("記録制御のログ") }
                item {
                    Column {
                        Text(
                            "測位の間隔をいつ、なぜ変えたかの記録です（14日分・新しい順）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { showTrace = !showTrace }) {
                            Text(if (showTrace) "閉じる" else "表示する（${traceEvents.size}件）")
                        }
                        if (showTrace) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                TraceFilter.entries.forEach { filter ->
                                    FilterChip(selected = filter == traceFilter, onClick = { traceFilter = filter }, label = { Text(filter.label) })
                                }
                            }
                            if (traceLines.isEmpty()) Text("この種類の記録はありません", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (showTrace) {
                    itemsIndexed(traceLines, key = { _, line -> "trace-${line.id}" }) { i, line ->
                        Column {
                            val day = dayOf(line.end)
                            if (i == 0 || dayOf(traceLines[i - 1].end) != day) EventDayHeader(diagDay.format(day))
                            EventLineRow(line) { traceTime.format(Instant.ofEpochMilli(it).atZone(zone)) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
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
                        icon = Icons.AutoMirrored.Filled.FactCheck, title = "記録の確認",
                        subtitle = "自動で決めた場所・路線・移動手段が合っているかを確認", onClick = onOpenQuality
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.LocationOff, title = "記録の問題",
                        subtitle = "記録の途切れと、測位の精度の低下・位置の急変を見る", onClick = onOpenProblems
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
            item { SettingsSectionHeader("電池の減り方") }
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
                            DiagnosticsRow(
                                diagDay.format(day.date),
                                "1時間に ${"%.1f".format(day.drainPerHour)}%",
                                "${day.coveredMs / 3_600_000}時間で測定" + if (day.recordingShare < 0.5) "・記録を止めていた時間が多い日" else ""
                            )
                        }
                        DiagnosticsHelp("充電していない間の減り方です。平均は直近7日分で、1日（24時間）に直した値です。画面やほかのアプリが使った分も入ります")
                    }
                }
            }

            // 電池まわりの状態（記録が止まる・遅れる手がかり）
            item { SettingsSectionHeader("記録を止める設定（今の状態）") }
            item { PowerStateCard(power) }

            // クラッシュ
            item { SettingsSectionHeader("アプリの異常終了") }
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
            item { SettingsSectionHeader("記録の出来事") }
            if (events.isEmpty()) {
                item {
                    Text(
                        "まだありません。記録の開始・停止、端末の再起動、アプリの終了などをここに残します",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            itemsIndexed(eventLines, key = { _, line -> line.id }) { i, line ->
                Column {
                    val day = dayOf(line.end)
                    if (i == 0 || dayOf(eventLines[i - 1].end) != day) EventDayHeader(diagDay.format(day))
                    EventLineRow(line) { clockTime.format(Instant.ofEpochMilli(it).atZone(zone)) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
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
            DiagnosticsMessage("読み込み中…")
            return@SettingsCard
        }
        val state = power.state
        val problems = state.problems
        // いちばん知りたい「止まるおそれがあるか」を先に出す
        SettingsInfoItem(
            if (problems.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Warning,
            if (problems.isEmpty()) "記録を止める設定は見つかりません" else "記録が止まる・遅れるおそれがあります",
            if (problems.isEmpty()) "メーカー独自の省電力機能は、端末の設定で確かめてください" else problems.joinToString("、")
        )
        SettingsDivider()
        DiagnosticsRow("アプリの制限の段階", PowerLabels.bucket(state.standbyBucket))
        DiagnosticsRow("省電力モード", if (state.powerSave) "オン" else "オフ")
        DiagnosticsRow("省電力モードのときの位置情報", PowerLabels.locationMode(state.locationPowerSaveMode))
        DiagnosticsRow("端末のスリープ（Doze）", if (power.idle) "スリープ中" else "起きている")
        DiagnosticsHelp(
            "制限の段階は、使う頻度でシステムが決めます。「まれに使う」「制限」では、記録の再開が大きく遅れることがあります。\n\n" +
                    "省電力モードがオンのときは、位置情報の扱いによって記録が止まることがあります。オフのときは、いつも「変えない」になります。\n\n" +
                    "画面を見ている間、端末は起きています。スリープに入った・戻った時刻は、技術診断の記録制御のログに残します。\n\n" +
                    "Galaxy の「スリープ中のアプリ」など、メーカー独自の機能は Android から読めません。"
        )
    }
}

/**
 * 歩数センサーの状態と、1日のタイムラインの区間ごとの歩数
 *
 * 移動なのに歩数が多い・滞在なのに歩いているなど、今の判定と歩数が食い違うところを見つけるためのもの。
 */
@Composable
internal fun WifiTrialCard(report: WifiTrialReport?, enabled: Boolean) {
    SettingsCard {
        DiagnosticsRow("記録", if (enabled) "オン" else "オフ", "設定 → 記録とセンサー で変えたり、記録を消したりできます。下の集計は直近${WifiTrialReader.RECENT_DAYS}日の分です")
        if (report == null) return@SettingsCard DiagnosticsMessage("読み込み中…")
        DiagnosticsRow("残した回数", "${report.scans}回", "記録できた滞在 ${report.stays.size}件（確定した日のもの）")
        DiagnosticsRow(
            "同じ場所の似かた", WifiTrialReport.summary(report.same),
            "0〜1 の中央値です。下の「別の場所」よりはっきり高ければ、Wi-Fi で見分けられます"
        )
        DiagnosticsRow("近くの別の場所の似かた", WifiTrialReport.summary(report.different), "150m 以内の、別の場所の滞在どうし")
        val links = report.links
        DiagnosticsSubheader("つないだ Wi-Fi")
        DiagnosticsRow(
            "つながった回数", "${links.connections}回",
            "つないだ滞在 ${links.stays}件・番号を読めなかった回数 ${links.unreadable}回（多ければ、この端末では使えません）"
        )
        DiagnosticsRow("つないだまま分かれた滞在", "${links.split.size}組", "1つの滞在にまとめられそうなもの")
        DiagnosticsRow(
            "滞在の途中で切れた", "${links.drops}回",
            "うち2分以内につなぎ直した ${links.rejoined}回。切れただけで出発とみなすと、間違える回数です"
        )
        DiagnosticsRow("出発から切れるまで", links.leaveSummary, "滞在の終わりとの差の中央値")
    }
}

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
        if (steps == null) {
            DiagnosticsMessage("読み込み中…")
            return@SettingsCard
        }
        val status = steps.status
        if (steps.failed) {
            DiagnosticsMessage("この日のタイムラインか歩数を読めませんでした")
        } else {
            DiagnosticsRow(
                "この日の合計", "${steps.total.counted.toInt()}歩",
                listOfNotNull(
                    "時刻の分からない ${steps.total.unattributed}歩は別".takeIf { steps.total.unattributed > 0 },
                    "異常な値 ${steps.total.anomalies}件は数えていません".takeIf { steps.total.anomalies > 0 }
                ).joinToString("・").ifEmpty { null }
            )
        }
        DiagnosticsRow(
            "センサー",
            when {
                status.availability != StepSensorAvailability.AVAILABLE -> status.availability.label
                !enabled -> "オフ"
                status.recording -> "記録中"
                else -> "待機中"
            },
            when {
                status.availability != StepSensorAvailability.AVAILABLE -> null
                !enabled -> "設定 → 記録とセンサー でオンにできます"
                status.recording -> status.sensorName
                else -> "位置の記録中だけ記録します"
            }
        )
        if (steps.rows.isNotEmpty()) {
            DiagnosticsSubheader("滞在・移動ごと")
            steps.rows.forEach { row -> StepComparisonLine(row) }
        } else if (!steps.failed) {
            DiagnosticsMessage("この日のタイムラインはありません")
        }
        DiagnosticsHelp(
            "移動なのに歩数が多い、滞在なのに歩いている、といった食い違いを見つけるための表です。" +
                    "この端末の歩数センサーの値だけを使い、ウォッチやヘルスケアのアプリの歩数は使いません。" +
                    "歩数は、移動手段や滞在の判定の補助にも使います。端末の外へは送りません。"
        )
        SettingsDivider()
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
    val pace = if (row.end > row.start) "毎分 ${"%.0f".format(row.stepsPerMinute)}歩" else null
    val speed = row.medianSpeedMps?.let { "GPS ${"%.1f".format(it * 3.6)}km/h" }
    DiagnosticsRow(row.label, "${row.steps.toInt()}歩", listOfNotNull(range, pace, speed).joinToString("・"))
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
        val report = speed?.report
        if (speed == null || report == null) {
            DiagnosticsMessage(if (speed == null) "読み込み中…" else "この日の位置を読めませんでした")
            return@SettingsCard
        }
        val comparison = report.comparison
        val stats = comparison.stats
        DiagnosticsRow("採用した位置", "${stats.total}点")
        DiagnosticsRow("速度あり", "${stats.withSpeed}点")
        DiagnosticsRow(
            "速度の精度あり", "${stats.withSpeedAccuracy}点",
            stats.medianSpeedAccuracy?.let { "精度の中央値 ${"%.1f".format(it)}m/s" }
        )
        DiagnosticsRow("精度が悪く信用できない速度", "${stats.untrusted}点", "うち、動いているとみなされる速さ ${stats.untrustedMoving}点")
        if (stats.withSpeedAccuracy == 0) {
            DiagnosticsMessage("この日は速度の精度が付いた位置がありません")
        } else {
            DiagnosticsSubheader("信用できない速度を外すと、判定はどう変わるか")
            val trips = comparison.current.filter { it.kind == SegmentOutline.Kind.TRIP }
            DiagnosticsRow("今の判定", "移動 ${trips.size}件", "合計 ${trips.sumOf { it.durationMs } / 60_000}分")
            comparison.variants.forEach { (rule, delta) -> TimelineDeltaBlock(rule, delta) }
        }
        DiagnosticsSubheader("保存時の判定ごと")
        RawSpeedBlock(report.raw)
        DiagnosticsHelp(
            "速度の精度は、真の速さが 速度±精度 に入る確率が68%の幅です。精度の値が速度以上なら、止まっていてもおかしくない速度なので、信用できないとみなします。" +
                    "記録した端末や測位の方法によっては付きません。\n\n" +
                    "判定の差は、今の設定で計算し直したものです。表示中のタイムラインは変えません。" +
                    "差が良い方向かは、実際の出発・到着の時刻と照らしてください。"
        )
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
        when {
            gnss == null -> DiagnosticsMessage("読み込み中…")
            gnss.failed -> DiagnosticsMessage("この日の位置を読めませんでした")
            gnss.total == 0 -> DiagnosticsMessage("この日の位置はありません")
            gnss.withStatus == 0 -> DiagnosticsMessage("この日は衛星の状態が付いた位置がありません")
            else -> {
                DiagnosticsRow("衛星の状態が付いた位置", "${gnss.withStatus}点", "位置は全部で ${gnss.total}点・L5 帯を使った点 ${gnss.withL5?.let { "${it}点" } ?: "不明"}・みちびきを使った点 ${gnss.withQzss}点")
                DiagnosticsRow("使った衛星の数", gnss.medianUsed?.let { "${it}機" } ?: "—", "中央値")
                DiagnosticsRow("電波の強さ", gnss.medianCn0?.let { "%.1fdB-Hz".format(it) } ?: "—", "中央値")
                DiagnosticsRow("使った衛星の高さ", gnss.medianElevation?.let { "%.0f°".format(it) } ?: "—", "地平線が0°、真上が90°。中央値")
                DiagnosticsSubheader("電波の強さごとの精度")
                gnss.bands.forEach { b ->
                    DiagnosticsRow(
                        b.band.label, b.medianAccuracy?.let { "%.0fm".format(it) } ?: "—",
                        "${b.count}点・保存時に却下 ${b.rejected}点（${b.rejected * 100 / b.count}%）" +
                                (b.medianElevation?.let { "・衛星の高さ %.0f°".format(it) } ?: "")
                    )
                }
            }
        }
        DiagnosticsHelp(
            "電波の強さは、上位4機の平均（C/N0）です。電波が弱い帯で精度の値が小さいままなら、申告された精度を信じすぎています。\n\n" +
                    "この機能を入れる前の記録、おおよその位置だけの権限、衛星の状態を出さない端末では付きません。"
        )
    }
}

/** 車か電車かの手がかり（Android Auto の接続・行動認識の乗り物の細かい種類）が届いているか（1日分） */
@Composable
internal fun VehicleSignalsCard(signals: VehicleSignals?) {
    SettingsCard {
        when {
            signals == null -> DiagnosticsMessage("読み込み中…")
            signals.failed -> DiagnosticsMessage("この日の記録を読めませんでした")
            else -> {
                DiagnosticsRow(
                    "Android Auto の接続", if (signals.links == 0) "なし" else "${signals.links}回",
                    if (signals.links == 0) "つながった移動は「車」と判定します" else "合計 約${signals.linkedMs / 60_000}分。つながった移動は「車」と判定します"
                )
                DiagnosticsRow("行動認識の「乗り物」", "${signals.vehicle}回")
                DiagnosticsRow("行動認識の「道路の乗り物」", "${signals.road}回", "試験中。判定には使いません")
                DiagnosticsRow("行動認識の「鉄道」", "${signals.rail}回", "試験中。判定には使いません")
            }
        }
        DiagnosticsHelp(
            "「道路の乗り物」と「鉄道」は、Google の公式の説明にない種類で、届くかどうかを確かめています。" +
                    "車と電車に乗った日に、どちらも0回のままなら届いていません。\n\n" +
                    "Android Auto のない車や、この機能を入れる前の記録では、接続は「なし」になります。"
        )
    }
}

/**
 * 高さと気圧の診断（1日分）
 *
 * 海面からの高さが位置に付いているか、気圧を残しているかを見る（気圧は地下の移動の推定と、階の移動で滞在を分けるのに使う）。
 */
@Composable
private fun AltitudeCard(altitude: AltitudeDiagnostics?, sensorName: String?, recording: Boolean) {
    SettingsCard {
        DiagnosticsRow(
            "気圧センサー",
            when {
                sensorName == null -> "ありません"
                recording -> "記録中"
                else -> "待機中"
            },
            sensorName?.let { if (recording) it else "$it。位置の記録中だけ動かします" }
        )
        when {
            altitude == null -> DiagnosticsMessage("読み込み中…")
            altitude.failed -> DiagnosticsMessage("この日の位置を読めませんでした")
            else -> {
                if (altitude.total == 0) {
                    DiagnosticsMessage("この日の位置はありません")
                } else {
                    DiagnosticsRow("高度あり", "${altitude.withAltitude}点", "位置は全部で ${altitude.total}点")
                    DiagnosticsRow(
                        "海面からの高さあり", "${altitude.withMsl}点",
                        altitude.medianSeparation?.let { "楕円体からの高さとの差 ${"%.1f".format(it)}m（日本ではおよそ 30〜40m）" }
                    )
                }
                if (altitude.pressureCount == 0) {
                    DiagnosticsRow("気圧の記録", "ありません")
                } else {
                    DiagnosticsRow(
                        "気圧の記録", "${altitude.pressureCount}件",
                        "${"%.1f".format(altitude.pressureMin)}〜${"%.1f".format(altitude.pressureMax)}hPa・" +
                                "高さにしておよそ ${"%.0f".format(altitude.pressureRangeMeters)}m の幅（天気の変化も入ります）"
                    )
                }
            }
        }
        DiagnosticsHelp(
            "海面からの高さ（標高）は、移動の高さのグラフと GPX に使います。" +
                    "気圧は、地下の移動の推定と、階を移って別の場所へ行ったときに滞在を分けるのに使います。"
        )
    }
}

/** 1つの条件で速度を外したときの、今の判定との差 */
@Composable
private fun TimelineDeltaBlock(rule: SpeedTrustRule, delta: TimelineDelta) {
    val zone = LocalAppClock.current.zone()
    DiagnosticsRow(
        rule.label,
        if (delta.changed) "変わる" else "変わらない",
        if (!delta.changed) null else "移動 ${delta.tripsBefore}→${delta.tripsAfter}件・${signedMinutes(delta.tripMsAfter - delta.tripMsBefore)}・" +
                "滞在 ${delta.visitsBefore}→${delta.visitsAfter}件" +
                (if (delta.modeChanges > 0) "・移動手段が変わる ${delta.modeChanges}件" else "")
    )
    val changes = delta.shifted.map { "${outlineLabel(it.current, zone)}: 出発 ${signedSeconds(it.startShiftMs)}・到着 ${signedSeconds(it.endShiftMs)}" } +
            delta.removedTrips.map { "消える: ${outlineLabel(it, zone)}" } +
            delta.addedTrips.map { "増える: ${outlineLabel(it, zone)}" }
    changes.forEach {
        Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 28.dp, end = 16.dp, bottom = 2.dp)
        )
    }
}

/** 却下した点も含めた、保存時の判定ごとの速度の精度 */
@Composable
private fun RawSpeedBlock(raw: RawSpeedAnalysis) {
    raw.groups.forEach { group ->
        DiagnosticsRow(
            rejectLabel(group.reason), "${group.count}点",
            "速度の精度あり ${group.withSpeedAccuracy}点・動きを裏付ける速度 ${group.trustedMoving}点・信用できない速度 ${group.untrustedMoving}点"
        )
    }
    if (raw.fastConfirmed > 0) {
        DiagnosticsRow("速度を根拠に採用した速い移動", "${raw.fastConfirmed}点", "うち、信用できない速度 ${raw.fastConfirmedUntrusted}点")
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
