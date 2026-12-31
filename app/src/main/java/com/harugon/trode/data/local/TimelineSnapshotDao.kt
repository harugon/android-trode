package com.harugon.trode.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * 確定した日のタイムライン（スナップショット）と移動手段の修正のDAO
 */
@Dao
interface TimelineSnapshotDao {

    // ============================================================
    // 日
    // ============================================================

    @Query("SELECT * FROM timeline_days WHERE dayStart = :dayStart")
    suspend fun getDay(dayStart: Long): TimelineDayEntity?

    /**
     * 日付が [fromDate]〜[toDate]（LocalDate の epochDay）の保存した日
     *
     * 確定した日は日付で引く（タイムゾーンが変わると、同じ日付でも今の区切りの0時は保存したときと違う）。
     */
    @Query("SELECT * FROM timeline_days WHERE localDate BETWEEN :fromDate AND :toDate ORDER BY localDate ASC")
    suspend fun getDaysByLocalDate(fromDate: Long, toDate: Long): List<TimelineDayEntity>

    /** 時刻 [time] を含む保存した日 */
    @Query("SELECT * FROM timeline_days WHERE dayStart <= :time AND dayEnd >= :time ORDER BY builtAt DESC LIMIT 1")
    suspend fun getDayContaining(time: Long): TimelineDayEntity?

    /** 保存した日のうち、いちばん古い日付（LocalDate の epochDay。保存した日がなければ null） */
    @Query("SELECT MIN(localDate) FROM timeline_days")
    suspend fun getEarliestLocalDate(): Long?

    /** [getDaysByLocalDate] を監視する */
    @Query("SELECT * FROM timeline_days WHERE localDate BETWEEN :fromDate AND :toDate ORDER BY localDate ASC")
    fun observeDaysByLocalDate(fromDate: Long, toDate: Long): Flow<List<TimelineDayEntity>>

    @Query("SELECT * FROM timeline_items WHERE dayStart = :dayStart ORDER BY startTime ASC")
    suspend fun getItems(dayStart: Long): List<TimelineItemEntity>

    @Query("SELECT * FROM timeline_items WHERE dayStart = :dayStart ORDER BY startTime ASC")
    fun observeItems(dayStart: Long): Flow<List<TimelineItemEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDay(day: TimelineDayEntity)

    @Insert
    suspend fun insertItems(items: List<TimelineItemEntity>)

    @Query("DELETE FROM timeline_items WHERE dayStart = :dayStart")
    suspend fun deleteItems(dayStart: Long)

    /** [day] と範囲が重なる、別の区切り（別のタイムゾーン）で保存した日の区間を消す */
    @Query(
        "DELETE FROM timeline_items WHERE dayStart IN (SELECT dayStart FROM timeline_days " +
                "WHERE dayStart != :dayStart AND dayStart <= :dayEnd AND dayEnd >= :dayStart)"
    )
    suspend fun deleteOverlappingItems(dayStart: Long, dayEnd: Long)

    @Query("DELETE FROM timeline_days WHERE dayStart != :dayStart AND dayStart <= :dayEnd AND dayEnd >= :dayStart")
    suspend fun deleteOverlappingDays(dayStart: Long, dayEnd: Long)

    /** 同じ日付 [localDate] を、別の区切りで保存した日の区間を消す */
    @Query(
        "DELETE FROM timeline_items WHERE dayStart IN (SELECT dayStart FROM timeline_days " +
                "WHERE localDate = :localDate AND dayStart != :dayStart)"
    )
    suspend fun deleteSameDateItems(localDate: Long, dayStart: Long)

    @Query("DELETE FROM timeline_days WHERE localDate = :localDate AND dayStart != :dayStart")
    suspend fun deleteSameDateDays(localDate: Long, dayStart: Long)

    /**
     * 1日分を置き換える（作り直しも同じ）
     *
     * 区切りはふつう DayBoundaries で隣の保存した日に合わせてあるので、ほかの日とは重ならない。
     * 合わせられなかったとき（隣の日の境目が離れすぎているなど）に限り、重なる日は捨てて新しい区切りの日だけを残す
     * （重なる日を作り直しにすると、互いを作り直し合ってしまう）。同じ日付の行も1つにする。
     */
    @Transaction
    suspend fun replaceDay(day: TimelineDayEntity, items: List<TimelineItemEntity>) {
        deleteOverlappingItems(day.dayStart, day.dayEnd)
        deleteOverlappingDays(day.dayStart, day.dayEnd)
        deleteSameDateItems(day.localDate, day.dayStart)
        deleteSameDateDays(day.localDate, day.dayStart)
        deleteItems(day.dayStart)
        upsertDay(day)
        if (items.isNotEmpty()) insertItems(items)
    }

    /** [time] より前に終わる日と、その区間を消す（取り込んだ記録を消したとき。記録を始める前の日を残さない） */
    @Transaction
    suspend fun deleteDaysEndingBefore(time: Long) {
        deleteItemsOfDaysEndingBefore(time)
        deleteDayRowsEndingBefore(time)
    }

    @Query("DELETE FROM timeline_items WHERE dayStart IN (SELECT dayStart FROM timeline_days WHERE dayEnd < :time)")
    suspend fun deleteItemsOfDaysEndingBefore(time: Long)

    @Query("DELETE FROM timeline_days WHERE dayEnd < :time")
    suspend fun deleteDayRowsEndingBefore(time: Long)

    /** 1日を、今の判定の設定で作り直すようにする（取り込んだ記録を消した日。取り込んだときの設定は引き継がない） */
    @Query("UPDATE timeline_days SET stale = 1, keepParams = 0 WHERE dayStart = :dayStart")
    suspend fun markStaleWithCurrentParams(dayStart: Long)

    /**
     * [startTime]〜[endTime] にかかる日を作り直しが必要にする（作ったときの判定の設定で作り直す）
     *
     * 滞在の修正・記録の削除で作り直す日が、判定の設定の変更まで巻き込んで黙って変わらないようにする。
     * すでに「今の設定で作り直す」になっている日はそのままにする。
     */
    @Query(
        "UPDATE timeline_days SET keepParams = CASE WHEN stale = 1 THEN keepParams ELSE 1 END, stale = 1 " +
                "WHERE dayStart <= :endTime AND dayEnd >= :startTime"
    )
    suspend fun markStale(startTime: Long, endTime: Long)

    /** すべての確定した日を、今の判定の設定で作り直すようにする（「過去の日にも適用」） */
    @Query("UPDATE timeline_days SET stale = 1, keepParams = 0")
    suspend fun markAllStale()

    @Query("SELECT * FROM timeline_days WHERE stale = 1 ORDER BY dayStart ASC LIMIT :limit")
    suspend fun getStaleDays(limit: Int): List<TimelineDayEntity>

    /** [startTime]〜[endTime] にかかる日の中身が変わったことを記録する（Webhook が送り直す） */
    @Query("UPDATE timeline_days SET revisedAt = :revisedAt WHERE dayStart <= :endTime AND dayEnd >= :startTime")
    suspend fun markRevised(startTime: Long, endTime: Long, revisedAt: Long)

    /** [since] より後に中身が変わった日（変わった順） */
    @Query("SELECT * FROM timeline_days WHERE revisedAt > :since ORDER BY revisedAt ASC, dayStart ASC")
    suspend fun getRevisedSince(since: Long): List<TimelineDayEntity>

    /**
     * [since] より後に名前・種類・住所などを変えた場所に滞在した日と、その場所を変えた時刻
     * （日の中身は変わらないが、JSON などに書く場所の情報が変わる。作り直し待ちの日は除く）
     *
     * 取り込んだ日も除く。取り込むと何百もの場所に名前が付き、過去の何年分もの日を一度に送ることになるため。
     */
    @Query(
        "SELECT d.localDate AS localDate, MAX(p.updatedAt) AS revisedAt FROM timeline_items i " +
            "JOIN timeline_days d ON d.dayStart = i.dayStart JOIN places p ON p.placeId = i.placeId " +
            "WHERE p.updatedAt > :since AND d.stale = 0 " +
            "AND NOT EXISTS (SELECT 1 FROM imported_segments s WHERE s.startTime BETWEEN d.dayStart AND d.dayEnd) GROUP BY d.localDate ORDER BY revisedAt ASC, d.localDate ASC"
    )
    suspend fun getDaysWithPlacesChangedSince(since: Long): List<DayRevision>

    // ============================================================
    // 場所の記録の削除・統計
    // ============================================================

    /** 場所の滞在の時間帯（場所ごとの記録の削除で、消す時間帯を集める） */
    @Query("SELECT * FROM timeline_items WHERE placeId = :placeId AND kind = 'VISIT'")
    suspend fun getVisitItemsForPlace(placeId: Long): List<TimelineItemEntity>

    @Query("SELECT * FROM timeline_items WHERE dayStart >= :startTime AND dayStart <= :endTime ORDER BY startTime ASC")
    suspend fun getItemsForDaysStartingBetween(startTime: Long, endTime: Long): List<TimelineItemEntity>

    // ============================================================
    // 移動手段の修正
    // ============================================================

    @Insert
    suspend fun insertCorrection(correction: ModeCorrectionEntity): Long

    /** [startTime]〜[endTime] と重なる修正 */
    @Query("SELECT * FROM mode_corrections WHERE startTime < :endTime AND endTime > :startTime ORDER BY startTime ASC")
    suspend fun getCorrections(startTime: Long, endTime: Long): List<ModeCorrectionEntity>

    @Query("SELECT * FROM mode_corrections WHERE startTime < :endTime AND endTime > :startTime ORDER BY startTime ASC")
    fun observeCorrections(startTime: Long, endTime: Long): Flow<List<ModeCorrectionEntity>>

    /** 乗り物の手直し（保存は VehicleKindCorrectionDao。飛行機・船に直した移動を、統計でも分ける） */
    @Query("SELECT * FROM vehicle_kind_corrections WHERE endTime > :startTime AND startTime < :endTime ORDER BY startTime")
    suspend fun getKindCorrections(startTime: Long, endTime: Long): List<VehicleKindCorrectionEntity>

    @Query("SELECT * FROM vehicle_kind_corrections WHERE endTime > :startTime AND startTime < :endTime ORDER BY startTime")
    fun observeKindCorrections(startTime: Long, endTime: Long): Flow<List<VehicleKindCorrectionEntity>>

    @Query("DELETE FROM mode_corrections WHERE startTime < :endTime AND endTime > :startTime")
    suspend fun deleteCorrections(startTime: Long, endTime: Long)

    /** [startTime]〜[endTime] の分だけを消す（はみ出す部分は残す） */
    @Transaction
    suspend fun cutCorrections(startTime: Long, endTime: Long) {
        val overlapping = getCorrections(startTime, endTime)
        if (overlapping.isEmpty()) return
        deleteCorrections(startTime, endTime)
        for (row in overlapping) {
            if (row.startTime < startTime) insertCorrection(row.copy(correctionId = 0, endTime = startTime))
            if (row.endTime > endTime) insertCorrection(row.copy(correctionId = 0, startTime = endTime))
        }
    }

    /**
     * 修正を置き換える（同じ範囲に重なる古い修正は消す）
     */
    @Transaction
    suspend fun replaceCorrection(correction: ModeCorrectionEntity): Long {
        deleteCorrections(correction.startTime, correction.endTime)
        return insertCorrection(correction)
    }

    @Insert
    suspend fun insertCorrections(corrections: List<ModeCorrectionEntity>)

    // ============================================================
    // 滞在の修正
    // ============================================================

    @Insert
    suspend fun insertVisitCorrection(correction: VisitCorrectionEntity): Long

    @Insert
    suspend fun insertVisitCorrections(corrections: List<VisitCorrectionEntity>): List<Long>

    /**
     * [startTime]〜[endTime] と重なる滞在の修正
     *
     * 進行中の滞在の修正（openEnd）も、保存した範囲で選ぶ。終わりが伸びるのは、保存した終わりの時刻を含む滞在が
     * 続いているときだけで、その日の表示・その滞在の編集の範囲は必ず保存した範囲と重なる。
     */
    @Query(
        "SELECT * FROM visit_corrections WHERE startTime < :endTime AND endTime > :startTime ORDER BY startTime ASC"
    )
    suspend fun getVisitCorrections(startTime: Long, endTime: Long): List<VisitCorrectionEntity>

    @Query(
        "SELECT * FROM visit_corrections WHERE startTime < :endTime AND endTime > :startTime ORDER BY startTime ASC"
    )
    fun observeVisitCorrections(startTime: Long, endTime: Long): Flow<List<VisitCorrectionEntity>>

    @Query("SELECT * FROM visit_corrections WHERE correctionId IN (:ids)")
    suspend fun getVisitCorrectionsByIds(ids: List<Long>): List<VisitCorrectionEntity>

    @Query("DELETE FROM visit_corrections WHERE correctionId IN (:ids)")
    suspend fun deleteVisitCorrectionsByIds(ids: List<Long>)

    @Query("DELETE FROM visit_corrections WHERE startTime < :endTime AND endTime > :startTime")
    suspend fun deleteVisitCorrectionsBetween(startTime: Long, endTime: Long)

    @Query("UPDATE visit_corrections SET placeId = NULL WHERE placeId = :placeId")
    suspend fun clearVisitCorrectionPlace(placeId: Long)

    // ============================================================
    // 全削除
    // ============================================================

    @Query("DELETE FROM timeline_days")
    suspend fun deleteAllDays()

    @Query("DELETE FROM timeline_items")
    suspend fun deleteAllItems()

    @Query("DELETE FROM mode_corrections")
    suspend fun deleteAllCorrections()

    @Query("DELETE FROM visit_corrections")
    suspend fun deleteAllVisitCorrections()

    @Transaction
    suspend fun deleteAll() {
        deleteAllItems()
        deleteAllDays()
        deleteAllCorrections()
        deleteAllVisitCorrections()
    }
}

/** 中身（または中で使う場所）を変えた日と、変えた時刻 */
data class DayRevision(val localDate: Long, val revisedAt: Long)
