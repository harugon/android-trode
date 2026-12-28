package com.harugon.trode.timeline

import kotlin.math.abs

/**
 * 滞在の中で、気圧から分かる「いた高さ」の区切り
 *
 * 位置だけで見ると、高い階の店を出て下へ降り、100m 先の別の場所で休んだところまでが、1つの滞在につながることがある
 * （屋内の測位は数十m ぶれるので、100m 以内の滞在はつなぐ決まりのため）。気圧は数秒で変わるので、降りた時刻がはっきり分かる。
 *
 * ただし、階が変わっただけでは別の場所とはみなさない（自宅の2階・職場の1階の売店・デパートの別の階で滞在が切れてしまう）。
 * ここでは高さの区切りだけを出し、横にも離れていたかは TimelineEngine が位置で確かめる。
 */
internal object StayLevels {

    /** [start]〜[end] にいた高さ（[pressure] はその高さの気圧。hPa） */
    data class Level(val start: Long, val end: Long, val pressure: Double)

    /**
     * 高さの違いとみなす気圧の差（hPa）
     *
     * 1.5hPa は約 12m（3〜4階分）。住宅の階段（1階分で約 0.35hPa）やドアの開け閉め・空調では届かない。
     */
    const val MIN_STEP_HPA = 1.5

    /** 天気による変化として、基準の気圧を追いかけさせる速さの上限（hPa/時。台風の接近でも 3〜5） */
    const val MAX_DRIFT_HPA_PER_HOUR = 5.0

    /** これより短い高さは、エレベーター・階段の途中とみなす */
    const val MIN_LEVEL_MS = 60_000L

    /** 値の間隔がこれより空いたら、その間に変わったかどうか分からないとみなす（変わらなくても5分ごとに残す） */
    const val MAX_SAMPLE_GAP_MS = 6 * 60_000L

    /**
     * 時刻の順に並んだ気圧の値（時刻 to 気圧）を、いた高さで区切る（1つの高さにいたなら1つ。値が足りなければ空）
     */
    fun split(samples: List<Pair<Long, Double>>): List<Level> {
        if (samples.size < 2) return emptyList()
        val levels = mutableListOf<Level>()
        var start = samples.first().first
        var previous = start
        var reference = samples.first().second
        for ((time, value) in samples.drop(1)) {
            // 途切れていた間に高さが変わったかは分からないので、天気の変化として扱う（区切らない）
            if (time - previous > MAX_SAMPLE_GAP_MS) reference = value
            if (abs(value - reference) >= MIN_STEP_HPA) {
                levels += Level(start, previous, reference)
                start = time
                reference = value
            } else {
                val limit = MAX_DRIFT_HPA_PER_HOUR * (time - previous) / 3_600_000.0
                reference += (value - reference).coerceIn(-limit, limit)
            }
            previous = time
        }
        levels += Level(start, previous, reference)

        // 途中の高さ（短いもの）を除き、同じ高さが並んだらまとめる（ノイズ1点での行き来を区切りにしない）
        val result = mutableListOf<Level>()
        for (level in levels.filter { it.end - it.start >= MIN_LEVEL_MS || levels.size == 1 }) {
            val last = result.lastOrNull()
            if (last != null && abs(last.pressure - level.pressure) < MIN_STEP_HPA && level.start - last.end < MIN_LEVEL_MS) {
                result[result.lastIndex] = Level(last.start, level.end, level.pressure)
            } else {
                result += level
            }
        }
        return result
    }
}
