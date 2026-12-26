package com.harugon.trode.ask

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 質問を条件に直す（端末内の言語モデルで読み、使えなければ決まった言い方だけを読む）
 *
 * 名前と種類に合う場所が記録に1つもなければ、2段階目として、記録にある場所の名前から似た場所を選ばせる（[suggest]）。
 */
class HistoryQuestionReader @Inject constructor(
    private val records: HistoryRecordsRepository,
    private val model: QuestionModel
) {
    /** @param previous 前の質問の条件（「じゃあ去年は？」のような続きの質問に使う） */
    suspend fun read(question: String, previous: HistoryQuery?): HistoryQuestion {
        val vocabulary = records.vocabulary()
        val today = records.today()
        val rules = withContext(Dispatchers.Default) { HistoryQuestionRules.read(question, vocabulary, today) }
        val reply = model.generate(HistoryPrompt.of(question))
        return withContext(Dispatchers.Default) {
            val read = reply?.let { HistoryPrompt.toQuestion(it, question, vocabulary, today) }
            when {
                // 何についての質問かがどちらの読み方でも分からなければ、前の質問の続きとして読む
                previous != null && !rules.query.hasTarget && read?.query?.hasTarget != true ->
                    HistoryQuestionRules.read(question, vocabulary, today, previous).copy(byModel = read != null)
                else -> read ?: rules
            }
        }
    }

    /**
     * 合う場所が記録に1つもないとき、モデルが名前から選んだ似た場所（なければ空）
     *
     * 小さなモデルは、当たる場所がなくても何かを選びがちなので、答えには使わず、候補として見せるだけにする。
     * 選んだ場所は、探しているものを伏せてもう一度見せ、何の場所か分からない名前や、違う種類の場所なら捨てる。
     *
     * @param onStart モデルに選ばせ始めた（待つ間の表示に使う）
     */
    suspend fun suggest(question: String, query: HistoryQuery, onStart: () -> Unit = {}): List<HistorySuggestion> {
        if (model.status.value != QuestionModelStatus.Ready) return emptyList()
        val candidates = records.candidates(query) ?: return emptyList()
        onStart()
        val reply = model.generate(HistoryPlacePrompt.pick(question, candidates)) ?: return emptyList()
        return HistoryPlacePrompt.picked(reply, candidates).filter { place ->
            place.kind != null || model.generate(HistoryPlacePrompt.check(place.name))?.let { HistoryPlacePrompt.fits(it, candidates) } == true
        }.map(candidates::suggestion)
    }
}
