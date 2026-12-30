package com.harugon.trode.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.analytics.AnalyticsEvent.Feature
import com.harugon.trode.analytics.AnalyticsEvent.FeatureUse
import com.harugon.trode.analytics.AnalyticsEvent.UseResult
import com.harugon.trode.analytics.LocalAnalytics
import com.harugon.trode.export.ExportFormat
import com.harugon.trode.export.ExportRange
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.ExportUiState
import com.harugon.trode.ui.ExportViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun ExportRoute(
    onBackClick: () -> Unit,
    viewModel: ExportViewModel = hiltViewModel()
) {
    val clock = LocalAppClock.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var exportLabel by rememberSaveable { mutableStateOf("") }

    // 保存先を選んでいる間の形式と期間（保存先の画面から戻るまでにこの画面が作り直されても失わない）
    var pendingFormat by rememberSaveable { mutableStateOf<ExportFormat?>(null) }
    var pendingRange by rememberSaveable { mutableStateOf<ExportRange?>(null) }

    // --- 1. ファイル保存ダイアログ (SAF) の設定（形式ごとの MIME タイプで開く） ---
    val createDocumentLauncher = rememberLauncherForActivityResult(remember { CreateTypedDocument() }) { uri ->
        val format = pendingFormat
        val range = pendingRange
        // 保存先を選んで戻ってきたら書き出す（取り消したら、保存待ちだけを解く）
        if (uri != null && format != null && range != null) viewModel.exportData(uri, format, range)
        pendingFormat = null
        pendingRange = null
    }

    // --- 2. UIのイベント処理 ---

    val track = LocalAnalytics.current
    LaunchedEffect(uiState) {
        when (uiState) {
            is ExportUiState.Success -> track(FeatureUse(Feature.EXPORT, UseResult.OK))
            is ExportUiState.Error -> track(FeatureUse(Feature.EXPORT, UseResult.FAILED))
            else -> Unit
        }
        val request = uiState as? ExportUiState.ChooseDestination ?: return@LaunchedEffect
        pendingFormat = request.format
        pendingRange = request.range
        viewModel.resetState()
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).inZone(clock.zone()).format(Date(clock.millis()))
        val fileName = "Trode_$timeStamp." + request.format.extension
        exportLabel = request.format.displayName + txt(R.string.dot_separator) + request.range.displayName
        createDocumentLauncher.launch(CreateTypedDocument.Request(fileName, request.format.mimeType))
    }

    val result = uiState
    if (result is ExportUiState.Success || result is ExportUiState.Error) {
        val success = result is ExportUiState.Success
        val close = {
            viewModel.resetState()
            if (success) onBackClick()
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(if (success) txt(R.string.exported) else txt(R.string.couldnt_export)) },
            text = {
                when (result) {
                    is ExportUiState.Success -> with(result.summary) {
                        Text(txt(R.string.days_stays_trips, exportLabel, days, visits, trips))
                    }
                    is ExportUiState.Error -> Text(result.message)
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(if (success) txt(R.string.done) else txt(R.string.back_to_options)) } }
        )
    }

    // --- 3. UIコンポーネントの表示 ---

    ExportScreen(
        onBackClick = onBackClick,
        isExporting = uiState is ExportUiState.Loading || pendingFormat != null,
        // まず期間に記録があるか確かめ、あれば保存先を選ばせる（なければ保存先を選ぶ前に伝える）
        onExportClick = viewModel::requestExport
    )
}

/**
 * 保存先を選ぶ（形式ごとの MIME タイプで開く。ActivityResultContracts.CreateDocument は MIME タイプを作るときに決めてしまう）
 */
private class CreateTypedDocument : ActivityResultContract<CreateTypedDocument.Request, Uri?>() {
    data class Request(val fileName: String, val mimeType: String)

    override fun createIntent(context: Context, input: Request): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType)
            .putExtra(Intent.EXTRA_TITLE, input.fileName)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}
