package com.harugon.trode.map

import android.content.Context
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 1日のリプレイの設定
 *
 * @property viewMode 最後に選んだ地図の見せ方（次に再生するときもこれで始める）
 * @property autoZoom 縮尺を自動で変えるか
 * @property speed ナビ以外で最後に選んだ再生の速さ
 * @property navigationSpeed ナビで最後に選んだ再生の速さ
 * @property routeStyle 最後に選んだ経路の描き方
 */
data class ReplayPreferences(
    val viewMode: ReplayViewMode = ReplayViewMode.DEFAULT,
    val autoZoom: Boolean = true,
    val speed: ReplaySpeed = ReplaySpeed.DEFAULT,
    val routeStyle: ReplayRouteStyle = ReplayRouteStyle.DEFAULT,
    val navigationSpeed: ReplaySpeed = ReplaySpeed.NAVIGATION_DEFAULT
)

/**
 * 1日のリプレイの設定（SharedPreferences）
 *
 * 秘密の値は持たないので、機種変更の転送でもそのまま移してよい。
 */
@Singleton
class ReplayPreferencesStore @Inject constructor(
    @ApplicationContext context: Context
) {
    companion object {
        internal const val PREFS_NAME = "replay_preferences"
        internal const val KEY_VIEW_MODE = "replay_view_mode"
        internal const val KEY_AUTO_ZOOM = "replay_auto_zoom"
        internal const val KEY_SPEED = "replay_speed"
        internal const val KEY_NAVIGATION_SPEED = "replay_navigation_speed"
        internal const val KEY_ROUTE_STYLE = "replay_route_style"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(load())
    val preferences: StateFlow<ReplayPreferences> = _preferences.asStateFlow()

    fun setViewMode(mode: ReplayViewMode) {
        prefs.edit().putString(KEY_VIEW_MODE, mode.key).apply()
        _preferences.value = load()
    }

    fun setAutoZoom(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_ZOOM, enabled).apply()
        _preferences.value = load()
    }

    /** 再生の速さを覚える（ナビとほかの見せ方は別々に） */
    fun setSpeed(speed: ReplaySpeed, mode: ReplayViewMode) {
        prefs.edit().putString(if (mode == ReplayViewMode.NAVIGATION) KEY_NAVIGATION_SPEED else KEY_SPEED, speed.key).apply()
        _preferences.value = load()
    }

    fun setRouteStyle(style: ReplayRouteStyle) {
        prefs.edit().putString(KEY_ROUTE_STYLE, style.key).apply()
        _preferences.value = load()
    }

    private fun load() = ReplayPreferences(
        viewMode = ReplayViewMode.fromKey(prefs.getString(KEY_VIEW_MODE, null)),
        autoZoom = prefs.getBoolean(KEY_AUTO_ZOOM, true),
        speed = ReplaySpeed.fromKey(prefs.getString(KEY_SPEED, null)),
        routeStyle = ReplayRouteStyle.fromKey(prefs.getString(KEY_ROUTE_STYLE, null)),
        navigationSpeed = ReplaySpeed.fromKey(prefs.getString(KEY_NAVIGATION_SPEED, null), ReplaySpeed.NAVIGATION_DEFAULT)
    )
}
