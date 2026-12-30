package com.harugon.trode.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.export.ExportFormat
import com.harugon.trode.export.ExportRange
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.AdaptiveLayout

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(
    onBackClick: () -> Unit,
    isExporting: Boolean = false,
    // 実際のエクスポート処理（ViewModelの関数などを渡す）
    onExportClick: (ExportFormat, ExportRange) -> Unit
) {
    // 画面を回したり作り直したりしても、選んだ形式と期間を保つ
    var selectedFormat by rememberSaveable { mutableStateOf(ExportFormat.GPX) }
    var selectedRange by rememberSaveable { mutableStateOf(ExportRange.LAST_7_DAYS) }
    val scrollState = rememberScrollState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(txt(R.string.export_data)) },
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = txt(R.string.back)
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .verticalScroll(scrollState)
                // 広い画面では幅を抑えて中央に置く（余白の上でもスクロールできる）
                .wrapContentWidth()
                .widthIn(max = AdaptiveLayout.READABLE_MAX_WIDTH_DP.dp)
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            // 説明テキスト
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = txt(R.string.exports_the_same_results_as_the_timeline),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            // セクション：フォーマット選択
            Text(
                text = txt(R.string.choose_a_format),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )

            Card(
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.selectableGroup()) {
                    ExportFormat.values().forEach { format ->
                        FormatSelectionItem(
                            format = format,
                            isSelected = selectedFormat == format,
                            enabled = !isExporting,
                            onSelect = { selectedFormat = format }
                        )
                        if (format != ExportFormat.values().last()) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }

            // セクション：期間選択
            Text(
                text = txt(R.string.choose_a_period),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )

            Card(
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Column(modifier = Modifier.selectableGroup()) {
                    ExportRange.entries.forEach { range ->
                        Row(
                            // 行全体を1つのラジオボタンにする（読み上げで1項目1操作。ボタンだけを別に押せないようにする）
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = selectedRange == range,
                                    enabled = !isExporting,
                                    onClick = { selectedRange = range },
                                    role = Role.RadioButton
                                )
                                .padding(vertical = 8.dp, horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = selectedRange == range, onClick = null, enabled = !isExporting)
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(text = range.displayName, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }

            // セクション：アクション
            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = { onExportClick(selectedFormat, selectedRange) },
                enabled = !isExporting,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp),
                shape = MaterialTheme.shapes.medium
            ) {
                if (isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Download, contentDescription = null)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isExporting) selectedFormat.displayName + txt(R.string.dot_separator) + selectedRange.displayName + txt(R.string.exporting) else txt(R.string.export_as, selectedFormat.displayName),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

// 選択肢の行コンポーネント
@Composable
fun FormatSelectionItem(
    format: ExportFormat,
    isSelected: Boolean,
    enabled: Boolean = true,
    onSelect: () -> Unit
) {
    Row(
        // 行全体を1つのラジオボタンにする（読み上げで1項目1操作）
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = isSelected, enabled = enabled, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 12.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = isSelected, onClick = null, enabled = enabled)
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            Text(
                text = format.displayName,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = format.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// プレビュー
@Preview(showBackground = true)
@Composable
fun ExportScreenPreview() {
    MaterialTheme {
        ExportScreen(
            onBackClick = {},
            onExportClick = { _, _ -> }
        )
    }
}