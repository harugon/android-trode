package com.harugon.trode.ask

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceKinds
import com.harugon.trode.timeline.VehicleKind
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.time.LocalDate

/** 何を調べるか */
enum class HistorySubject(val label: String) {
    VISIT("訪問"),
    TRIP("移動"),
    NOTE("メモ")
}

/** 何を答えるか */
enum class HistoryAsk(val label: String) {
    LATEST("いちばん新しい日"),
    FIRST("いちばん古い日"),
    COUNT("回数"),
    DURATION("時間の合計"),
    DISTANCE("距離の合計"),
    TOP_COUNT("よく行く場所"),
    TOP_DURATION("長くいた場所"),
    TOP_DAY("いちばん多い日"),
    LIST("一覧");

    /** [subject] に聞ける答えか */
    fun fits(subject: HistorySubject): Boolean = when (this) {
        DISTANCE -> subject == HistorySubject.TRIP
        TOP_COUNT, TOP_DURATION -> subject == HistorySubject.VISIT
        DURATION, TOP_DAY -> subject != HistorySubject.NOTE
        else -> true
    }
}

/** 一覧の並び */
enum class HistoryOrder(val label: String) {
    NEWEST("新しい順"),
    OLDEST("古い順"),
    LONGEST("長い順")
}

/**
 * 調べる期間（日付は LocalDate の epochDay。null は区切りなし）
 *
 * 「今月」のような言い方は、聞いた時点の日付に直して持つ（画面を開いたまま月が変わっても、答えの中身が動かない）。
 */
@Serializable
data class HistoryPeriod(val label: String, val first: Long? = null, val last: Long? = null) {
    val isAll: Boolean get() = first == null && last == null

    operator fun contains(date: LocalDate): Boolean =
        (first == null || date.toEpochDay() >= first) && (last == null || date.toEpochDay() <= last)

    /** 切れ目なく続く期間どうしをつなげる（続いていなければ null） */
    fun joined(other: HistoryPeriod): HistoryPeriod? {
        val (a, b) = if ((first ?: return null) <= (other.first ?: return null)) this to other else other to this
        return if (b.first!! - 1 <= (a.last ?: return null)) HistoryPeriod("${a.label}・${b.label}", a.first, maxOf(a.last, b.last ?: return null)) else null
    }

    companion object {
        val ALL = HistoryPeriod("すべての期間")

        fun of(label: String, first: LocalDate?, last: LocalDate?) = HistoryPeriod(label, first?.toEpochDay(), last?.toEpochDay())
    }
}

/**
 * 名前の条件（1つの言葉。同じものを指す別の言い方・施設の種類もまとめて探す）
 *
 * @property label 画面に出す言葉（例: 歯科）
 * @property names 名前に含まれていれば合う言葉
 * @property types 施設の種類の文字列に含まれていれば合う言葉（例: dentist。名前だけでは分からない店を拾う）
 * @property address 住所も探すか（「渋谷」のような、どこなのかの言葉）
 */
@Serializable
data class HistoryWord(
    val label: String,
    val names: List<String> = listOf(label),
    val types: List<String> = emptyList(),
    val address: Boolean = true
) {
    fun matchesName(place: PlaceEntity): Boolean =
        names.any { word -> listOfNotNull(place.displayName, place.poiName).any { it.containsWord(word) } } ||
            (address && names.any { word -> listOfNotNull(place.address, place.addressShort).any { it.containsWord(word) } })

    fun matches(place: PlaceEntity): Boolean {
        if (matchesName(place)) return true
        val type = if (types.isEmpty()) null else PlaceKinds.searchTypeOf(place)
        return type != null && types.any { type.contains(it, ignoreCase = true) }
    }

    /** 施設の言い方の対応表の言葉か（別の言い方・施設の種類もまとめて探すもの） */
    val isNoun: Boolean get() = types.isNotEmpty() || names != listOf(label)

    fun matchesText(text: String): Boolean = names.any { text.containsWord(it) }

    companion object {
        /** 全角と半角・大文字と小文字の違いを気にせずに探す */
        fun String.containsWord(word: String): Boolean = contains(word, ignoreCase = true) || normalize(this).contains(normalize(word), ignoreCase = true)

        fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
    }
}

/**
 * 履歴を調べる条件（「履歴に聞く」。質問から作り、画面で直せる）
 *
 * 条件どうしは「かつ」。移動では、場所の条件（[category]・[kind]・[words]）は行き先に当てはめる。
 *
 * @property category 自宅・職場（PlaceEntity.CATEGORY_HOME・CATEGORY_WORK）
 * @property tags 付いているタグ（訪問・移動・その日・その場所のどのメモに付けたタグでもよい）
 * @property noteText メモの本文に含まれる言葉（[subject] がメモのときに使う）
 * @property vehicle 乗り物の種類（電車か車か。分かっている移動だけが合う）
 * @property ride 乗り物・路線の名前（例: バス・横須賀線。記録に名前がある移動だけが合う）
 * @property weekdays 曜日（1 が月曜、7 が日曜。空なら毎日）
 * @property bands 始まりの時間帯（空なら1日中）
 */
@Serializable
data class HistoryQuery(
    val subject: HistorySubject = HistorySubject.VISIT,
    val ask: HistoryAsk = HistoryAsk.LIST,
    val category: String? = null,
    val kind: PlaceKind? = null,
    val words: List<HistoryWord> = emptyList(),
    val tags: List<String> = emptyList(),
    val noteText: String? = null,
    val mode: MovementMode? = null,
    val vehicle: VehicleKind? = null,
    val ride: String? = null,
    val period: HistoryPeriod = HistoryPeriod.ALL,
    val weekdays: Set<Int> = emptySet(),
    val bands: Set<ArrivalBand> = emptySet(),
    val order: HistoryOrder = HistoryOrder.NEWEST
) {
    /** 何についての質問かが分かる条件があるか（なければ、前の質問の続きとみなせる） */
    val hasTarget: Boolean
        get() = category != null || kind != null || words.isNotEmpty() || tags.isNotEmpty() || noteText != null ||
            mode != null || vehicle != null || ride != null || subject != HistorySubject.VISIT

    /** [subject] に合わない条件を外す（調べるものを変えたとき、画面に出ない条件が残って効かないように） */
    fun normalized(): HistoryQuery {
        val place = subject != HistorySubject.NOTE
        val trip = subject == HistorySubject.TRIP
        return copy(
            ask = if (ask.fits(subject)) ask else HistoryAsk.LIST,
            category = category.takeIf { place },
            kind = kind.takeIf { place },
            noteText = noteText.takeIf { subject == HistorySubject.NOTE },
            mode = mode.takeIf { trip },
            vehicle = vehicle.takeIf { trip },
            ride = ride.takeIf { trip },
            bands = if (place) bands else emptySet(),
            order = if (subject == HistorySubject.NOTE && order == HistoryOrder.LONGEST) HistoryOrder.NEWEST else order
        )
    }

    /** 外せる条件（0件のとき、外すと見つかるものを案内する） */
    fun parts(): List<HistoryPart> = buildList {
        category?.let { add(HistoryPart(HistoryField.CATEGORY, PlaceEntity.categoryLabel(it) ?: it, copy(category = null))) }
        kind?.let { add(HistoryPart(HistoryField.KIND, it.label, copy(kind = null))) }
        words.forEach { word -> add(HistoryPart(HistoryField.WORD, word.label, copy(words = words - word))) }
        ride?.let { add(HistoryPart(HistoryField.MODE, it, copy(ride = null))) }
        (vehicle?.label ?: mode?.label)?.takeIf { ride == null }
            ?.let { add(HistoryPart(HistoryField.MODE, it, copy(mode = null, vehicle = null))) }
        tags.forEach { tag -> add(HistoryPart(HistoryField.TAG, "#$tag", copy(tags = tags - tag))) }
        noteText?.let { add(HistoryPart(HistoryField.NOTE_TEXT, it, copy(noteText = null))) }
        if (!period.isAll) add(HistoryPart(HistoryField.PERIOD, period.label, copy(period = HistoryPeriod.ALL)))
        if (weekdays.isNotEmpty()) add(HistoryPart(HistoryField.WEEKDAY, weekdayLabel(weekdays), copy(weekdays = emptySet())))
        if (bands.isNotEmpty()) add(HistoryPart(HistoryField.BAND, bands.sorted().joinToString("・") { it.label }, copy(bands = emptySet())))
    }

    companion object {
        val WEEKEND = setOf(6, 7)
        val WORKDAYS = setOf(1, 2, 3, 4, 5)
        private const val WEEKDAY_NAMES = "月火水木金土日"

        fun weekdayName(day: Int): String = WEEKDAY_NAMES[day - 1].toString()

        fun weekdayLabel(days: Set<Int>): String = when (days) {
            WEEKEND -> "土日"
            WORKDAYS -> "平日"
            else -> days.sorted().joinToString("・", transform = ::weekdayName) + "曜"
        }
    }
}

/** 直せる条件の種類 */
enum class HistoryField(val label: String) {
    SUBJECT("調べるもの"),
    ASK("知りたいこと"),
    CATEGORY("場所"),
    KIND("種類"),
    WORD("名前"),
    MODE("手段"),
    TAG("タグ"),
    NOTE_TEXT("本文"),
    PERIOD("期間"),
    WEEKDAY("曜日"),
    BAND("時間帯"),
    ORDER("並び")
}

/** 条件の1つと、それを外した条件 */
data class HistoryPart(val field: HistoryField, val label: String, val without: HistoryQuery)
