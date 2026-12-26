package com.harugon.trode.tracker

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 歩数センサーの設定（端末本体の歩数センサーの値を記録するか。記録した歩数は移動の詳細に出す）
 *
 * 初期値は「記録する」。
 * メーカーによっては接続したウォッチの歩数を本体の歩数センサーに混ぜる可能性を否定できないので、
 * 設定画面でオフにできるようにしている。設定はバックアップに入れる（BackupFormat.BACKUP_PREFS）。
 */
@Singleton
class StepSensorSettings @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        const val PREFS_NAME = "step_sensor_settings"
        private const val KEY_ENABLED = "enabled"

        /** 一度も設定していないときの値 */
        const val DEFAULT_ENABLED = true
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, DEFAULT_ENABLED))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
    }
}
