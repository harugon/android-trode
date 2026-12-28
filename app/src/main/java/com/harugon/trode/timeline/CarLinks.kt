package com.harugon.trode.timeline

import com.harugon.trode.data.local.CarLinkEntity

/**
 * Android Auto につながっていた時間から、「車/電車」の移動が車だったかを決める純粋なロジック
 *
 * 電車やバスの乗客がつながることはまずないので、地図・同じ区間の推定より優先し、ユーザーの手直しにだけ譲る。
 * つながっていないことは、車ではない証拠にしない（Android Auto のない車・つなぎ忘れ・状態を読めなかったときも同じに見える）。
 */
class CarLinks(links: List<CarLinkEntity>) {
    /** つながっていた時間（古い順。短い切断はつなぎ、重なりはまとめる） */
    val spans: List<LongRange> = buildList {
        for (link in links.filter { it.endTime > it.startTime }.sortedBy { it.startTime }) {
            val last = lastOrNull()
            if (last != null && link.startTime - last.last <= JOIN_GAP_MS) this[lastIndex] = last.first..maxOf(last.last, link.endTime)
            else add(link.startTime..link.endTime)
        }
    }

    private val index = SpanIndex(spans, { it.first }, { it.last })

    /** 移動 [start]〜[end] の大半でつながっていれば車（そうでなければ、分からないので null） */
    fun kindOf(start: Long, end: Long): VehicleKind? {
        if (spans.isEmpty() || end <= start) return null
        val linked = index.near(start, end).sumOf { (minOf(it.last, end) - maxOf(it.first, start)).coerceAtLeast(0) }
        return VehicleKind.ROAD_VEHICLE.takeIf { linked >= MIN_COVERAGE * (end - start) }
    }

    companion object {
        val NONE = CarLinks(emptyList())

        /** 無線の接続が一瞬切れた・アプリが再起動した間は、つながっていたとみなす */
        const val JOIN_GAP_MS = 3 * 60_000L

        /**
         * 移動のうち、つながっていた時間の割合の下限
         *
         * 無線では発進から1〜2分遅れてつながるので、短い移動でも届くようにする。車で駅まで行って電車に乗った移動が
         * 1つにつながっていても、電車のほうが長ければ車にしない。
         */
        const val MIN_COVERAGE = 0.6
    }
}
