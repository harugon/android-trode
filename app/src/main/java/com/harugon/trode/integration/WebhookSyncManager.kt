package com.harugon.trode.integration

import android.content.Context
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.time.AppClock
import com.harugon.trode.time.today
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineMaterializer
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.TripTitler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 送信処理の結果
 */
sealed interface WebhookSyncResult {
    /** 送信が無効、または送信先が未設定 */
    data object NotConfigured : WebhookSyncResult

    /**
     * @property sentDays 送った日数
     * @property unchangedDays 前回から変わっていないため送らなかった日数
     * @property hasMore 1回の上限で送りきれず、次回に回した日があるか
     */
    data class Done(val sentDays: Int, val unchangedDays: Int, val hasMore: Boolean) : WebhookSyncResult

    data class Failed(val result: WebhookResult) : WebhookSyncResult

    /**
     * 途中で設定が変わったので止めた（送信をオフにした・送信先や詳しさを変えた）
     *
     * それまでに送ったものは、送信先から取り消せない。
     */
    data object Stopped : WebhookSyncResult
}

/**
 * タイムラインを Webhook で外部サーバーへ送る
 *
 * 1回の送信処理で次の順に送る（docs/webhook.md）。
 * 0. 送る日を確定させる（TimelineMaterializer）。アプリで開いていない日の滞在にも場所を作ってから送る
 * 1. 場所の一覧（places.snapshot）: 場所が増えた・名前や種別が変わったときだけ。
 *    取り込んだ記録だけに出てくる場所は、「過去の記録を送る」を選ぶまで入れない（取り込んだとたんに、過去の居場所をまとめて送らない）
 * 2. 日ごとのタイムライン（timeline.day）: まだ確定版を送っていない日のうち、中身が変わった日だけ
 *    日付が変わって確定した日は isFinal=true で最後に1回送り、以後は送らない。
 *    ただし確定版を送った後に中身が変わった日（移動手段の修正・場所の統合・「過去の日にも適用」）は
 *    確定版を送り直す。「1日1回」の頻度では確定した日だけを送る
 * 3. 今の状態（status）: 毎回送る（小さいので、記録が生きている合図を兼ねる）。「1日1回」では送らない
 *
 * 失敗したらそこで止め、次回は同じところから送り直す（日付の順番を崩さない）。
 * 送っている途中で送信をオフにした・送信先や詳しさを変えたら、次の1件を送る前に止める（[WebhookSyncResult.Stopped]）。
 * 送っている最中の1件も、できるかぎり打ち切る（[stopRunning]）。
 * 定期実行と到着・出発のきっかけは WebhookWorker、手動の送信は設定画面から呼ぶ。
 */
@Singleton
class WebhookSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsStore: WebhookSettingsStore,
    private val timelineRepository: TimelineRepository,
    private val materializer: TimelineMaterializer,
    private val locationDao: LocationDao,
    private val serviceStateManager: ServiceStateManager,
    private val client: WebhookClient,
    private val titler: TripTitler,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "WebhookSyncManager"
    }

    /** 定期実行と手動の送信が重ならないようにする */
    private val mutex = Mutex()

    /** 今動いている送信（[stopRunning] で打ち切る） */
    @Volatile
    private var running: Job? = null

    /**
     * 動いている送信を打ち切る（送信をオフにした・送信先や詳しさを変えたとき）
     *
     * 送っている最中の通信も切る。打ち切られた送信は [WebhookSyncResult.Stopped] を返す。
     * 打ち切りが間に合わなくても、送信は次の1件の前と進み具合を書く前に設定を確かめて止まる。
     */
    fun stopRunning() {
        running?.cancel()
    }

    /**
     * 未送信・内容が変わったものを送る
     *
     * タイムラインの計算と本文の組み立ては重いので、画面から呼ばれてもメインスレッドでは行わない。
     *
     * @param force 内容が変わっていない日も送り直す（「今すぐ送信」用）
     * @param maxDays 1回で送る最大日数（手動のときは上限なしで追いつくまで送る）
     * @param expectedGeneration この設定の番号のときだけ送る（「過去の記録を送る」で作り直した進み具合のまま送る。
     *   その後に送信先などを変えていたら送らない）
     */
    suspend fun sync(
        force: Boolean = false,
        maxDays: Int = WebhookSchedule.MAX_DAYS_PER_RUN,
        expectedGeneration: Long? = null
    ): WebhookSyncResult =
        withContext(Dispatchers.Default) {
            // 呼び出し元とは別に打ち切れるよう、子の Job で動かす（打ち切っても呼び出し元は続く）
            val job = Job(coroutineContext[Job])
            try {
                withContext(job) { syncLocked(force, maxDays, expectedGeneration, job) }
            } catch (e: CancellationException) {
                if (job.isCancelled && isActive) WebhookSyncResult.Stopped else throw e
            } finally {
                job.complete()
            }
        }

    private suspend fun syncLocked(force: Boolean, maxDays: Int, expectedGeneration: Long?, job: Job): WebhookSyncResult =
        mutex.withLock {
            running = job
            try {
                syncOnce(force, maxDays, expectedGeneration)
            } finally {
                running = null
            }
        }

    private suspend fun syncOnce(force: Boolean, maxDays: Int, expectedGeneration: Long?): WebhookSyncResult {
        // 始めたときの設定の番号（送るたび・進み具合を書くたびに、変わっていないか確かめる）
        val generation = settingsStore.generation()
        val config = settingsStore.config.value
        if (expectedGeneration != null && generation != expectedGeneration) return WebhookSyncResult.Stopped
        if (!settingsStore.isCurrent(generation)) {
            return if (config.isReady) WebhookSyncResult.Stopped else WebhookSyncResult.NotConfigured
        }
        return run body@{
            val zone = clock.zone()
            val now = clock.millis()
            // 今日はタイムラインと同じく、今の時刻を含む日
            val today = timelineRepository.today(zone)

            // 送る日（確定前の日は以後すべて確定前なので、確定版だけを送る頻度ならそこで終わる）。
            // 日の区切りは、タイムラインと同じく保存した日に合わせる
            val candidates = WebhookSchedule.daysToSend(settingsStore.cursor(), today, maxDays)
            val days = candidates.map { timelineRepository.resolveDay(it, zone) }
                .takeWhile { it.isFinal(now) || config.frequency.live }
            val todayDay = timelineRepository.resolveDay(today, zone)

            // 確定版を送った後に中身が変わった日（移動手段の修正・場所の統合・作り直し）は確定版を送り直す。
            // 送信の進み具合（cursor）より後の日は、上の days で送る
            // 送り直すのは、この送信先に送り始めた日から後だけ（新しい送信先に、送っていない古い日の確定版を送らない）。
            // 送り始めた日が分からない（この仕組みより前から送っている）ときは、今の進み具合の日から数える
            // （送ったかどうか分からない過去の日へ、勝手に広げない）
            val cursor = settingsStore.cursor()
            val start = settingsStore.startDate() ?: (cursor ?: candidates.firstOrNull() ?: today).also {
                if (!settingsStore.ensureStartDate(it, generation)) return@body WebhookSyncResult.Stopped
            }
            val revisionsCheckedAt = settingsStore.revisionsCheckedAt()
            val revisions = timelineRepository.revisedDaysSince(revisionsCheckedAt)
            val revised = revisions
                .map { LocalDate.ofEpochDay(it.localDate) }
                .filter { cursor != null && it.isBefore(cursor) && !it.isBefore(start) }
                .distinct()
                .map { timelineRepository.resolveDay(it, zone) }

            // 0. 送る日を確定させる（アプリで開いていない日にも場所を作り、場所の一覧に揃える）
            val live = if (config.frequency.live) listOf(todayDay) else emptyList()
            materializer.ensureMaterialized((revised + days + live).distinct(), zone)
            val places = timelineRepository.getPlaces()
            // 移動の名前（modeLabel）は、タイムラインの一覧に出ているものにそろえる
            val titles = titler.session()

            // 1. 場所の一覧（日の本文が参照する場所の名前・種別を、受け取る側で最新にできるよう先に送る）
            val historyRequestedAt = settingsStore.historyRequestedAt()
            val placesContent = WebhookPayload.places(
                places.filter { it.importedAt == null || it.importedAt <= historyRequestedAt }, config.detail
            )
            if (force || placesContent.contentHash != settingsStore.sentPlacesHash()) {
                val failure = post(config, generation, WebhookPayload.EVENT_PLACES, placesContent, zone)
                if (failure != null) return@body failure
                if (!settingsStore.setSentPlacesHash(placesContent.contentHash, generation)) return@body WebhookSyncResult.Stopped
            }

            // 2. 日ごとのタイムライン（送り直す確定済みの日を先に、日付の順に）
            var sent = 0
            var unchanged = 0
            for (day in revised) {
                val entries = titles.title(timelineRepository.buildDay(day.date, places, zone))
                val content = WebhookPayload.day(day.date, zone, day.start, day.nextDayStart, entries, true, config.detail)
                val failure = post(config, generation, WebhookPayload.EVENT_DAY, content, zone)
                if (failure != null) return@body failure
                sent++
                Log.d(TAG, "送り直し: ${day.date}")
            }
            revisions.maxOfOrNull { it.revisedAt ?: 0L }?.let {
                if (!settingsStore.setRevisionsCheckedAt(it, generation)) return@body WebhookSyncResult.Stopped
            }

            var todayEntries: List<TimelineEntry>? = null
            for (day in days) {
                val isFinal = day.isFinal(now)
                val entries = titles.title(timelineRepository.buildDay(day.date, places, zone))
                if (day.date == today) todayEntries = entries
                val content = WebhookPayload.day(day.date, zone, day.start, day.nextDayStart, entries, isFinal, config.detail)

                if (!force && content.contentHash == settingsStore.sentHash(day.date)) {
                    unchanged++
                } else {
                    val failure = post(config, generation, WebhookPayload.EVENT_DAY, content, zone)
                    if (failure != null) return@body failure
                    if (!settingsStore.setSentHash(day.date, content.contentHash, generation)) return@body WebhookSyncResult.Stopped
                    sent++
                    Log.d(TAG, "送信: ${day.date} final=$isFinal")
                }
                if (isFinal && !settingsStore.advanceCursor(day.date, generation)) return@body WebhookSyncResult.Stopped
            }
            val hasMore = candidates.isNotEmpty() && candidates.last().isBefore(today)

            // 3. 今の状態（日の本文の後に送り、参照する場所が受け取る側に揃っているようにする）
            if (config.frequency.live) {
                val entries = todayEntries ?: titles.title(timelineRepository.buildDay(todayDay.date, places, zone))
                val status = WebhookPayload.status(
                    entries,
                    locationDao.getLatestAdoptedLocation(),
                    serviceStateManager.isServiceEnabled.value,
                    zone,
                    config.detail
                )
                val failure = post(config, generation, WebhookPayload.EVENT_STATUS, status, zone)
                if (failure != null) return@body failure
            }

            if (!settingsStore.isCurrent(generation)) return@body WebhookSyncResult.Stopped
            if (sent > 0 || settingsStore.status.value?.success != true) {
                settingsStore.recordStatus(
                    WebhookStatus(
                        clock.millis(), true,
                        if (sent > 0) txtCount(R.plurals.sent_days, sent, sent) else txt(R.string.already_sent)
                    ), config.url
                )
            }
            WebhookSyncResult.Done(sent, unchanged, hasMore)
        }
    }

    /**
     * 記録の最初の日から送り直す（過去の記録をまとめて MCP で使えるようにする）
     */
    suspend fun resendHistory(): WebhookSyncResult {
        // 押したときの送信先にだけ送る（最初の日を調べている間・前の送信を待っている間に送信先を変えたら、
        // 新しい送信先の進み具合を書き換えず、全履歴も送らない）
        val generation = settingsStore.generation()
        if (!settingsStore.config.value.isReady) return WebhookSyncResult.NotConfigured
        val zone = clock.zone()
        // 記録の最初の日は、全期間のエクスポートと同じ決め方にする（別のタイムゾーンで保存した最初の日を抜かさない）
        val from = timelineRepository.firstRecordedDate(zone) ?: timelineRepository.today(zone)
        val restarted = mutex.withLock { settingsStore.restartFrom(from, clock.millis(), generation) } ?: return WebhookSyncResult.Stopped
        return sync(maxDays = Int.MAX_VALUE, expectedGeneration = restarted)
    }

    /** 送信に失敗したら結果を記録して返す（設定が変わっていたら送らずに Stopped）。成功なら null */
    private suspend fun post(
        config: WebhookConfig,
        generation: Long,
        event: String,
        content: WebhookPayload.Content,
        zone: ZoneId
    ): WebhookSyncResult? {
        if (!settingsStore.isCurrent(generation)) return WebhookSyncResult.Stopped
        val deliveryId = UUID.randomUUID().toString()
        val body = WebhookPayload.body(
            event, content, settingsStore.installationId, deliveryId, clock.millis(), zone
        )
        val result = client.post(config.url, config.secret, event, deliveryId, body)
        settingsStore.recordDelivery(config.url, WebhookDelivery(clock.millis(), event, result is WebhookResult.Success))
        if (result is WebhookResult.Success) return null
        // 送っている間に設定が変わったら、失敗を新しい設定の結果として残さない
        if (!settingsStore.isCurrent(generation)) return WebhookSyncResult.Stopped
        settingsStore.recordStatus(WebhookStatus(clock.millis(), false, describe(result)), config.url)
        return WebhookSyncResult.Failed(result)
    }

    /**
     * 接続確認のテスト送信
     */
    suspend fun sendPing(url: String, secret: String): WebhookResult {
        val deliveryId = UUID.randomUUID().toString()
        val body = WebhookPayload.pingBody(
            settingsStore.installationId, deliveryId, clock.millis(), clock.zone()
        )
        val result = client.post(url.trim(), secret, WebhookPayload.EVENT_PING, deliveryId, body)
        settingsStore.recordDelivery(url.trim(), WebhookDelivery(clock.millis(), WebhookPayload.EVENT_PING, result is WebhookResult.Success))
        return result
    }

    /** 設定に合わせて定期送信を登録・解除する */
    fun updateSchedule() {
        val config = settingsStore.config.value
        if (config.isReady) {
            WebhookWorker.schedule(context, config.frequency.intervalMinutes, replace = true)
        } else {
            WebhookWorker.cancel(context)
        }
    }

    fun describe(result: WebhookResult): String = when (result) {
        is WebhookResult.Success -> txt(R.string.success_http, result.code)
        is WebhookResult.HttpError -> when (result.code) {
            401, 403 -> txt(R.string.the_destination_refused_the_request_http, result.code)
            404 -> txt(R.string.the_destination_wasnt_found_http_404)
            in 300..399 -> txt(R.string.the_destination_asked_to_redirect_http, result.code)
            else -> txt(R.string.the_destination_returned_an_error_http, result.code)
        }
        is WebhookResult.NetworkError -> txt(R.string.couldnt_connect_to_the_destination) + (result.message?.let { txt(R.string.in_parentheses, it) } ?: "")
    }
}
