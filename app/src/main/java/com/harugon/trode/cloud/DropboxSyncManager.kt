package com.harugon.trode.cloud

import android.content.Context
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.backup.BackupFormat
import com.harugon.trode.backup.BackupLayout
import com.harugon.trode.backup.MonthFile
import com.harugon.trode.backup.MonthlyBackupManager
import com.harugon.trode.backup.MonthlyFormat
import com.harugon.trode.backup.MonthlyTarget
import com.harugon.trode.backup.PendingRestore
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** 認可の情報から [DropboxStorage] を作る（テストでは偽物を返す） */
fun interface DropboxStorageFactory {
    fun create(credential: String): DropboxStorage
}

sealed interface DropboxSyncResult {
    data object NotConnected : DropboxSyncResult

    /** フルバックアップも日ごとの JSON も選ばれていない */
    data object NothingSelected : DropboxSyncResult

    /**
     * @property days 新しく送った日ごとの JSON の数
     * @property revisedDays 送った後に直したので送り直した日の数
     * @property fullBackup フルバックアップを送った
     * @property hasMore 1回の上限で送りきれず、次に回した日か月がある
     * @property fullPending 月ごとのバックアップを送りきれていない（続きでもフルバックアップを送る）
     */
    data class Done(
        val days: Int, val revisedDays: Int, val fullBackup: Boolean, val hasMore: Boolean, val fullPending: Boolean = false
    ) : DropboxSyncResult

    data class Failed(val failure: DropboxFailure) : DropboxSyncResult

    /** 送っている途中で接続を切った・つなぎ直した */
    data object Stopped : DropboxSyncResult
}

/** Dropbox に送れるビルドか（アプリのキーを入れてビルドしたか。テストでは差し替える） */
fun interface DropboxAvailability {
    fun isAvailable(): Boolean
}

/**
 * Dropbox のアプリ専用のフォルダ（アプリ/Trode）に、端末ごとのフォルダを作って送る
 *
 * ```
 * /devices/<端末>/days/<年>/<日付>.json             … 日ごとの JSON（エクスポートの JSON と同じ形。確定した日を1日1ファイル）
 * /devices/<端末>/backups/trode-backup-<日時>.zip … フルバックアップ（「バックアップから復元」で戻せる。新しい [DropboxConfig.keep] 個を残す）
 * /devices/<端末>/monthly/                           … 月ごとに分けたフルバックアップ（[BackupLayout.MONTHLY]。形は [MonthlyFormat]）
 * ```
 *
 * 端末ごとに分けるので、同じ Dropbox に何台からつないでも、互いのファイルを上書き・削除しない
 * （[DropboxSettingsStore.deviceFolder]）。
 *
 * - 日ごとの JSON: 記録の最初の日から、確定した日（翌日になって十分に経った日）を古い順に送る。
 *   滞在も移動もない日は作らない。送った後に中身を直した日（移動手段の修正・場所の統合・場所の名前の変更など）は
 *   送り直す（上書き。Dropbox に前の版が残る）。直した日・新しい日を合わせて、1回に [MAX_DAYS_PER_RUN] 日まで
 *   （残りは続けて送る: [DropboxSyncResult.Done.hasMore]）。直した日は直した順に送り、送れたところまでを覚える
 * - フルバックアップ: 前に送ってから [FULL_INTERVAL_MS] 経っていれば（「今すぐ送る」なら必ず）作って送る。
 *   アプリの中で作って確かめてから送るので、壊れたものは送らない。日ごとの JSON で失敗しても送る。
 *   月ごとに分けるときは、変わった月と本体だけを送る（はじめは [MAX_MONTHS_PER_RUN] か月ずつ続けて送る）
 *
 * 失敗したら、次は続きから送る。送っている途中で接続を切った・つなぎ直したら、次の1件の前に止める。
 */
@Singleton
class DropboxSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DropboxSettingsStore,
    private val content: DropboxContent,
    private val storageFactory: DropboxStorageFactory,
    private val availability: DropboxAvailability,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "DropboxSyncManager"
        const val MAX_DAYS_PER_RUN = 90

        /** 1回に送る月の数（1回の作業は10分までなので、過去の月は分けて送る） */
        const val MAX_MONTHS_PER_RUN = 6

        /** フルバックアップの間隔（1日1回の定期実行が少し早く動いても飛ばさないよう、24時間より短くする） */
        const val FULL_INTERVAL_MS = 20L * 60 * 60 * 1000

        fun deviceRoot(device: String): String = "/devices/$device"
        fun backupsFolder(device: String): String = "${deviceRoot(device)}/backups"
        fun monthlyFolder(device: String): String = "${deviceRoot(device)}/monthly"
        fun dayPath(device: String, date: LocalDate): String = "${deviceRoot(device)}/days/${date.year}/$date.json"

        /**
         * 端末のフォルダのフルバックアップのうち、消すもの（名前の新しい順に [keep] 個を残す）
         *
         * このフォルダはアプリだけが書き込む場所（アプリ専用のフォルダの、この端末のフォルダ）で、
         * 名前は作った日時なので、名前の順が作った順になる。ほかの名前のファイルは消さない。
         */
        fun oldBackups(names: List<String>, keep: Int): List<String> =
            names.filter { it.startsWith(BackupFormat.FILE_PREFIX) && it.endsWith(".zip") }.sortedDescending().drop(keep)
    }

    private val mutex = Mutex()

    /** 結果は設定（[DropboxSettingsStore.recordResult]）にも書く */
    suspend fun sync(forceFull: Boolean = false): DropboxSyncResult = withContext(Dispatchers.IO) {
        mutex.withLock { syncOnce(forceFull) }
    }

    private class Stop : Exception()

    /** 送っている途中で、月ごとのフルバックアップをやめた */
    private class FullTurnedOff : Exception()

    private suspend fun syncOnce(forceFull: Boolean): DropboxSyncResult {
        // アプリのキーを入れずにビルドしたものでは、前の認可が残っていても送らない
        if (!availability.isAvailable()) return DropboxSyncResult.NotConnected
        // バックアップから復元した後なら、送った進み具合を最初からにする（記録が入れ替わり、送った日の印が合わない）
        PendingRestore.lastRestore(context)?.let { store.onRestored(it.first, clock.millis()) }
        val generation = store.generation()
        val config = store.config.value
        val credential = store.credential() ?: return DropboxSyncResult.NotConnected
        if (!config.fullBackup && !config.dailyJson) return DropboxSyncResult.NothingSelected
        val device = store.deviceFolder()

        val work = File(context.cacheDir, "dropbox").apply { deleteRecursively(); mkdirs() }
        return try {
            val storage = storageFactory.create(credential)
            suspend fun checkCurrent() {
                currentCoroutineContext().ensureActive()
                if (!store.isCurrent(generation)) throw Stop()
            }

            var days = 0
            var revised = 0
            var hasMore = false
            var dailyFailure: Exception? = null
            // 送っている途中で日ごとの JSON をオフにしたら、次の1件から送らない（送った分の進み具合は残る）
            fun dailyStillOn() = store.config.value.dailyJson
            if (config.dailyJson) try {
                run daily@{
                    val file = File(work, "day.json")
                    val cursor = store.dayCursor()
                    var budget = MAX_DAYS_PER_RUN

                    // 送った後に直した日（次に送る日より前の日だけ。後の日はこれから送る）
                    if (cursor != null) {
                        // 日ごとに、いちばん後に直した時刻で並べる（直した順に送り、送れたところまでを覚える）
                        val revisions = content.revisedDaysSince(store.revisionsCheckedAt())
                            .groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
                            .entries.sortedWith(compareBy({ it.value }, { it.key }))
                        for ((index, entry) in revisions.withIndex()) {
                            val (date, at) = entry
                            if (date.isBefore(cursor)) {
                                if (budget <= 0) {
                                    hasMore = true
                                    return@daily
                                }
                                checkCurrent()
                                if (!dailyStillOn()) return@daily
                                // 直して滞在も移動もなくなった日も、前に送ったものを置き換えるため送る
                                content.writeDay(date, file)
                                storage.upload(dayPath(device, date), file)
                                revised++
                                budget--
                            }
                            // 同じ時刻に直した日をすべて送ってから、印を進める
                            if (revisions.getOrNull(index + 1)?.value != at && !store.setRevisionsCheckedAt(at, generation)) throw Stop()
                        }
                    }

                    // まだ送っていない確定した日
                    val today = content.today()
                    var date = cursor ?: content.firstRecordedDate() ?: today
                    while (!date.isAfter(today) && content.isFinal(date)) {
                        if (budget <= 0) {
                            hasMore = true
                            break
                        }
                        checkCurrent()
                        if (!dailyStillOn()) return@daily
                        if (content.writeDay(date, file)) {
                            storage.upload(dayPath(device, date), file)
                            days++
                        }
                        if (!store.advanceDayCursor(date, generation)) throw Stop()
                        date = date.plusDays(1)
                        budget--
                    }
                }
            } catch (e: Stop) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 日ごとの JSON で失敗しても、フルバックアップは送る（結果は失敗として残し、次は続きから送る）
                dailyFailure = e
            }

            var full = false
            var fullPending = false
            val fullDue = config.fullBackup && (forceFull || clock.millis() - config.lastFullAt >= FULL_INTERVAL_MS)
            if (fullDue && config.layout == BackupLayout.MONTHLY) {
                try {
                    val outcome = content.sendMonthly(
                        DropboxMonthlyTarget(storage, monthlyFolder(device)),
                        readLedger = store::monthlyLedger,
                        writeLedger = { if (!store.saveMonthlyLedger(it, generation)) throw Stop() },
                        maxMonths = MAX_MONTHS_PER_RUN,
                        check = {
                            checkCurrent()
                            if (store.config.value.let { !it.fullBackup || it.layout != BackupLayout.MONTHLY }) throw FullTurnedOff()
                        }
                    )
                    if (outcome is MonthlyBackupManager.Outcome.Done) {
                        store.recordFullBackup(clock.millis(), generation)
                        full = true
                    } else {
                        fullPending = true
                        hasMore = true
                    }
                } catch (e: FullTurnedOff) {
                    // 送っている途中でオフにした・分け方を変えたら、次の1か月から送らない（送った分は残る）
                }
            } else if (fullDue) {
                val file = File(work, "backup.zip")
                content.writeBackup(file)
                checkCurrent()
                // 作っている間にフルバックアップをオフにしたら送らない
                if (store.config.value.fullBackup) {
                    val folder = backupsFolder(device)
                    storage.upload("$folder/${content.backupFileName()}", file)
                    store.recordFullBackup(clock.millis(), generation)
                    full = true
                    // 古いものを消す（この端末のフォルダの、この形の名前のファイルだけ。消せなくても、送れたことは変わらない）
                    try {
                        checkCurrent()
                        for (name in oldBackups(storage.listFileNames(folder), config.keep)) {
                            checkCurrent()
                            storage.delete("$folder/$name")
                        }
                    } catch (e: DropboxFailure) {
                        Log.w(TAG, "古いフルバックアップを消せませんでした", e)
                    }
                }
            }

            checkCurrent()
            dailyFailure?.let { throw it }
            store.recordResult(clock.millis(), null, message(days, revised, full, hasMore), generation)
            DropboxSyncResult.Done(days, revised, full, hasMore, fullPending)
        } catch (e: Stop) {
            DropboxSyncResult.Stopped
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = SdkDropboxStorage.describe(e)
            Log.w(TAG, "Dropbox に送れませんでした: ${failure.message}", e)
            store.recordResult(clock.millis(), failure.message, null, generation)
            DropboxSyncResult.Failed(failure)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun message(days: Int, revised: Int, full: Boolean, hasMore: Boolean): String {
        val parts = buildList {
            if (days > 0) add("日ごとの JSON を ${days}日分")
            if (revised > 0) add(txtCount(R.plurals.edited_days, revised, revised))
            if (full) add(txt(R.string.a_full_backup))
        }
        val sent = if (parts.isEmpty() && hasMore) txt(R.string.sent_backups_of_past_months) else if (parts.isEmpty()) txt(R.string.nothing_new_to_send) else parts.joinToString(txt(R.string.list_separator)) + txt(R.string.sent)
        return if (hasMore) txt(R.string.still_sending_more, sent) else sent
    }
}

/** Dropbox の [folder] に、月ごとのバックアップを置く */
internal class DropboxMonthlyTarget(private val storage: DropboxStorage, private val folder: String) : MonthlyTarget {
    override suspend fun list(): Map<String, Long?> = storage.listFiles(folder)

    override suspend fun put(name: String, file: File): String {
        // 届いた中身は upload が確かめる
        storage.upload("$folder/$name", file)
        return name
    }

    /** 送った中身は届いたときに確かめてある（ダウンロードの権限は求めていないので、読み直さない） */
    override suspend fun intact(file: MonthFile): Boolean = true

    override suspend fun delete(name: String) = storage.delete("$folder/$name")
}
