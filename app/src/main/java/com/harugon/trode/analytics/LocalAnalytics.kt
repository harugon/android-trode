package com.harugon.trode.analytics

import androidx.compose.runtime.staticCompositionLocalOf

/** 画面から利用状況を渡す口（MainActivity が入れる。同意していなければ、渡しても何もしない） */
val LocalAnalytics = staticCompositionLocalOf<(AnalyticsEvent) -> Unit> { {} }
