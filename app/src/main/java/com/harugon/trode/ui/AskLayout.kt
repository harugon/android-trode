package com.harugon.trode.ui

import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistorySubject
import com.harugon.trode.data.local.PlaceEntity

/**
 * 答えの地図に出す場所
 *
 * @property order 順位（1から。よく行く場所を聞かれたときだけ。一覧の番号と同じ）
 */
data class AskPin(val place: PlaceEntity, val order: Int? = null)

/**
 * 答えの見せ方（聞かれたことに合わせて、数字・写真・地図・一覧のどれを出すかを決める。android.* に依存しない）
 *
 * @property numberOnly 答えが数字だけの質問か（数字を大きく出し、写真も地図も添えない）
 * @property pins 地図に出す場所（空なら地図を出さない）
 * @property photoHits 写真を添える記録
 * @property answered 「最後はいつ」「最初はいつ」の答えになった記録（その日を開くボタンに使う。ほかの質問では null）
 * @property listOpen 記録の一覧を初めから開いておくか（閉じていても、押せば数えた記録を確かめられる）
 */
data class AskLayout(val numberOnly: Boolean, val pins: List<AskPin>, val photoHits: List<HistoryHit>, val answered: HistoryHit?, val listOpen: Boolean) {
    companion object {
        /** 地図に出す場所の上限（多すぎると印が重なって読めない） */
        private const val MAX_PINS = 50

        /** 地図に番号を付ける順位の上限 */
        private const val MAX_RANKS = 10

        /** 写真を探す記録の上限 */
        private const val MAX_PHOTO_HITS = 50

        fun of(answer: HistoryAnswer): AskLayout {
            val ask = answer.query.ask
            val hits = answer.hits
            val visits = answer.query.subject == HistorySubject.VISIT
            val answered = when (ask) {
                HistoryAsk.LATEST -> hits.maxByOrNull { it.start }
                HistoryAsk.FIRST -> hits.minByOrNull { it.start }
                else -> null
            }
            val shown: List<HistoryHit> = when {
                !visits -> emptyList()
                answered != null -> listOf(answered)
                ask == HistoryAsk.COUNT || ask == HistoryAsk.LIST -> hits
                else -> emptyList()
            }
            val ranked = visits && (ask == HistoryAsk.TOP_COUNT || ask == HistoryAsk.TOP_DURATION)
            return AskLayout(
                numberOnly = ask == HistoryAsk.DURATION || ask == HistoryAsk.DISTANCE,
                pins = if (ranked) answer.ranks.take(MAX_RANKS).mapIndexedNotNull { i, rank -> rank.place?.let { AskPin(it, i + 1) } }
                else shown.mapNotNull { it.place }.groupingBy { it }.eachCount().entries
                    .sortedByDescending { it.value }.take(MAX_PINS).map { AskPin(it.key) },
                photoHits = shown.take(MAX_PHOTO_HITS),
                answered = answered,
                listOpen = ask == HistoryAsk.LIST || answer.ranks.isNotEmpty()
            )
        }
    }
}
