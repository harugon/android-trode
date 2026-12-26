package com.harugon.trode.timeline

import com.harugon.trode.data.local.NoteDao
import com.harugon.trode.data.local.NoteEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * メモの読み取りと、書き込みの依頼の窓口
 *
 * 書き込みは確定処理（TimelineMaterializer）と同じ順番待ちを通り、編集の記録に残る（取り消せる）。
 * メモは端末の中と、本人が作るバックアップにだけ入る。Webhook・書き出し・通知・ウィジェット・不具合の報告には入れない。
 */
@Singleton
class NoteRepository @Inject constructor(
    private val noteDao: NoteDao,
    private val materializer: TimelineMaterializer
) {
    /** その日のメモと、その日に始まる訪問・移動のメモ */
    fun observeDay(day: TimelineDay): Flow<List<NoteEntity>> = noteDao.observeDay(day.date.toEpochDay(), day.start, day.end)

    /** 場所のメモ（同じ場所のすべての訪問に共通） */
    fun observeForPlace(placeId: Long): Flow<NoteEntity?> = noteDao.observeForPlace(placeId)

    /** すべてのメモ（新しく直した順） */
    fun observeAll(): Flow<List<NoteEntity>> = noteDao.observeAll()

    /** いちばん古いメモの日（なければ null） */
    fun observeFirstDate(): Flow<LocalDate?> = noteDao.observeFirstDate().map { it?.let(LocalDate::ofEpochDay) }

    /**
     * メモを保存する（本文もタグも空なら消す）
     *
     * @return 編集の記録の ID（取り消しに使う。何も変わらなければ null）
     */
    suspend fun save(note: NoteEntity): Long? = materializer.saveNote(note)

    /** メモを消す（取り消せる） */
    suspend fun delete(note: NoteEntity): Long? = materializer.saveNote(note.copy(text = "", tags = ""))
}
