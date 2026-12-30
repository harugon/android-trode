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
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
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
        title = { Text(txt(R.string.mapbox_access_token)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = txt(R.string.paste_a_public_token_starts_with_pk),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(txt(R.string.access_token)) },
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
                        Text(txt(R.string.checking_the_token), style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(
                    onClick = { uriHandler.openUri(MAPBOX_TOKENS_URL) },
                    contentPadding = PaddingValues(0.dp)
                ) { Text(txt(R.string.create_or_check_a_token_mapbox)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(input) }, enabled = !checking && input.isNotBlank()) { Text(txt(R.string.save)) }
        },
        dismissButton = {
            Row {
                if (currentToken != null) {
                    TextButton(onClick = onClear, enabled = !checking) {
                        Text(txt(R.string.delete_2), color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss, enabled = !checking) { Text(txt(R.string.cancel_2)) }
            }
        }
    )
}

/** 例: pk.eyJ1Ij…f0aQ（設定画面に全体を出さない） */
internal fun maskToken(token: String): String =
    if (token.length <= 12) txt(R.string.set_2) else token.take(8) + "…" + token.takeLast(4)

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
