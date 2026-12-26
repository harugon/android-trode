package com.harugon.trode.ask

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.ask.HistoryWord.Companion.containsWord
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import java.time.LocalDate

/**
 * 質問から作った条件
 *
 * @property unread 読み取れず、条件に入れなかった言葉（黙って捨てずに画面で伝える）
 * @property byModel 端末内の言語モデルが読んだか（false は決まった言い方だけを読む方式）
 * @property explicitAsk 質問の言葉（「何回」「初めて」など）から決まった答え方（なければ null）
 */
data class HistoryQuestion(
    val query: HistoryQuery,
    val unread: List<String> = emptyList(),
    val byModel: Boolean = false,
    val explicitAsk: HistoryAsk? = null
)

/**
 * 記録にある言葉（質問の中のどこまでが場所の名前・タグなのかを決めるのに使う）
 *
 * @param noteTags 訪問・移動・日のメモに付けたタグ
 * @param placeTags 場所のメモに付けたタグ
 */
class HistoryVocabulary(
    private val places: List<PlaceEntity> = emptyList(),
    private val noteTags: Set<String> = emptySet(),
    private val placeTags: Set<String> = emptySet()
) {
    val tags: Set<String> = noteTags + placeTags

    /** 場所の名前（長い順。1文字の名前は、ほかの言葉の一部に当たりやすいので使わない） */
    private val names: List<String> = places.flatMap { listOfNotNull(it.name, it.poiName) }
        .map { it.trim() }.filter { it.length >= 2 }.distinct().sortedByDescending { it.length }

    /** [text] に丸ごと含まれる場所の名前（いちばん長いもの）。「京都」が「東京都」に当たるような、語の途中の一致は除く */
    fun nameIn(text: String): String? = names.firstOrNull { name ->
        val at = text.indexOf(HistoryWord.normalize(name), ignoreCase = true)
        at >= 0 && isWord(text, at, at + HistoryWord.normalize(name).length)
    }

    /** 場所の名前か住所に含まれる言葉か */
    fun knows(word: String): Boolean = word.length >= 2 &&
        places.any { p -> listOfNotNull(p.name, p.poiName, p.address, p.addressShort).any { it.containsWord(word) } }

    fun tag(word: String): String? = tags.firstOrNull { it.equals(word, ignoreCase = true) }

    /** 場所のメモだけに付いたタグか（その場所の訪問を調べる。日や訪問のメモのタグなら、メモを調べる） */
    fun isPlaceTag(tag: String): Boolean = tag in placeTags && tag !in noteTags

    companion object {
        /** [from]〜[to] が語の切れ目で始まり、終わるか（同じ種類の文字が続いていたら語の途中とみなす） */
        fun isWord(text: String, from: Int, to: Int): Boolean =
            !joined(text.getOrNull(from - 1), text[from]) && !joined(text[to - 1], text.getOrNull(to))

        private fun joined(a: Char?, b: Char?): Boolean {
            val type = a?.let(::type) ?: return false
            return type != 0 && b != null && type == type(b)
        }

        private fun type(c: Char): Int = when {
            c in '一'..'鿿' || c == '々' -> 1
            c in 'ァ'..'ヺ' || c == 'ー' -> 2
            c.isLetter() && c.code < 0x250 -> 3
            else -> 0
        }
    }
}

/**
 * 決まった言い方だけを読む方式（言語モデルを入れていない・読めなかったときに使う）
 *
 * 期間・手段・施設の言い方を順に見つけて切り取り、残った言葉を場所の名前として探す。
 * 読めた範囲はすべて条件の札として画面に出るので、読み違いはその場で直せる。
 */
object HistoryQuestionRules {

    private const val CUT = '\u0000'

    private class Text(var value: String) {
        operator fun contains(pattern: Regex) = pattern.containsMatchIn(value)

        fun cut(range: IntRange) {
            value = value.replaceRange(range, CUT.toString())
        }

        fun take(pattern: Regex): MatchResult? = pattern.find(value)?.also { cut(it.range) }
    }

    /** @param previous 前の質問の条件（「じゃあ去年は？」のように、期間だけを言い換えた質問に使う） */
    fun read(question: String, vocabulary: HistoryVocabulary, today: LocalDate, previous: HistoryQuery? = null): HistoryQuestion {
        val text = Text(HistoryWord.normalize(question).trim().replace(Regex("[?!。、,\\s]+"), CUT.toString()))
        var query = HistoryQuery()

        // メモの中身
        val quoted = (text.take(Regex("[「『\"]([^」』\"]+)[」』\"]")) ?: text.take(Regex("(?:メモ[にで])?([^$CUT]{2,20}?)(?:って|と)(?=書い|メモし)")))
            ?.groupValues?.get(1)?.replace(Regex("^メモ[にで]"), "")
        if (text.take(Regex("メモ|書い(?:た|て)")) != null) {
            text.take(Regex("メモ"))
            query = query.copy(subject = HistorySubject.NOTE, noteText = quoted)
        } else if (quoted != null) {
            query = query.copy(words = listOf(HistoryWords.wordOf(quoted)))
        }

        // タグ
        vocabulary.tags.sortedByDescending { it.length }.firstOrNull { tag -> text.value.contains("#$tag", ignoreCase = true) }?.let { tag ->
            text.take(Regex("#" + Regex.escape(tag), RegexOption.IGNORE_CASE))
            query = query.withTag(tag, vocabulary)
        }

        // 場所の名前が丸ごと入っていれば、それだけで場所が決まる（ほかの言葉から推した種類は使わない）。
        // ほかの読み取りより先に取り分ける（「駅前歯科」の「駅」を種類と読まない）
        val name = vocabulary.nameIn(text.value)
        if (name != null) {
            text.take(Regex(Regex.escape(HistoryWord.normalize(name)), RegexOption.IGNORE_CASE))
            query = query.copy(words = query.words + HistoryWord(name))
        }

        // いつ
        val unread = mutableListOf<String>()
        HistoryPeriods.find(text.value.replace(CUT, ' '), today)?.let { found ->
            text.cut(found.range)
            query = query.copy(period = found.period)
            // 「先月と今月」のように続いた2つの期間は、つなげて調べる。離れていれば、片方しか調べられないことを伝える
            val second = HistoryPeriods.find(text.value.replace(CUT, ' '), today) ?: return@let
            text.cut(second.range)
            val joined = found.period.joined(second.period)
            if (joined != null) query = query.copy(period = joined) else unread += second.period.label
        }
        query = query.copy(weekdays = HistoryPeriods.weekdays(text.value), bands = HistoryPeriods.bands(text.value.replace(CUT, ' ')))
        text.take(Regex("土日|週末|休日|平日"))
        if (query.bands.isNotEmpty()) text.take(Regex("深夜|真夜中|夜中|夜遅く|早朝|午前中?|夕方|(?:お昼|昼|朝|夜|晩)(?=[にのはも]|どこ|何|$CUT|$)"))
        while (text.take(Regex("(?:毎週)?[月火水木金土日]曜日?と?")) != null) Unit

        // 何を答えるか（手段の読み取りで動詞を切り取る前に見る）
        val ask = askIn(text.value)
        text.take(LATEST_WORDS)

        text.take(Regex("[^$CUT]{1,12}?以外"))?.let { unread += it.value }
        // 「会社の近く」のような範囲は調べられない（会社にいた記録と取り違えないよう、外して伝える）
        text.take(Regex("(?:子ども|子供|こども|家族|友達|友人|両親|親)(?:たち)?と(?=[^も])"))?.let { unread += it.value }
        text.take(Regex("(?:子ども|子供|こども)(?:たち)?の"))
        text.take(Regex("(?:仕事|会社|学校)(?:の)?帰り"))?.let { unread += it.value }
        // 「去年より歩いてる？」のように、2つの期間を比べることはできない
        text.take(Regex("$CUT(?:より|(?:に|と)比べ(?:て|ると)?)"))?.let { unread += query.period.label + it.value.trim(CUT) }
        text.take(Regex("[^${CUT}にへでをは]{1,8}?の?(?:近く|近所|まわり|周り|周辺|そば(?=[にでの])|外(?=[にでの]))"))?.let { unread += it.value }

        // 場所
        when {
            // 通勤・通学は、職場・学校への移動として調べる
            text.take(Regex("通勤")) != null -> query = query.copy(subject = HistorySubject.TRIP, category = PlaceEntity.CATEGORY_WORK)
            text.take(Regex("(?<!式)会社|職場|オフィス|勤務先|出社|出勤|仕事|働い(?:た|て)|働く")) != null ->
                query = query.copy(category = PlaceEntity.CATEGORY_WORK)
            text.take(Regex("自宅|(?<![実の])家(?=[にでへのを]|$CUT|$)|うち(?=[にでへ])|帰宅|(?:^|$CUT)に?帰って(?:き|来)た")) != null ->
                query = query.copy(category = PlaceEntity.CATEGORY_HOME)
        }

        query = readRide(text, query)
        HistoryWords.nouns.forEach { noun ->
            while (true) {
                val match = noun.pattern.findAll(text.value).firstOrNull { HistoryVocabulary.isNounWord(text.value, it.range) } ?: break
                text.cut(match.range)
                query = query.copy(words = (query.words + listOfNotNull(noun.word)).distinct(), kind = query.kind ?: noun.kind)
            }
        }

        val words = text.value.split(CUT).flatMap { rest(it, vocabulary) }
        val tagged = words.firstNotNullOfOrNull { word -> vocabulary.tag(word) }
        if (tagged != null && query.words.isEmpty()) query = query.withTag(tagged, vocabulary)
        query = query.copy(words = (query.words + words.filter { it != tagged }.map(::HistoryWord)).distinctBy { it.label })

        if (name != null) query = query.copy(kind = null)

        // 期間や聞き方だけの質問は、前の質問の続きとして読む
        if (previous != null && !query.hasTarget && ask !in setOf(HistoryAsk.LIST, HistoryAsk.TOP_COUNT, HistoryAsk.TOP_DURATION)) {
            query = previous.copy(
                ask = ask ?: previous.ask,
                period = if (query.period.isAll) previous.period else query.period,
                weekdays = query.weekdays.ifEmpty { previous.weekdays },
                bands = query.bands.ifEmpty { previous.bands }
            )
            return HistoryQuestion(query.withOrder().normalized(), unread, explicitAsk = ask)
        }
        return HistoryQuestion(query.copy(ask = ask ?: query.defaultAsk()).withOrder().normalized(), unread, explicitAsk = ask)
    }

    private val LATEST_WORDS = Regex("(?:一番|いちばん)?(?:最後|最近|直近|前回|この前|こないだ|最終)に?")

    private fun askIn(text: String): HistoryAsk? {
        fun has(pattern: String) = Regex(pattern).containsMatchIn(text)
        val most = has("一番|いちばん|最も|最多|もっとも")
        return when {
            has("(?:一番|いちばん)?(?:最後|最近|前回|この前|こないだ)") && !has("よく|何回|何度") -> HistoryAsk.LATEST
            has("初めて|はじめて|最初|初[^詣]|始めた|始まった") -> HistoryAsk.FIRST
            (most || has("長く")) && has("日(?!目)|いつ") -> HistoryAsk.TOP_DAY
            has("長く(?:い|過ご|滞在)") -> HistoryAsk.TOP_DURATION
            most || has("よく(?:行|い|使|寄|通)") -> HistoryAsk.TOP_COUNT
            has("何回|何度|回数|何日(?!前)|頻度|いくつ") -> HistoryAsk.COUNT
            has("何時(?!間)|探して") -> HistoryAsk.LIST
            has("何キロ|何km|何メートル|距離") -> HistoryAsk.DISTANCE
            has("何時間|何分|時間") -> HistoryAsk.DURATION
            has("どれくらい|どのくらい|どれだけ|合計") ->
                if (has("(?<![歩働聞着])い(?:た|る)|居た|過ご|滞在")) HistoryAsk.DURATION else null
            has("期間|いつからいつ") -> HistoryAsk.LIST
            has("いつ|何年前|何日前|何曜|ぶり") -> HistoryAsk.LATEST
            has("どこ|一覧|全部|すべて|見せて|出して|何して|何をして|何を") -> HistoryAsk.LIST
            else -> null
        }
    }

    private fun readRide(text: Text, query: HistoryQuery): HistoryQuery {
        fun trip(mode: MovementMode?, vehicle: VehicleKind? = null, ride: String? = null) =
            query.copy(subject = HistorySubject.TRIP, mode = mode, vehicle = vehicle, ride = ride)
        text.take(Regex("([一-鿿ァ-ヺーA-Za-z]{1,12}線)(?=[にでをは]|$CUT|$)"))?.let { return trip(MovementMode.VEHICLE, ride = it.groupValues[1]) }
        text.take(Regex("新幹線|地下鉄|(?:高速|夜行|路線)?バス(?=[でにをのは]|移動|$CUT|$)|タクシー|飛行機|フェリー|船(?=[でにをのは])|バイク"))
            ?.let { return trip(MovementMode.VEHICLE, ride = if (it.value == "フェリー") "船" else if (it.value.endsWith("バス")) "バス" else it.value) }
        return when {
            text.take(Regex("自転車|サイクリング|チャリ")) != null -> trip(MovementMode.BICYCLE)
            text.take(Regex("電車|列車")) != null -> trip(MovementMode.VEHICLE, VehicleKind.TRAIN)
            text.take(Regex("ドライブ|運転|(?<![電列駐])車(?=[でにをのは]|移動|$CUT|$)")) != null -> trip(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE)
            text.take(Regex("ランニング|ジョギング|走っ(?:た|て)|走る")) != null -> trip(MovementMode.RUNNING)
            text.take(Regex("歩い(?:た|て)|歩く|歩き|徒歩|散歩|ウォーキング|歩行")) != null -> trip(MovementMode.WALKING)
            text.take(Regex("乗り物|乗っ(?:た|て)|乗る")) != null -> trip(MovementMode.VEHICLE)
            text.take(Regex("移動|遠出|遠くまで")) != null -> trip(null)
            else -> query
        }
    }

    /** 助詞・動詞・聞き方の言葉を端から外し、場所の名前らしい部分だけを残す */
    private fun rest(piece: String, vocabulary: HistoryVocabulary): List<String> {
        var word = piece.trim()
        while (word.length >= 2 && !vocabulary.knows(word)) {
            val next = word.replace(TAIL, "").replace(HEAD, "")
            if (next == word) break
            word = next
        }
        if (word.length < 2) return emptyList()
        if (vocabulary.knows(word)) return listOf(word)
        // 途中に助詞があれば、記録にある言葉だけを拾う（なければ、最初の「に・へ・で」までを場所とみなす）
        val parts = word.split(Regex("[にへでをのがはと]|から|まで")).filter { it.length >= 2 }
        parts.filter(vocabulary::knows).takeIf { it.isNotEmpty() }?.let { return it }
        return listOf(Regex("^(.{2,}?)[にへで].+$").find(word)?.groupValues?.get(1) ?: word)
    }

    private val HEAD = Regex("^(?:じゃあ|では|それじゃ|から|まで|って|初めて|はじめて|最初に?|まだ|もう|いつも|よく|ちゃんと|一番|いちばん|遠く|[にへはのをがでもや]|と(?!ころ|き))")

    private val TAIL = Regex(
        "(?:" + listOf(
            "(?:に|へ)?(?:行|い)(?:った|って(?:る|いる|いた|た|ます|ました|ない)?|きました|きます|く|き)", "(?:に|へ)?行け(?:た|て(?:る|いる)?|る)", "来(?:た|て(?:る|いる|た)?|ました|る)", "寄(?:った|って|る)",
            "い(?:た|る|ました|ます)", "居(?:た|る)", "訪(?:れた|ねた|問した?)", "通(?:った|って(?:る|いる)?|えて(?:る|いる)?|う)", "過ごし(?:た|て)", "滞在し?(?:た|て)?",
            "(?:お出|出|で)かけ(?:た|て)?", "食べ(?:た|に|て)?", "飲(?:んだ|み)", "買(?:った|い)", "使った", "利用し?た?", "泊まった", "遊(?:んだ|び)",
            "し(?:た|て(?:る|いる|いた|た)?|ました|ます)", "する", "借りた|見た|観た|会った|受けた|帰った|帰り|迎え|出た|付けた|入れた|返し(?:た|て)?|切った|かか(?:った|る)",
            "乗(?:った|って(?:る|いる|た|いた)?|る)", "走(?:った|って(?:る|いる|た|いた)?|る)", "歩い(?:た|て(?:る|いる|た|いた)?)", "(?:通い|行き)?始めた", "比べ(?:て|ると)?", "多い|少ない|遠く",
            "あ(?:った|る|ります)", "ない", "だ(?:った)?", "で(?:した|す)", "ん?だ?っけ", "かな(?:あ)?", "かしら", "教えて", "知りたい", "見せて", "出して", "調べて", "探して", "ください",
            "何回目?|何度|回数|何日|頻度|いくつ|何キロ|何km|何メートル|距離|何時間|何分|時間|どれくらい|どのくらい|どれだけ|合計|いつ|何年前|何日前|どこ|一覧|全部|すべて|何",
            "一番|いちばん|最も|よく|長く|多く|初めて|はじめて|最初|もう|ちゃんと|だいたい|くらい|ぐらい", "受診日?|診察日?|場所|ところ|名前|何時|お店|記録|履歴|訪問|こと", "(?<=[ぁ-ん])(?:日|時|店|頃|ごろ)", "さん",
            "に?(?:ついて|関して)", "から|まで|って|とき", "[にへはのをがでともかねよ]"
        ).joinToString("|") + ")$"
    )
}

/** 名詞の対応表の言葉が、語の途中に当たっていないか（「ハンバーガー」の「バー」・「新宿」の「宿」を除く） */
internal fun HistoryVocabulary.Companion.isNounWord(text: String, range: IntRange): Boolean {
    val word = text.substring(range)
    val before = text.getOrNull(range.first - 1)
    val katakana = { c: Char? -> c != null && (c in 'ァ'..'ヺ' || c == 'ー') }
    val kanji = { c: Char? -> c != null && c in '一'..'鿿' }
    if (katakana(word.first()) && katakana(before)) return false
    if (katakana(word.last()) && katakana(text.getOrNull(range.last + 1))) return false
    return !(word.length == 1 && kanji(before))
}

internal fun HistoryQuery.withTag(tag: String, vocabulary: HistoryVocabulary): HistoryQuery = copy(
    tags = tags + tag,
    subject = if (subject == HistorySubject.VISIT && !vocabulary.isPlaceTag(tag) && words.isEmpty() && kind == null && category == null) HistorySubject.NOTE else subject
)

/** 聞き方の言葉がない質問の答え方（「今月の外食は？」は回数、「昨日の徒歩は？」は距離） */
internal fun HistoryQuery.defaultAsk(): HistoryAsk = when {
    subject == HistorySubject.TRIP -> HistoryAsk.DISTANCE
    subject == HistorySubject.NOTE || !hasTarget -> HistoryAsk.LIST
    else -> HistoryAsk.COUNT
}

internal fun HistoryQuery.withOrder(): HistoryQuery =
    copy(order = if (ask == HistoryAsk.FIRST) HistoryOrder.OLDEST else HistoryOrder.NEWEST)
