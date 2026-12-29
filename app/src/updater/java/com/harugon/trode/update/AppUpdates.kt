package com.harugon.trode.update

import android.app.Application
import androidx.compose.runtime.Composable
import com.harugon.trode.BuildConfig
import com.harugon.trode.R
import com.harugon.trode.ui.screens.settings.UpdateSettingsCard
import com.harugon.updater.Updater
import com.harugon.updater.UpdaterConfig

/** アプリ内の自動アップデート（:updater を入れるビルド。Google Play に出すビルドには入れない） */
object AppUpdates {

    /** 自動アップデートが動いているか（配信サーバーの URL を渡してビルドしたときだけ true） */
    val isAvailable: Boolean get() = Updater.getOrNull() != null

    /** アプリの起動時に始める。配信サーバーの URL がなければ何もしない（デバッグ版では確認もしない） */
    fun start(app: Application) {
        if (BuildConfig.UPDATE_BASE_URL.isBlank()) return
        Updater.initialize(
            app,
            UpdaterConfig(
                baseUrl = BuildConfig.UPDATE_BASE_URL,
                appId = BuildConfig.UPDATE_APP_ID,
                isDebugBuild = BuildConfig.DEBUG,
                notificationIcon = R.drawable.ic_stat_update
            )
        ).onAppStart()
    }

    /** 設定 → アプリについて に出す、状態と設定のカード */
    @Composable
    fun SettingsContent() {
        Updater.getOrNull()?.let { UpdateSettingsCard(it) }
    }
}
