package com.harugon.trode.widget

import android.content.Context
import android.util.Log
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import dagger.hilt.android.EntryPointAccessors

/**
 * 更新のボタンを続けて押したときの制限（android.* に依存しない）
 *
 * 押すと、保存済みの記録の状態とタイムラインを読み直して描き直すだけ（GPS を動かしたり、記録を始めたりはしない）。
 * それでも続けて押すと描き直しが重なるので、前に更新してから [MIN_INTERVAL_MS] は何もしない。
 */
object WidgetRefreshPolicy {

    const val MIN_INTERVAL_MS = 30 * 1000L

    /** 更新してよいか（端末の時計が戻されたときは更新する） */
    fun allowManual(lastRefreshedAt: Long, now: Long): Boolean =
        lastRefreshedAt <= 0L || now - lastRefreshedAt !in 0 until MIN_INTERVAL_MS
}

/**
 * ウィジェットの更新のボタン
 */
class RefreshWidgetAction : ActionCallback {

    companion object {
        private const val TAG = "RefreshWidgetAction"
        private const val PREFS_NAME = "status_widget"
        private const val KEY_MANUAL_REFRESH_AT = "manual_refresh_at"
    }

    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = EntryPointAccessors.fromApplication(context.applicationContext, StatusWidget.WidgetEntryPoint::class.java)
            .clock().millis()
        if (!WidgetRefreshPolicy.allowManual(prefs.getLong(KEY_MANUAL_REFRESH_AT, 0L), now)) {
            Log.d(TAG, "続けて押されたので更新しません")
            return
        }
        prefs.edit().putLong(KEY_MANUAL_REFRESH_AT, now).apply()
        try {
            StatusWidget().update(context, glanceId)
        } catch (e: Exception) {
            Log.w(TAG, "ウィジェットを更新できませんでした: ${e.message}")
        }
    }
}
