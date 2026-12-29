package com.harugon.trode.screenshots

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.runner.AndroidJUnitRunner
import com.harugon.trode.demo.DemoClock
import com.harugon.trode.di.ClockModule
import com.harugon.trode.service.health.HealthIssue

/**
 * アプリの起動前に、時計と設定をスクリーンショット用に決める
 *
 * 時計も設定も、アプリの起動のときに読まれて使い回されるので、テストの中で変えても間に合わない。
 */
class ScreenshotRunner : AndroidJUnitRunner() {

    override fun callApplicationOnCreate(app: Application) {
        val clock = DemoClock()
        ClockModule.clock = clock
        app.prefs("onboarding") { putBoolean("done", true) }
        app.prefs("app_appearance") { putString("theme", "light") }
        app.prefs("map_settings") { putString("style", "openfreemap_liberty") }
        // 記録中にして、「記録を始める」のカードを出さない
        app.prefs("service_state_prefs") { putBoolean("service_enabled", true) }
        // エミュレーターの設定への案内を、確かめ終えたことにする
        app.prefs("recording_health_prefs") {
            putLong("acknowledged_at", clock.millis())
            putStringSet("acknowledged_issues", HealthIssue.entries.map { it.name }.toSet())
        }
        app.prefs("location_accuracy_prefs") { putLong("declined_at", clock.millis()) }
        super.callApplicationOnCreate(app)
    }

    private fun Context.prefs(name: String, block: SharedPreferences.Editor.() -> Unit) =
        getSharedPreferences(name, Context.MODE_PRIVATE).edit(commit = true, action = block)
}
