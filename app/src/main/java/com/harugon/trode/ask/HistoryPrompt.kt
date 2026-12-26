package com.harugon.trode.ask

import com.harugon.trode.ask.HistoryWord.Companion.containsWord
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.PlaceKind
import java.time.LocalDate

/**
 * 端末内の言語モデルへの指示と、返ってきた JSON の読み方
 *
 * モデルの役目は、質問を条件に直すことだけ。回数・日付・距離は、その条件で記録から計算する
 * （モデルに答えさせると、もっともらしい間違いの数字が出る）。日付も計算させず、質問の言葉を抜き出させる。
 *
 * 出力の形を縛る機能（structured output）は試験提供で製品に使えないため、文で頼み、読めなければ
 * 決まった言い方だけを読む方式（HistoryQuestionRules）に戻す。
 */
object HistoryPrompt {

    private val INSTRUCTIONS = """
        あなたは、行動記録アプリの質問を検索条件のJSONに直します。質問には答えず、JSONを1つだけ返します。質問にないことは書かず、文字列は""、選択肢はnoneにします。

        subject: 必ず visit, trip, note のどれか。visit=場所に行った・いた・何をしていた / trip=歩いた・走った・乗り物に乗った / note=「メモに〜と書いた」のようなメモの中身
        answer: latest=いつ・最後はいつ・何日前 / first=初めて・最初 / count=何回・頻度・行ったことがあるか / duration=何時間・過ごした時間 / distance=何キロ・どれくらい歩いた / top_places=いちばんよく行く場所 / top_days=いちばん多い日 / list=どこ・何をしていた・一覧
        place: 質問に出た店・施設・地名を、質問の言葉のまま(自宅・職場・乗り物・期間は書かない)。noteのときは探す言葉
        kind: food=飲食 shopping=買い物 medical=医療 learning=学校・図書館 sports=運動 outing=公園・観光 lodging=宿泊 transit=駅・空港 public=役所・銀行
        base: home=自宅・家 work=職場・会社・仕事
        period: 期間の言葉をそのまま(今日, 先週, 去年の夏, 8月 など)

        質問: 先月スタバに何回行った？
        {"subject":"visit","answer":"count","place":"スタバ","kind":"food","base":"none","period":"先月"}
        質問: 先週末は何キロ歩いた？
        {"subject":"trip","answer":"distance","place":"","kind":"none","base":"none","period":"先週末"}
        質問: 夜に家にいた時間は？
        {"subject":"visit","answer":"duration","place":"","kind":"none","base":"home","period":""}
        質問: 靴を買ったのっていつ？
        {"subject":"visit","answer":"latest","place":"靴","kind":"shopping","base":"none","period":""}
        質問: 6月2日はどこにいた？
        {"subject":"visit","answer":"list","place":"","kind":"none","base":"none","period":"6月2日"}
        質問: いちばん通ってる居酒屋は？
        {"subject":"visit","answer":"top_places","place":"居酒屋","kind":"food","base":"none","period":""}
        質問: メモに「引っ越し」と書いたのは？
        {"subject":"note","answer":"latest","place":"引っ越し","kind":"none","base":"none","period":""}
    """.trimIndent()

    /** モデルに渡す文（指示と例のあとに、質問を1行にして置く） */
    fun of(question: String): String = "$INSTRUCTIONS\n\n質問: ${question.replace(Regex("\\s+"), " ").trim()}\n"

    private val kinds = PlaceKind.entries.associateBy { it.name.lowercase() }

    private val answers = linkedMapOf(
        "latest" to HistoryAsk.LATEST, "first" to HistoryAsk.FIRST, "count" to HistoryAsk.COUNT, "duration" to HistoryAsk.DURATION,
        "distance" to HistoryAsk.DISTANCE, "top_places" to HistoryAsk.TOP_COUNT, "top_days" to HistoryAsk.TOP_DAY, "list" to HistoryAsk.LIST
    )

    private val subjects = linkedMapOf("visit" to HistorySubject.VISIT, "trip" to HistorySubject.TRIP, "note" to HistorySubject.NOTE)

    /**
     * モデルの返事を条件に直す（項目を読み取れなければ null）
     *
     * モデルに頼るのは、何を調べるかと、どの場所・種類のことか。質問にない言葉（モデルの思い込み）は条件に入れない。
     * 期間・曜日・時間帯・手段・タグ・「何回」のような聞き方は、質問の言葉から確実に決まるので、決まった言い方の
     * 読み取り（HistoryQuestionRules）を使い、モデルが場所を見つけられなかったときも、それで補う。
     */
    fun toQuestion(reply: String, question: String, vocabulary: HistoryVocabulary, today: LocalDate): HistoryQuestion? {
        // 引用符が1つ余っただけの JSON も読めるよう、項目を1つずつ拾う
        val fields = FIELD.findAll(reply).associate { it.groupValues[1] to HistoryWord.normalize(it.groupValues[2]).trim() }
        val asked = HistoryWord.normalize(question)
        fun text(key: String): String = fields[key].orEmpty()
        /** 質問に実際にある言葉だけを返す */
        fun quoted(key: String): String? = text(key).trim('#', '「', '」', '"', ' ').takeIf { it.isNotEmpty() && asked.containsWord(it) }

        val read = HistoryQuestionRules.read(question, vocabulary, today)
        val rules = read.query
        // 小さなモデルは、subject に答え方（top_places など）を書くことがある
        val answer = answers[text("subject")] ?: answers[text("answer")]
        if (answer == null && subjects[text("subject")] == null) return null
        // 「新宿まで電車で行った」は、新宿への移動として調べる（訪問には手段がない）
        // メモを調べるのは、メモのことを聞かれたときだけ（モデルは、ほかの質問にも note と書くことがある）
        val guessed = if (rules.subject != HistorySubject.VISIT) rules.subject
        else subjects[text("subject")]?.takeIf { it != HistorySubject.NOTE } ?: HistorySubject.VISIT

        val unread = read.unread.toMutableList()
        quoted("period")?.takeIf { it !in unread && "#$it" !in asked && isUnreadPeriod(it, rules) }?.let { unread += it }

        val category = when (text("base")) {
            "home" -> PlaceEntity.CATEGORY_HOME
            "work" -> PlaceEntity.CATEGORY_WORK
            else -> null
        }?.takeIf { it == rules.category }
        // 自宅・職場は種別で探すので、「会社」「家」を名前としては探さない。乗り物の名前も場所ではない
        val place = quoted("place")?.takeUnless { (category != null && it in BASE_WORDS) || it == rules.ride || unread.any { word -> it in word } }
            ?.takeUnless { isRide(it, vocabulary, today) }
        // 対応表と記録から分かる場所
        val known = HistoryQuery(words = rules.words.filter { it.isNoun || vocabulary.knows(it.label) }, kind = rules.kind)
        val found = when {
            // モデルが場所を挙げなかった。または「髪を切った」の「髪」のように、対応表の言い方の一部だけを挙げた
            place == null || HistoryWords.nouns.any { noun -> noun.pattern.findAll(asked).any { place in it.value && place != it.value } } ->
                // モデルが質問にない言い方に直していたら（おばあちゃんち → おばあちゃん家）、残った言葉をそのまま探す
                if (place == null && text("place").isNotEmpty() && known.words.isEmpty()) rules else known
            else -> placeOf(place, vocabulary, today).let { read ->
                if (vocabulary.nameIn(place) == place) return@let read.copy(kind = null)
                // 「京都で行ったお寺」の寺のように、モデルが挙げなかった言葉も、対応表か記録にあれば条件に足す
                val more = known.words.filter { word -> read.words.none { it.label == word.label } && (word.isNoun || word.label !in place && place !in word.label) }
                read.copy(kind = read.kind ?: rules.kind, words = read.words + more)
            }
        }
        // モデルも挙げず、記録にもない地名・店名らしい言葉は、黙って捨てずに伝える。ほかに手がかりがなければ、その言葉で探す
        val left = rules.words.filter { it !in found.words && !it.isNoun && NAME_LIKE.matches(it.label) && it.label !in place.orEmpty() }
        val onlyLeft = found.words.isEmpty() && found.kind == null && category == null && rules.subject == HistorySubject.VISIT
        if (onlyLeft) unread -= left.map { it.label }.toSet() else unread += left.map { it.label }.filter { it !in unread }
        // 移動とみなすのは、行き先が決まっていないときだけ（「釣りに行った」は訪問）
        val subject = if (guessed == HistorySubject.TRIP && rules.subject != HistorySubject.TRIP && (found.words.isNotEmpty() || found.kind != null)) HistorySubject.VISIT else guessed
        var query = rules.copy(
            subject = subject, category = category,
            // 名前の条件があれば、モデルが推した種類では絞らない（種類の思い違いで記録を落とさない）。移動の行き先の種類も推さない
            kind = found.kind ?: kinds[text("kind")]?.takeIf {
                found.words.isEmpty() && subject == HistorySubject.VISIT && category == null && it !in VAGUE_KINDS
            },
            words = if (onlyLeft) left else found.words,
            // タグは「#」が付いているときだけ（「旅行で泊まった」の旅行を、タグと読まない）
            tags = if ("#" in asked) rules.tags else emptyList()
        )
        if (subject == HistorySubject.NOTE) {
            query = query.copy(noteText = rules.noteText ?: place, words = emptyList())
        } else if (query.words.isEmpty() && query.kind == null && query.category == null) {
            query = query.copy(category = rules.category)
        }
        return HistoryQuestion(query.copy(ask = askOf(answer, read.explicitAsk, query, HABIT.containsMatchIn(asked))).withOrder().normalized(), unread, byModel = true)
    }

    /** 答え方（質問の言葉から決まるものを先に使う。「いつもどこで食べてる？」のような習慣の質問だけは、よく行く場所を答える） */
    private fun askOf(answer: HistoryAsk?, explicit: HistoryAsk?, query: HistoryQuery, habit: Boolean): HistoryAsk {
        return when {
            explicit == HistoryAsk.LIST && habit && answer == HistoryAsk.TOP_COUNT -> HistoryAsk.TOP_COUNT
            explicit != null -> explicit
            answer == null -> query.defaultAsk()
            // 「いちばん」と聞かれていないのに、いちばん多い日を答えない
            answer == HistoryAsk.TOP_DAY -> HistoryAsk.LIST
            // 「初めて」「最初」と聞かれていないのに、いちばん古い日を答えない
            answer == HistoryAsk.FIRST -> HistoryAsk.LATEST
            // 「昨日は何してた？」のように場所を決めない質問に、最後の1件だけを答えない
            answer == HistoryAsk.LATEST && !query.hasTarget -> HistoryAsk.LIST
            // 「最後」「いつ」と聞かれていない移動の質問は、距離を答える
            answer == HistoryAsk.LATEST && query.subject == HistorySubject.TRIP -> query.defaultAsk()
            else -> answer
        }
    }

    /** モデルが期間とみなしたのに、日付に直せなかった言葉か（「最後」「何年前」のような聞き方は除く） */
    private fun isUnreadPeriod(phrase: String, rules: HistoryQuery): Boolean =
        phrase.length >= 2 && rules.period.isAll && HistoryPeriods.weekdays(phrase).isEmpty() && HistoryPeriods.bands(phrase).isEmpty() &&
            !Regex("何|いつ|最近|最後|前回|この前|直近").containsMatchIn(phrase)

    /**
     * モデルが抜き出した場所の言葉から、名前と種類の条件を作る
     *
     * 記録にある名前はそのまま、「渋谷のカフェ」のように組み合わせた言い方は、決まった言い方として分けて読む。
     */
    private fun placeOf(place: String, vocabulary: HistoryVocabulary, today: LocalDate): HistoryQuery {
        if (vocabulary.nameIn(place) == place) return HistoryQuery(words = listOf(HistoryWord(place)))
        HistoryWords.nouns.firstOrNull { it.pattern.matches(place) }?.let { return HistoryQuery(words = listOfNotNull(it.word), kind = it.kind) }
        if (vocabulary.knows(place)) return HistoryQuery(words = listOf(HistoryWord(place)))
        val read = HistoryQuestionRules.read(place, vocabulary, today).query
        return if (read.words.isEmpty() && read.kind == null) HistoryQuery(words = listOf(HistoryWord(place))) else HistoryQuery(words = read.words, kind = read.kind)
    }

    /** 乗り物・歩きの言葉だけか（モデルは「電車」を場所に書くことがある） */
    private fun isRide(place: String, vocabulary: HistoryVocabulary, today: LocalDate): Boolean =
        !vocabulary.knows(place) && HistoryQuestionRules.read(place, vocabulary, today).query.let { it.subject == HistorySubject.TRIP && it.words.isEmpty() }

    private val HABIT = Regex("いつも|ふだん|普段|よく|多い|て(?:い)?る")

    private val FIELD = Regex("\"([a-z]+)\"\\s*:\\s*\"([^\"]*)\"")

    private val NAME_LIKE = Regex("[一-鿿々ァ-ヺー]{2,8}")

    /** 場所の言葉がない質問に、モデルが根拠なく付けやすい種類（「どこで過ごした？」に観光、「長くいる」に宿泊など） */
    private val VAGUE_KINDS = setOf(PlaceKind.OUTING, PlaceKind.TRANSIT, PlaceKind.LODGING, PlaceKind.PUBLIC)

    private val BASE_WORDS = setOf("会社", "職場", "オフィス", "勤務先", "仕事", "家", "自宅", "うち")
}
