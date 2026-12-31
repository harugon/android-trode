package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PhotoOverrideEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min

/**
 * 編集の種類（edit_history.kind）
 *
 * label は履歴の画面に出す見出し。区別には enum そのものを使う。
 */
enum class EditKind(@param:StringRes private val labelRes: Int) {
    EDIT_PLACE(R.string.place_name_or_type),
    CORRECT_MODE(R.string.travel_mode_edit),
    CORRECT_VISIT(R.string.stay_edit),
    EDIT_PHOTOS(R.string.photo_assignment),
    EDIT_NOTE(R.string.notes_and_tags),

    /** 記録の削除（取り消せない。後から、削除した範囲に関わる編集を取り消さないための印） */
    DELETE_RECORDS(R.string.deleted_records);

    val label: String get() = txt(labelRes)

    /** 取り消せる編集か */
    val undoable: Boolean get() = this != DELETE_RECORDS
}

/** 時刻の範囲 */
@Serializable
data class TimeRange(val start: Long, val end: Long) {
    fun overlaps(other: TimeRange): Boolean = start < other.end && other.start < end
}

/**
 * 取り消しに必要な「編集前の状態」（edit_history.payload に JSON で持つ）
 */
@Serializable
sealed interface EditPayload {

    /**
     * 場所の名前・種別を変えた
     *
     * @property clearedCategories 自宅・職場を1か所にするために、ほかの場所から外した種別（場所 → 外す前の種別）
     * @property beforeExternal 変える前の名前を候補から選んだ施設の出どころ（この項目がない古い記録は null）
     * @property afterExternal 変えた後の名前を候補から選んだ施設の出どころ（自由入力なら null）
     * @property autoPoi 自動取得の施設名を「使わない」にした・戻した（変えていなければ null）
     */
    @Serializable
    @SerialName("edit_place")
    data class EditPlace(
        val placeId: Long,
        val beforeName: String?,
        val beforeCategory: String,
        val afterName: String?,
        val afterCategory: String,
        val clearedCategories: Map<Long, String> = emptyMap(),
        val beforeExternal: ExternalPlaceRef? = null,
        val afterExternal: ExternalPlaceRef? = null,
        val autoPoi: AutoPoiChange? = null
    ) : EditPayload

    /**
     * 移動手段を直した（自動判定に戻したときも。「電車」「車」を選んだときは乗り物の手直しも）
     *
     * @property before 直す前に範囲に重なっていた修正
     * @property addedId 加えた修正（自動判定に戻したときは null）
     * @property modeChanged 移動手段の修正を変えたか（乗り物だけを直したときは false。この項目がない古い記録は true）
     * @property kindChanged 乗り物の手直しを変えたか（この項目がない古い記録は false）
     * @property kindBefore 直す前にその移動に当てはまっていた乗り物の手直し
     * @property kindAddedId 加えた乗り物の手直し
     */
    @Serializable
    @SerialName("correct_mode")
    data class CorrectMode(
        val range: TimeRange,
        val before: List<ModeCorrectionData>,
        val addedId: Long?,
        val modeChanged: Boolean = true,
        val kindChanged: Boolean = false,
        val kindBefore: List<VehicleKindCorrectionData> = emptyList(),
        val kindAddedId: Long? = null
    ) : EditPayload

    /**
     * 滞在を直した（分ける・つなげる・時刻・場所・移動の一部にする・自動判定に戻す）
     *
     * @property range 直した範囲（取り消しで作り直す日の範囲。重なる後の編集があれば先に取り消してもらう）
     * @property removed 消した（または切り詰めた）修正の元の状態
     * @property addedIds 加えた修正
     * @property ranges 離れた訪問をまとめて直したときの、それぞれの範囲（[range] はその全体。1つの範囲だけを直したとき・この項目がない古い記録は空）
     */
    @Serializable
    @SerialName("correct_visit")
    data class CorrectVisit(
        val range: TimeRange,
        val removed: List<VisitCorrectionData>,
        val addedIds: List<Long>,
        val ranges: List<TimeRange> = emptyList()
    ) : EditPayload {
        /** 直した範囲（間にある、直していない時間は入れない） */
        val spans: List<TimeRange> get() = ranges.ifEmpty { listOf(range) }
    }

    /**
     * 写真を外した・付けた・戻した
     */
    /**
     * 記録を削除した（取り消せない）
     *
     * 削除した範囲に重なる、前の修正の取り消しを止める（取り消すと、消した滞在が修正から作り直されてしまう）。
     *
     * @property placeIds 場所ごとに削除したときの場所（その場所に関わる前の編集の取り消しも止める）
     */
    @Serializable
    @SerialName("delete_records")
    data class DeleteRecords(
        val ranges: List<TimeRange>,
        val placeIds: List<Long> = emptyList()
    ) : EditPayload

    @Serializable
    @SerialName("edit_photos")
    data class EditPhotos(
        val uris: List<String>,
        val removed: List<PhotoOverrideData>,
        val addedIds: List<Long>
    ) : EditPayload

    /**
     * メモ・タグを書いた・直した・消した
     *
     * @property before 直す前のメモ（新しく書いたなら null）
     * @property after 直した後のメモ（消したなら null）
     */
    @Serializable
    @SerialName("edit_note")
    data class EditNote(
        val noteId: Long,
        val before: NoteData?,
        val after: NoteData?
    ) : EditPayload {
        val sides: List<NoteData> get() = listOfNotNull(before, after)
    }
}

/**
 * 自動取得の施設名を「使わない」にした・戻した
 *
 * @property dismissed true なら使わないにした、false なら再び使うようにした
 * @property removed 使わないにしたときに消した施設名と画像（取り消しで戻す）
 */
@Serializable
data class AutoPoiChange(val dismissed: Boolean, val removed: AutoPoiData? = null)

/**
 * 自動取得の施設名と、それから引いた画像の控え
 */
@Serializable
data class AutoPoiData(
    val poiName: String? = null,
    val poiType: String? = null,
    val poiAttribution: String? = null,
    val poiWikidata: String? = null,
    val poiAttemptedAt: Long? = null,
    val imageUrl: String? = null,
    val imageAttribution: String? = null,
    val imageAttemptedAt: Long? = null,
    val poiHeld: String? = null
) {
    companion object {
        fun of(p: PlaceEntity) = AutoPoiData(
            p.poiName, p.poiType, p.poiAttribution, p.poiWikidata, p.poiAttemptedAt,
            p.imageUrl, p.imageAttribution, p.imageAttemptedAt, p.poiHeld
        )
    }
}

@Serializable
data class ModeCorrectionData(val startTime: Long, val endTime: Long, val mode: String, val createdAt: Long) {
    fun toEntity() = ModeCorrectionEntity(startTime = startTime, endTime = endTime, mode = mode, createdAt = createdAt)

    companion object {
        fun of(e: ModeCorrectionEntity) = ModeCorrectionData(e.startTime, e.endTime, e.mode, e.createdAt)
    }
}

/**
 * 乗り物の手直しの控え（取り消しで、同じ ID で入れ直す）
 */
@Serializable
data class VehicleKindCorrectionData(val id: Long, val startTime: Long, val endTime: Long, val kind: String, val createdAt: Long) {
    fun toEntity() = VehicleKindCorrectionEntity(correctionId = id, startTime = startTime, endTime = endTime, kind = kind, createdAt = createdAt)

    companion object {
        fun of(e: VehicleKindCorrectionEntity) = VehicleKindCorrectionData(e.correctionId, e.startTime, e.endTime, e.kind, e.createdAt)
    }
}

/**
 * 滞在の修正の控え（取り消しで戻す）
 *
 * @property id もとの修正の ID。戻すときに同じ ID で入れ直す（新しい ID で入れ直すと、さらに前の編集の取り消しが
 *              「自分が加えた修正」を ID で見つけられず、修正が残ってしまう）。ID は使い回されない（AUTOINCREMENT）。
 *              この項目がない古い記録は 0（新しい ID で入れる）
 */
@Serializable
data class VisitCorrectionData(
    val startTime: Long,
    val endTime: Long,
    val placeId: Long? = null,
    val openEnd: Boolean = false,
    val createdAt: Long,
    val id: Long = 0,
    val asTrip: Boolean = false
) {
    fun toEntity() = VisitCorrectionEntity(
        correctionId = id, startTime = startTime, endTime = endTime, placeId = placeId, openEnd = openEnd, asTrip = asTrip, createdAt = createdAt
    )

    companion object {
        fun of(e: VisitCorrectionEntity) =
            VisitCorrectionData(e.startTime, e.endTime, e.placeId, e.openEnd, e.createdAt, id = e.correctionId, asTrip = e.asTrip)
    }
}

/**
 * メモの控え（取り消しで、同じ ID で入れ直す）
 */
@Serializable
data class NoteData(
    val id: Long,
    val target: String,
    val localDate: Long? = null,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val placeId: Long? = null,
    val label: String? = null,
    val text: String,
    val tags: String = "",
    val createdAt: Long,
    val updatedAt: Long
) {
    fun toEntity() = NoteEntity(id, target, localDate, startTime, endTime, placeId, label, text, tags, createdAt, updatedAt)

    /** 記録の削除 [deletion] で消えるメモか */
    fun deletedBy(deletion: EditPayload.DeleteRecords): Boolean =
        placeId in deletion.placeIds || deletion.ranges.any { Notes.coveredBy(target, startTime, endTime, it) }

    /** 1つしか持てない付け先（日・場所）が同じか */
    fun sameSlot(other: NoteData): Boolean = target == other.target && when (target) {
        NoteEntity.DAY -> localDate == other.localDate
        NoteEntity.PLACE -> placeId == other.placeId
        else -> false
    }

    companion object {
        fun of(e: NoteEntity) = NoteData(
            e.noteId, e.target, e.localDate, e.startTime, e.endTime, e.placeId, e.label, e.text, e.tags, e.createdAt, e.updatedAt
        )
    }
}

@Serializable
data class PhotoOverrideData(
    val uri: String,
    val kind: String,
    val takenAt: Long? = null,
    val startTime: Long? = null,
    val endTime: Long? = null,
    val placeId: Long? = null,
    val createdAt: Long
) {
    fun toEntity() = PhotoOverrideEntity(
        uri = uri, kind = kind, takenAt = takenAt, startTime = startTime, endTime = endTime,
        placeId = placeId, createdAt = createdAt
    )

    companion object {
        fun of(e: PhotoOverrideEntity) =
            PhotoOverrideData(e.uri, e.kind, e.takenAt, e.startTime, e.endTime, e.placeId, e.createdAt)
    }
}

/**
 * 取り消しの結果
 */
sealed interface UndoResult {
    /** 取り消した（[summary] は取り消した編集の説明） */
    data class Done(val summary: String) : UndoResult

    /** 取り消せなかった（[reason] は画面に出す理由） */
    data class Blocked(val reason: String, val conflictId: Long? = null) : UndoResult
}

/**
 * 取り消せるかどうかの結果
 */
sealed interface UndoCheck {
    data object Ok : UndoCheck

    /** 取り消せない（[reason] は画面に出す理由） */
    data class Blocked(val reason: String, val conflictId: Long? = null) : UndoCheck
}

/**
 * 編集の記録の読み書きと、取り消しの判断（android.* に依存しない。JVMユニットテストで検証できる）
 */
object EditHistory {

    /** 残す記録の数 */
    const val KEEP = 500

    val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }

    fun encode(payload: EditPayload): String = json.encodeToString(EditPayload.serializer(), payload)

    fun decode(edit: EditHistoryEntity): EditPayload? =
        runCatching { json.decodeFromString(EditPayload.serializer(), edit.payload) }.getOrNull()

    /**
     * [edit] を取り消してよいか
     *
     * 後の編集が同じものを直していると、取り消しで後の編集を壊してしまう。
     * そのときは新しい編集から順に取り消してもらう。
     *
     * @param later [edit] より後の、取り消していない編集
     */
    fun check(edit: EditHistoryEntity, later: List<EditHistoryEntity>): UndoCheck {
        if (edit.undoneAt != null) return UndoCheck.Blocked(txt(R.string.already_undone))
        val payload = decode(edit) ?: return UndoCheck.Blocked(txt(R.string.this_edit_cant_be_undone))
        if (payload is EditPayload.DeleteRecords) {
            return UndoCheck.Blocked(txt(R.string.deleting_records_cant_be_undone_if_you))
        }
        val conflict = later.firstOrNull { other ->
            val otherPayload = decode(other) ?: return@firstOrNull false
            conflicts(payload, otherPayload)
        } ?: return UndoCheck.Ok
        return if (conflict.kind == EditKind.DELETE_RECORDS.name) {
            UndoCheck.Blocked(txt(R.string.cant_undo_because_records_related_to, conflict.summary), conflict.editId)
        } else {
            UndoCheck.Blocked(txt(R.string.a_later_edit_changed_the_same_thing_undo, conflict.summary), conflict.editId)
        }
    }

    /**
     * 後の編集 [later] が、[edit] で直したものを直しているか
     *
     * 後の記録の削除は、種類が違っても同じ場所・同じ時間帯に関わるものを衝突とみなす（取り消すと消した記録が戻るため）。
     */
    private fun conflicts(edit: EditPayload, later: EditPayload): Boolean {
        if (later is EditPayload.DeleteRecords) return deletedBy(edit, later)
        return when (edit) {
            is EditPayload.EditPlace -> later is EditPayload.EditPlace && (
                    later.placeId == edit.placeId ||
                            later.clearedCategories.containsKey(edit.placeId) ||
                            edit.clearedCategories.containsKey(later.placeId)
                    )
            is EditPayload.CorrectMode -> later is EditPayload.CorrectMode && later.range.overlaps(edit.range)
            is EditPayload.CorrectVisit -> later is EditPayload.CorrectVisit && later.spans.any { a -> edit.spans.any(a::overlaps) }
            is EditPayload.EditPhotos -> later is EditPayload.EditPhotos && later.uris.any { it in edit.uris }
            // 消した日のメモを、その後で書き直していたら、取り消すと同じ日のメモが2つになる
            is EditPayload.EditNote -> later is EditPayload.EditNote &&
                    (later.noteId == edit.noteId || edit.sides.any { a -> later.sides.any(a::sameSlot) })
            is EditPayload.DeleteRecords -> false
        }
    }

    /** 後の記録の削除 [deletion] が、[edit] で直したものを消したか */
    private fun deletedBy(edit: EditPayload, deletion: EditPayload.DeleteRecords): Boolean {
        fun overlapsDeleted(range: TimeRange) = deletion.ranges.any { it.overlaps(range) }
        return when (edit) {
            is EditPayload.EditPlace -> edit.placeId in deletion.placeIds
            is EditPayload.CorrectMode -> overlapsDeleted(edit.range)
            is EditPayload.CorrectVisit -> edit.spans.any(::overlapsDeleted)
            // 追加した写真の紐付けは、削除した範囲のものが一緒に消える
            is EditPayload.EditPhotos -> (edit.removed.mapNotNull { r -> r.startTime?.let { s -> r.endTime?.let { TimeRange(s, it) } } })
                .any(::overlapsDeleted)
            is EditPayload.EditNote -> edit.sides.any { it.deletedBy(deletion) }
            is EditPayload.DeleteRecords -> false
        }
    }

    private val dateTime by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_mmm_d_h_mm), textLocale()) }
    private val time = DateTimeFormatter.ofPattern("H:mm")

    /** 履歴の説明に使う時間帯（例: 10/22 9:00〜9:30。日をまたぐときは終わりにも日付を付ける） */
    fun timeRangeLabel(start: Long, end: Long, zone: ZoneId): String {
        val s = Instant.ofEpochMilli(start).atZone(zone)
        val e = Instant.ofEpochMilli(end).atZone(zone)
        val endText = if (s.toLocalDate() == e.toLocalDate()) time.format(e) else dateTime.format(e)
        return txt(R.string.time_range_2, dateTime.format(s), endText)
    }

    /**
     * 新しい修正の範囲 [range] と重なる既存の修正を、範囲の外に切り詰める
     *
     * @return 消す修正と、代わりに残す（切り詰めた）修正
     */
    fun trimOutside(
        existing: List<VisitCorrectionEntity>,
        range: TimeRange,
        minMs: Long = VisitCorrections.MIN_FRAGMENT_MS
    ): Pair<List<VisitCorrectionEntity>, List<VisitCorrectionEntity>> {
        val removed = existing.filter { it.startTime < range.end && it.endTime > range.start }
        val kept = removed.flatMap { c ->
            buildList {
                if (c.startTime < range.start && range.start - c.startTime >= minMs) {
                    add(c.copy(correctionId = 0, endTime = min(c.endTime, range.start), openEnd = false))
                }
                if (c.endTime > range.end && c.endTime - max(c.startTime, range.end) >= minMs) {
                    add(c.copy(correctionId = 0, startTime = max(c.startTime, range.end)))
                }
            }
        }
        return removed to kept
    }
}
