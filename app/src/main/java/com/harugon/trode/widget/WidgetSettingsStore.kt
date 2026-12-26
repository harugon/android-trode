package com.harugon.trode.widget

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ホーム画面のウィジェットの設定（端末の中にだけ保存する）
 *
 * ホーム画面は人に見られることがあるので、場所の名前（自宅・職場・お店など）を出さないようにできる。
 * 出さないときは「滞在中」とだけ出す。初めは出す。
 */
@Singleton
class WidgetSettingsStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        private const val PREFS_NAME = "status_widget_settings"
        private const val KEY_SHOW_PLACE_NAMES = "show_place_names"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _showPlaceNames = MutableStateFlow(prefs.getBoolean(KEY_SHOW_PLACE_NAMES, true))

    /** ウィジェットに場所の名前を出すか */
    val showPlaceNames: StateFlow<Boolean> = _showPlaceNames.asStateFlow()

    fun setShowPlaceNames(show: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_PLACE_NAMES, show).apply()
        _showPlaceNames.value = show
    }
}
