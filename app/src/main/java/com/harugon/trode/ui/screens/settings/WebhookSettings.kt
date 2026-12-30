package com.harugon.trode.ui.screens.settings

import android.icu.text.SimpleDateFormat
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Webhook
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.trode.R
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.integration.WebhookConfig
import com.harugon.trode.integration.WebhookDetail
import com.harugon.trode.integration.WebhookFrequency
import com.harugon.trode.integration.WebhookPayload
import com.harugon.trode.integration.WebhookSettingsStore
import com.harugon.trode.integration.WebhookStatus
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.WebhookViewModel
import com.harugon.trode.ui.components.SingleLinePlaceholder
import java.net.URI
import java.time.ZoneId
import java.util.Date

@Composable
internal fun WebhookSettingsScreen(
    onBack: (() -> Unit)?,
    showOptions: Boolean,
    viewModel: WebhookViewModel = hiltViewModel()
) {
    SettingsScaffold(SettingsCategory.WEBHOOK.title, onBack, rememberSettingsSnackbar(viewModel.messages)) {
        item { WebhookSettingsCard(viewModel, showOptions) }
    }
}

@Composable
private fun WebhookSettingsCard(viewModel: WebhookViewModel, showOptions: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(showOptions) }
    val history by viewModel.history.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val isSending by viewModel.isSending.collectAsStateWithLifecycle()

    var showEnableConfirm by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var showSecretDialog by remember { mutableStateOf(false) }
    var showFrequencyDialog by remember { mutableStateOf(false) }
    var showDetailDialog by remember { mutableStateOf(false) }
    var showHistoryConfirm by remember { mutableStateOf(false) }

    if (showDetailDialog) {
        WebhookChoiceDialog(
            title = txt(R.string.location_detail_to_send),
            description = txt(R.string.place_names_types_home_work_addresses),
            options = WebhookDetail.entries.map { Triple(it, it.label, it.description) },
            selected = config.detail,
            onSelect = {
                viewModel.setDetail(it)
                showDetailDialog = false
            },
            onDismiss = { showDetailDialog = false }
        )
    }

    if (showFrequencyDialog) {
        WebhookChoiceDialog(
            title = txt(R.string.how_often_to_send),
            description = txt(R.string.days_without_changes_arent_sent_when),
            options = WebhookFrequency.entries.map { Triple(it, it.label, it.description) },
            selected = config.frequency,
            onSelect = {
                viewModel.setFrequency(it)
                showFrequencyDialog = false
            },
            onDismiss = { showFrequencyDialog = false }
        )
    }

    if (showHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { showHistoryConfirm = false },
            title = { Text(txt(R.string.send_past_records)) },
            text = {
                Text(
                    txt(R.string.sends_every_day_again_one_by_one_from)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.resendHistory()
                    showHistoryConfirm = false
                }) { Text(txt(R.string.send)) }
            },
            dismissButton = {
                TextButton(onClick = { showHistoryConfirm = false }) { Text(txt(R.string.cancel_2)) }
            }
        )
    }

    if (showEnableConfirm) {
        AlertDialog(
            onDismissRequest = { showEnableConfirm = false },
            title = { Text(txt(R.string.send_your_timeline)) },
            text = {
                Text(
                    txt(R.string.places_you_stayed_including_your_home, destinationHost(config.url))
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setEnabled(true)
                    showEnableConfirm = false
                }) { Text(txt(R.string.send_2)) }
            },
            dismissButton = {
                TextButton(onClick = { showEnableConfirm = false }) { Text(txt(R.string.cancel_2)) }
            }
        )
    }

    if (showUrlDialog) {
        WebhookUrlDialog(
            initial = config.url,
            onSave = {
                viewModel.setUrl(it)
                expanded = true
                showUrlDialog = false
            },
            onDismiss = { showUrlDialog = false }
        )
    }

    if (showSecretDialog) {
        WebhookSecretDialog(
            initial = config.secret,
            onSave = {
                viewModel.setSecret(it)
                showSecretDialog = false
            },
            onDismiss = { showSecretDialog = false }
        )
    }

    WebhookPanel(
        config = config,
        lastFailed = status?.success == false,
        expanded = expanded,
        onExpand = { expanded = it },
        onDisable = { viewModel.setEnabled(false) },
        onSetUrl = { showUrlDialog = true },
        onRequestConsent = { showEnableConfirm = true }
    ) {
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Link,
            title = txt(R.string.destination_url),
            subtitle = when {
                config.url.isBlank() -> txt(R.string.not_set)
                config.url.startsWith("http://", ignoreCase = true) ->
                    txt(R.string.unencrypted_http_only_for_destinations, destinationHost(config.url))
                else -> destinationHost(config.url)
            },
            onClick = { showUrlDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Key,
            title = txt(R.string.signing_secret),
            subtitle = if (config.secret.isNotEmpty()) txt(R.string.set_signs_the_body_with_hmac_sha256)
            else txt(R.string.not_set_not_signed_the_destination_cant),
            onClick = { showSecretDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Tune,
            title = txt(R.string.location_detail_to_send),
            subtitle = config.detail.label,
            onClick = { showDetailDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.Default.Schedule,
            title = txt(R.string.how_often_to_send),
            subtitle = config.frequency.label,
            onClick = { showFrequencyDialog = true }
        )
        SettingsDivider()
        SettingsClickableItem(
            showChevron = false,
            icon = Icons.AutoMirrored.Filled.Send,
            title = txt(R.string.send_a_test),
            subtitle = if (isSending) txt(R.string.sending_2) else txt(R.string.sends_data_for_checking_the_connection),
            onClick = { viewModel.sendTest() }
        )
        if (config.isReady) {
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.Sync,
                title = txt(R.string.send_now_2),
                subtitle = if (isSending) txt(R.string.sending_2) else statusLabel(status, LocalAppClock.current.zone()),
                onClick = { viewModel.sendNow() }
            )
            SettingsDivider()
            SettingsClickableItem(
                showChevron = false,
                icon = Icons.Default.History,
                title = txt(R.string.send_past_records_2),
                subtitle = txt(R.string.sends_again_from_the_first_recorded_day),
                onClick = { showHistoryConfirm = true }
            )
        }
        SettingsDivider()
        val time = SimpleDateFormat(txt(R.string.date_format_mmm_d_hh_mm_ss), textLocale()).inZone(LocalAppClock.current.zone())
        SettingsInfoItem(
            Icons.Default.History, txt(R.string.sending_history_last_10),
            if (history.isEmpty()) txt(R.string.no_sending_history) else history.joinToString("\n") { entry ->
                val kind = when (entry.event) {
                    WebhookPayload.EVENT_PING -> txt(R.string.test)
                    WebhookPayload.EVENT_DAY -> txt(R.string.timeline)
                    WebhookPayload.EVENT_PLACES -> txt(R.string.places)
                    else -> txt(R.string.current_status)
                }
                "${time.format(Date(entry.at))}　$kind　${if (entry.success) txt(R.string.success) else txt(R.string.failed_2)}"
            }
        )
    }
}

/** URL のパスやクエリに含まれる秘密情報は、編集ダイアログだけで表示する。 */
internal fun destinationHost(url: String): String =
    runCatching { URI(url).host }.getOrNull() ?: txt(R.string.check_the_destination)

@Composable
internal fun WebhookPanel(
    config: WebhookConfig,
    lastFailed: Boolean,
    expanded: Boolean,
    onExpand: (Boolean) -> Unit,
    onDisable: () -> Unit,
    onSetUrl: () -> Unit,
    onRequestConsent: () -> Unit,
    options: @Composable () -> Unit
) {
    val hasUrl = WebhookSettingsStore.isValidUrl(config.url)

    SettingsCard {
        SettingsToggleItem(
            icon = Icons.Default.Webhook,
            title = txt(R.string.send_with_webhook),
            subtitle = when {
                config.url.isBlank() -> txt(R.string.sends_your_daily_timeline_json_to_your)
                !hasUrl -> txt(R.string.cant_send_because_the_destination_url) + WebhookSettingsStore.urlProblem(config.url)
                !config.enabled -> txt(R.string.off_when_on_sends_your_timeline_to_the)
                else -> txt(R.string.automatic_sending_on, config.frequency.label)
            },
            checked = config.enabled,
            onCheckedChange = { enabled ->
                when {
                    !enabled -> onDisable()
                    !hasUrl -> onSetUrl()
                    else -> onRequestConsent()
                }
            },
            hasWarning = config.enabled && (!hasUrl || lastFailed)
        )
        if (!config.enabled) {
            TextButton(onClick = { onExpand(!expanded) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(if (expanded) txt(R.string.close_sending_settings) else txt(R.string.show_sending_settings_and_history))
            }
            if (!expanded) return@SettingsCard
        }
        options()
    }
}

/**
 * 説明つきの選択肢から1つ選ぶダイアログ（options は 値・名前・説明）
 */
@Composable
private fun <T> WebhookChoiceDialog(
    title: String,
    description: String,
    options: List<Triple<T, String, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(description, style = MaterialTheme.typography.bodySmall)
                Spacer(modifier = Modifier.height(8.dp))
                options.forEach { (value, label, detail) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = value == selected, onClick = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(txt(R.string.close)) }
        }
    )
}

@Composable
private fun WebhookUrlDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf(initial) }
    val problem = if (url.isBlank()) null else WebhookSettingsStore.urlProblem(url)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(txt(R.string.destination_url)) },
        text = {
            Column {
                Text(
                    txt(R.string.the_url_that_receives_your_timeline_by),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = { SingleLinePlaceholder("https://") },
                    singleLine = true,
                    isError = problem != null,
                    supportingText = when {
                        problem != null -> {
                            { Text(problem) }
                        }
                        url.isBlank() && initial.isNotBlank() -> {
                            { Text(txt(R.string.save_it_empty_to_stop_sending)) }
                        }
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(url) }, enabled = problem == null) { Text(txt(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) }
        }
    )
}

@Composable
private fun WebhookSecretDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var secret by remember { mutableStateOf(initial) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(txt(R.string.signing_secret)) },
        text = {
            Column {
                Text(
                    txt(R.string.a_secret_shared_with_the_destination_it),
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(onClick = { secret = WebhookViewModel.generateSecret() }) {
                    Text(txt(R.string.generate_randomly))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(secret) }) { Text(txt(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) }
        }
    )
}

private fun statusLabel(status: WebhookStatus?, zone: ZoneId): String {
    status ?: return txt(R.string.sends_days_not_sent_yet)
    val time = SimpleDateFormat(txt(R.string.date_format_mmm_d_hh_mm), textLocale()).inZone(zone).format(Date(status.at))
    return txt(R.string.last_time, time, status.message)
}
