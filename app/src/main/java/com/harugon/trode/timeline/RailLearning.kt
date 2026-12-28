package com.harugon.trode.timeline

import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.RailDecisionEntity.Answer

/**
 * ユーザーが「正しい」「正しくない」とした路線から、次の路線の選び方を学ぶ純粋なロジック
 *
 * 決定（rail_decisions）だけを根拠にし、学んだ結果はどこにも保存しない。毎回決定から求めるので、付け直し・取り消し・記録の削除は
 * そのまますぐ反映する（自動で選んだ路線は根拠にしないので、自分の間違いを強めない）。
 *
 * - 同じ区間（[RailRides.key]）: いちばん新しい答えを使う（[latest]）
 * - 重なる区間: 品川〜横浜で京急と答えたら、品川〜川崎でも京急を選びやすくする（[prior]）。決め手ではなく重みなので、
 *   並んで走る別の路線に乗った日は、停まった駅や経路がはっきり違えばそちらを選ぶ
 *
 * @param decisions すべての決定（順不同）
 */
class RailLearning(private val network: RailNetwork, decisions: List<RailDecisionEntity>) {

    /** 学んだ路線と区間（路線の長さに数える駅間） */
    private class Section(val line: Int, val edges: Set<Int>, val weight: Double)

    private val decisions: List<RailDecisionEntity> = decisions.sortedWith(compareBy({ it.createdAt }, { it.decisionId }))

    /** ほかの移動にも当てはめる答え（「この移動だけを外す」は使わない） */
    private val shared = this.decisions.filter { it.answer != Answer.NOT_THIS_RIDE }

    private val answers: Map<String, Answer> = shared.associate { it.line to it.answer }

    /** 「この路線ではない」とした区間（「正しい」と答え直すまで残す。「鉄道ではない」と答えても、黙って塗ってよいことにはならない） */
    private val wrongLines = HashSet<String>().apply {
        for (d in shared) if (d.answer == Answer.WRONG_LINE) add(d.line) else if (d.answer == Answer.CORRECT) remove(d.line)
    }

    private val sections: List<Section> = answers.flatMap { (key, answer) ->
        val weight = when {
            answer == Answer.CORRECT -> WEIGHT
            key in wrongLines -> -WEIGHT
            else -> return@flatMap emptyList()
        }
        key.split('\n').mapNotNull { section(it, weight) }
    }

    /** その区間についての、いちばん新しい答え（まだなければ null） */
    fun latest(key: String): Answer? = answers[key]

    /** その区間のその路線は「正しくない」とされているか */
    fun isWrongLine(key: String): Boolean = key in wrongLines

    /** 「正しい」とした決定の ID（取り消しに使う） */
    fun correctIds(key: String): List<Long> = ids(key, Answer.CORRECT)

    /** 「鉄道ではない」とした決定の ID */
    fun notRailIds(key: String): List<Long> = ids(key, Answer.NOT_RAIL)

    private fun ids(key: String, answer: Answer) = shared.filter { it.answer == answer && it.line == key }.map { it.decisionId }

    /** 移動 [start]〜[end] に付けた答え（古い順） */
    internal fun own(start: Long, end: Long): List<RailDecisionEntity> =
        decisions.filter { TripRoutes.overlapsMostly(it.startTime, it.endTime, start, end) }

    /** 学んだ区間と重なる割合に応じた、道のりの選びやすさ（対数。[RailOption.score] に足す） */
    fun prior(option: RailOption): Double {
        if (sections.isEmpty()) return 0.0
        val total = option.legs.sumOf { leg -> leg.edges.sumOf(network::lengthOfEdge) }
        if (total == 0) return 0.0
        return option.legs.sumOf { leg ->
            val known = sections.filter { it.line == leg.line }
            // 端の駅だけが違う区間に何度も答えていても、1つの駅間に重ねて数えない
            leg.edges.sumOf { edge ->
                val counted = network.counted(leg.line, edge)
                val weight = known.sumOf { section -> if (counted.any { it in section.edges }) section.weight else 0.0 }
                network.lengthOfEdge(edge) * weight.coerceIn(-WEIGHT, WEIGHT) / total
            }
        }
    }

    /** 決定に残した名前（会社・路線・駅・駅）から、路線と駅間を求める（線路のデータが新しくなって見つからなければ null） */
    private fun section(text: String, weight: Double): Section? {
        val (operator, name, from, to) = text.split('\t').takeIf { it.size == 4 } ?: return null
        val line = network.lines.firstOrNull { it.operator == operator && it.name == name }?.id ?: return null
        val nodes = network.edgesOf(line).flatMap { listOf(network.startOf(it), network.endOf(it)) }
        val a = nodes.firstOrNull { network.stationName(it) == from } ?: return null
        val b = nodes.firstOrNull { network.stationName(it) == to } ?: return null
        val route = network.route(a, b, Double.MAX_VALUE, line) ?: return null
        return Section(line, route.edges.filter { it >= 0 }.flatMapTo(HashSet()) { network.counted(line, it).asIterable() }, weight)
    }

    companion object {
        /**
         * 1つの答えの重みで、同じ駅間にいくつ答えても超えない上限（対数）
         *
         * 並んで走る路線の一方を「正しくない」、もう一方を「正しい」としたとき、合わせて 8 の差になる。
         * [RailMatcher.SURE_MARGIN] の4倍なので次から迷わず選び、はっきり違う経路（差が 10 以上）なら打ち消せる。
         */
        const val WEIGHT = 4.0
    }
}
