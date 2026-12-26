package com.harugon.trode.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.integration.WebhookConfig
import com.harugon.trode.integration.WebhookDetail
import com.harugon.trode.integration.WebhookFrequency
import com.harugon.trode.integration.WebhookResult
import com.harugon.trode.integration.WebhookSettingsStore
import com.harugon.trode.integration.WebhookStatus
import com.harugon.trode.integration.WebhookSyncManager
import com.harugon.trode.integration.WebhookSyncResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.SecureRandom
import javax.inject.Inject

/**
 * 設定画面の「外部連携（Webhook）」
 */
@HiltViewModel
class WebhookViewModel @Inject constructor(
    private val settingsStore: WebhookSettingsStore,
    private val syncManager: WebhookSyncManager
) : ViewModel() {

    val config: StateFlow<WebhookConfig> = settingsStore.config
    val history = settingsStore.history
    val status: StateFlow<WebhookStatus?> = settingsStore.status

    /** 送信中か（ボタンの連打を防ぐ） */
    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    /** 画面に一時表示するメッセージ */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setEnabled(enabled: Boolean) {
        settingsStore.setEnabled(enabled)
        // 画面から始めた送信も、定期の送信も、動いていれば打ち切る（予約の解除だけでは止まらない）
        if (!enabled) syncManager.stopRunning()
        syncManager.updateSchedule()
        // 有効にしたら次の周期を待たずに送る
        if (enabled) sendNow(force = false)
    }

    /** 送信先を変えたら、前の送信先へ送っている途中の送信を打ち切る */
    fun setUrl(url: String) {
        val changed = url.trim() != settingsStore.config.value.url
        settingsStore.setUrl(url)
        if (changed) syncManager.stopRunning()
        syncManager.updateSchedule()
    }

    fun setSecret(secret: String) {
        val changed = secret.trim() != settingsStore.config.value.secret
        settingsStore.setSecret(secret)
        if (changed) syncManager.stopRunning()
    }

    fun setDetail(detail: WebhookDetail) {
        val changed = detail != settingsStore.config.value.detail
        settingsStore.setDetail(detail)
        if (changed) syncManager.stopRunning()
    }

    fun setFrequency(frequency: WebhookFrequency) {
        settingsStore.setFrequency(frequency)
        syncManager.updateSchedule()
    }

    /** 保存済みの URL・シークレットで接続確認を送る */
    fun sendTest() = runSending {
        val current = config.value
        if (current.url.isBlank()) {
            _messages.tryEmit("送信先URLを設定してください")
            return@runSending
        }
        WebhookSettingsStore.urlProblem(current.url)?.let {
            _messages.tryEmit(it)
            return@runSending
        }
        val result = syncManager.sendPing(current.url, current.secret)
        _messages.tryEmit(
            if (result is WebhookResult.Success) "テスト送信に成功しました（HTTP ${result.code}）"
            else "テスト送信に失敗: " + syncManager.describe(result)
        )
    }

    /** 未送信の日を今すぐ送る（force なら内容が同じ日も送り直す）。手動なので追いつくまで送る */
    fun sendNow(force: Boolean = true) = runSending {
        _messages.tryEmit(describe(syncManager.sync(force, maxDays = Int.MAX_VALUE)))
    }

    /** 記録の最初の日から送り直す */
    fun resendHistory() = runSending {
        _messages.tryEmit(describe(syncManager.resendHistory()))
    }

    private fun describe(result: WebhookSyncResult): String = when (result) {
        WebhookSyncResult.NotConfigured -> "送信先URLを設定し、送信を有効にしてください"
        is WebhookSyncResult.Done ->
            if (result.sentDays > 0) "${result.sentDays}日分を送信しました" else "新しい記録はありません"
        is WebhookSyncResult.Failed -> syncManager.describe(result.result)
        WebhookSyncResult.Stopped -> "送信を止めました（すでに送ったデータは、送信先から取り消せません）"
    }

    private fun runSending(block: suspend () -> Unit) {
        if (_isSending.value) return
        viewModelScope.launch {
            _isSending.value = true
            try {
                block()
            } finally {
                _isSending.value = false
            }
        }
    }

    companion object {
        /** 推測されにくいシークレット（32バイトの乱数を16進で） */
        fun generateSecret(): String {
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
