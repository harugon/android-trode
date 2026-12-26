package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * メモとタグ
 *
 * 訪問・移動のメモは、区間の ID ではなく時刻の範囲・種類・場所で持つ。タイムラインは判定をやり直すたびに区間を作り直すので、
 * ID では付け先がなくなる。表示のたびに、時間の重なりから同じ区間を探す（Notes.attach）。
 * 見つからなければ別の区間へは付けず、「付け先がなくなったメモ」として残す。
 *
 * @property target 何に付けたか（[VISIT] / [TRIP] / [DAY] / [PLACE]）
 * @property localDate その日の日付（epochDay）。[PLACE] は日に付かないので null
 * @property startTime 訪問・移動の時間帯。[DAY] はその日の区切り。[PLACE] は null
 * @property placeId 訪問した場所（分かっていれば）、または [PLACE] の場所
 * @property label 書いたときの付け先の名前（例: 市立中央図書館・電車）。付け先がなくなったときに、何のメモだったかを出す
 * @property tags タグ（NoteTags の形式。1つずつ改行で囲む）
 */
@Entity(tableName = "notes", indices = [Index("startTime"), Index("localDate"), Index("placeId")])
data class NoteEntity(
    @PrimaryKey(autoGenerate = true)
    val noteId: Long = 0,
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
    companion object {
        /** その日時の訪問だけ */
        const val VISIT = "VISIT"

        /** その日時の移動だけ */
        const val TRIP = "TRIP"

        /** その日 */
        const val DAY = "DAY"

        /** 場所（同じ場所のすべての訪問に共通） */
        const val PLACE = "PLACE"
    }
}

/** メモとタグ用DAO */
@Dao
interface NoteDao {

    /** 取り消しでは、前と同じ ID で入れ直す（さらに前の編集の取り消しが、同じメモを見つけられるように） */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(note: NoteEntity): Long

    @Query("SELECT * FROM notes WHERE noteId = :noteId")
    suspend fun get(noteId: Long): NoteEntity?

    @Query("SELECT * FROM notes WHERE target = 'DAY' AND localDate = :localDate ORDER BY createdAt LIMIT 1")
    suspend fun getForDay(localDate: Long): NoteEntity?

    @Query("SELECT * FROM notes WHERE target = 'PLACE' AND placeId = :placeId ORDER BY createdAt LIMIT 1")
    suspend fun getForPlace(placeId: Long): NoteEntity?

    /**
     * その日のメモと、その日に始まる訪問・移動のメモ
     *
     * 訪問・移動は日付ではなく始まりの時刻で選ぶ（日の区切りは隙間も重なりもないので、どのメモもちょうど1日に出る。
     * タイムゾーンが変わって日付の区切りがずれても、2つの日に出たり、どこにも出なくなったりしない）
     */
    @Query(
        "SELECT * FROM notes WHERE (target = 'DAY' AND localDate = :localDate) " +
                "OR (target IN ('VISIT', 'TRIP') AND startTime >= :start AND startTime <= :end) ORDER BY createdAt, noteId"
    )
    fun observeDay(localDate: Long, start: Long, end: Long): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE target = 'PLACE' AND placeId = :placeId ORDER BY createdAt LIMIT 1")
    fun observeForPlace(placeId: Long): Flow<NoteEntity?>

    /** すべてのメモ（新しく直した順。タグの候補と検索に使う） */
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC, noteId DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    /** いちばん古いメモの日（記録を消した日にメモだけが残っていても、日付を選んで開けるように） */
    @Query("SELECT MIN(localDate) FROM notes")
    fun observeFirstDate(): Flow<Long?>

    @Query("DELETE FROM notes WHERE noteId = :noteId")
    suspend fun delete(noteId: Long)

    /**
     * 記録を消した範囲のメモを消す
     *
     * 訪問・移動のメモは、時間帯の半分以上が範囲に入るもの（隣の区間のメモを、境目の少しの重なりで消さない）。
     * 日のメモは、その日がまるごと範囲に入るもの。Notes.coveredBy と同じ決まり。
     */
    @Query(
        "DELETE FROM notes WHERE (target IN ('VISIT', 'TRIP') AND endTime >= :start AND startTime <= :end " +
                "AND (MIN(endTime, :end) - MAX(startTime, :start)) * 2 >= endTime - startTime) " +
                "OR (target = 'DAY' AND startTime >= :start AND endTime <= :end)"
    )
    suspend fun deleteCovered(start: Long, end: Long)

    /** 場所を消したときに、その場所のメモと、その場所への訪問のメモを消す */
    @Query("DELETE FROM notes WHERE placeId = :placeId AND target IN ('PLACE', 'VISIT')")
    suspend fun deleteForPlace(placeId: Long)

    @Query("DELETE FROM notes")
    suspend fun deleteAll()
}
