package com.harugon.trode.timeline

import com.harugon.trode.data.local.NoteEntity
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/**
 * メモの本文の整え方と、訪問・移動への付け方（android.* に依存しない。JVMユニットテストで検証できる）
 */
object Notes {

    /** 本文の長さの上限（文字数。絵文字などの2つ組は1文字と数える） */
    const val MAX_TEXT = 2_000

    /** 編集の履歴に出す本文の長さ */
    private const val EXCERPT = 24

    /** 保存する本文（改行をそろえ、前後の空白を落とす。途中の改行と空白は残す） */
    fun normalizeText(text: String): String = limit(text.replace("\r\n", "\n").replace('\r', '\n')).trim()

    /** 上限まで切り詰める（絵文字を途中で切らない） */
    fun limit(text: String): String =
        if (length(text) <= MAX_TEXT) text else text.substring(0, text.offsetByCodePoints(0, MAX_TEXT))

    /** 上限と比べる長さ */
    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** 1行で出す短い本文（本文がなければタグ） */
    fun excerpt(note: NoteEntity): String {
        val line = note.text.replace(Regex("\\s+"), " ").trim()
            .ifEmpty { NoteTags.decode(note.tags).joinToString(" ") { "#$it" } }
        return if (length(line) <= EXCERPT) line else line.substring(0, line.offsetByCodePoints(0, EXCERPT)) + "…"
    }

    /** 付け先になる訪問・移動 */
    data class Segment(val target: String, val start: Long, val end: Long, val placeId: Long?)

    /**
     * その日のメモの付け方
     *
     * @property day その日のメモ
     * @property attached 区間（渡した並びの番号）ごとのメモ
     * @property loose 付け先が見つからない訪問・移動のメモ
     */
    data class Attached(
        val day: NoteEntity? = null,
        val attached: Map<Int, List<NoteEntity>> = emptyMap(),
        val loose: List<NoteEntity> = emptyList()
    )

    /**
     * [notes] を、その日の区間 [segments] に付ける
     *
     * 1つのメモは多くても1つの区間に付く。種類（訪問・移動）が同じで、メモの時間帯の半分以上が重なる区間を選ぶ
     * （同じ場所の訪問を優先し、そのうえで重なりの長いもの）。滞在を分けたときは同じ場所の側に残り、つなげたときは
     * つなげた滞在に付く。どれにも半分重ならなければ、近い時刻の別の区間へは付けず、付け先なしとして返す。
     *
     * 同じ場所の訪問は、時刻を短く直しても同じ訪問なので、区間の半分以上がメモの時間帯に入っていれば付ける。
     */
    fun attach(notes: List<NoteEntity>, segments: List<Segment>): Attached {
        val attached = mutableMapOf<Int, MutableList<NoteEntity>>()
        val loose = mutableListOf<NoteEntity>()
        for (note in notes) {
            if (note.target != NoteEntity.VISIT && note.target != NoteEntity.TRIP) continue
            val index = find(note, segments)
            if (index == null) loose += note else attached.getOrPut(index) { mutableListOf() } += note
        }
        return Attached(notes.firstOrNull { it.target == NoteEntity.DAY }, attached, loose)
    }

    /** [note] の付け先（[segments] の番号。なければ null） */
    fun find(note: NoteEntity, segments: List<Segment>): Int? {
        val start = note.startTime ?: return null
        val end = note.endTime ?: return null
        return segments.withIndex()
            .filter { (_, segment) -> segment.target == note.target && start <= segment.end && segment.start <= end }
            .mapNotNull { (index, segment) ->
                val overlap = min(end, segment.end) - max(start, segment.start)
                val samePlace = note.placeId != null && note.placeId == segment.placeId
                val fits = overlap * 2 >= end - start || (samePlace && overlap * 2 >= segment.end - segment.start)
                // 端が触れているだけの隣の区間には付けない（始まったばかりで長さのない区間は、その時刻を含むものに付ける）
                val touchesOnly = overlap == 0L && end > start && segment.end > segment.start
                if (fits && !touchesOnly) Triple(index, samePlace, overlap) else null
            }
            .maxWithOrNull(compareBy<Triple<Int, Boolean, Long>> { it.second }.thenBy { it.third })
            ?.first
    }

    /** 記録を消した範囲 [range] に入るメモか（NoteDao.deleteCovered と同じ決まり） */
    fun coveredBy(target: String, startTime: Long?, endTime: Long?, range: TimeRange): Boolean {
        val start = startTime ?: return false
        val end = endTime ?: return false
        return when (target) {
            NoteEntity.DAY -> start >= range.start && end <= range.end
            NoteEntity.VISIT, NoteEntity.TRIP ->
                end >= range.start && start <= range.end && (min(end, range.end) - max(start, range.start)) * 2 >= end - start
            else -> false
        }
    }
}

/**
 * タグの整え方と保存の形
 *
 * 保存は1つずつ改行で囲んだ1つの文字列にする（例: "\n休み\n読書\n"）。タグに改行は入らないので、
 * 「\n休み\n」を探せば、「夏休み」に当たらずにちょうど同じタグを引ける。
 */
object NoteTags {

    /** 1つのメモに付けられるタグの数 */
    const val MAX_TAGS = 10

    /** 1つのタグの長さの上限（文字数） */
    const val MAX_LENGTH = 30

    private val separators = Regex("[\\s,、，]+")

    /**
     * 入力した文字からタグを取り出す（空白・読点で区切れば、まとめて入れられる）
     *
     * 頭の「#」と空白を外し、全角の英数字・半角のカタカナをそろえる（同じ言葉が別のタグにならないように）。
     */
    fun parse(input: String): List<String> =
        Normalizer.normalize(input, Normalizer.Form.NFKC)
            .split(separators)
            .map { it.trimStart('#') }
            .filter { it.isNotEmpty() }
            .map { if (Notes.length(it) <= MAX_LENGTH) it else it.substring(0, it.offsetByCodePoints(0, MAX_LENGTH)) }
            .let(::distinct)

    /** [tags] に [added] を足す（大文字と小文字だけが違うタグは同じとみなし、上限までにする） */
    fun plus(tags: List<String>, added: List<String>): List<String> = distinct(tags + added).take(MAX_TAGS)

    fun same(a: String, b: String): Boolean = a.lowercase() == b.lowercase()

    fun encode(tags: List<String>): String = if (tags.isEmpty()) "" else tags.joinToString("\n", prefix = "\n", postfix = "\n")

    fun decode(tags: String): List<String> = tags.split('\n').filter { it.isNotEmpty() }

    /**
     * もう一度使うタグの候補（最近のメモに多く付けた順）
     *
     * @param notes 新しく直した順のメモ
     * @param except もう付けているタグ
     */
    fun suggest(notes: List<NoteEntity>, except: List<String>, limit: Int = 8): List<String> {
        val used = except.map { it.lowercase() }.toSet()
        // 同じタグの書き方（大文字・小文字）は、いちばん新しいメモのものを使う
        val counts = LinkedHashMap<String, Pair<String, Int>>()
        for (note in notes.take(RECENT_NOTES)) for (tag in decode(note.tags)) {
            val key = tag.lowercase()
            if (key in used) continue
            val (name, count) = counts[key] ?: (tag to 0)
            counts[key] = name to count + 1
        }
        return counts.values.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    /** 候補を選ぶのに見るメモの数（昔だけ使っていたタグを、いつまでも候補に出さない） */
    private const val RECENT_NOTES = 200

    private fun distinct(tags: List<String>): List<String> = tags.distinctBy { it.lowercase() }
}
