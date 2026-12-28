package com.harugon.trode.timeline

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 滞在・移動の判定で、つないだ・分けた・除いたことの1件（[text] に位置は入れない。距離・気圧・歩数だけ） */
data class StayDecision(val start: Long, val end: Long, val text: String)

/**
 * 滞在をつないだ・分けた理由の控え（不具合の報告に入れる）
 *
 * 判定の元になる記録（位置・歩数・気圧・手段の手がかり）は端末の DB に残っていて、同じ記録からは同じ判定になるので、
 * 理由は貯めずに、報告を作るときに判定し直して書き出す。ふだんの判定では作らない。
 */
class StayDecisions {
    private val items = mutableListOf<StayDecision>()

    internal fun add(start: Long, end: Long, text: String) {
        items += StayDecision(start, end, text)
    }

    /** [range] に重なるもの（時刻の順） */
    fun within(range: LongRange): List<StayDecision> =
        items.filter { it.start <= range.last && it.end >= range.first }.sortedWith(compareBy({ it.start }, { it.end }))

    companion object {
        private val clockTime = DateTimeFormatter.ofPattern("HH:mm:ss")

        /** 1行ずつの文章（時刻は [zone]） */
        fun describe(decisions: List<StayDecision>, zone: ZoneId): List<String> {
            fun time(ms: Long) = clockTime.format(Instant.ofEpochMilli(ms).atZone(zone))
            return decisions.map { "${time(it.start)}〜${time(it.end)} ${it.text}" }
        }

        internal fun meters(value: Double) = "${value.toInt()}m"
        internal fun hpa(value: Double) = String.format(Locale.ROOT, "%.1fhPa", value)
        internal fun steps(value: Double?) = value?.let { "${it.toInt()}歩" } ?: "歩数なし"
    }
}
