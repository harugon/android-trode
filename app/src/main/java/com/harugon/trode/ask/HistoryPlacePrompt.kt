package com.harugon.trode.ask

import com.harugon.trode.timeline.PlaceKind

/**
 * 名前と種類で見つからなかったとき、記録にある場所の名前から似た場所を選ばせる指示と、返事の読み方
 *
 * 「祖母の家」と付けた場所を「おばあちゃんち」と聞いたときのように、言葉の対応表では結び付かない名前を拾う。
 * 番号だけを返させると、小さなモデルは当たる場所がなくてもほぼ必ず何かを選ぶ。何の場所かを書かせてから選ばせると、
 * 当たる場所を選べるようになる。それでも「丸山ビル=歯科医院」のような作り話をするので、選んだ名前は、
 * 探しているものを伏せて確かめ直す（[check]）。
 */
object HistoryPlacePrompt {

    /** 一度に見せる場所の数と、名前の長さ（入力と出力を合わせて約4,000トークンの上限に、余裕をもって収める） */
    const val MAX_PLACES = 60
    private const val MAX_NAME = 30

    /** これより多く選んだら、選べていないとみなす */
    private const val MAX_PICKS = 3

    private val PICK = """
        行動記録アプリの場所の一覧に、探しているものに当たる場所があるかを調べます。名前から分かることだけで、いちばん近い場所を1つ挙げて、何の場所かを書き、探しているものと同じかを判断します。何の場所か分からない名前や、違う種類の場所なら、答えは [] です。

        ## 例
        探しているもの: 歯科
        質問: 最後に歯医者へ行ったのはいつ？
        1. いつもの店
        2. 青葉ビル
        3. もりた矯正室
        近い場所: もりた矯正室=歯並びを治す歯科。同じ
        答え: [3]

        ## 例
        探しているもの: 映画館
        質問: 去年は何回映画館に行った？
        1. 花屋みずき（買い物）
        2. いつもの店
        3. 西図書館（学び）
        近い場所: いつもの店=何の店か分からない。違う
        答え: []

        ## 例
        探しているもの: 沖縄
        質問: 沖縄に行ったのは？
        1. 青葉ビル
        2. 佐藤さんの家
        近い場所: 青葉ビル=どこのビルか分からない。違う
        答え: []

        ## 例
        探しているもの: おじの家
        質問: おじの家に行ったのはいつ？
        1. 佐藤さんの家
        2. 叔父宅
        3. 山の公園
        近い場所: 叔父宅=おじの家。同じ
        答え: [2]
    """.trimIndent()

    private const val HOME = "個人の家"

    /**
     * 何の場所かの答えと、それに当たる場所の種類（このどれでもない返事は、分からなかったとみなす）
     *
     * 「〇〇アイケア」「〇〇オーラルケア」のような医療の店は、理美容と答えることがある。
     */
    private val KINDS: Map<String, Set<PlaceKind>> = linkedMapOf(
        "飲食" to setOf(PlaceKind.FOOD), "買い物" to setOf(PlaceKind.SHOPPING), "理美容" to setOf(PlaceKind.SHOPPING, PlaceKind.MEDICAL),
        "医療" to setOf(PlaceKind.MEDICAL), "学び" to setOf(PlaceKind.LEARNING), "運動" to setOf(PlaceKind.SPORTS, PlaceKind.OUTING),
        "娯楽" to setOf(PlaceKind.OUTING, PlaceKind.SPORTS), "公園・観光" to setOf(PlaceKind.OUTING), "宿泊" to setOf(PlaceKind.LODGING),
        "交通" to setOf(PlaceKind.TRANSIT), "公共" to setOf(PlaceKind.PUBLIC), "車" to setOf(PlaceKind.SHOPPING, PlaceKind.TRANSIT), HOME to emptySet()
    )

    private val CHECK = """
        場所の名前だけを見て、何の場所かを次から1つ選びます。名前から分からなければ 不明 です。
        ${KINDS.keys.joinToString(" ")} 不明

        いつもの店 = 不明
        もりた矯正室 = 医療
        青葉ビル = 不明
        佐藤さんの家 = 個人の家
        花屋みずき = 買い物
        第1駐車場 = 車
        三丁目の角 = 不明
        叔父宅 = 個人の家
        西図書館 = 学び
        待ち合わせの所 = 不明
    """.trimIndent()

    /** 候補から、探しているものに当たる場所を選ばせる文 */
    fun pick(question: String, candidates: HistoryCandidates): String {
        val list = shown(candidates).withIndex().joinToString("\n") { (i, place) -> "${i + 1}. ${name(place.name)}" + place.kind?.let { "（${it.label}）" }.orEmpty() }
        return "$PICK\n\n## 問題\n探しているもの: ${line(candidates.target)}\n質問: ${line(question)}\n$list\n"
    }

    /** [pick] の返事から、選んだ場所（選ばなかった・読めない返事・一覧にない番号なら空） */
    fun picked(reply: String, candidates: HistoryCandidates): List<HistoryCandidate> {
        val list = ANSWER.findAll(reply).lastOrNull()?.groupValues?.get(1) ?: return emptyList()
        val numbers = NUMBER.findAll(list).map { it.value.toInt() }.distinct().toList()
        val places = shown(candidates)
        return if (numbers.size > MAX_PICKS || numbers.any { it !in 1..places.size }) emptyList() else numbers.sorted().map { places[it - 1] }
    }

    /** 探しているものを伏せて、名前だけから何の場所かを答えさせる文 */
    fun check(place: String): String = "$CHECK\n${name(place)} ="

    /**
     * [check] の返事から、候補に出してよい名前か（一覧の種類を1つはっきり答え、探しているものと食い違わないときだけ）
     *
     * 店や施設を探しているときは個人の家を、探している種類が分かるときはほかの種類の場所を外す。
     */
    fun fits(reply: String, candidates: HistoryCandidates): Boolean {
        // 「名前 = 種類」と名前から書き直したり、「娯楽（映画館）」のように言い足したりすることがある
        val kind = reply.trim().lineSequence().first().substringAfterLast("=").substringBefore("（").substringBefore("(").trim(' ', '　', '。')
        val kinds = KINDS[kind] ?: return false
        return !(candidates.facility && kind == HOME) && (candidates.kind == null || candidates.kind in kinds)
    }

    private fun shown(candidates: HistoryCandidates) = candidates.places.take(MAX_PLACES)

    private fun line(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    private fun name(text: String): String = line(text).take(MAX_NAME)

    private val ANSWER = Regex("答え[:：]\\s*\\[([\\d\\s,、]*)]")
    private val NUMBER = Regex("\\d{1,4}")
}
