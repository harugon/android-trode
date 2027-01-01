package com.harugon.trode.timeline

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import com.harugon.trode.R
import com.harugon.trode.data.local.ActivityDao
import com.harugon.trode.data.local.AppDatabase
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.PressureSampleStore
import com.harugon.trode.diagnostics.StepSampleStore
import com.harugon.trode.diagnostics.WifiTrialStore
import com.harugon.trode.data.local.EditHistoryDao
import com.harugon.trode.data.local.EditHistoryEntity
import com.harugon.trode.data.local.EventGeocodeDao
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.getDayLocations
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.data.local.PhotoOverrideDao
import com.harugon.trode.data.local.PhotoOverrideEntity
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.TimelineSnapshotDao
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.importer.ImportedRecord
import com.harugon.trode.importer.ImportedRecords
import com.harugon.trode.photos.CityImageFetcher
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.tracker.PendingRecords
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 移動の直し方（[TimelineMaterializer.correctTrip]）
 *
 * @property mode 移動手段（null なら修正を消して自動判定に戻す）
 * @property changeMode 移動手段の修正を変えるか（乗り物だけを直すときは false）
 * @property vehicle 乗り物（null なら手直しを消して地図との照合の結果に戻す）
 * @property changeKind 乗り物の手直しを変えるか
 */
data class TripCorrection(
    val mode: MovementMode?,
    val changeMode: Boolean,
    val vehicle: ChosenVehicle? = null,
    val changeKind: Boolean = false
)

/**
 * 取り込んだ数（[TimelineMaterializer.importDays]）
 *
 * @property recordedDays この端末の記録があるため取り込まなかった日
 */
data class ImportedCount(val days: Int = 0, val recordedDays: Int = 0, val visits: Int = 0, val trips: Int = 0) {
    operator fun plus(other: ImportedCount) =
        ImportedCount(days + other.days, recordedDays + other.recordedDays, visits + other.visits, trips + other.trips)
}

/**
 * タイムラインの確定処理
 *
 * 1日分のタイムラインを計算し、次のことを行う:
 * - 滞在を場所（places）に割り当て、未知の場所は新しく作る
 * - 日付ごとの訪問（visits）を保存する（自宅・職場の推定と「よく行く場所」の材料）
 * - 確定した日（日付が変わって4時間後）は判定結果を保存する（timeline_days / timeline_items）。
 *   以後その日は計算し直さず、判定の設定やエンジンを変えても黙って変わらない
 * - 新しい場所の住所と周辺施設の名前を補完し、自宅・職場を推定する
 *
 * 画面の読み取り（TimelineRepository.observeDay）の中で行うと、アプリで開いた日にしか場所が作られず、
 * Webhook で送る日や自宅・職場の推定に抜けが出る。そこで確定処理はここに集め、画面を開いているかどうかに関係なく、次のきっかけで動かす:
 * - 定期処理（TimelineMaintenanceWorker → catchUp）: 記録の最初の日から今日まで + 作り直しが必要な日
 * - Webhook の送信・エクスポートの前（ensureMaterialized）
 * - 画面で表示中の日（request）: 画面は読むだけで、確定はここに頼む。結果は DB の更新として画面に届く
 *
 * 判定結果・ユーザーの編集・記録の削除の書き込みは、すべてここで行う（TimelineRepository は読み取りと、
 * ここへの依頼の窓口）。ユーザーの編集は編集の記録（edit_history）にも残し、undo で取り消せる。書き込みは writeMutex で直列化し（同じ場所が重複して作られないようにする）、
 * 複数のテーブルにまたがる書き込みは1つのトランザクションにする（途中でプロセスが落ちても食い違わない）。
 * 他のアプリから取り込んだ記録の保存と取り消し（importDays・removeImported）も、場所・訪問・確定した日と食い違わないよう、ここで行う。
 * 記録側（raw_locations / activity_events の追記）だけは PersistenceWriter が書く。
 */
@Singleton
class TimelineMaterializer @Inject constructor(
    @ApplicationContext context: Context,
    private val db: AppDatabase,
    private val locationDao: LocationDao,
    private val activityDao: ActivityDao,
    private val placeDao: PlaceDao,
    private val snapshotDao: TimelineSnapshotDao,
    private val eventGeocodeDao: EventGeocodeDao,
    private val editHistoryDao: EditHistoryDao,
    private val photoOverrideDao: PhotoOverrideDao,
    private val diagnosticsDao: DiagnosticsDao,
    private val stepSampleStore: StepSampleStore,
    private val pressureSampleStore: PressureSampleStore,
    private val placeGeocoder: PlaceGeocoder,
    private val placePoiNamer: PlacePoiNamer,
    private val settingsStore: TimelineSettingsStore,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock,
    private val cityImages: CityImageFetcher,
    private val placeMatching: PlaceMatching,
    private val wifiTrialStore: WifiTrialStore,
    private val pendingRecords: PendingRecords = PendingRecords()
) {
    companion object {
        private const val TAG = "TimelineMaterializer"

        /** 自宅・職場推定の再実行間隔 */
        private const val INFERENCE_INTERVAL_MS = 10 * 60 * 1000L

        /** 自宅・職場推定に使う期間 */
        private const val INFERENCE_WINDOW_MS = 30L * 24 * 60 * 60 * 1000L

        /** 画面からの急がない依頼を、同じ日について受け付ける最短間隔 */
        private const val REQUEST_INTERVAL_MS = 60 * 1000L

        /** 計算中に記録の削除が重なったとき、送信前の確定処理をやり直す回数 */
        private const val ENSURE_ATTEMPTS = 3

        /** 飛んでいる間に確定した日を探す日数（日付変更線をまたぐ便でも、着くのは2日後まで） */
        private const val FLOWN_DAYS = 3L

        private const val PREFS_NAME = "timeline_materializer"

        /** 定期処理がまだ見ていない最初の日（epochDay）。これより前の日は確定して保存済み */
        private const val KEY_NEXT_DAY = "next_day"

        /** 記録を削除したあとに残る、取り込んだ区間の最短の長さ（これより短い切れ端は残さない） */
        private const val MIN_IMPORTED_FRAGMENT_MS = 60 * 1000L
    }

    private val writeMutex = Mutex()

    /** 定期処理と続きの処理が重なっても、同じ日を二重に処理しない */
    private val catchUpMutex = Mutex()

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 日付ごとに最後に保存した訪問の内容（同じ内容の書き込みを省く） */
    private val persistedSignatures = ConcurrentHashMap<Long, String>()

    /** 画面からの依頼: 処理中の日・処理中にもう一度頼まれた日・最後に処理した時刻（日付の epochDay で持つ） */
    private val inFlight = ConcurrentHashMap.newKeySet<Long>()
    private val rerun = ConcurrentHashMap.newKeySet<Long>()
    private val lastRequestRun = ConcurrentHashMap<Long, Long>()

    @Volatile
    private var lastInferenceAt = 0L

    /**
     * 記録の削除・全削除・作り直し・滞在の修正（取り消しを含む）のたびに進める世代（writeMutex の中で書き換える）
     *
     * 確定処理は元データの読み込みと計算をロックの外で行うため、その間に記録が削除されたり滞在の修正が
     * 変わったりすると、古い計算結果から場所・訪問・確定した日を作り直してしまう（確定した日は以後計算し直さないので、
     * 削除した滞在や取り消した修正が残り続ける）。計算の前に世代を控え、保存の直前に変わっていたら保存をやめる
     * （日は作り直し待ちのまま残り、次の確定処理で今の記録と修正から作り直す）。
     */
    @Volatile
    private var generation = 0L

    /**
     * ユーザーが記録を削除した回数（writeMutex の中で書き換える）
     *
     * 取り込みは何年分もの日を少しずつ書き込むので、その間に記録を削除すると、続きの取り込みが消した記録を元に戻してしまう。
     * 取り込みは始めたときの回数を控え、書き込むたびに変わっていないか確かめる（[importDays]）。
     */
    @Volatile
    private var deletions = 0L

    /** 取り込みを始める前に控える（[importDays] に渡す） */
    fun deletionCount(): Long = deletions

    /** テスト用: 計算を終えて保存する直前に呼ぶ（その間に削除が起きる競合を再現する） */
    @VisibleForTesting
    internal var beforeWriteForTest: (suspend (dayStart: Long) -> Unit)? = null

    /**
     * 1日分を確定させる
     *
     * 保存済み（作り直し不要）の日は何もしない。確定した日は判定結果を保存する。
     * 日の区切りは保存した日に合わせる（DayBoundaries。タイムゾーンが変わっても、確定した日を作り直さない）。
     * 重い計算を含むので、呼び出し元のスレッドでは行わない（メインスレッドから呼んでよい）。
     *
     * @param zone 日の区切りを決めるタイムゾーン（保存した日があれば、その区切りが優先する）
     * @return 処理を終えたか。計算中に記録の削除・作り直しが起きて保存をやめたときは false
     */
    suspend fun materialize(date: LocalDate, zone: ZoneId): Boolean {
        val startGeneration = generation
        val now = clock.millis()
        val resolved = snapshotDao.resolveDay(date, zone)
        if (resolved.usable) return true

        val dayStart = resolved.day.start
        val dayEnd = resolved.day.end
        // 取り込んだ日は、取り込んだ区間から組み立てる（この端末の記録と混ざらない。ImportedTimeline）
        val imported = db.importedSegmentDao().getBetween(dayStart, dayEnd)
        // 滞在の修正・記録の削除で作り直す日は、作ったときの設定で作り直す
        val params = when {
            imported.isNotEmpty() -> ImportedTimeline.PARAMS
            else -> resolved.fixedParams ?: settingsStore.params.value
        }
        val loadStart = dayStart - TimelineConfig.DAY_LOOKBACK_MS
        val loadEnd = dayEnd + TimelineConfig.DAY_LOOKAHEAD_MS
        val locations = locationDao.getDayLocations(loadStart, loadEnd)
        val activities = activityDao.getActivitiesBetween(loadStart, loadEnd)
        val coarse = locationDao.getCoarseLocations(loadStart, loadEnd, TimelineConfig.COARSE_MAX_ACCURACY_M)
        val visitCorrections = snapshotDao.getVisitCorrections(dayStart, dayEnd)
        // 移動手段の修正は保存した判定の上に重ねるだけだが、歩数で徒歩を見直すのは修正のない時間帯だけにする（画面と同じ）
        val modeCorrections = snapshotDao.getCorrections(dayStart, dayEnd)
        val steps = StepEvidence.load(diagnosticsDao, loadStart, loadEnd)
        val pressure = PressureEvidence.load(pressureSampleStore, loadStart, loadEnd)
        val wifi = placeMatching.wifi.held(TimeRange(dayStart, dayEnd))
        val segments = withContext(Dispatchers.Default) {
            val built = if (imported.isNotEmpty()) ImportedTimeline.build(imported, locations, dayStart, dayEnd) else TimelineEngine.build(
                locations = locations.recorded(),
                activities = activities,
                rangeStart = dayStart,
                rangeEnd = dayEnd,
                now = now,
                params = params,
                coarseLocations = coarse,
                steps = steps,
                modeCorrections = modeCorrections,
                pressure = pressure,
                wifi = wifi
            )
            VisitCorrections.apply(built, visitCorrections, dayStart, dayEnd)
        }
        val isFinal = TimelineDay.isFinal(dayEnd + 1, now)
        beforeWriteForTest?.invoke(dayStart)
        // 保存した日を作り直すときは、区切りを決めたタイムゾーンもそのまま残す
        val dayZone = resolved.saved?.zone(zone) ?: zone
        return writeDay(resolved.day, dayZone, segments, now, if (isFinal) params else null, startGeneration, imported.isNotEmpty())
    }

    /**
     * 指定した日を確定させる（保存済みの日は飛ばす）
     *
     * Webhook の送信・エクスポートの前に呼び、場所の一覧に新しい場所が揃った状態にする。
     */
    suspend fun ensureMaterialized(days: List<TimelineDay>, zone: ZoneId) {
        for (day in days) {
            // 計算中に記録が削除されたときは、残った記録で計算し直す
            var attempts = 0
            while (!materialize(day.date, zone) && ++attempts < ENSURE_ATTEMPTS) continue
        }
    }

    /**
     * 記録の最初の日から今日まで、まだ確定処理をしていない日を進める（定期処理から呼ぶ）
     *
     * 確定した日（日付が変わって4時間たった日）は保存して先へ進め、
     * まだ変わりうる日（今日・明け方の昨日）は毎回処理し直す。
     * その後、作り直しが必要な日（記録の削除・「過去の日にも適用」）を作り直す。
     *
     * @param maxDays 1回で処理する最大日数（長い記録が残っているときは次回に続ける）
     * @return まだ処理していない日が残っているか
     */
    suspend fun catchUp(maxDays: Int): Boolean = catchUpMutex.withLock {
        val zone = clock.zone()
        val today = clock.today(zone)
        var date = nextDay() ?: earliestDay(zone) ?: today

        var processed = 0
        while (!date.isAfter(today) && processed < maxDays) {
            val day = TimelineDay.of(date, zone)
            // 途中で記録が削除されたら、進み具合を書かずにやめる（次回に最初から確かめ直す）
            if (!materialize(date, zone)) return@withLock true
            processed++
            if (day.isFinal(clock.millis())) setNextDay(date.plusDays(1))
            date = date.plusDays(1)
        }
        var hasMore = !date.isAfter(today)
        markFlownDays()

        val budget = maxDays - processed
        if (budget > 0) {
            val stale = snapshotDao.getStaleDays(budget)
            for (day in stale) {
                // 作ったときの区切りで作り直す
                if (!materialize(LocalDate.ofEpochDay(day.localDate), day.zone(zone))) return@withLock true
            }
            processed += stale.size
            if (stale.size == budget) hasMore = true
        } else {
            hasMore = true
        }

        // 古い日をまとめて処理したときは、訪問が揃ってから推定し直す
        if (processed > 1) inferCategories(clock.millis())
        Log.d(TAG, "確定処理: ${processed}日分（続きあり=$hasMore）")
        hasMore
    }

    /**
     * 飛んでいる間・沖にいる間に確定した日を、着いてから作り直すようにする
     *
     * 日は終わって4時間たつと確定するので、夜に出る長距離便では、着陸の前に出発の日が確定し、飛行機に乗ったことが残らない。
     * 最後の点の後、確定してから届いた点までが飛行機・船の離れ方なら作り直す。作り直した日は、着いた時刻より後に作ったことになるので、
     * 繰り返さない。
     */
    private suspend fun markFlownDays() {
        val today = clock.today().toEpochDay()
        for (day in snapshotDao.getDaysByLocalDate(today - FLOWN_DAYS, today)) {
            val last = locationDao.getAdoptedBefore(day.dayEnd + 1)?.takeIf { it.fixTime >= day.dayStart } ?: continue
            val next = locationDao.getAdoptedAfter(day.dayEnd) ?: continue
            if (next.fixTime > day.builtAt && (Flights.mayBeFlight(last, next) || Voyages.mayBeAtSea(last, next))) snapshotDao.markStale(day.dayStart, day.dayStart)
        }
    }

    /**
     * 画面で表示中の日の確定を頼む（結果を待たない）
     *
     * 画面は読むだけにし、場所の作成や訪問の保存はここで行う。終わると場所・訪問・保存した日の更新が
     * 画面の Flow に届く。同じ日の依頼が重なったら1回にまとめる。
     *
     * @param urgent まだ場所のない滞在がある・確定した日がまだ保存されていないなど、すぐ処理したいとき。
     *               false なら同じ日について1分に1回までにする（表示の更新のたびに計算し直さない）
     */
    fun request(date: LocalDate, zone: ZoneId, urgent: Boolean) {
        val key = date.toEpochDay()
        val now = clock.millis()
        if (!urgent && now - (lastRequestRun[key] ?: 0L) < REQUEST_INTERVAL_MS) return
        if (!inFlight.add(key)) {
            if (urgent) rerun.add(key)
            return
        }
        applicationScope.launch {
            try {
                do {
                    rerun.remove(key)
                    lastRequestRun[key] = clock.millis()
                    materialize(date, zone)
                } while (rerun.remove(key))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "確定処理に失敗: ${e.message}", e)
            } finally {
                inFlight.remove(key)
                // ループを抜けた直後に届いた依頼を取りこぼさない
                if (rerun.remove(key)) request(date, zone, urgent = true)
            }
        }
    }

    /**
     * 書き込みを、確定処理と重ならないように1つのトランザクションで行う
     *
     * 呼び出し元のキャンセル（画面を閉じた等）で途中までにならないよう、始めたら最後まで行う。
     */
    private suspend fun <T> write(block: suspend () -> T): T = withContext(NonCancellable) {
        writeMutex.withLock {
            try {
                db.withTransaction { block() }
            } catch (e: Exception) {
                // ロールバックされたので、トランザクションの中で控えた「保存済みの訪問」は当てにならない
                persistedSignatures.clear()
                throw e
            }
        }
    }

    /** 記録を消す書き込み（待っている記録を DB に書く処理と重ならないようにする） */
    private suspend fun writeDeletion(block: suspend () -> Unit) = pendingRecords.exclusive { write(block) }

    /**
     * 場所の住所・施設名を補完する（裏で行い、結果は場所の更新として届く）
     */
    fun ensurePlaceDetails(places: Collection<PlaceEntity>) {
        placeGeocoder.ensureAddresses(places)
        placePoiNamer.ensurePoiNames(places)
    }

    /**
     * 手動設定の変更を即座に自動推定へ反映する
     *
     * 他の場所に残った古い自動推定（例: 手動で別の場所を自宅にしたのに、
     * 以前の推定で「自宅」のままの場所）を消すため、間隔制限なしで再推定する。
     */
    suspend fun rerunInference() {
        inferCategories(clock.millis())
    }

    /**
     * 移動手段を修正する（[mode] が null なら修正を消して自動判定に戻す）
     *
     * 確定した日の修正は、その日の中身が変わったものとして記録する（Webhook が送り直す）。
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctMode(startTime: Long, endTime: Long, mode: MovementMode?): Long =
        correctTrip(startTime, endTime, TripCorrection(mode = mode, changeMode = true))

    /**
     * 移動手段と乗り物（電車・車など）を1つの編集として直す（取り消すと、どちらも直す前に戻る）
     *
     * 乗り物の手直しは、範囲の大半が重なる手直しを置き換える（TripRoutes.matchingCorrections）。
     * 乗り物だけを直したときも、送る・書き出す手段の名前（modeLabel）が変わるので、その日の中身が変わったものとして記録する。
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctTrip(
        startTime: Long, endTime: Long, correction: TripCorrection, beforeLabel: String? = null
    ): Long = write {
        val now = clock.millis()
        val mode = correction.mode
        val before = if (correction.changeMode) snapshotDao.getCorrections(startTime, endTime) else emptyList()
        // 時間帯の外の修正は残す。取り消しで戻すのは内側だけ。
        val addedId = if (correction.changeMode) {
            snapshotDao.cutCorrections(startTime, endTime)
            mode?.let {
                snapshotDao.insertCorrection(ModeCorrectionEntity(startTime = startTime, endTime = endTime, mode = it.name, createdAt = now))
            }
        } else null
        val kindDao = db.vehicleKindCorrectionDao()
        val kindBefore = if (correction.changeKind) {
            TripRoutes.matchingCorrections(kindDao.getOverlapping(startTime, endTime), startTime, endTime)
        } else {
            emptyList()
        }
        if (kindBefore.isNotEmpty()) kindDao.deleteByIds(kindBefore.map { it.correctionId })
        val kindAddedId = correction.vehicle?.takeIf { correction.changeKind }?.let {
            kindDao.insert(VehicleKindCorrectionEntity(startTime = startTime, endTime = endTime, kind = it.storedName, createdAt = now))
        }
        if (correction.changeMode || correction.changeKind) snapshotDao.markRevised(startTime, endTime, now)
        val time = EditHistory.timeRangeLabel(startTime, endTime, clock.zone())
        val label = correction.vehicle?.label ?: mode?.label
        record(
            EditKind.CORRECT_MODE,
            "$time　${beforeLabel ?: txt(R.string.trip_2)} → ${label ?: txt(R.string.the_apps_result)}",
            EditPayload.CorrectMode(
                range = TimeRange(startTime, endTime),
                before = before.map {
                    ModeCorrectionData.of(it.copy(startTime = maxOf(startTime, it.startTime), endTime = minOf(endTime, it.endTime)))
                },
                addedId = addedId,
                modeChanged = correction.changeMode,
                kindChanged = correction.changeKind,
                kindBefore = kindBefore.map(VehicleKindCorrectionData::of),
                kindAddedId = kindAddedId
            ),
            now
        )
    }

    /**
     * 滞在を直す（分ける・つなげる・時刻を直す・別の場所にする・移動の一部にする・自動判定に戻す）
     *
     * [range] に重なる既存の修正は範囲の外に切り詰め、[corrections] を加える（空なら範囲の修正を消すだけ）。
     * 確定した日は、作ったときの設定で作り直す（作り直すまでは計算した結果を表示する）。
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctVisits(range: TimeRange, corrections: List<VisitCorrectionEntity>, summary: String): Long =
        correctVisits(listOf(VisitEdit(range, corrections)), summary)

    /**
     * 離れた滞在 [edits] をまとめて直す（1件の編集として記録し、まとめて取り消せる。範囲は重ならないこと）
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun correctVisits(edits: List<VisitEdit>, summary: String): Long {
        var touched = edits.map { it.range }
        val editId = write {
            val now = clock.millis()
            val existing = edits.flatMap { snapshotDao.getVisitCorrections(it.range.start, it.range.end) }.distinctBy { it.correctionId }
            // 1つの修正が2つの範囲にかかることがあるので、すべて当て終えてから、消すものと加えるものを決める
            val result = edits.fold(existing) { current, edit ->
                val (removed, kept) = EditHistory.trimOutside(current, edit.range)
                current - removed.toSet() + kept + edit.corrections.map { it.copy(correctionId = 0, createdAt = now) }
            }
            val removed = existing - result.toSet()
            if (removed.isNotEmpty()) snapshotDao.deleteVisitCorrectionsByIds(removed.map { it.correctionId })
            val added = snapshotDao.insertVisitCorrections(result.filter { it.correctionId == 0L })
            touched = touched + removed.map { TimeRange(it.startTime, it.endTime) }
            touched.forEach { snapshotDao.markStale(it.start, it.end) }
            // 直す前の修正で計算中の確定処理に、古い結果を保存させない
            generation++
            persistedSignatures.clear()
            record(
                EditKind.CORRECT_VISIT,
                summary,
                EditPayload.CorrectVisit(
                    TimeRange(touched.minOf { it.start }, touched.maxOf { it.end }), removed.map(VisitCorrectionData::of), added,
                    ranges = if (edits.size > 1) touched.distinct() else emptyList()
                ),
                now
            )
        }
        requestDays(touched)
        return editId
    }

    /**
     * 写真の紐付けを直す（[uris] の修正を消してから [add] を加える）
     *
     * 外す: EXCLUDE を加える。戻す・追加をやめる: 何も加えない。追加する: ATTACH を加える。
     *
     * @return 編集の記録の ID（取り消しに使う）
     */
    suspend fun editPhotos(uris: List<String>, add: List<PhotoOverrideEntity>, summary: String): Long = write {
        val now = clock.millis()
        val removed = uris.distinct().flatMap { photoOverrideDao.getForUri(it) }
        uris.distinct().forEach { photoOverrideDao.deleteForUri(it) }
        val added = add.map { photoOverrideDao.insert(it.copy(overrideId = 0, createdAt = now)) }
        record(EditKind.EDIT_PHOTOS, summary, EditPayload.EditPhotos(uris.distinct(), removed.map(PhotoOverrideData::of), added), now)
    }

    /**
     * この路線に乗った・この路線ではない・鉄道ではない、を決める
     *
     * 記録と判定した結果は変えないので、編集の記録には残さない（画面の「外した移動」から元に戻せる）。
     *
     * @param verdicts 路線ごとの答え（この路線ではない・こちらの路線だった、のように2つになることがある）
     * @return 残した決定の ID（元に戻すときに使う）
     */
    suspend fun decideRail(startTime: Long, endTime: Long, verdicts: List<RailVerdict>): List<Long> = write {
        val now = clock.millis()
        db.railDecisionDao().insertAll(
            verdicts.map { RailDecisionEntity(startTime = startTime, endTime = endTime, accepted = it.accepted, route = it.route, createdAt = now) }
        )
    }

    /** 鉄道の乗りつぶしで決めたことを消して、自動の判定に戻す */
    suspend fun clearRailDecisions(ids: List<Long>) = write { db.railDecisionDao().deleteByIds(ids) }

    /**
     * 確認の候補を「正しい」と確かめた印を付ける（同じ時間帯の古い印は入れ替える）
     *
     * 記録・判定・修正は変えないので、確定した日を作り直したり、Webhook に送り直したり、編集の記録に残したりしない
     * （「記録の確認」の画面で、確認済みのものを表示して候補に戻せる）。
     *
     * @return 付けた印の ID（場所が消されていて付けられなければ null）
     */
    suspend fun confirm(date: LocalDate, target: Confirmations.Target): Long? = write {
        val dao = db.confirmationDao()
        if (target.placeId?.let { placeDao.getPlace(it) == null } == true) return@write null
        val marks = dao.getBetween(target.start, target.end)
        // 「正しくない」とした場所を「正しい」に変えたときは、前の答えを残さない
        val denied = marks.filter { it.target == ConfirmationEntity.VISIT_NOT && target.target == ConfirmationEntity.VISIT && it.placeId == target.placeId && PlaceFeedback.covers(it, target.start, target.end) }
        dao.deleteByIds((Confirmations.replacedBy(target, marks) + denied).map { it.confirmationId })
        dao.insertAll(listOf(Confirmations.mark(target, date, clock.millis()))).single()
    }

    /**
     * [day] をまとめて「正しい」と確かめる（まとめて付けた印は [targets] に入れ替え、1つずつ付けた答えは残す）
     *
     * 1つずつ見たとは限らないので、ほかの日の場所の選び方には使わない（ConfirmationEntity.DAY_VISIT）。
     *
     * @param targets 確かめたときに画面にあった滞在・移動・候補（あとで判定が変わったことに気づけるよう、1つずつ残す）
     */
    suspend fun confirmDay(day: TimelineDay, targets: List<Confirmations.Target>) {
        write {
            val dao = db.confirmationDao()
            val now = clock.millis()
            dao.deleteForDate(day.date.toEpochDay())
            // 画面を開いたあとに消された場所の滞在には付けない
            val existing = targets.filter { t -> t.placeId?.let { placeDao.getPlace(it) != null } ?: true }
            // 1つずつ付けた答えは、今の判定と食い違うものだけを外す
            existing.forEach { t ->
                val replaced = Confirmations.replacedBy(t, dao.getBetween(t.start, t.end)).filterNot { Confirmations.matches(it, t) }
                dao.deleteByIds(replaced.map { it.confirmationId })
            }
            dao.insertAll(
                listOf(Confirmations.mark(Confirmations.Target(ConfirmationEntity.DAY, day.start, day.end), day.date, now)) +
                        existing.map { Confirmations.mark(Confirmations.ofDayMark(it), day.date, now) }
            )
        }
    }

    /**
     * 滞在 [range] の場所は [placeId] ではない、と決める（同じ滞在に付けた「正しい」は、1日まとめて付けたものも外す）
     *
     * 位置の近いほかの場所（なければ新しく作る場所）を当てはめ直し、次からの場所の選び方にも生かす（PlaceFeedback）。
     *
     * @return 元に戻すための控え（場所が消されていて決められなければ null）
     */
    suspend fun rejectPlace(date: LocalDate, range: TimeRange, placeId: Long): PlaceRejection? {
        val rejection = write {
            placeDao.getPlace(placeId) ?: return@write null
            val dao = db.confirmationDao()
            val marks = dao.getBetween(range.start, range.end)
            val target = Confirmations.Target(ConfirmationEntity.VISIT, range.start, range.end, placeId)
            // 1日まとめて付けた「正しい」も外す（1つの滞在に、食い違う答えを残さない）
            val replaced = (Confirmations.replacedBy(target, marks) + marks.filter { Confirmations.matches(it, target) }).distinct()
            // 同じ滞在に2つ付けない
            val same = marks.filter { it.target == ConfirmationEntity.VISIT_NOT && it.placeId == placeId && PlaceFeedback.covers(it, range.start, range.end) }
            dao.deleteByIds((replaced + same).map { it.confirmationId })
            val id = dao.insertAll(
                listOf(Confirmations.mark(Confirmations.Target(ConfirmationEntity.VISIT_NOT, range.start, range.end, placeId), date, clock.millis()))
            ).single()
            reassign(range)
            PlaceRejection(range, listOf(id), replaced)
        }
        if (rejection != null) requestDays(listOf(range))
        return rejection
    }

    /** 「正しくない」を取り消す（[rejection] で外した「正しい」も戻す） */
    suspend fun undoRejection(rejection: PlaceRejection) {
        write {
            val dao = db.confirmationDao()
            dao.deleteByIds(rejection.ids)
            dao.insertAll(rejection.replaced.filter { mark -> mark.placeId?.let { placeDao.getPlace(it) != null } ?: true }.map { it.copy(confirmationId = 0) })
            reassign(rejection.range)
        }
        requestDays(listOf(rejection.range))
    }

    /** 滞在の場所を当てはめ直させる（write の中で呼ぶ） */
    private suspend fun reassign(range: TimeRange) {
        snapshotDao.markStale(range.start, range.end)
        // 決める前の印で計算中の確定処理に、古い結果を保存させない
        generation++
        persistedSignatures.clear()
    }

    /** 確認済みの印を外して、候補に戻す */
    suspend fun clearConfirmations(ids: List<Long>) = write { db.confirmationDao().deleteByIds(ids) }

    /** [date] をまとめて確かめた印を外す（1つずつ付けた答えは残す） */
    suspend fun clearDayConfirmations(date: LocalDate) = write { db.confirmationDao().deleteForDate(date.toEpochDay()) }

    /**
     * メモを書く・直す・消す（本文もタグも空なら消す）
     *
     * 日・場所のメモは1つずつなので、すでにあればそれを直す。タイムラインの中身は変わらないので、
     * 確定した日を作り直したり、Webhook に送り直したりしない。
     *
     * @param note 新しく書くなら noteId は 0
     * @return 編集の記録の ID（取り消しに使う。何も変わらなければ null）
     */
    suspend fun saveNote(note: NoteEntity): Long? = write {
        val dao = db.noteDao()
        val now = clock.millis()
        if (note.target == NoteEntity.PLACE) {
            checkNotNull(note.placeId?.let { placeDao.getPlace(it) }) { txt(R.string.the_place_has_been_deleted) }
        }
        val before = (if (note.noteId != 0L) dao.get(note.noteId) else null) ?: when (note.target) {
            NoteEntity.DAY -> note.localDate?.let { dao.getForDay(it) }
            NoteEntity.PLACE -> note.placeId?.let { dao.getForPlace(it) }
            else -> null
        }
        val text = Notes.normalizeText(note.text)
        val tags = NoteTags.encode(NoteTags.plus(emptyList(), NoteTags.decode(note.tags)))
        val after = if (text.isEmpty() && tags.isEmpty()) null else note.copy(
            noteId = before?.noteId ?: note.noteId, text = text, tags = tags, createdAt = before?.createdAt ?: now, updatedAt = now
        )
        if (before == null && after == null) return@write null
        if (after != null && before == after.copy(updatedAt = before?.updatedAt ?: now)) return@write null
        val saved = if (after == null) {
            dao.delete(before!!.noteId)
            null
        } else {
            after.copy(noteId = dao.save(after))
        }
        fun quote(n: NoteEntity?) = n?.let { txt(R.string.quoted, Notes.excerpt(it)) } ?: txt(R.string.none)
        record(
            EditKind.EDIT_NOTE,
            "${noteLabel(saved ?: before!!)}　${quote(before)} → ${quote(saved)}",
            EditPayload.EditNote((saved ?: before!!).noteId, before?.let(NoteData::of), saved?.let(NoteData::of)),
            now
        )
    }

    /** 履歴の説明に使う、メモの付け先（例: 12/23 13:13〜14:26 市立中央図書館） */
    private fun noteLabel(note: NoteEntity): String = when (note.target) {
        NoteEntity.DAY -> txt(R.string.note_for, note.localDate?.let(LocalDate::ofEpochDay)?.let { "${it.monthValue}/${it.dayOfMonth}" }.orEmpty())
        NoteEntity.PLACE -> txt(R.string.note_for_2, note.label ?: PlaceEntity.UNKNOWN_PLACE_NAME)
        else -> listOfNotNull(EditHistory.timeRangeLabel(note.startTime ?: 0, note.endTime ?: 0, clock.zone()), note.label).joinToString(" ")
    }

    /**
     * 記録と一緒に消したメモを、編集の記録からも消す（write の中で呼ぶ）
     *
     * 編集の記録には直す前後の本文が入っている。残すと、記録を消したのに本文だけが履歴の画面とバックアップに残る。
     */
    private suspend fun forgetNoteEdits(deletion: EditPayload.DeleteRecords) {
        val ids = editHistoryDao.getByKind(EditKind.EDIT_NOTE.name).filter { edit ->
            (EditHistory.decode(edit) as? EditPayload.EditNote)?.sides?.any { it.deletedBy(deletion) } == true
        }.map { it.editId }
        if (ids.isNotEmpty()) editHistoryDao.deleteByIds(ids)
    }

    /**
     * 編集を取り消す
     *
     * 後の編集が同じものを直しているときは取り消さない（新しい編集から順に取り消してもらう）。
     */
    suspend fun undo(editId: Long): UndoResult {
        var touched = emptyList<TimeRange>()
        var places = false
        val result = write {
            val edit = editHistoryDao.get(editId) ?: return@write UndoResult.Blocked(txt(R.string.the_edit_record_wasnt_found))
            val check = EditHistory.check(edit, editHistoryDao.getActiveAfter(editId))
            if (check is UndoCheck.Blocked) return@write UndoResult.Blocked(check.reason, check.conflictId)
            val now = clock.millis()
            when (val payload = EditHistory.decode(edit)) {
                is EditPayload.EditPlace -> {
                    val place = placeDao.getPlace(payload.placeId) ?: return@write UndoResult.Blocked(txt(R.string.the_place_has_been_deleted))
                    // 後から変えた項目は残す（取り消すのはこの編集で変えたところだけ）
                    val nameKept = place.name == payload.afterName && place.externalPlace == payload.afterExternal
                    val name = if (nameKept) payload.beforeName else place.name
                    val external = if (nameKept) payload.beforeExternal else place.externalPlace
                    val category = if (place.category == payload.afterCategory) payload.beforeCategory else place.category
                    // 取り消し後に自宅・職場が重複しないか確かめる。
                    if (category != place.category || payload.clearedCategories.isNotEmpty()) {
                        val assignments = placeDao.getPlaces().map {
                            when {
                                it.placeId == place.placeId -> category
                                it.category == PlaceEntity.CATEGORY_NONE -> payload.clearedCategories[it.placeId]
                                else -> it.category
                            }
                        }
                        if (assignments.count { it == PlaceEntity.CATEGORY_HOME } > 1 ||
                            assignments.count { it == PlaceEntity.CATEGORY_WORK } > 1) {
                            return@write UndoResult.Blocked(txt(R.string.undo_the_newer_home_or_work_setting))
                        }
                    }
                    updateNameAndCategory(payload.placeId, name, category, external, now)
                    // 自動の施設名は、その後で変えていなければ戻す（使わないにしたなら消した施設名と画像を戻す）
                    when (payload.autoPoi?.dismissed) {
                        true -> if (place.poiDismissedAt != null) {
                            writeAutoPoi(payload.placeId, payload.autoPoi.removed ?: AutoPoiData(), dismissedAt = null, now = now)
                        }
                        false -> if (place.poiDismissedAt == null) setAutoPoiDismissed(place, dismiss = true, now = now)
                        null -> Unit
                    }
                    payload.clearedCategories.forEach { (id, previous) ->
                        val other = placeDao.getPlace(id) ?: return@forEach
                        if (other.category == PlaceEntity.CATEGORY_NONE) placeDao.updateCategory(id, previous, now)
                    }
                    places = true
                }
                is EditPayload.CorrectMode -> {
                    if (payload.modeChanged) {
                        snapshotDao.deleteCorrections(payload.range.start, payload.range.end)
                        // 対象範囲より広い行が含まれることがある。後続の編集と重なる部分は戻さない。
                        val restored = payload.before.mapNotNull {
                            val start = maxOf(it.startTime, payload.range.start)
                            val end = minOf(it.endTime, payload.range.end)
                            if (start < end) it.toEntity().copy(startTime = start, endTime = end) else null
                        }
                        if (restored.isNotEmpty()) snapshotDao.insertCorrections(restored)
                    }
                    if (payload.kindChanged) {
                        val kindDao = db.vehicleKindCorrectionDao()
                        payload.kindAddedId?.let { kindDao.deleteByIds(listOf(it)) }
                        payload.kindBefore.forEach { kindDao.insert(it.toEntity()) }
                    }
                    snapshotDao.markRevised(payload.range.start, payload.range.end, now)
                }
                is EditPayload.CorrectVisit -> {
                    if (payload.addedIds.isNotEmpty()) snapshotDao.deleteVisitCorrectionsByIds(payload.addedIds)
                    // 戻す修正の滞在先が、その後で消した場所なら、位置で当てはめ直す
                    if (payload.removed.isNotEmpty()) snapshotDao.insertVisitCorrections(payload.removed.map {
                        it.toEntity().copy(placeId = it.placeId?.takeIf { id -> placeDao.getPlace(id) != null })
                    })
                    payload.spans.forEach { snapshotDao.markStale(it.start, it.end) }
                    // 取り消す前の修正で計算中の確定処理に、古い結果を保存させない
                    generation++
                    persistedSignatures.clear()
                    touched = payload.spans
                }
                is EditPayload.EditPhotos -> {
                    payload.uris.forEach { photoOverrideDao.deleteForUri(it) }
                    if (payload.removed.isNotEmpty()) photoOverrideDao.insertAll(payload.removed.map { it.toEntity() })
                }
                is EditPayload.EditNote -> {
                    val before = payload.before
                    if (before == null) {
                        db.noteDao().delete(payload.noteId)
                    } else {
                        if (before.target == NoteEntity.PLACE && before.placeId?.let { placeDao.getPlace(it) } == null) {
                            return@write UndoResult.Blocked(txt(R.string.the_place_has_been_deleted))
                        }
                        db.noteDao().save(before.toEntity())
                    }
                }
                is EditPayload.DeleteRecords, null -> return@write UndoResult.Blocked(txt(R.string.this_edit_cant_be_undone))
            }
            editHistoryDao.markUndone(editId, now)
            UndoResult.Done(edit.summary)
        }
        if (places) rerunInference()
        requestDays(touched)
        return result
    }

    /** 編集を記録する（write の中で呼ぶ） */
    private suspend fun record(kind: EditKind, summary: String, payload: EditPayload, now: Long): Long {
        val id = editHistoryDao.insert(
            EditHistoryEntity(kind = kind.name, summary = summary, payload = EditHistory.encode(payload), createdAt = now)
        )
        editHistoryDao.trim(EditHistory.KEEP)
        return id
    }

    /** [ranges] にかかる日の確定処理を急いで頼む（滞在の修正を場所・訪問・確定した日に反映する） */
    private fun requestDays(ranges: List<TimeRange>) {
        val zone = clock.zone()
        val today = clock.today(zone)
        ranges.flatMap { r ->
            // 別のタイムゾーンで保存した日は、今のタイムゾーンでの日付と1日ずれうるので、前後の日も頼む
            // （作り直しの要らない日は、保存した日を確かめるだけで終わる）
            val first = Instant.ofEpochMilli(r.start).atZone(zone).toLocalDate().minusDays(1)
            val last = minOf(Instant.ofEpochMilli(r.end).atZone(zone).toLocalDate().plusDays(1), today)
            generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()
        }.distinct().forEach { date -> request(date, zone, urgent = true) }
    }

    /**
     * 確定した日をすべて、今の判定の設定で作り直す（「過去の日にも適用」）
     *
     * 作り直しは定期処理で少しずつ行う。作り直すまでは、その日は計算した結果を表示する。
     */
    suspend fun rebuildFinalizedDays() {
        write {
            generation++
            snapshotDao.markAllStale()
        }
    }

    /**
     * [startTime]〜[endTime] の記録（位置・行動認識）を削除する
     *
     * 記録と、その範囲の訪問・住所キャッシュ・滞在と移動の修正・追加した写真の紐付け・メモを一緒に消し、
     * 確定した日は作り直しが必要にする（作り直すまでは計算した結果を表示する）。
     * 記録だけが消えて確定した日が残ると、削除した滞在が画面・Webhook・自宅の推定に残り続けるため、
     * 1つのトランザクションで行う。
     */
    suspend fun deleteRecords(startTime: Long, endTime: Long) {
        writeDeletion {
            generation++
            deletions++
            deleteRange(startTime, endTime)
            persistedSignatures.clear()
            val now = clock.millis()
            val deletion = EditPayload.DeleteRecords(listOf(TimeRange(startTime, endTime)))
            forgetNoteEdits(deletion)
            record(
                EditKind.DELETE_RECORDS,
                txt(R.string.deleted_records_for, EditHistory.timeRangeLabel(startTime, endTime, clock.zone())),
                deletion,
                now
            )
        }
    }

    /**
     * 場所 [placeId] にいた時間の記録と、その場所を削除する（例: 自宅の記録だけ消す）
     *
     * 場所にいた時間帯（訪問・確定した日の滞在）の位置・行動認識・住所キャッシュ・滞在の修正・追加した写真の紐付け・メモを消し、
     * その日は作り直しにする。場所も消す。取り消せない。
     */
    suspend fun deletePlaceRecords(placeId: Long) {
        writeDeletion {
            generation++
            deletions++
            val ranges = (placeDao.getVisitsForPlace(placeId).map { TimeRange(it.startTime, it.endTime) } +
                    snapshotDao.getVisitItemsForPlace(placeId).map { TimeRange(it.startTime, it.endTime) }).distinct()
            ranges.forEach { deleteRange(it.start, it.end) }
            val name = placeDao.getPlace(placeId)?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME
            placeDao.deleteVisitsForPlace(placeId)
            snapshotDao.clearVisitCorrectionPlace(placeId)
            placeDao.deletePlace(placeId)
            db.noteDao().deleteForPlace(placeId)
            db.confirmationDao().deleteForPlace(placeId)
            persistedSignatures.clear()
            val deletion = EditPayload.DeleteRecords(ranges, listOf(placeId))
            forgetNoteEdits(deletion)
            record(
                EditKind.DELETE_RECORDS,
                txt(R.string.deleted_the_place_and_the_records_of, name, ranges.size),
                deletion,
                clock.millis()
            )
            Log.d(TAG, "場所の記録を削除: placeId=$placeId（${ranges.size}件の滞在）")
        }
        rerunInference()
    }

    /** [startTime]〜[endTime] の記録を消し、その日を作り直しにする（write の中で呼ぶ） */
    private suspend fun deleteRange(startTime: Long, endTime: Long) {
        // まだ DB に書けていない記録も捨てる（残すと、書けるようになったときに消した記録が戻ってしまう）
        pendingRecords.dropBetween(startTime, endTime)
        activityDao.deleteActivitiesBetween(startTime, endTime)
        locationDao.deleteLocationsBetween(startTime, endTime)
        deleteImportedSegments(startTime, endTime)
        eventGeocodeDao.deleteBetween(startTime, endTime)
        // 経由した道の名前も、どこを通ったかを表すので一緒に消す
        db.tripRouteDao().deleteOverlapping(startTime, endTime)
        db.vehicleKindCorrectionDao().deleteCarLinksBetween(startTime, endTime)
        // 移動手段・乗り物の手直しも消す（残すと、同じ期間を取り込み直したときに当てはまる）
        snapshotDao.cutCorrections(startTime, endTime)
        db.vehicleKindCorrectionDao().cut(startTime, endTime)
        db.railDecisionDao().deleteOverlapping(startTime, endTime)
        db.confirmationDao().deleteOverlapping(startTime, endTime)
        placeDao.deleteVisitsOverlapping(startTime, endTime)
        snapshotDao.deleteVisitCorrectionsBetween(startTime, endTime)
        photoOverrideDao.deleteAttachedBetween(startTime, endTime)
        db.noteDao().deleteCovered(startTime, endTime)
        // 歩数は累積値なので、消した範囲の前後を差分でつながないよう境目の印も置く
        stepSampleStore.deleteBetween(startTime, endTime)
        // 気圧も、いつどこで上り下りしたかを表すので一緒に消す
        pressureSampleStore.deleteBetween(startTime, endTime)
        wifiTrialStore.deleteBetween(startTime, endTime)
        snapshotDao.markStale(startTime, endTime)
    }

    /** 取り込んだ区間から [startTime]〜[endTime] を消す（はみ出す部分は残す。write の中で呼ぶ） */
    private suspend fun deleteImportedSegments(startTime: Long, endTime: Long) {
        val dao = db.importedSegmentDao()
        val overlapping = dao.getBetween(startTime, endTime).filter { it.startTime < endTime && it.endTime > startTime }
        if (overlapping.isEmpty()) return
        dao.deleteByIds(overlapping.map { it.segmentId })
        val kept = overlapping.flatMap { segment ->
            listOf(segment.startTime to minOf(segment.endTime, startTime), maxOf(segment.startTime, endTime) to segment.endTime)
                .filter { (from, to) -> to - from >= MIN_IMPORTED_FRAGMENT_MS }
                .map { (from, to) ->
                    val fraction = (to - from).toDouble() / (segment.endTime - segment.startTime)
                    segment.copy(segmentId = 0, startTime = from, endTime = to, distanceMeters = segment.distanceMeters?.times(fraction))
                }
        }
        if (kept.isNotEmpty()) dao.insertAll(kept)
    }

    // ============================================================
    // 取り込み（Google タイムライン）
    // ============================================================

    /**
     * 他のアプリの記録 [records] を、[dates] の日に取り込む（1つのトランザクションで行う。まとめて渡す日数は呼び出し側で決める）
     *
     * - この端末で測った位置が1つでもある日には取り込まない（今ある記録を優先し、1日の中で混ぜない）
     * - まだ確定していない日（今日・明け方の昨日）と未来の日には取り込まない（この端末の記録がこれから増えるため）
     * - 前に取り込んだ日は、新しい内容に置き換える
     * - 滞在は、取り込み元の同じ場所を前に割り当てた場所 > 位置から当てはめた場所 > 新しく作った場所、の順に割り当てる
     * - 日の「中身が変わった」印（revisedAt）は付けない（何年分もの日を Webhook や Dropbox へ一度に送り始めないため）
     *
     * 判定はせず、取り込んだ区間をそのまま確定した日として保存する。まだ何も入れていない日（間の記録のない日）は、
     * 終わりに呼ぶ [finishImport] のあとの定期処理が埋める。
     *
     * @param startedDeletions 取り込みを始めたときの [deletionCount]。その後に記録が削除されていたら、何も書かずに
     *   [RecordsDeletedException] を投げる（消した記録を、続きの取り込みで元に戻さない）
     */
    suspend fun importDays(records: ImportedRecords, dates: List<LocalDate>, importedAt: Long, startedDeletions: Long): ImportedCount = write {
        if (deletions != startedDeletions) throw RecordsDeletedException()
        // 計算中の確定処理に、取り込む前の（記録のない）結果で上書きさせない
        generation++
        val dao = db.importedSegmentDao()
        val zone = clock.zone()
        val now = clock.millis()
        val places = placeDao.getPlaces().associateByTo(LinkedHashMap()) { it.placeId }
        val links = dao.getPlaceLinks().associateTo(HashMap()) { it.externalPlaceId to it.placeId }
        var count = ImportedCount()
        for (date in dates) {
            val resolved = snapshotDao.resolveDay(date, zone)
            val day = resolved.day
            if (!day.isFinal(now)) continue
            val found = records.between(day.start, day.end)
            if (found.isEmpty()) continue
            if (locationDao.hasRecordedBetween(day.start, day.end)) {
                count += ImportedCount(recordedDays = 1)
                continue
            }

            val segments = found.map { record ->
                when (record) {
                    is ImportedRecord.Visit -> {
                        val place = record.placeId?.let(links::get)?.let(places::get)
                            ?: PlaceMatcher.findPlace(record.latitude, record.longitude, places.values.toList())
                            ?: createPlace(record.latitude, record.longitude, PlaceMatcher.NEW_PLACE_MIN_RADIUS_M, now, importedAt)
                                .also { places[it.placeId] = it }
                        record.placeId?.let { links[it] = place.placeId }
                        importedSegment(record, importedAt).copy(
                            kind = ImportedSegmentEntity.KIND_VISIT,
                            latitude = record.latitude, longitude = record.longitude,
                            externalPlaceId = record.placeId, placeId = place.placeId
                        )
                    }
                    is ImportedRecord.Trip -> importedSegment(record, importedAt).copy(
                        kind = ImportedSegmentEntity.KIND_TRIP,
                        mode = ImportedTripTypes.modeOf(record.type, record.distanceMeters, record.end - record.start).name,
                        distanceMeters = record.distanceMeters
                    )
                }
            }
            val points = importedPoints(records, found, day, importedAt)
            locationDao.deleteImportedBetween(day.start, day.end)
            dao.deleteByIds(dao.getBetween(day.start, day.end).map { it.segmentId })
            locationDao.insertAll(points)
            dao.insertAll(segments)

            // 前に取り込んだときに直した滞在は、取り込み直しても残す
            val corrections = snapshotDao.getVisitCorrections(day.start, day.end)
            val built = VisitCorrections.apply(
                ImportedTimeline.build(segments, points, day.start, day.end), corrections, day.start, day.end
            )
            val entries = built.map { s ->
                val visit = s as? VisitSegment ?: return@map TimelineEntry(s)
                TimelineEntry(s, visit.placeId?.let(places::get) ?: PlaceMatcher.findPlace(visit.latitude, visit.longitude, places.values.toList()))
            }
            persistVisits(day.start, day.end, visitsOf(entries))
            snapshotDao.replaceDay(
                dayOf(day, resolved.saved?.zone(zone) ?: zone, ImportedTimeline.PARAMS, now, resolved.saved?.revisedAt),
                TimelineSnapshot.toItems(day.start, entries)
            )
            count += ImportedCount(days = 1, visits = found.count { it is ImportedRecord.Visit }, trips = found.count { it is ImportedRecord.Trip })
        }
        count
    }

    private fun importedSegment(record: ImportedRecord, importedAt: Long) = ImportedSegmentEntity(
        source = ImportedSegmentEntity.SOURCE_GOOGLE_TIMELINE, kind = "",
        startTime = record.start, endTime = record.end, sourceType = record.type, importedAt = importedAt
    )

    /**
     * [day] に入る経路の点を、位置の行にする
     *
     * 滞在の始まりにも、その場所の点を置く（経路の点がない日でも、記録のある最初の日・日ごとの経路が分かるように）。
     */
    private fun importedPoints(records: ImportedRecords, found: List<ImportedRecord>, day: TimelineDay, importedAt: Long): List<LocationEntity> {
        fun row(time: Long, latitude: Double, longitude: Double) = LocationEntity(
            fixTime = time, receivedAt = importedAt, savedAt = importedAt,
            latitude = latitude, longitude = longitude, provider = LocationEntity.PROVIDER_IMPORT
        )
        val path = records.points.range(day.start, day.end).map {
            row(records.points.time(it), records.points.latitude(it), records.points.longitude(it))
        }
        val times = path.mapTo(HashSet()) { it.fixTime }
        val stays = found.filterIsInstance<ImportedRecord.Visit>().filter { it.start !in times }.map { row(it.start, it.latitude, it.longitude) }
        return (path + stays).sortedBy { it.fixTime }
    }

    /**
     * 取り込みを終える（[importDays] を何度か呼んだあとに1回呼ぶ）
     *
     * 使われなくなった取り込みの場所を片付け、自宅・職場を推定し直す。定期処理は取り込んだ最初の日 [firstDate] から
     * 見直す（間の記録のない日も確定して保存し、年間のまとめなどで毎回計算しないようにする）。
     */
    suspend fun finishImport(firstDate: LocalDate) {
        write {
            placeDao.deleteUnusedImportedPlaces()
            if (nextDay()?.isAfter(firstDate) == true) setNextDay(firstDate)
        }
        rerunInference()
    }

    /**
     * 取り込んだ記録をすべて消す（この端末の記録には触れない）
     *
     * 取り込んだ区間・経路の点・それだけでできた場所と、その日の訪問・滞在や移動手段の修正・経由した道・写真の紐付けを消す。
     * 名前や種別を付けた場所と、この端末の記録でも訪れた場所は残す。取り消せないが、ファイルがあればもう一度取り込める。
     * 取り込んだ滞在・移動に書いたメモは、取り込みのファイルからは戻せないので残す（付け先のないメモになり、取り込み直すと元の区間に付く）。
     *
     * @return 消した日の数
     */
    suspend fun removeImported(): Int {
        val removed = write {
            generation++
            deletions++
            val dao = db.importedSegmentDao()
            val days = dao.getImportedDays()
            for (day in days) {
                placeDao.deleteVisitsOverlapping(day.dayStart, day.dayEnd)
                snapshotDao.deleteCorrections(day.dayStart, day.dayEnd)
                snapshotDao.deleteVisitCorrectionsBetween(day.dayStart, day.dayEnd)
                val kinds = db.vehicleKindCorrectionDao()
                kinds.deleteByIds(kinds.getOverlapping(day.dayStart, day.dayEnd).map { it.correctionId })
                db.tripRouteDao().deleteOverlapping(day.dayStart, day.dayEnd)
                db.railDecisionDao().deleteOverlapping(day.dayStart, day.dayEnd)
                db.confirmationDao().deleteOverlapping(day.dayStart, day.dayEnd)
                photoOverrideDao.deleteAttachedBetween(day.dayStart, day.dayEnd)
                snapshotDao.deleteItems(day.dayStart)
                // 記録を始めた後の日なら、その日の判定を今の設定で作り直す
                snapshotDao.markStaleWithCurrentParams(day.dayStart)
            }
            dao.deleteAll()
            locationDao.deleteImported()
            // 記録を始める前の日は、日付の一覧や「最初の記録」に残さない
            snapshotDao.deleteDaysEndingBefore(locationDao.getEarliestRecordedTime() ?: Long.MAX_VALUE)
            placeDao.deleteUnusedImportedPlaces()
            persistedSignatures.clear()
            if (days.isNotEmpty()) {
                record(
                    EditKind.DELETE_RECORDS,
                    txtCount(R.plurals.deleted_days_imported_from_google, days.size, days.size),
                    EditPayload.DeleteRecords(mergeRanges(days)),
                    clock.millis()
                )
            }
            days.size
        }
        prefs.edit().remove(KEY_NEXT_DAY).apply()
        rerunInference()
        return removed
    }

    /** 続いている日を1つの範囲にまとめる（何年分もの日を1日ずつ並べない） */
    private fun mergeRanges(days: List<TimelineDayEntity>): List<TimeRange> {
        val result = mutableListOf<TimeRange>()
        for (day in days.sortedBy { it.dayStart }) {
            val last = result.lastOrNull()
            if (last != null && day.dayStart <= last.end + 1) result[result.lastIndex] = TimeRange(last.start, maxOf(last.end, day.dayEnd))
            else result += TimeRange(day.dayStart, day.dayEnd)
        }
        return result
    }

    /**
     * 全ての記録・住所キャッシュ・経由した道の名前・乗り物の手直し・鉄道の決定・確認済みの印・場所・訪問・保存した日・修正・編集の記録・写真の紐付け・メモ・記録の出来事・電池と歩数と気圧の記録を削除し、
     * 確定処理を最初からやり直す
     */
    suspend fun deleteAllRecords() {
        writeDeletion {
            generation++
            deletions++
            pendingRecords.dropBetween(Long.MIN_VALUE, Long.MAX_VALUE)
            activityDao.deleteAll()
            locationDao.deleteAll()
            db.importedSegmentDao().deleteAll()
            // 住所キャッシュも座標と住所を持つので消す
            eventGeocodeDao.deleteAll()
            db.tripRouteDao().deleteAll()
            db.railDecisionDao().deleteAll()
            db.confirmationDao().deleteAll()
            db.vehicleKindCorrectionDao().deleteAll()
            db.vehicleKindCorrectionDao().deleteAllCarLinks()
            placeDao.deleteAllVisits()
            placeDao.deleteAllPlaces()
            cityImages.clear()
            snapshotDao.deleteAll()
            editHistoryDao.deleteAll()
            photoOverrideDao.deleteAll()
            db.noteDao().deleteAll()
            diagnosticsDao.deleteAllEvents()
            diagnosticsDao.deleteAllBatterySamples()
            stepSampleStore.deleteAll()
            pressureSampleStore.deleteAll()
            wifiTrialStore.deleteAll()
            persistedSignatures.clear()
            prefs.edit().remove(KEY_NEXT_DAY).apply()
        }
    }

    // ============================================================
    // 場所の編集（ユーザーの操作）
    // ============================================================

    /**
     * 場所の名前・種別をユーザーが設定する
     *
     * @param external 名前を検索の候補から選んだときの、その施設の出どころ（自由入力なら null。名前を空にしたときも外す）
     * @param autoPoiDismissed 自動取得の施設名を使わないか（null なら変えない）。使わないにすると施設名と
     *                         それから引いた画像を消し、以後は自動で問い合わせない。戻すと次の補完で調べ直す
     * @return 編集の記録の ID（場所がなければ null）
     */
    suspend fun renamePlace(
        placeId: Long,
        name: String?,
        category: String,
        external: ExternalPlaceRef? = null,
        autoPoiDismissed: Boolean? = null
    ): Long? {
        var reenabled: PlaceEntity? = null
        val editId = write {
            val place = placeDao.getPlace(placeId) ?: return@write null
            val now = clock.millis()
            val newName = name?.trim()?.takeIf { it.isNotEmpty() }
            val newExternal = external?.takeIf { newName != null }
            val cleared = clearExclusiveCategory(category, placeId, now)
            updateNameAndCategory(placeId, newName, category, newExternal, now)
            val autoPoi = autoPoiDismissed?.takeIf { it != (place.poiDismissedAt != null) }?.let { dismiss ->
                setAutoPoiDismissed(place, dismiss, now)
            }
            val renamed = place.copy(name = newName, category = category, poiName = if (autoPoi != null) null else place.poiName)
            if (autoPoi?.dismissed == false) reenabled = renamed.copy(poiDismissedAt = null, poiAttemptedAt = null)
            record(
                EditKind.EDIT_PLACE,
                when {
                    place.displayName != renamed.displayName -> txt(R.string.renamed_to, place.displayName, renamed.displayName)
                    autoPoi?.dismissed == true -> txt(R.string.stopped_using_the_automatic_venue_name, place.displayName)
                    autoPoi != null -> txt(R.string.started_using_the_automatic_venue_name, place.displayName)
                    else -> txt(R.string.changed_the_type_of, place.displayName)
                },
                EditPayload.EditPlace(
                    placeId, place.name, place.category, newName, category, cleared,
                    beforeExternal = place.externalPlace, afterExternal = newExternal, autoPoi = autoPoi
                ),
                now
            )
        }
        rerunInference()
        // 再び使うようにした場所は、名前がなければ施設名を調べ直す
        reenabled?.let { ensurePlaceDetails(listOf(it)) }
        return editId
    }

    /**
     * 自動取得の施設名を使わない・再び使うようにする（write の中で呼ぶ）
     *
     * 使わないにするときは、施設名と、その施設の Wikidata から引いた画像を消す（取り消しで戻せるよう控えを返す）。
     * 再び使うときは、問い合わせた時刻も消して次の補完で調べ直す。
     */
    private suspend fun setAutoPoiDismissed(place: PlaceEntity, dismiss: Boolean, now: Long): AutoPoiChange {
        if (dismiss) {
            writeAutoPoi(
                place.placeId,
                AutoPoiData(poiAttemptedAt = place.poiAttemptedAt, imageAttemptedAt = place.imageAttemptedAt),
                dismissedAt = now,
                now = now
            )
            return AutoPoiChange(dismissed = true, removed = AutoPoiData.of(place))
        }
        writeAutoPoi(place.placeId, AutoPoiData(imageAttemptedAt = place.imageAttemptedAt), dismissedAt = null, now = now)
        return AutoPoiChange(dismissed = false)
    }

    private suspend fun writeAutoPoi(placeId: Long, data: AutoPoiData, dismissedAt: Long?, now: Long) {
        placeDao.updateAutoPoi(
            placeId = placeId,
            poiName = data.poiName,
            poiType = data.poiType,
            poiAttribution = data.poiAttribution,
            poiHeld = data.poiHeld,
            poiWikidata = data.poiWikidata,
            poiAttemptedAt = data.poiAttemptedAt,
            imageUrl = data.imageUrl,
            imageAttribution = data.imageAttribution,
            imageAttemptedAt = data.imageAttemptedAt,
            dismissedAt = dismissedAt,
            updatedAt = now
        )
    }

    /**
     * 場所の種別だけを設定する（名前は保持）
     *
     * @return 編集の記録の ID（場所がなければ null）
     */
    suspend fun setPlaceCategory(placeId: Long, category: String): Long? {
        val editId = write {
            val place = placeDao.getPlace(placeId) ?: return@write null
            changeCategory(place, category, clock.millis())
        }
        rerunInference()
        return editId
    }

    private suspend fun changeCategory(place: PlaceEntity, category: String, now: Long): Long {
        val cleared = clearExclusiveCategory(category, place.placeId, now)
        val label = if (category == PlaceEntity.CATEGORY_NONE) txt(R.string.automatic) else PlaceEntity.categoryLabel(category) ?: txt(R.string.other)
        placeDao.updateCategory(place.placeId, category, now)
        return record(
            EditKind.EDIT_PLACE,
            txt(R.string.set_to, place.displayName, label),
            EditPayload.EditPlace(
                place.placeId, place.name, place.category, place.name, category, cleared,
                beforeExternal = place.externalPlace, afterExternal = place.externalPlace
            ),
            now
        )
    }

    /** 名前・種別と、名前を候補から選んだ施設の出どころを一緒に書き込む（名前がなければ出どころも外す） */
    private suspend fun updateNameAndCategory(
        placeId: Long,
        name: String?,
        category: String,
        external: ExternalPlaceRef?,
        now: Long
    ) {
        val ref = external?.takeIf { name != null }
        placeDao.updateNameAndCategory(
            placeId = placeId,
            name = name,
            category = category,
            externalSource = ref?.source,
            externalId = ref?.id,
            externalAttribution = ref?.attribution,
            externalType = ref?.facilityType,
            updatedAt = now
        )
    }

    /**
     * 手動設定を解除し、自動推定に戻す
     */
    suspend fun clearManualCategory(category: String) {
        write {
            val now = clock.millis()
            placeDao.getPlaces().filter { it.category == category }.forEach {
                changeCategory(it, PlaceEntity.CATEGORY_NONE, now)
            }
        }
        rerunInference()
    }

    /**
     * 指定した座標の場所に種別を設定する（該当する場所がなければ新規作成）
     *
     * 「現在地を自宅に設定」のように、まだ滞在記録がない場所でも設定できるようにする。
     */
    suspend fun setCategoryAtLocation(latitude: Double, longitude: Double, category: String): PlaceEntity {
        val place = write {
            val now = clock.millis()
            val target = PlaceMatcher.findPlace(latitude, longitude, placeDao.getPlaces())
                ?: createPlace(latitude, longitude, PlaceMatcher.NEW_PLACE_MIN_RADIUS_M, now)
            changeCategory(target, category, now)
            target.copy(category = category)
        }
        rerunInference()
        ensurePlaceDetails(listOf(place))
        return place
    }

    /**
     * 指定した座標に新しい場所を作る（滞在先を「新しい場所」にするとき。近くに場所があっても作る）
     *
     * @param stayStart 滞在先を直す滞在の始まり。取り込んだ滞在なら、取り込んだ場所として作る（座標を自動では外へ送らない）
     */
    suspend fun createPlaceAt(latitude: Double, longitude: Double, stayStart: Long? = null): PlaceEntity {
        val place = write {
            val now = clock.millis()
            val imported = stayStart != null && db.importedSegmentDao().getBetween(stayStart, stayStart).any { it.startTime <= stayStart && it.endTime > stayStart }
            createPlace(latitude, longitude, PlaceMatcher.NEW_PLACE_MIN_RADIUS_M, now, importedAt = now.takeIf { imported })
        }
        ensurePlaceDetails(listOf(place))
        return place
    }

    /**
     * 自宅・職場は1か所だけにする（他の場所のユーザー指定を外す。write の中で呼ぶ）
     *
     * @return 指定を外した場所と、外す前の種別（取り消しで戻す）
     */
    private suspend fun clearExclusiveCategory(category: String, exceptPlaceId: Long, now: Long): Map<Long, String> {
        if (category != PlaceEntity.CATEGORY_HOME && category != PlaceEntity.CATEGORY_WORK) return emptyMap()
        val cleared = placeDao.getPlaces()
            .filter { it.category == category && it.placeId != exceptPlaceId }
            .associate { it.placeId to it.category }
        placeDao.clearCategory(category, exceptPlaceId, now)
        return cleared
    }

    // ============================================================
    // 内部処理
    // ============================================================

    /**
     * 滞在に場所を割り当て、訪問を保存し、[finalParams] があれば（確定した日なら）判定結果を保存する
     *
     * 場所の統合などと食い違わないよう、場所の割り当てから保存までを1つのロックの中で行う。
     * 計算を始めてから記録の削除・作り直しがあった（世代が [startGeneration] から変わった）ときは保存しない。
     *
     * @param isImported 取り込んだ日か（新しく作る場所に、取り込んだ印を付ける）
     * @return 保存したか
     */
    private suspend fun writeDay(
        day: TimelineDay,
        zone: ZoneId,
        segments: List<TimelineSegment>,
        now: Long,
        finalParams: TimelineParams?,
        startGeneration: Long,
        isImported: Boolean
    ): Boolean {
        val dayStart = day.start
        val dayEnd = day.end
        val visits = segments.filterIsInstance<VisitSegment>()
        val written = write {
            if (generation != startGeneration) {
                Log.d(TAG, "計算中に記録が削除・作り直しされたため保存しない: $dayStart")
                return@write null
            }
            // 最新の場所一覧をロック内で読み直す（並行計算による重複作成を防ぐ）
            val places = placeDao.getPlaces().toMutableList()
            // 候補が重なるときの選び方に使う訪問の履歴（作り直すこの日の訪問は、自分自身の根拠にしない）
            val priors = PlacePriors.load(placeDao, now, zone, excludeStart = dayStart, excludeEnd = dayEnd)
            val context = placeMatching.context(visits, places, priors)
            val found = visits.map { visit ->
                // ユーザーが決めた滞在先 > 位置から当てはめた場所 > 新しく作る（位置の分からない滞在は作らない）
                visit.placeId?.let { id -> places.firstOrNull { it.placeId == id } }
                    ?: PlaceMatcher.findPlace(
                        visit.latitude, visit.longitude, places,
                        visitRadius = visit.radiusMeters,
                        time = visit.startTime + (visit.endTime - visit.startTime) / 2,
                        priors = priors,
                        range = TimeRange(visit.startTime, visit.endTime),
                        context = context,
                        ongoing = visit.isOngoing
                    )
                    ?: if (visit.latitude.isNaN()) null else {
                        createPlace(
                            visit.latitude, visit.longitude, PlaceMatcher.newPlaceRadius(visit.radiusMeters), now,
                            importedAt = now.takeIf { isImported }
                        ).also { places.add(it) }
                    }
            }
            if (!isImported) {
                // 取り込んだ場所に、この端末の記録でも訪れた。以後はほかの場所と同じに扱う
                val visited = found.filterNotNull().filter { it.importedAt != null }.map { it.placeId }.distinct()
                if (visited.isNotEmpty()) placeDao.clearImported(visited)
            }
            val assigned = if (isImported) found else found.map { it?.copy(importedAt = null) }

            // visits は segments から順序を保って抽出しているので、出現順で対応付けられる
            var visitIndex = 0
            val entries = segments.map { segment ->
                if (segment is VisitSegment) TimelineEntry(segment, assigned[visitIndex++]) else TimelineEntry(segment)
            }
            persistVisits(dayStart, dayEnd, visitsOf(entries))
            if (finalParams != null) saveSnapshot(day, zone, entries, finalParams, now)
            Triple(assigned.filterNotNull(), places, PlacePoiNamer.leftPlaceIds(entries))
        } ?: return false
        val (assigned, allPlaces, left) = written

        if (assigned.isNotEmpty()) {
            placeGeocoder.ensureAddresses(assigned.distinctBy { it.placeId })
            // 施設名は、できたばかりの場所を1日待ってから問い合わせることがあるので、処理中の日に限らず全体から拾う
            placePoiNamer.ensurePoiNames(allPlaces, left)
        }
        if (now - lastInferenceAt >= INFERENCE_INTERVAL_MS) inferCategories(now)
        return true
    }

    /** 確定した日の判定結果を保存する（write の中で呼ぶ） */
    private suspend fun saveSnapshot(
        day: TimelineDay,
        zone: ZoneId,
        entries: List<TimelineEntry>,
        params: TimelineParams,
        now: Long
    ) {
        val items = TimelineSnapshot.toItems(day.start, entries)
        val localDate = day.date.toEpochDay()
        // 同じ日付で前に保存した日（区切りが違っても同じ日として比べる）
        val previous = snapshotDao.getDaysByLocalDate(localDate, localDate).firstOrNull()
        // 作り直して判定が変わったときだけ「中身が変わった」とする（Webhook が送り直す）
        val revisedAt = when {
            previous == null -> null
            TimelineSnapshot.signature(snapshotDao.getItems(previous.dayStart).map { it.copy(dayStart = day.start) }) !=
                    TimelineSnapshot.signature(items) -> now
            else -> previous.revisedAt
        }
        snapshotDao.replaceDay(dayOf(day, zone, params, now, revisedAt), items)
    }

    private fun dayOf(day: TimelineDay, zone: ZoneId, params: TimelineParams, now: Long, revisedAt: Long?) = TimelineDayEntity(
        dayStart = day.start,
        dayEnd = day.end,
        localDate = day.date.toEpochDay(),
        zoneId = zone.id,
        engineVersion = TimelineEngine.VERSION,
        builtAt = now,
        revisedAt = revisedAt,
        stayMinDurationMs = params.stayMinDurationMs,
        maxAccuracyM = params.maxAccuracyM,
        smoothing = params.smoothing
    )

    /** 場所の決まった滞在を、訪問の行にする */
    private fun visitsOf(entries: List<TimelineEntry>): List<VisitEntity> = entries.mapNotNull { (segment, place) ->
        val visit = segment as? VisitSegment ?: return@mapNotNull null
        VisitEntity(
            placeId = place?.placeId ?: return@mapNotNull null,
            startTime = visit.startTime,
            endTime = visit.endTime,
            latitude = if (visit.latitude.isNaN()) place.latitude else visit.latitude,
            longitude = if (visit.longitude.isNaN()) place.longitude else visit.longitude
        )
    }

    /** 場所を新しく作る（write の中で呼ぶ。滞在から作る場合も、現在地から作る場合もここを通す。取り込んだ滞在から作るときは [importedAt] を付ける） */
    private suspend fun createPlace(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        now: Long,
        importedAt: Long? = null
    ): PlaceEntity {
        val place = PlaceEntity(
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            importedAt = importedAt,
            createdAt = now,
            updatedAt = now
        )
        val id = placeDao.insertPlace(place)
        Log.d(TAG, "新しい場所を登録: placeId=$id")
        return place.copy(placeId = id)
    }

    /** 訪問を保存する（write の中で呼ぶ） */
    private suspend fun persistVisits(dayStart: Long, dayEnd: Long, visits: List<VisitEntity>) {
        // 分単位で比較し、進行中の滞在で毎回書き込まないようにする
        val signature = visits.joinToString(",") {
            "${it.placeId}:${it.startTime / 60_000}:${it.endTime / 60_000}"
        }
        if (persistedSignatures[dayStart] == signature) return
        placeDao.replaceVisits(dayStart, dayEnd, visits)
        persistedSignatures[dayStart] = signature
    }

    /**
     * 自宅・職場を推定し、場所の中心を訪問から求め直す
     */
    private suspend fun inferCategories(now: Long) {
        lastInferenceAt = now

        val visits = placeDao.getVisitsSince(now - INFERENCE_WINDOW_MS)

        write {
            val places = placeDao.getPlaces()
            val visitsByPlace = visits.groupBy { it.placeId }
            places.forEach { place ->
                PlaceRefiner.refinedCenter(place, visitsByPlace[place.placeId].orEmpty())?.let { (lat, lon) ->
                    placeDao.updateCenter(place.placeId, lat, lon, now)
                }
            }

            // 手動で設定された自宅・職場は推定せず、そのまま使う
            val result = PlaceInference.infer(
                visits,
                TimeZone.getTimeZone(clock.zone()),
                fixedHomeId = places.firstOrNull { it.category == PlaceEntity.CATEGORY_HOME }?.placeId,
                fixedWorkId = places.firstOrNull { it.category == PlaceEntity.CATEGORY_WORK }?.placeId
            )
            places.forEach { place ->
                val expected = when (place.placeId) {
                    result.homePlaceId -> PlaceEntity.CATEGORY_HOME
                    result.workPlaceId -> PlaceEntity.CATEGORY_WORK
                    else -> PlaceEntity.CATEGORY_NONE
                }
                if (place.autoCategory != expected) {
                    placeDao.updateAutoCategory(place.placeId, expected)
                }
            }
        }
    }

    private fun nextDay(): LocalDate? =
        prefs.getLong(KEY_NEXT_DAY, Long.MIN_VALUE).takeIf { it != Long.MIN_VALUE }?.let { LocalDate.ofEpochDay(it) }

    private fun setNextDay(date: LocalDate) {
        prefs.edit().putLong(KEY_NEXT_DAY, date.toEpochDay()).apply()
    }

    private suspend fun earliestDay(zone: ZoneId): LocalDate? =
        locationDao.getEarliestAdoptedLocation()?.let { Instant.ofEpochMilli(it.fixTime).atZone(zone).toLocalDate() }
}

/** 取り込みの途中で記録が削除されたので、続きを書かなかった（[TimelineMaterializer.importDays]） */
class RecordsDeletedException : IllegalStateException(txt(R.string.records_were_deleted_during_the_import))
