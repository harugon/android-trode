package com.harugon.trode.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dropbox.core.android.Auth
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.cloud.DropboxConfig
import com.harugon.trode.cloud.DropboxSettingsStore
import com.harugon.trode.cloud.DropboxWorker
import com.harugon.trode.cloud.SdkDropboxStorage
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Dropbox への自動バックアップの ViewModel
 *
 * つなぐときは Dropbox のアプリ（入っていなければブラウザ）で許可してもらい（OAuth の PKCE）、
 * この画面に戻ってきたとき（[onResume]）に結果を受け取る。
 */
@HiltViewModel
class DropboxViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DropboxSettingsStore,
    private val clock: AppClock,
    private val savedState: SavedStateHandle
) : ViewModel() {

    companion object {
        private const val TAG = "DropboxViewModel"
        private const val KEY_AWAITING = "awaiting_auth"
    }

    /** Dropbox のアプリのキーを入れてビルドしたか（なければ項目を出さない） */
    val available: Boolean = BuildConfig.DROPBOX_APP_KEY.isNotEmpty()

    val config: StateFlow<DropboxConfig> = store.config

    val running: StateFlow<Boolean> =
        DropboxWorker.running(context).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    private val _error = MutableStateFlow<String?>(null)

    /** つなげなかったときの理由（ダイアログに出す） */
    val error: StateFlow<String?> = _error.asStateFlow()

    /** Dropbox で許可してもらう（[activity] は今の画面。送るものを選んでから） */
    fun connect(activity: Context) {
        if (!store.config.value.fullBackup && !store.config.value.dailyJson) return
        savedState[KEY_AWAITING] = true
        try {
            Auth.startOAuth2PKCE(activity, BuildConfig.DROPBOX_APP_KEY, SdkDropboxStorage.requestConfig(), SdkDropboxStorage.SCOPES)
        } catch (e: Exception) {
            // 許可を受け取る画面（AuthActivity）の設定が合っていないなど
            savedState[KEY_AWAITING] = false
            Log.e(TAG, "Dropbox の許可の画面を開けませんでした", e)
            _error.value = txt(R.string.couldnt_open_the_dropbox_permission_page, e.message ?: e.javaClass.simpleName)
        }
    }

    /** 画面に戻ってきた（許可したなら、認可の情報を受け取ってつなぐ。やめたなら何もしない） */
    fun onResume() {
        if (savedState.get<Boolean>(KEY_AWAITING) != true) return
        savedState[KEY_AWAITING] = false
        val credential = Auth.getDbxCredential() ?: return
        viewModelScope.launch {
            val name = withContext(Dispatchers.IO) {
                try {
                    SdkDropboxStorage(credential).accountName()
                } catch (e: Exception) {
                    Log.w(TAG, "アカウントの名前を取れませんでした", e)
                    null
                }
            }
            store.connect(SdkDropboxStorage.writeCredential(credential), name, clock.millis())
            DropboxWorker.schedule(context, store.config.value.wifiOnly)
            // つないだ直後に、つなぐ前に選んだものを1回送り、送れるかを確かめる（結果は「最後に送った日時」に出る）。
            // 回線は「Wi-Fi のときだけ送る」の設定に従う
            val config = store.config.value
            DropboxWorker.runNow(context, forceFull = true, anyNetwork = false, wifiOnly = config.wifiOnly)
        }
    }

    /** 切る（Dropbox に送ったファイルは残る。認可も取り消す） */
    fun disconnect() {
        val credential = store.credential()
        store.disconnect()
        DropboxWorker.cancel(context)
        if (credential != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    SdkDropboxStorage(SdkDropboxStorage.readCredential(credential)).revoke()
                } catch (e: Exception) {
                    // 取り消せなくても、この端末からは送らない（Dropbox の設定の「連携アプリ」からも外せる）
                    Log.w(TAG, "認可を取り消せませんでした", e)
                }
            }
        }
    }

    fun setFullBackup(enabled: Boolean) = store.setFullBackup(enabled)

    fun setLayout(layout: BackupLayout) = store.setLayout(layout)

    fun setKeep(keep: Int) = store.setKeep(keep)

    fun setDailyJson(enabled: Boolean) = store.setDailyJson(enabled)

    fun setWifiOnly(enabled: Boolean) {
        store.setWifiOnly(enabled)
        if (store.config.value.connected) DropboxWorker.schedule(context, enabled)
    }

    /** 今すぐ送る（フルバックアップも作る） */
    fun runNow() {
        val config = store.config.value
        if (config.connected) DropboxWorker.runNow(context, forceFull = true, anyNetwork = true, wifiOnly = config.wifiOnly)
    }

    fun dismissError() {
        _error.value = null
    }
}
