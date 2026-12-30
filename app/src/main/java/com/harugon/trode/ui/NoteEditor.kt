package com.harugon.trode.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import com.harugon.trode.R
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.inZone
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.Notes
import com.harugon.trode.timeline.TimelineDay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date

/**
 * 書いている途中のメモ
 *
 * @property noteId 直しているメモ（新しく書くなら 0）
 * @property title シートの題（例: 市立中央図書館・13:13 の訪問）
 * @property tagInput タグの欄に入れて、まだ確定していない文字
 * @property addingTag タグの欄を開いているか
 * @property savedText 開いたときの本文（変えたかどうかを見る）
 */
@Serializable
data class NoteDraft(
    val noteId: Long = 0,
    val target: String,
    val localDate: Long? = null,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val placeId: Long? = null,
    val label: String? = null,
    val title: String,
    val text: String = "",
    val tags: List<String> = emptyList(),
    val tagInput: String = "",
    val addingTag: Boolean = false,
    val savedText: String = "",
    val savedTags: List<String> = emptyList()
) {
    /** 保存するタグ（確定していない文字も入れる。打ったまま保存を押しても落とさない） */
    val allTags: List<String> get() = NoteTags.plus(tags, NoteTags.parse(tagInput))

    val isNew: Boolean get() = noteId == 0L

    /** 開いてから変えたか */
    val changed: Boolean get() = Notes.normalizeText(text) != savedText || allTags != savedTags

    /** 保存すると消えるか（書いてあったものを、すべて空にした） */
    val clears: Boolean get() = !isNew && Notes.normalizeText(text).isEmpty() && allTags.isEmpty()

    fun toEntity() = NoteEntity(
        noteId = noteId, target = target, localDate = localDate, startTime = startTime, endTime = endTime,
        placeId = placeId, label = label, text = text, tags = NoteTags.encode(allTags), createdAt = 0, updatedAt = 0
    )

    companion object {
        private val dayTitle by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }

        /** この日のメモ */
        fun day(day: TimelineDay, note: NoteEntity?): NoteDraft = NoteDraft(
            target = NoteEntity.DAY, localDate = day.date.toEpochDay(), startTime = day.start, endTime = day.end,
            title = txt(R.string.note_for_3, dayTitle.format(day.date))
        ).with(note)

        /** 訪問・移動のメモ（記録なしの区間には付けない） */
        fun item(item: TimelineItem, date: LocalDate, zone: ZoneId, note: NoteEntity?): NoteDraft {
            val name = if (item.isVisit) item.placeName ?: item.addressShort ?: PlaceEntity.UNKNOWN_PLACE_NAME else item.tripTitle
            val time = SimpleDateFormat("H:mm", textLocale()).inZone(zone).format(Date(item.startTime))
            return NoteDraft(
                target = targetOf(item), localDate = date.toEpochDay(), startTime = item.startTime, endTime = item.endTime,
                placeId = item.placeId, label = name,
                title = when {
                    item.continuesFromPreviousDay -> txt(R.string.visit_since_the_day_before, name)
                    item.isVisit -> txt(R.string.visit_at, name, time)
                    else -> txt(R.string.trip_at, name, time)
                }
            ).with(note)
        }

        /** 場所のメモ */
        fun place(place: PlaceEntity, note: NoteEntity?): NoteDraft = NoteDraft(
            target = NoteEntity.PLACE, placeId = place.placeId, label = place.displayName, title = txt(R.string.note_for_3, place.displayName)
        ).with(note)

        /** 付け先がなくなったメモ（付け先はそのままで、中身だけを直す） */
        fun loose(note: NoteEntity, title: String): NoteDraft = NoteDraft(
            target = note.target, localDate = note.localDate, startTime = note.startTime, endTime = note.endTime,
            placeId = note.placeId, label = note.label, title = title
        ).with(note)

        fun targetOf(item: TimelineItem): String = if (item.isVisit) NoteEntity.VISIT else NoteEntity.TRIP

        private fun NoteDraft.with(note: NoteEntity?): NoteDraft {
            if (note == null) return this
            val tags = NoteTags.decode(note.tags)
            return copy(noteId = note.noteId, text = note.text, tags = tags, savedText = note.text, savedTags = tags)
        }
    }
}

/**
 * メモを書くシートの状態
 *
 * 書いている途中の文は、画面を回してもプロセスを作り直しても残す（[saved] に書くたびに保存する）。
 * 入力欄の値は Flow を通さずに持つ（非同期に返すと、日本語の変換の途中でカーソルがずれる）。
 */
@Stable
class NoteEditor(private val saved: SavedStateHandle) {

    private var state by mutableStateOf(
        saved.get<String>(KEY)?.let { runCatching { json.decodeFromString(NoteDraft.serializer(), it) }.getOrNull() }
    )

    /** 書いている途中のメモ（シートを閉じていれば null） */
    val draft: NoteDraft? get() = state

    fun open(draft: NoteDraft) = set(draft)

    fun close() = set(null)

    fun write(text: String) = update { it.copy(text = Notes.limit(text)) }

    /** タグの欄に打つ（空白・読点で区切ったら、そこまでをタグにする） */
    fun typeTag(input: String) = update { draft ->
        val split = input.indexOfLast { it.isWhitespace() || it == ',' || it == '、' || it == '，' }
        if (split < 0) draft.copy(tagInput = input)
        else draft.copy(tags = NoteTags.plus(draft.tags, NoteTags.parse(input.substring(0, split))), tagInput = input.substring(split + 1))
    }

    fun openTagInput() = update { it.copy(addingTag = true) }

    /** 打った文字をタグにする（キーボードの完了） */
    fun confirmTag() = update { it.copy(tags = it.allTags, tagInput = "") }

    fun addTag(tag: String) = update { it.copy(tags = NoteTags.plus(it.tags, listOf(tag))) }

    fun removeTag(tag: String) = update { d -> d.copy(tags = d.tags.filterNot { NoteTags.same(it, tag) }) }

    private fun update(change: (NoteDraft) -> NoteDraft) {
        state?.let { set(change(it)) }
    }

    private fun set(draft: NoteDraft?) {
        state = draft
        saved[KEY] = draft?.let { json.encodeToString(NoteDraft.serializer(), it) }
    }

    private companion object {
        const val KEY = "noteDraft"
        val json = Json { ignoreUnknownKeys = true }
    }
}
