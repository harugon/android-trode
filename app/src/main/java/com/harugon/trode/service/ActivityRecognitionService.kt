package com.harugon.trode.service


import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.google.android.gms.location.ActivityRecognition
import com.harugon.trode.data.local.DatabaseGate
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.service.health.RecordingHealthMonitor
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.StillAddressGeocoder
import com.harugon.trode.tracker.SensorCollector
import com.harugon.trode.tracker.SensorEvent
import com.harugon.trode.tracker.TrackerController
import com.harugon.trode.tracker.TrackerTrace
import com.harugon.trode.tracker.TrackingConfig
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * 行動認識とフォアグラウンドサービス
 *
 * サービス状態の管理:
 * - isRunning: サービスの実行状態を静的フィールドで管理
 *
 * PendingIntent設計:
 * - 行動認識の受信用は MUTABLE: 結果は Play 開発者サービスが Intent の追加データに入れて届ける。
 *   IMMUTABLE だと送信側が入れた追加データが捨てられ、結果を取り出せない
 *   （Android 12 以降は可変かどうかの明示が必須なだけで、IMMUTABLE が必須なわけではない）。
 *   明示的なレシーバー指定（クラス名つき）にしているので、他のアプリに宛先を変えられることはない
 * - 通知を開く用は IMMUTABLE（追加データを受け取らないため。TrackingNotification / AppLinks）
 *
 * 常駐通知の更新:
 * - 1分ごとに記録の状態を確かめ、通知の内容が変わったときだけ出し直す（位置が届くたびには出し直さない）
 * - 同じ確かめで、ホーム画面のウィジェットにも状態・日付の変化を伝える（RecordingStatusUpdater）
 * - 固定action/requestCode: 同一PendingIntentを再利用してレシーバーの多重登録を防ぐ
 * - lazy保持: インスタンス生成を1回に限定し、メモリリーク・重複登録を回避
 */
@AndroidEntryPoint
class ActivityRecognitionService : Service() {

    companion object {
        private const val TAG = "ActivityRecognitionSvc"

        /**
         * PendingIntent用の固定action
         *
         * なぜ必要か:
         * - PendingIntentはaction, data, type, class, categoriesで同一性を判断する
         * - 固定actionを使うことで、サービス再起動時も同一のPendingIntentとして認識される
         * - 結果として、ActivityRecognitionの重複登録を防止できる
         */
        private const val ACTION_ACTIVITY_RECOGNITION = "com.harugon.trode.ACTION_ACTIVITY_RECOGNITION"

        /**
         * PendingIntent用の固定requestCode
         *
         * なぜ必要か:
         * - requestCodeもPendingIntentの同一性判断に影響する
         * - 固定値を使うことで、毎回同じPendingIntentを参照できる
         */
        private const val REQUEST_CODE_ACTIVITY_RECOGNITION = 1001

        /**
         * サービスの実行状態
         * Volatileで他スレッドからの可視性を保証
         */
        @Volatile
        var isRunning: Boolean = false
            private set

        /**
         * 記録を始めた時刻（このプロセスで始めていなければ 0）
         *
         * 端末の起動・自動の復旧で開始し直した直後に、前回の古い位置で「位置が古い」と判定しないため。
         */
        @Volatile
        var startedAt: Long = 0L
            private set

        /** 記録の状態を確かめる間隔（通知・ウィジェットは内容が変わったときだけ更新する） */
        private const val STATUS_CHECK_INTERVAL_MS = 60 * 1000L
    }

    /**
     * 新アーキテクチャのコンポーネント群
     */
    @Inject
    lateinit var trackerController: TrackerController

    @Inject
    lateinit var sensorCollector: SensorCollector

    @Inject
    lateinit var stillAddressGeocoder: StillAddressGeocoder

    @Inject
    lateinit var trackerTrace: TrackerTrace

    @Inject
    lateinit var clock: AppClock

    @Inject
    lateinit var serviceStateManager: ServiceStateManager

    @Inject
    lateinit var recordingStatusUpdater: RecordingStatusUpdater

    @Inject
    lateinit var recordingHealthMonitor: RecordingHealthMonitor

    /**
     * 状態の確かめはメインスレッドで行う（onDestroy と同じスレッドにして、
     * 止めた後に常駐通知を出し直してしまわないようにする）
     */
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusJob: Job? = null

    /** 前に確かめたとき、保存できない・空き容量が残りわずかだったか */
    private var storageProblem = false

    /** 今出している常駐通知の内容（変わったときだけ出し直す） */
    private var shownContent: TrackingNotificationContent? = null

    /**
     * lazy保持されたPendingIntent
     *
     * なぜlazyか:
     * - 同一インスタンスを再利用することで、ActivityRecognitionへの登録が1つだけになる
     * - 毎回新規作成すると、以前の登録が残り続けて重複コールバックが発生する可能性がある
     *
     * なぜ FLAG_MUTABLE か:
     * - 行動認識の結果（ActivityRecognitionResult）は送信側が Intent の追加データに入れて届ける
     * - FLAG_IMMUTABLE では送信側の追加データが無視され、hasResult が常に false になる
     *   （activity_events が1件も保存されない不具合の原因の候補だった）
     */
    private val activityRecognitionPendingIntent: PendingIntent by lazy {
        val intent = Intent(this, ActivityRecognitionReceiver::class.java).apply {
            action = ACTION_ACTIVITY_RECOGNITION
        }
        PendingIntent.getBroadcast(
            this,
            REQUEST_CODE_ACTIVITY_RECOGNITION,
            intent,
            // FLAG_MUTABLE: 結果を追加データとして受け取るため（Android 12 以降は可変性の明示が必須）
            // FLAG_UPDATE_CURRENT: 既存のPendingIntentがあれば更新（extraのみ）
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    /** 記録を始めたか（始めずに止めたときは、止める処理をしない） */
    private var tracking = false

    /** バインドは使わない（状態は ServiceStateManager から見る） */
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        Log.d(TAG, "サービス作成")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isRunning = true
        Log.d(TAG, "サービス開始")

        // 権限不足チェック（開始する側の ServiceStateManager でも確かめている。ここは取り消された直後などの保険）
        if (!RecordingPermissions.allGranted(this)) {
            Log.e(TAG, "必要な権限が不足しているため停止します")
            stopSelf()
            return START_NOT_STICKY
        }

        // 開始し直し（すでに動いている）では変えない
        if (startedAt == 0L) startedAt = clock.millis()

        // 1. 通知を作成（今の記録の状態から。開始した直後は「位置を待っています」になる）
        val content = TrackingNotificationTexts.of(serviceStateManager.currentStatus())
        val notification = TrackingNotification.build(this, content)

        // 2. フォアグラウンドサービスとして開始
        startForeground(TrackingNotification.NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        shownContent = content

        // 本当の DB を開けない（復元に失敗して元のデータに戻しきれていない・DB がアプリより新しい版）間は記録しない
        // （DB が空の仮のもの。アプリの画面で理由を案内する）。
        // 開始を頼まれたら時間内にフォアグラウンドにする必要があるので、startForeground の後で止める
        if (DatabaseGate.isBlocked(this)) {
            Log.e(TAG, "本当の DB を開けないため停止します: ${DatabaseGate.block(this)}")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        tracking = true

        // 3. 行動認識を開始
        requestActivityUpdates()

        // 4. 新アーキテクチャのコンポーネント群を開始
        //    ※ PersistenceWriter は直接呼び出し方式になったため startListening 不要
        stillAddressGeocoder.startListening()
        sensorCollector.startListening()

        // 5. 追跡を開始
        //    TrackerController.handleServiceStart がDB/Storeから状態を復元するため、
        //    initialEventId は「新規発行が必要な場合の候補」として渡す。
        //    ギャップが短い場合は前回のeventIdが使われ、長い場合のみこのUUIDが使われる。
        val initialEventId = UUID.randomUUID().toString()
        trackerController.onSensorEvent(
            SensorEvent.ServiceStart(
                initialEventId = initialEventId,
                initialActivityType = ActivityEntity.TYPE_UNKNOWN
            )
        )

        // 6. 記録の状態を定期的に確かめ、常駐通知とウィジェットに反映する
        startStatusChecks()

        return START_STICKY
    }

    /**
     * 記録の状態を1分ごとに確かめる（GPS の取得頻度は変えない。保存済みの値と端末の設定を読むだけ）
     *
     * 開始し直し（onStartCommand が再び呼ばれる）でも、確かめる処理は1つだけにする。
     */
    private fun startStatusChecks() {
        if (statusJob?.isActive == true) return
        statusJob = mainScope.launch {
            while (isActive) {
                delay(STATUS_CHECK_INTERVAL_MS)
                checkStatus()
            }
        }
    }

    private fun checkStatus() {
        if (!tracking) return
        val snapshot = serviceStateManager.currentStatus()
        val content = TrackingNotificationTexts.of(snapshot)
        if (content != shownContent) {
            try {
                // 同じ通知IDで出し直す（フォアグラウンドの通知のまま、内容だけ変わる）
                NotificationManagerCompat.from(this).notify(TrackingNotification.NOTIFICATION_ID, TrackingNotification.build(this, content))
                shownContent = content
                Log.d(TAG, "常駐通知を更新: ${content.status}")
            } catch (e: SecurityException) {
                // 通知の権限がない（常駐通知は出ていないが、記録は続く）
                Log.w(TAG, "常駐通知を更新できませんでした: ${e.message}")
            }
        }
        recordingStatusUpdater.onStatusChecked(snapshot, reason = "記録中の確認")

        // 空き容量がないと WorkManager も動かないことがあるので、死活監視を待たずにここからも知らせる
        // （直ったときは、もう1回呼んで通知を消す）
        val problem = recordingHealthMonitor.hasStorageProblem()
        if (problem || storageProblem) recordingHealthMonitor.notifyIfNeeded()
        storageProblem = problem
    }

    override fun onDestroy() {
        isRunning = false
        startedAt = 0L
        // 止めた後に常駐通知を出し直さない
        mainScope.cancel()
        if (!tracking) {
            super.onDestroy()
            return
        }

        // 1. 追跡を停止
        trackerController.onSensorEvent(SensorEvent.ServiceStop)

        // 2. 新アーキテクチャのコンポーネント群を停止
        //    ※ PersistenceWriter は直接呼び出し方式のため stopListening 不要
        sensorCollector.stopListening()
        stillAddressGeocoder.stopListening()

        // 3. ActivityRecognition登録を解除
        removeActivityUpdates()
        tracking = false

        Log.d(TAG, "サービス停止")
        super.onDestroy()
    }

    /**
     * ActivityRecognitionの登録
     *
     * なぜlazyなPendingIntentを使うか:
     * - 毎回新規PendingIntentを作成すると、以前の登録が残り続ける
     * - lazyで同一インスタンスを使うことで、登録は常に1つだけになる
     */
    private fun requestActivityUpdates() {
        val client = ActivityRecognition.getClient(this)
        // 権限は起動時に確かめているが、その後に取り消されることがある
        try {
            client.requestActivityUpdates(TrackingConfig.ACTIVITY_UPDATES_INTERVAL_MS, activityRecognitionPendingIntent)
                .addOnSuccessListener {
                    Log.d(TAG, "行動認識開始成功")
                    trackerTrace.post(RecordingEventType.AR_REGISTERED, "登録しました（${TrackingConfig.ACTIVITY_UPDATES_INTERVAL_MS / 1000}秒ごと）")
                }
                .addOnFailureListener {
                    Log.e(TAG, "行動認識開始失敗: ${it.message}")
                    trackerTrace.post(RecordingEventType.AR_REGISTERED, "登録に失敗しました: ${it.message.orEmpty()}")
                }
        } catch (e: SecurityException) {
            Log.e(TAG, "行動認識の権限がないため開始できません: ${e.message}")
            trackerTrace.post(RecordingEventType.AR_REGISTERED, "権限がないため登録できませんでした")
        }
    }

    /**
     * ActivityRecognitionの登録解除
     *
     * なぜ必要か:
     * - サービス終了時に明示的に解除しないと、レシーバーが呼ばれ続ける可能性がある
     * - 同一のPendingIntentで解除することで確実に停止できる
     */
    private fun removeActivityUpdates() {
        val client = ActivityRecognition.getClient(this)
        // 権限が取り消された後の停止で落ちないようにする
        try {
            client.removeActivityUpdates(activityRecognitionPendingIntent)
                .addOnSuccessListener { Log.d(TAG, "行動認識停止成功") }
                .addOnFailureListener { Log.e(TAG, "行動認識停止失敗: ${it.message}") }
        } catch (e: SecurityException) {
            Log.e(TAG, "行動認識の権限がないため停止できません: ${e.message}")
        }
    }
}
