package com.harugon.trode.photos

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 写真の設定（タイムラインに写真を出すか、スクリーンショットも出すか）
 *
 * 写真を読む権限は別に要る（DevicePhotos.hasAccess）。設定はバックアップに入れる（BackupFormat.BACKUP_PREFS）。
 */
@Singleton
class PhotoSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        const val PREFS_NAME = "photo_settings"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SCREENSHOTS = "screenshots"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
    }

    private val _screenshots = MutableStateFlow(prefs.getBoolean(KEY_SCREENSHOTS, false))

    /** スクリーンショットも出すか（その場所で撮った写真ではないので、初めは出さない） */
    val screenshots: StateFlow<Boolean> = _screenshots.asStateFlow()

    fun setScreenshots(shown: Boolean) {
        prefs.edit().putBoolean(KEY_SCREENSHOTS, shown).apply()
        _screenshots.value = shown
    }
}
