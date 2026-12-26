package com.harugon.trode.time

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * アプリが「今」を知る唯一の入口（今の時刻・端末のタイムゾーン・端末の起動からの経過時間）
 *
 * 時刻・タイムゾーンをコードのあちこちで直接読む（System.currentTimeMillis / ZoneId.systemDefault /
 * SystemClock.elapsedRealtime）と、テストで「今」やタイムゾーンを決められず、日付が変わる・タイムゾーンが変わる・
 * 夏時間が切り替わるといった場面を再現できない。1つの処理の中で何度も読むと、途中でタイムゾーンが変わったり
 * 0時を過ぎたりしたときに、前半と後半で別の区切りを使ってしまう。
 * そのため、時刻・タイムゾーンはこのインターフェースから読む（本番は [SystemAppClock] を Hilt で渡し、
 * テストは時刻とタイムゾーンを決めた時計を渡す）。1つの処理の中では、最初に1回読んだ値を使い回す。
 */
interface AppClock {

    /** 今の時刻（epoch ミリ秒） */
    fun millis(): Long

    /** 端末の今のタイムゾーン（旅行などで変わるので、覚えておかずに必要なときに読む） */
    fun zone(): ZoneId

    /**
     * 端末の起動からの経過時間（ミリ秒。SystemClock.elapsedRealtime と同じ基準）
     *
     * 時刻の変更（手動・ネットワークによる補正）に影響されないので、記録側の間隔の計算に使う。
     * 位置・センサーの測位時刻（elapsedRealtimeNanos）と同じ基準。
     */
    fun elapsedRealtime(): Long
}

/** [zone] での今日の日付（タイムゾーンを先に読んで、同じ値で日付にしたいときは引数で渡す） */
fun AppClock.today(zone: ZoneId = zone()): LocalDate = Instant.ofEpochMilli(millis()).atZone(zone).toLocalDate()

/** 端末のシステム時計（本番の時計） */
object SystemAppClock : AppClock {
    override fun millis(): Long = System.currentTimeMillis()
    override fun zone(): ZoneId = ZoneId.systemDefault()
    override fun elapsedRealtime(): Long = android.os.SystemClock.elapsedRealtime()
}
