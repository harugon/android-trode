package com.harugon.trode.ask

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 「履歴に聞く」を初めて開いたときの説明（Gemini Nano を使うと、利用状況の統計が Google へ送られる）を読んだか
 *
 * 読むまでは Gemini Nano に何も渡さず、使えるかどうかも確かめない。
 */
@Singleton
class AskConsent @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("ask_settings", Context.MODE_PRIVATE)

    private val _accepted = MutableStateFlow(prefs.getBoolean(KEY_ACCEPTED, false))
    val accepted: StateFlow<Boolean> = _accepted.asStateFlow()

    fun accept() {
        prefs.edit { putBoolean(KEY_ACCEPTED, true) }
        _accepted.value = true
    }

    private companion object {
        /** Google へ送られるものか、Gemini Nano に渡すものを増やしたら、番号を上げて読み直してもらう */
        const val KEY_ACCEPTED = "gemini_notice_v1"
    }
}
