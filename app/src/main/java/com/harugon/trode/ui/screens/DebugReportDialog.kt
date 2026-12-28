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
import com.harugon.trode.diagnostics.DebugReportBuilder
import com.harugon.trode.diagnostics.DebugReportRequest
import com.harugon.trode.diagnostics.formatSize
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import com.harugon.trode.ui.DebugReportState
import com.harugon.trode.ui.DebugReportViewModel
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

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
            title = { Text("報告を作っています…") },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(modifier = Modifier.size(24.dp)) } },
            confirmButton = {}
        )
        is DebugReportState.Ready -> AlertDialog(
            onDismissRequest = close,
            icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
            title = { Text("報告を作りました") },
            text = {
                Text(
                    buildString {
                        append("${s.report.file.name}（${formatSize(s.report.sizeBytes)}）をメールに添付します。")
                        if (BuildConfig.SUPPORT_EMAIL.isBlank()) append("送り先はメールのアプリで入れてください。")
                        if (s.report.tooLargeForMail) {
                            append("\n\nメールでは大きすぎて送れないかもしれません。送れないときは、共有の画面で Dropbox やドライブを選ぶか、期間を短くしてください。")
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    context.startActivity(s.report.shareIntent(context))
                    close()
                }) { Text("メールで送る") }
            },
            dismissButton = { TextButton(onClick = close) { Text("閉じる") } }
        )
        is DebugReportState.Failed -> AlertDialog(
            onDismissRequest = viewModel::dismiss,
            title = { Text("できませんでした") },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = viewModel::dismiss) { Text("OK") } }
        )
    }
}

private val rangeDate = DateTimeFormatter.ofPattern("yyyy/M/d(E)", Locale.JAPANESE)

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
            dismissButton = { TextButton(onClick = { picking = false }) { Text("やめる") } }
        ) {
            DateRangePicker(state = pickerState, modifier = Modifier.heightIn(max = 520.dp))
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.BugReport, contentDescription = null) },
        title = { Text("不具合を報告する") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("いつのことですか", style = MaterialTheme.typography.titleSmall)
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (start == end) rangeDate.format(LocalDate.ofEpochDay(start))
                        else "${rangeDate.format(LocalDate.ofEpochDay(start))} 〜 ${rangeDate.format(LocalDate.ofEpochDay(end))}"
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("今日" to 0L, "昨日から" to 1L, "7日間" to 6L).forEach { (label, back) ->
                        FilterChip(
                            selected = end == today.toEpochDay() && start == today.toEpochDay() - back,
                            onClick = { start = today.toEpochDay() - back; end = today.toEpochDay() },
                            label = { Text(label) }
                        )
                    }
                }
                if (tooLong) {
                    Text(
                        "期間は ${DebugReportBuilder.MAX_DAYS}日までにしてください",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("何が起きましたか") },
                    placeholder = { Text("例: 12時ごろの電車の移動が徒歩になった") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                // ふつうは全部入れたままでよいので、選ぶ欄は開いたときだけ出す
                val chosen = listOf(database, json, crashes, appLog).count { it }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("入れるもの", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (chosen == 4) "記録とログをすべて" else "4つのうち ${chosen}つ",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { choosing = !choosing }) { Text(if (choosing) "閉じる" else "入れるものを選ぶ") }
                }
                if (choosing) {
                    CheckRow("その期間の記録（DB）", "位置と判定の結果。前後6時間も入ります", database) { database = it }
                    CheckRow("その期間のタイムライン（JSON）", "滞在・移動と、滞在をつないだ・分けた理由", json) { json = it }
                    CheckRow("クラッシュログ", "異常終了の記録", crashes) { crashes = it }
                    CheckRow("アプリのログ", "今回の起動からの分", appLog) { appLog = it }
                    Text(
                        "判定・地図・表示の設定と、端末と記録の状態はいつも入ります。Webhook や Dropbox の設定、トークンは入りません。",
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
                            "いた場所の記録が入ります。信頼できる相手にだけ送ってください。",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !tooLong, onClick = { onSubmit(request) }) { Text("作る") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("やめる") } }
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
