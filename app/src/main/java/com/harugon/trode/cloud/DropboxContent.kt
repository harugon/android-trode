package com.harugon.trode.cloud

import com.harugon.trode.R
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.backup.BackupManager
import com.harugon.trode.backup.MonthlyBackupManager
import com.harugon.trode.backup.MonthlyLedger
import com.harugon.trode.backup.MonthlyTarget
import com.harugon.trode.export.TimelineExportManager
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.TimelineRepository
import java.io.File
import java.io.IOException
import java.time.LocalDate
import javax.inject.Inject

/**
 * Dropbox に送る中身を作る（テストでは偽物に差し替える）
 */
interface DropboxContent {
    /** 今日（タイムラインと同じく、今の時刻を含む日） */
    suspend fun today(): LocalDate

    /** 記録のある最初の日（なければ null） */
    suspend fun firstRecordedDate(): LocalDate?

    /** 記録が確定した日か（翌日になって十分に経った。確定前の日は送らない） */
    suspend fun isFinal(date: LocalDate): Boolean

    /** [since] より後に中身（または中で使う場所）を直した日と、直した時刻（同じ日が何度も出ることがある） */
    suspend fun revisedDaysSince(since: Long): List<Pair<LocalDate, Long>>

    /** [date] の1日分の JSON を [target] に書く。滞在も移動もなければ false */
    suspend fun writeDay(date: LocalDate, target: File): Boolean

    /** フルバックアップを [target] に作り、読み直して確かめる（問題があれば例外） */
    suspend fun writeBackup(target: File)

    /** 月ごとのバックアップを、変わった月だけ [target] に送る（[MonthlyBackupManager.run]） */
    suspend fun sendMonthly(
        target: MonthlyTarget,
        readLedger: () -> MonthlyLedger,
        writeLedger: (MonthlyLedger) -> Unit,
        maxMonths: Int,
        check: suspend () -> Unit
    ): MonthlyBackupManager.Outcome

    /** フルバックアップのファイル名 */
    fun backupFileName(): String
}

class TimelineDropboxContent @Inject constructor(
    private val timelineRepository: TimelineRepository,
    private val exportManager: TimelineExportManager,
    private val backupManager: BackupManager,
    private val monthlyBackupManager: MonthlyBackupManager,
    private val clock: AppClock
) : DropboxContent {

    override suspend fun today(): LocalDate = timelineRepository.today(clock.zone())

    override suspend fun firstRecordedDate(): LocalDate? = timelineRepository.firstRecordedDate(clock.zone())

    override suspend fun isFinal(date: LocalDate): Boolean =
        timelineRepository.resolveDay(date, clock.zone()).isFinal(clock.millis())

    override suspend fun revisedDaysSince(since: Long): List<Pair<LocalDate, Long>> =
        timelineRepository.revisedDaysSince(since).map { LocalDate.ofEpochDay(it.localDate) to (it.revisedAt ?: 0L) } +
            // 場所の名前・種類・住所を変えたときも、その場所に滞在した日の JSON が変わる
            timelineRepository.daysWithPlacesChangedSince(since).map { LocalDate.ofEpochDay(it.localDate) to it.revisedAt }

    override suspend fun writeDay(date: LocalDate, target: File): Boolean =
        exportManager.writeDayJson(date, target).let { it.visits > 0 || it.trips > 0 }

    override suspend fun writeBackup(target: File) {
        target.outputStream().use { backupManager.create(it) }
        // 送る前に、復元するときと同じように確かめる（壊れたものを送らない・残す数に数えない）
        backupManager.verify(target)?.let { throw IOException(txt(R.string.there_was_a_problem_with_the_backup_that, it)) }
    }

    override suspend fun sendMonthly(
        target: MonthlyTarget,
        readLedger: () -> MonthlyLedger,
        writeLedger: (MonthlyLedger) -> Unit,
        maxMonths: Int,
        check: suspend () -> Unit
    ) = monthlyBackupManager.run(target, readLedger, writeLedger, maxMonths, check)

    override fun backupFileName(): String = BackupFormat.fileName(clock.millis(), clock.zone())
}
