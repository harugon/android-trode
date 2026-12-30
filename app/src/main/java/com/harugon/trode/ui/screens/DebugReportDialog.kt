package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.diagnostics.DebugReportBuilder
import com.harugon.trode.diagnostics.DebugReportRequest
import com.harugon.trode.diagnostics.formatSize
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.ui.DebugReportState
import com.harugon.trode.ui.DebugReportViewModel
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 不具合の報告（期間を選び、その期間の記録・ログをまとめた zip をメールなどで送る）
 *
 * @param initialDate 初めに選んでおく日（クラッシュログから開いたときは、その日）
 */
@Composable
fun DebugReportDialog(
    initialDate: LocalDate,
    onDismiss: () -> Unit,
    viewModel: DebugReportViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val close = {
        viewModel.dismiss()
        onDismiss()
    }
    when (val s = state) {
        DebugReportState.Idle -> DebugReportForm(initialDate, onSubmit = viewModel::build, onDismiss = close)
        DebugReportState.Building -> AlertDialog(
            onDismissRequest = {},
            title = { Text(txt(R.string.creating_the_report)) },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } },
            confirmButton = {}
        )
        is DebugReportState.Ready -> AlertDialog(
            onDismissRequest = close,
            icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
            title = { Text(txt(R.string.report_created)) },
            text = {
                Text(
                    buildString {
                        append(txt(R.string.attaches_to_an_email, s.report.file.name, formatSize(s.report.sizeBytes)))
                        if (BuildConfig.SUPPORT_EMAIL.isBlank()) append(txt(R.string.enter_the_recipient_in_your_email_app))
                        if (s.report.tooLargeForMail) {
                            append(txt(R.string.it_may_be_too_large_for_email_if_it_cant))
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(s.report.shareIntent(context))
                    close()
                }) { Text(txt(R.string.send_by_email)) }
            },
            dismissButton = { TextButton(onClick = close) { Text(txt(R.string.close)) } }
        )
        is DebugReportState.Failed -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text(txt(R.string.it_didnt_work)) },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("OK") } }
        )
    }
}

private val rangeDate by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d_yyyy), textLocale()) }

/** 報告に入れるものを選ぶ */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DebugReportForm(
    initialDate: LocalDate,
    onSubmit: (DebugReportRequest) -> Unit,
    onDismiss: () -> Unit
) {
    val clock = LocalAppClock.current
    val today = clock.today()
    var start by rememberSaveable { mutableLongStateOf(initialDate.toEpochDay()) }
    var end by rememberSaveable { mutableLongStateOf(initialDate.toEpochDay()) }
    var note by rememberSaveable { mutableStateOf("") }
    var database by rememberSaveable { mutableStateOf(true) }
    var json by rememberSaveable { mutableStateOf(true) }
    var crashes by rememberSaveable { mutableStateOf(true) }
    var appLog by rememberSaveable { mutableStateOf(true) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }

    val request = DebugReportRequest(
        LocalDate.ofEpochDay(start), LocalDate.ofEpochDay(end), note.trim(), database, json, crashes, appLog
    )
    val tooLong = request.days > DebugReportBuilder.MAX_DAYS

    if (picking) {
        val pickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = LocalDate.ofEpochDay(start).utcMillis(),
            initialSelectedEndDateMillis = LocalDate.ofEpochDay(end).utcMillis(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= today.utcMillis()
            }
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(
                    enabled = pickerState.selectedStartDateMillis != null,
                    onClick = {
                        val s = pickerState.selectedStartDateMillis!!.toLocalDate()
                        start = s.toEpochDay()
                        end = (pickerState.selectedEndDateMillis?.toLocalDate() ?: s).toEpochDay()
                        picking = false
                    }
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(txt(R.string.cancel)) } }
        ) {
            DateRangePicker(state = pickerState, modifier = Modifier.heightIn(max = 520.dp))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
        title = { Text(txt(R.string.report_a_problem)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(txt(R.string.when_did_it_happen), style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (start == end) rangeDate.format(LocalDate.ofEpochDay(start))
                        else txt(R.string.date_range, rangeDate.format(LocalDate.ofEpochDay(start)), rangeDate.format(LocalDate.ofEpochDay(end)))
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(txt(R.string.today) to 0L, txt(R.string.since_yesterday) to 1L, txt(R.string.n7_days) to 6L).forEach { (label, back) ->
                        FilterChip(
                            selected = end == today.toEpochDay() && start == today.toEpochDay() - back,
                            onClick = { start = today.toEpochDay() - back; end = today.toEpochDay() },
                            label = { Text(label) }
                        )
                    }
                }
                if (tooLong) {
                    Text(
                        txt(R.string.the_period_can_be_up_to_days, DebugReportBuilder.MAX_DAYS),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(txt(R.string.what_happened)) },
                    placeholder = { Text(txt(R.string.example_a_train_ride_around_noon_became)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                // ふつうは全部入れたままでよいので、選ぶ欄は開いたときだけ出す
                val chosen = listOf(database, json, crashes, appLog).count { it }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(txt(R.string.what_to_include), style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (chosen == 4) txt(R.string.all_records_and_logs) else txt(R.string.of_4, chosen),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { choosing = !choosing }) { Text(if (choosing) txt(R.string.close) else txt(R.string.choose_what_to_include)) }
                }
                if (choosing) {
                    CheckRow(txt(R.string.records_in_the_period_db), txt(R.string.locations_and_results_includes_6_hours), database) { database = it }
                    CheckRow(txt(R.string.timeline_in_the_period_json), txt(R.string.stays_trips_and_why_stays_were_joined_or), json) { json = it }
                    CheckRow(txt(R.string.crash_logs), txt(R.string.records_of_crashes), crashes) { crashes = it }
                    CheckRow(txt(R.string.app_log), txt(R.string.since_this_launch), appLog) { appLog = it }
                    Text(
                        txt(R.string.detection_map_and_display_settings_and),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (database || json) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            txt(R.string.it_includes_records_of_where_you_were),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !tooLong, onClick = { onSubmit(request) }) { Text(txt(R.string.create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel)) } }
    )
}

@Composable
private fun CheckRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun LocalDate.utcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = java.time.Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
