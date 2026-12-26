package com.harugon.trode.time

import androidx.compose.runtime.staticCompositionLocalOf
import java.time.ZoneId

/**
 * 画面（Compose）で今の時刻・タイムゾーンを読む時計
 *
 * MainActivity が Hilt で受け取った時計を渡す。画面のプレビュー・テストでは、渡さなければ端末のシステム時計になり、
 * 時刻を決めたいテストは CompositionLocalProvider で決めた時計を渡す。
 */
val LocalAppClock = staticCompositionLocalOf<AppClock> { SystemAppClock }

/** 書式に [zone] を決める（SimpleDateFormat は決めないと端末のタイムゾーンを暗黙に使う） */
fun <T : java.text.DateFormat> T.inZone(zone: ZoneId): T = apply { timeZone = java.util.TimeZone.getTimeZone(zone) }

/** 書式に [zone] を決める（android.icu の書式。決めないと端末のタイムゾーンを暗黙に使う） */
fun <T : android.icu.text.DateFormat> T.inZone(zone: ZoneId): T = apply { timeZone = android.icu.util.TimeZone.getTimeZone(zone.id) }
