package com.harugon.trode.timeline

import java.time.LocalDate
import java.time.ZoneId

/**
 * タイムラインの1日（端末のタイムゾーンでの日付と、その範囲）
 *
 * @property start その日の0時（epoch ミリ秒）
 * @property end 翌日0時の1ms前（エンジンはこの時刻で切る）
 */
data class TimelineDay(val date: LocalDate, val start: Long, val end: Long) {

    /** 翌日の0時 */
    val nextDayStart: Long get() = end + 1

    /**
     * この日の記録が確定したか
     *
     * 日付が変わってしばらく経てば、その日のタイムラインはもう変わらない。
     * 確定した日だけを、場所の推定や Webhook の確定版の送信に使う。
     */
    fun isFinal(now: Long): Boolean = isFinal(nextDayStart, now)

    companion object {
        /**
         * 日付が変わってから確定とみなすまでの時間
         *
         * タイムラインは翌日3時間分まで読んで滞在をつなぐ（TimelineConfig.DAY_LOOKAHEAD_MS）ため、
         * それに保存の遅れの余裕を足す。
         */
        const val FINALIZE_DELAY_MS = 4 * 60 * 60 * 1000L

        /** 翌日0時が [nextDayStart] の日が、[now] の時点で確定しているか */
        fun isFinal(nextDayStart: Long, now: Long): Boolean = now >= nextDayStart + FINALIZE_DELAY_MS

        fun of(date: LocalDate, zone: ZoneId): TimelineDay {
            val start = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val nextStart = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            return TimelineDay(date, start, nextStart - 1)
        }
    }
}
