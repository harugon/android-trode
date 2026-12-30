package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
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

private val diagTime by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d_h_mm), textLocale()) }

/** 記録制御のログは数秒単位の前後関係を見るので秒まで出す */
private val traceTime by localized { DateTimeFormatter.ofPattern("H:mm:ss", textLocale()) }
private val diagDay by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d), textLocale()) }
private val clockTime by localized { DateTimeFormatter.ofPattern("H:mm", textLocale()) }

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
                        }) { Text(txt(R.string.report)) }
                    }
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, txt(R.string.trode_crash_log))
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    context.startActivity(Intent.createChooser(send, txt(R.string.share_crash_log)))
                }) { Text(txt(R.string.share_2)) }
                }
            },
            dismissButton = { TextButton(onClick = { viewing = null }) { Text(txt(R.string.close)) } }
        )
    }
    if (confirmRemote) {
        AlertDialog(
            onDismissRequest = { confirmRemote = false },
            icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
            title = { Text(txt(R.string.send_crash_reports_to, viewModel.remoteServiceName)) },
            text = {
                Text(
                    txt(R.string.when_the_app_crashes_or_stops_responding, viewModel.remoteServiceName)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setRemoteEnabled(true)
                    confirmRemote = false
                }) { Text(txt(R.string.send)) }
            },
            dismissButton = { TextButton(onClick = { confirmRemote = false }) { Text(txt(R.string.cancel)) } }
        )
    }
    if (confirmGaps) {
        AlertDialog(
            onDismissRequest = { confirmGaps = false },
            icon = { Icon(Icons.Default.CloudUpload, contentDescription = null) },
            title = { Text(txt(R.string.also_send_recording_gaps_to, viewModel.remoteServiceName)) },
            text = {
                Text(
                    txt(R.string.when_recording_is_interrupted_for_30, viewModel.remoteServiceName)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setRecordingDiagnostics(true)
                    confirmGaps = false
                }) { Text(txt(R.string.send)) }
            },
            dismissButton = { TextButton(onClick = { confirmGaps = false }) { Text(txt(R.string.cancel)) } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (technical) txt(R.string.diagnostics) else SettingsCategory.QUALITY.title) },
                navigationIcon = {
                    if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back)) }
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
                item { SettingsSectionHeader(txt(R.string.check_against_answers)) }
                item { AnswerCheckCard(answerCheck, onCheck = viewModel::checkAnswers) }
                // 判定の見比べ（試験中。判定は変えず、歩数・速度の精度と今の判定を並べるだけ）
                item { SettingsSectionHeader(txt(R.string.what_each_days_results_are_based_on)) }
                item { DayNavigator(date = date, onDate = viewModel::selectDate) }
                item { SettingsSectionHeader(txt(R.string.step_sensor)) }
                item {
                    StepSensorCard(
                        steps = steps?.takeIf { it.date == date },
                        onDelete = viewModel::deleteStepSamples
                    )
                }
                item { SettingsSectionHeader(txt(R.string.speed_accuracy)) }
                item { SpeedAccuracyCard(speed?.takeIf { it.date == date }) }
                item { SettingsSectionHeader(txt(R.string.satellite_reception)) }
                item { GnssCard(gnss?.takeIf { it.date == date }) }
                item { SettingsSectionHeader(txt(R.string.clues_for_car_or_train)) }
                item { VehicleSignalsCard(vehicles?.takeIf { it.date == date }) }
                item { SettingsSectionHeader(txt(R.string.height_and_air_pressure)) }
                item {
                    // センサーの状態は記録の開始・停止のたびに変わるので、開いている間も追う
                    AltitudeCard(altitude?.takeIf { it.date == date }, pressureSensor.sensorName, pressureSensor.recording)
                }

                item { SettingsSectionHeader(txt(R.string.wi_fi_during_stays)) }
                item {
                    LaunchedEffect(Unit) { viewModel.loadWifiTrial() }
                    WifiTrialCard(wifiTrial, wifiTrialEnabled)
                }

                // 記録制御のログ（出発直後の経路の欠けを調べるため。数が多いので開いたときだけ出す）
                item { SettingsSectionHeader(txt(R.string.recording_control_log)) }
                item {
                    Column {
                        Text(
                            txt(R.string.a_log_of_when_and_why_the_location),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = { showTrace = !showTrace }) {
                            Text(if (showTrace) txt(R.string.close) else txt(R.string.show, traceEvents.size))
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
                            if (traceLines.isEmpty()) Text(txt(R.string.no_records_of_this_kind), style = MaterialTheme.typography.bodyMedium)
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
                    txt(R.string.the_information_here_stays_on_your),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                SettingsCard {
                    SettingsClickableItem(
                        icon = Icons.AutoMirrored.Filled.FactCheck, title = txt(R.string.check_records),
                        subtitle = txt(R.string.check_whether_automatically_chosen), onClick = onOpenQuality
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        icon = Icons.Default.LocationOff, title = txt(R.string.recording_problems),
                        subtitle = txt(R.string.see_gaps_in_recording_low_location), onClick = onOpenProblems
                    )
                    SettingsDivider()
                    SettingsClickableItem(
                        showChevron = false,
                        icon = Icons.Default.BugReport, title = txt(R.string.report_a_problem),
                        subtitle = txt(R.string.choose_dates_and_email_the_records_db),
                        onClick = { reportDay = appClock.today().toEpochDay() }
                    )
                }
            }

            // 電池
            item { SettingsSectionHeader(txt(R.string.battery_use)) }
            item {
                SettingsCard {
                    if (battery.isEmpty()) {
                        Text(
                            txt(R.string.not_measured_yet_the_battery_level_is),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(16.dp)
                        )
                    } else {
                        val avg = battery.take(7).map { it.drainPerDay }.average()
                        SettingsInfoItem(Icons.Default.BatteryStd, txt(R.string.recent_average), txt(R.string.about_per_day, avg.toInt()))
                        battery.forEach { day ->
                            DiagnosticsRow(
                                diagDay.format(day.date),
                                txt(R.string.per_hour, "%.1f".format(day.drainPerHour)),
                                txt(R.string.measured_over_h, day.coveredMs / 3_600_000) + if (day.recordingShare < 0.5) txt(R.string.recording_was_off_for_much_of_the_day) else ""
                            )
                        }
                        DiagnosticsHelp(txt(R.string.battery_use_while_not_charging_the))
                    }
                }
            }

            // 電池まわりの状態（記録が止まる・遅れる手がかり）
            item { SettingsSectionHeader(txt(R.string.settings_that_stop_recording_current)) }
            item { PowerStateCard(power) }

            // クラッシュ
            item { SettingsSectionHeader(txt(R.string.app_crashes)) }
            item {
                SettingsCard {
                    if (viewModel.remoteAvailable) {
                        SettingsToggleItem(
                            icon = Icons.Default.CloudUpload,
                            title = txt(R.string.send_crash_reports_to, viewModel.remoteServiceName),
                            subtitle = txt(R.string.sends_only_crash_details_so_that),
                            checked = remoteEnabled,
                            onCheckedChange = { if (it) confirmRemote = true else viewModel.setRemoteEnabled(false) }
                        )
                        SettingsDivider()
                        SettingsToggleItem(
                            icon = Icons.Default.LocationOff,
                            title = txt(R.string.also_send_recording_gaps),
                            subtitle = if (remoteEnabled) {
                                txt(R.string.to_find_out_why_recording_stops_sends)
                            } else {
                                txt(R.string.available_when_crash_reports_are_on)
                            },
                            checked = recordingDiagnostics,
                            enabled = remoteEnabled,
                            onCheckedChange = { if (it) confirmGaps = true else viewModel.setRecordingDiagnostics(false) }
                        )
                        SettingsDivider()
                    }
                    if (crashes.isEmpty()) {
                        Text(txt(R.string.no_crashes), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp))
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
                                        viewing = txt(R.string.crash_logs) to viewModel.crashText(log)
                                    }
                                }
                            )
                            SettingsDivider()
                        }
                        SettingsClickableItem(
                            showChevron = false,
                            icon = Icons.Default.DeleteSweep,
                            title = txt(R.string.delete_crash_logs),
                            onClick = viewModel::deleteCrashLogs,
                            isDestructive = true
                        )
                    }
                }
            }

            // 出来事
            item { SettingsSectionHeader(txt(R.string.recording_events)) }
            if (events.isEmpty()) {
                item {
                    Text(
                        txt(R.string.none_yet_recording_start_and_stop_device),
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
            DiagnosticsMessage(txt(R.string.loading_2))
            return@SettingsCard
        }
        val state = power.state
        val problems = state.problems
        // いちばん知りたい「止まるおそれがあるか」を先に出す
        SettingsInfoItem(
            if (problems.isEmpty()) Icons.Default.CheckCircle else Icons.Default.Warning,
            if (problems.isEmpty()) txt(R.string.no_settings_that_stop_recording_were) else txt(R.string.recording_may_stop_or_be_delayed),
            if (problems.isEmpty()) txt(R.string.check_the_manufacturers_own_power_saving) else problems.joinToString(txt(R.string.list_separator))
        )
        SettingsDivider()
        DiagnosticsRow(txt(R.string.app_restriction_level), PowerLabels.bucket(state.standbyBucket))
        DiagnosticsRow(txt(R.string.battery_saver_2), if (state.powerSave) txt(R.string.on) else txt(R.string.off))
        DiagnosticsRow(txt(R.string.location_in_battery_saver), PowerLabels.locationMode(state.locationPowerSaveMode))
        DiagnosticsRow(txt(R.string.device_sleep_doze), if (power.idle) txt(R.string.asleep) else txt(R.string.awake))
        DiagnosticsHelp(
            txt(R.string.the_system_decides_the_restriction_level)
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
        DiagnosticsRow(txt(R.string.recording_2), if (enabled) txt(R.string.on) else txt(R.string.off), txt(R.string.you_can_change_this_or_delete_the, WifiTrialReader.RECENT_DAYS))
        if (report == null) return@SettingsCard DiagnosticsMessage(txt(R.string.loading_2))
        DiagnosticsRow(txt(R.string.times_recorded), txt(R.string.scan_count, report.scans), txt(R.string.stays_with_records_finished_days, report.stays.size))
        DiagnosticsRow(
            txt(R.string.similarity_at_the_same_place), WifiTrialReport.summary(report.same),
            txt(R.string.a_median_from_0_to_1_if_it_is_clearly)
        )
        DiagnosticsRow(txt(R.string.similarity_at_different_places_nearby), WifiTrialReport.summary(report.different), txt(R.string.stays_at_different_places_within_150_m))
        val links = report.links
        DiagnosticsSubheader(txt(R.string.connected_wi_fi))
        DiagnosticsRow(
            txt(R.string.times_connected), txt(R.string.scan_count, links.connections),
            txt(R.string.stays_while_connected_times_the_number, links.stays, links.unreadable)
        )
        DiagnosticsRow(txt(R.string.stays_split_while_connected), txt(R.string.pairs, links.split.size), txt(R.string.could_probably_be_joined_into_one_stay))
        DiagnosticsRow(
            txt(R.string.disconnected_during_a_stay), txt(R.string.scan_count, links.drops),
            txt(R.string.reconnected_within_2_minutes_this_is_how, links.rejoined)
        )
        DiagnosticsRow(txt(R.string.from_leaving_to_disconnecting), links.leaveSummary, txt(R.string.median_difference_from_the_end_of_the))
    }
}

@Composable
private fun StepSensorCard(
    steps: StepDiagnostics?,
    onDelete: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(txt(R.string.delete_step_records)) },
            text = { Text(txt(R.string.deletes_all_steps_recorded_so_far)) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    confirmDelete = false
                }) { Text(txt(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(txt(R.string.cancel)) } }
        )
    }
    SettingsCard {
        if (steps == null) {
            DiagnosticsMessage(txt(R.string.loading_2))
            return@SettingsCard
        }
        val status = steps.status
        if (steps.failed) {
            DiagnosticsMessage(txt(R.string.couldnt_read_the_timeline_or_steps_for))
        } else {
            DiagnosticsRow(
                txt(R.string.total_for_this_day), txt(R.string.steps, steps.total.counted.toInt()),
                listOfNotNull(
                    txt(R.string.plus_steps_with_an_unknown_time, steps.total.unattributed).takeIf { steps.total.unattributed > 0 },
                    txt(R.string.abnormal_values_arent_counted, steps.total.anomalies).takeIf { steps.total.anomalies > 0 }
                ).joinToString(txt(R.string.dot_separator)).ifEmpty { null }
            )
        }
        DiagnosticsRow(
            txt(R.string.sensor),
            when {
                status.availability != StepSensorAvailability.AVAILABLE -> status.availability.label
                status.recording -> txt(R.string.recording)
                else -> txt(R.string.waiting)
            },
            when {
                status.availability != StepSensorAvailability.AVAILABLE -> null
                status.recording -> status.sensorName
                else -> txt(R.string.recorded_only_while_recording_location)
            }
        )
        if (steps.rows.isNotEmpty()) {
            DiagnosticsSubheader(txt(R.string.by_stay_and_trip))
            steps.rows.forEach { row -> StepComparisonLine(row) }
        } else if (!steps.failed) {
            DiagnosticsMessage(txt(R.string.there_is_no_timeline_for_this_day))
        }
        DiagnosticsHelp(
            txt(R.string.this_table_helps_find_mismatches_such_as)
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.DeleteSweep,
            title = txt(R.string.delete_step_records),
            onClick = { confirmDelete = true },
            isDestructive = true
        )
    }
}

@Composable
private fun StepComparisonLine(row: StepComparisonRow) {
    val zone = LocalAppClock.current.zone()
    val range = txt(R.string.time_from, clockTime.format(Instant.ofEpochMilli(row.start).atZone(zone))) +
            clockTime.format(Instant.ofEpochMilli(row.end).atZone(zone))
    val pace = if (row.end > row.start) txt(R.string.steps_min, "%.0f".format(row.stepsPerMinute)) else null
    val speed = row.medianSpeedMps?.let { "GPS ${"%.1f".format(it * 3.6)}km/h" }
    DiagnosticsRow(row.label, txt(R.string.steps, row.steps.toInt()), listOfNotNull(range, pace, speed).joinToString(txt(R.string.dot_separator)))
}

/** 見比べる日の切り替え（歩数・速度の精度で共通） */
@Composable
private fun DayNavigator(date: LocalDate, onDate: (LocalDate) -> Unit) {
    val today = LocalAppClock.current.today()
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
            TextButton(onClick = { onDate(date.minusDays(1)) }) { Text(txt(R.string.previous_day)) }
            Text(
                diagDay.format(date),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            TextButton(onClick = { onDate(date.plusDays(1)) }, enabled = date < today) { Text(txt(R.string.next_day)) }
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
            DiagnosticsMessage(if (speed == null) txt(R.string.loading_2) else txt(R.string.couldnt_read_the_locations_for_this_day))
            return@SettingsCard
        }
        val comparison = report.comparison
        val stats = comparison.stats
        DiagnosticsRow(txt(R.string.accepted_positions), txt(R.string.points, stats.total))
        DiagnosticsRow(txt(R.string.with_speed), txt(R.string.points, stats.withSpeed))
        DiagnosticsRow(
            txt(R.string.with_speed_accuracy), txt(R.string.points, stats.withSpeedAccuracy),
            stats.medianSpeedAccuracy?.let { txt(R.string.median_accuracy_m_s, "%.1f".format(it)) }
        )
        DiagnosticsRow(txt(R.string.speeds_too_inaccurate_to_trust), txt(R.string.points, stats.untrusted), txt(R.string.of_them_are_fast_enough_to_count_as, stats.untrustedMoving))
        if (stats.withSpeedAccuracy == 0) {
            DiagnosticsMessage(txt(R.string.no_positions_with_speed_accuracy_on_this))
        } else {
            DiagnosticsSubheader(txt(R.string.how_results_change_without_untrusted))
            val trips = comparison.current.filter { it.kind == SegmentOutline.Kind.TRIP }
            DiagnosticsRow(txt(R.string.current_logic), txtCount(R.plurals.trips_2, trips.size, trips.size), txt(R.string.min_in_total, trips.sumOf { it.durationMs } / 60_000))
            comparison.variants.forEach { (rule, delta) -> TimelineDeltaBlock(rule, delta) }
        }
        DiagnosticsSubheader(txt(R.string.by_result_when_saved))
        RawSpeedBlock(report.raw)
        DiagnosticsHelp(
            txt(R.string.speed_accuracy_is_the_range_that)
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
            gnss == null -> DiagnosticsMessage(txt(R.string.loading_2))
            gnss.failed -> DiagnosticsMessage(txt(R.string.couldnt_read_the_locations_for_this_day))
            gnss.total == 0 -> DiagnosticsMessage(txt(R.string.no_positions_on_this_day))
            gnss.withStatus == 0 -> DiagnosticsMessage(txt(R.string.no_positions_with_satellite_status_on))
            else -> {
                DiagnosticsRow(txt(R.string.positions_with_satellite_status), txt(R.string.points, gnss.withStatus), txt(
                    R.string.positions_in_all_using_the_l5_band_using,
                    gnss.total,
                    gnss.withL5?.let { txt(R.string.points, it) } ?: txt(R.string.unknown),
                    gnss.withQzss,
                ))
                DiagnosticsRow(txt(R.string.satellites_used), gnss.medianUsed?.let { txt(R.string.satellite_count, it) } ?: "—", txt(R.string.median))
                DiagnosticsRow(txt(R.string.signal_strength), gnss.medianCn0?.let { "%.1fdB-Hz".format(it) } ?: "—", txt(R.string.median))
                DiagnosticsRow(txt(R.string.elevation_of_satellites_used), gnss.medianElevation?.let { "%.0f°".format(it) } ?: "—", txt(R.string.the_horizon_is_0_and_straight_up_is_90))
                DiagnosticsSubheader(txt(R.string.accuracy_by_signal_strength))
                gnss.bands.forEach { b ->
                    DiagnosticsRow(
                        b.band.label, b.medianAccuracy?.let { "%.0fm".format(it) } ?: "—",
                        txt(R.string.points_rejected_when_saving, b.count, b.rejected, b.rejected * 100 / b.count) +
                                (b.medianElevation?.let { txt(R.string.satellite_elevation_0f).format(it) } ?: "")
                    )
                }
            }
        }
        DiagnosticsHelp(
            txt(R.string.signal_strength_is_the_average_of_the)
        )
    }
}

/** 車か電車かの手がかり（Android Auto の接続・行動認識の乗り物の細かい種類）が届いているか（1日分） */
@Composable
internal fun VehicleSignalsCard(signals: VehicleSignals?) {
    SettingsCard {
        when {
            signals == null -> DiagnosticsMessage(txt(R.string.loading_2))
            signals.failed -> DiagnosticsMessage(txt(R.string.couldnt_read_the_records_for_this_day))
            else -> {
                DiagnosticsRow(
                    txt(R.string.android_auto_connection), if (signals.links == 0) txt(R.string.none) else txt(R.string.scan_count, signals.links),
                    if (signals.links == 0) txt(R.string.trips_while_connected_are_treated_as_car) else txt(R.string.about_min_in_total_trips_while_connected, signals.linkedMs / 60_000)
                )
                DiagnosticsRow(txt(R.string.activity_recognition_vehicle), txt(R.string.scan_count, signals.vehicle))
                DiagnosticsRow(txt(R.string.activity_recognition_road_vehicle), txt(R.string.scan_count, signals.road), txt(R.string.on_trial_not_used_for_results))
                DiagnosticsRow(txt(R.string.activity_recognition_rail), txt(R.string.scan_count, signals.rail), txt(R.string.on_trial_not_used_for_results))
            }
        }
        DiagnosticsHelp(
            txt(R.string.road_vehicle_and_rail_arent_in_googles)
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
            txt(R.string.air_pressure_sensor),
            when {
                sensorName == null -> txt(R.string.none_2)
                recording -> txt(R.string.recording)
                else -> txt(R.string.waiting)
            },
            sensorName?.let { if (recording) it else txt(R.string.runs_only_while_recording_location, it) }
        )
        when {
            altitude == null -> DiagnosticsMessage(txt(R.string.loading_2))
            altitude.failed -> DiagnosticsMessage(txt(R.string.couldnt_read_the_locations_for_this_day))
            else -> {
                if (altitude.total == 0) {
                    DiagnosticsMessage(txt(R.string.no_positions_on_this_day))
                } else {
                    DiagnosticsRow(txt(R.string.with_altitude), txt(R.string.points, altitude.withAltitude), txt(R.string.positions_in_all, altitude.total))
                    DiagnosticsRow(
                        txt(R.string.with_height_above_sea_level), txt(R.string.points, altitude.withMsl),
                        altitude.medianSeparation?.let { txt(R.string.difference_from_ellipsoid_height_m_about, "%.1f".format(it)) }
                    )
                }
                if (altitude.pressureCount == 0) {
                    DiagnosticsRow(txt(R.string.air_pressure_records), txt(R.string.none_2))
                } else {
                    DiagnosticsRow(
                        txt(R.string.air_pressure_records), txt(R.string.split_count, altitude.pressureCount),
                        txt(R.string.hpa_a_range_of_about_m_in_height, "%.1f".format(altitude.pressureMin), "%.1f".format(altitude.pressureMax), "%.0f".format(altitude.pressureRangeMeters))
                    )
                }
            }
        }
        DiagnosticsHelp(
            txt(R.string.height_above_sea_level_is_used_for_the)
        )
    }
}

/** 1つの条件で速度を外したときの、今の判定との差 */
@Composable
private fun TimelineDeltaBlock(rule: SpeedTrustRule, delta: TimelineDelta) {
    val zone = LocalAppClock.current.zone()
    DiagnosticsRow(
        rule.label,
        if (delta.changed) txt(R.string.changes) else txt(R.string.no_change_3),
        if (!delta.changed) null else txt(R.string.trips_stays, delta.tripsBefore, delta.tripsAfter, signedMinutes(delta.tripMsAfter - delta.tripMsBefore), delta.visitsBefore, delta.visitsAfter) +
                (if (delta.modeChanges > 0) txt(R.string.travel_mode_changes, delta.modeChanges) else "")
    )
    val changes = delta.shifted.map { txt(R.string.leaves_arrives, outlineLabel(it.current, zone), signedSeconds(it.startShiftMs), signedSeconds(it.endShiftMs)) } +
            delta.removedTrips.map { txt(R.string.removed_2, outlineLabel(it, zone)) } +
            delta.addedTrips.map { txt(R.string.added_2, outlineLabel(it, zone)) }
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
            rejectLabel(group.reason), txt(R.string.points, group.count),
            txt(R.string.with_speed_accuracy_speeds_that_show, group.withSpeedAccuracy, group.trustedMoving, group.untrustedMoving)
        )
    }
    if (raw.fastConfirmed > 0) {
        DiagnosticsRow(txt(R.string.fast_movement_accepted_because_of_speed), txt(R.string.points, raw.fastConfirmed), txt(R.string.untrusted_speeds_among_them, raw.fastConfirmedUntrusted))
    }
}

private fun rejectLabel(reason: String?): String = when (reason) {
    null -> txt(R.string.accepted)
    else -> runCatching { RejectReason.valueOf(reason) }.getOrNull()?.let { txt(R.string.rejected, it.description) } ?: txt(R.string.rejected, reason)
}

private fun outlineLabel(outline: SegmentOutline, zone: ZoneId): String {
    val kind = when (outline.kind) {
        SegmentOutline.Kind.VISIT -> txt(R.string.stay_3)
        SegmentOutline.Kind.TRIP -> txt(R.string.trip_3, outline.mode?.label.orEmpty())
        SegmentOutline.Kind.GAP -> txt(R.string.no_records)
    }
    return txt(R.string.kind_time_range, clockTime.format(Instant.ofEpochMilli(outline.start).atZone(zone)), clockTime.format(Instant.ofEpochMilli(outline.end).atZone(zone)), kind)
}

private fun signedSeconds(ms: Long): String = when {
    ms == 0L -> txt(R.string.no_difference)
    ms > 0 -> txt(R.string.s_later, ms / 1000)
    else -> txt(R.string.s_earlier, -ms / 1000)
}

private fun signedMinutes(ms: Long): String = when {
    ms == 0L -> txt(R.string.same_travel_time)
    ms > 0 -> txt(R.string.travel_time_min, ms / 60_000)
    else -> txt(R.string.travel_time_min_2, -ms / 60_000)
}
