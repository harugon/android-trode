package com.harugon.trode.ui.screens.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.ui.MapboxTokenEdit
import com.harugon.trode.ui.SettingsViewModel
import com.harugon.trode.ui.components.SingleLinePlaceholder

// 設定 → 地図と表示 → 地図のスタイル: Mapbox のアクセストークンの入力

/** Mapbox のアクセストークンを作る画面 */
private const val MAPBOX_TOKENS_URL = "https://account.mapbox.com/access-tokens/"

/**
 * Mapbox のアクセストークンを入力するダイアログ
 *
 * 保存する前に、実際に地図のスタイルを読めるか確かめる（MapboxToken.verify）。
 */
@Composable
fun MapboxTokenDialog(
    currentToken: String?,
    state: MapboxTokenEdit,
    onSave: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var input by remember { mutableStateOf(currentToken.orEmpty()) }
    val uriHandler = LocalUriHandler.current
    val checking = state == MapboxTokenEdit.Checking

    AlertDialog(
        onDismissRequest = { if (!checking) onDismiss() },
        title = { Text("Mapbox アクセストークン") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Mapbox のアカウント画面で作った公開トークン（pk. で始まる）を貼り付けてください。" +
                            "トークンは端末の中にだけ保存し、バックアップや機種変更の転送には含めません。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("アクセストークン") },
                    placeholder = { SingleLinePlaceholder("pk.") },
                    singleLine = true,
                    enabled = !checking,
                    isError = state is MapboxTokenEdit.Error,
                    supportingText = (state as? MapboxTokenEdit.Error)?.let { error -> { Text(error.message) } },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (checking) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("トークンを確かめています…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(
                    onClick = { uriHandler.openUri(MAPBOX_TOKENS_URL) },
                    contentPadding = PaddingValues(0.dp)
                ) { Text("トークンを作る・確認する（Mapbox）") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(input) }, enabled = !checking && input.isNotBlank()) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (currentToken != null) {
                    TextButton(onClick = onClear, enabled = !checking) {
                        Text("削除", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss, enabled = !checking) { Text("キャンセル") }
            }
        }
    )
}

/** 例: pk.eyJ1Ij…f0aQ（設定画面に全体を出さない） */
internal fun maskToken(token: String): String =
    if (token.length <= 12) "設定済み" else token.take(8) + "…" + token.takeLast(4)

/**
 * Mapbox のトークンの入力ダイアログ（保存・削除できたら閉じる）
 */
@Composable
internal fun MapboxTokenDialogHost(viewModel: SettingsViewModel, onClose: () -> Unit) {
    val mapSettings by viewModel.mapSettings.collectAsStateWithLifecycle()
    val mapboxTokenEdit by viewModel.mapboxTokenEdit.collectAsStateWithLifecycle()
    LaunchedEffect(mapboxTokenEdit) {
        if (mapboxTokenEdit == MapboxTokenEdit.Saved) {
            onClose()
            viewModel.resetMapboxTokenEdit()
        }
    }
    MapboxTokenDialog(
        currentToken = mapSettings.mapboxToken,
        state = mapboxTokenEdit,
        onSave = { viewModel.saveMapboxToken(it) },
        onClear = { viewModel.clearMapboxToken() },
        onDismiss = onClose
    )
}
