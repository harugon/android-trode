package com.harugon.trode.ui

import java.time.LocalDate

/**
 * タイムラインで詳細を開いている区間（滞在・移動）
 *
 * 一覧の key（種類と開始時刻）ではなく、種類・時間帯・場所で持つ。タイムラインは記録が増えたり直されたりするたびに
 * 作り直され、区間の境目（開始時刻）がずれることがあるため、[matchIn] で時間の重なりから同じ区間を探し直す。
 *
 * @property placeId 滞在先の場所（滞在のときだけ。同じ時間帯に重なる区間が複数あれば、同じ場所を優先する）
 */
data class TimelineFocus(
    val kind: TimelineItem.Kind,
    val start: Long,
    val end: Long,
    val placeId: Long? = null
) {
    init {
        require(kind != TimelineItem.Kind.GAP) { "記録なしの区間は詳細を開かない" }
    }

    /**
     * [items] の中から、この区間にあたるものを探す（なければ null）
     *
     * 種類が同じで時間が重なるもののうち、同じ場所のものを優先し、そのうえで重なりの長いものを選ぶ。
     * 重ならないものは選ばない（近い時刻の別の区間を、この区間として見せない）。
     */
    fun matchIn(items: List<TimelineItem>): TimelineItem? =
        items.asSequence()
            .filter { it.kind == kind }
            .map { it to overlap(it) }
            // 長さのない区間（始まったばかりの進行中の区間）は、その時刻を含む区間を同じものとみなす
            .filter { (item, overlap) -> overlap > 0 || (start == end && item.startTime <= start && start <= item.endTime) }
            .maxWithOrNull(compareBy<Pair<TimelineItem, Long>> { (item, _) -> placeId != null && item.placeId == placeId }
                .thenBy { (_, overlap) -> overlap })
            ?.first

    /** [items] の中で、この区間の時刻に最も近い区間（記録なしも含む。見つからなかったときに一覧の位置を合わせる先） */
    fun nearestIn(items: List<TimelineItem>): TimelineItem? =
        items.minByOrNull { item ->
            when {
                item.endTime < start -> start - item.endTime
                item.startTime > end -> item.startTime - end
                else -> 0L
            }
        }

    private fun overlap(item: TimelineItem): Long = minOf(end, item.endTime) - maxOf(start, item.startTime)

    /** 画面の状態（SavedStateHandle）に保存する文字列 */
    fun encode(): String = listOf(kind.name, start, end, placeId ?: "").joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = "|"

        fun of(item: TimelineItem): TimelineFocus? =
            if (item.isGap) null else TimelineFocus(item.kind, item.startTime, item.endTime, item.placeId)

        /** [encode] で保存した文字列から戻す（読めなければ null） */
        fun decode(text: String?): TimelineFocus? {
            val parts = text?.split(SEPARATOR) ?: return null
            if (parts.size != 4) return null
            val kind = TimelineItem.Kind.entries.firstOrNull { it.name == parts[0] } ?: return null
            if (kind == TimelineItem.Kind.GAP) return null
            val start = parts[1].toLongOrNull() ?: return null
            val end = parts[2].toLongOrNull() ?: return null
            return TimelineFocus(kind, start, end, parts[3].toLongOrNull())
        }
    }
}

/**
 * ほかの画面（場所の訪問履歴・通知）からタイムラインで開くもの
 *
 * @property date 開く日
 * @property focus その日に詳細を開く区間（null なら日だけ開く）
 * @property scrollTime 一覧を合わせる時刻（詳細のない途切れなど）
 * @property review 詳細に続けて、滞在の確認（違うところを選んで直す画面）も開くか
 */
data class TimelineTarget(val date: LocalDate, val focus: TimelineFocus? = null, val scrollTime: Long? = null, val review: Boolean = false) {

    /** 画面のルートに入れる文字列 */
    fun encode(): String = listOf(date.toEpochDay(), focus?.encode() ?: "", scrollTime ?: "", review).joinToString(SEPARATOR)

    companion object {
        private const val SEPARATOR = "~"

        /** [encode] の文字列から戻す（読めなければ null） */
        fun decode(text: String?): TimelineTarget? {
            val parts = text?.split(SEPARATOR)?.takeIf { it.size == 4 } ?: return null
            val date = parts[0].toLongOrNull()?.let(LocalDate::ofEpochDay) ?: return null
            return TimelineTarget(date, TimelineFocus.decode(parts[1]), parts[2].toLongOrNull(), parts[3].toBoolean())
        }
    }
}

/**
 * タイムラインの詳細の表示
 */
sealed interface TimelineDetail {
    /** 開いている区間（一覧なら null） */
    val focus: TimelineFocus?

    /** 詳細を開いていない（一覧を出す） */
    data object Hidden : TimelineDetail {
        override val focus: TimelineFocus? = null
    }

    /** 開く日を読み込んでいる */
    data class Loading(override val focus: TimelineFocus) : TimelineDetail

    /** 区間の詳細 */
    data class Shown(override val focus: TimelineFocus, val item: TimelineItem) : TimelineDetail

    /** 区間が見つからない（記録が直された・削除された） */
    data class Missing(override val focus: TimelineFocus) : TimelineDetail

    /** その日のタイムラインを読めなかった（DB の障害など。区間がなくなったとは限らないので、読み直してもらう） */
    data class Failed(override val focus: TimelineFocus) : TimelineDetail

    companion object {
        /**
         * 開いている区間と、表示中の日のタイムラインから、詳細の表示を決める
         *
         * @param ready 表示中の日のタイムラインを読み終えたか（読み終える前は「見つからない」と言わない）
         * @param failed 表示中の日のタイムラインを読めなかったか（読めなかったときも「見つからない」と言わない）
         */
        fun resolve(focus: TimelineFocus?, items: List<TimelineItem>, ready: Boolean, failed: Boolean = false): TimelineDetail = when {
            focus == null -> Hidden
            else -> focus.matchIn(items)?.let { Shown(focus, it) }
                ?: when {
                    failed -> Failed(focus)
                    ready -> Missing(focus)
                    else -> Loading(focus)
                }
        }
    }
}
