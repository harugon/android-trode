package com.harugon.trode.ui.movie

/** 都道府県（海外は国）[region] での滞在 */
internal class MovieStay(val region: String, val start: Long, val end: Long, val abroad: Boolean = false)

/**
 * 最後に出す、訪れた都道府県と回数
 *
 * @property regions 多い順
 */
internal class MovieVisits(val regions: List<Pair<String, Int>>, val abroad: Boolean) {
    companion object {
        private const val MIN_STAY_MS = 30 * 60_000L

        /**
         * 自宅のある都道府県を出て戻るまでを1つの旅とし、同じ旅で何度寄っても1回と数える。乗り換えのような短い滞在は数えない。
         *
         * @param home 自宅のある都道府県（分からなければ、いちばん長くいた所）
         */
        fun count(stays: List<MovieStay>, home: String?): MovieVisits {
            val base = home ?: stays.groupBy { it.region }.maxByOrNull { (_, own) -> own.sumOf { it.end - it.start } }?.key
            val seen = mutableSetOf<String>()
            val counts = linkedMapOf<String, Int>()
            var abroad = false
            for (stay in stays.sortedBy { it.start }) {
                if (stay.region == base) seen.clear()
                else if (stay.end - stay.start >= MIN_STAY_MS && seen.add(stay.region)) {
                    counts.merge(stay.region, 1, Int::plus)
                    abroad = abroad || stay.abroad
                }
            }
            return MovieVisits(counts.toList().sortedByDescending { it.second }, abroad)
        }
    }
}
