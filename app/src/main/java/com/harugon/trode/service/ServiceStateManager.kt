package com.harugon.trode.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.location.LocationManager
import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.data.local.DatabaseGate
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.PendingRecords
import com.harugon.trode.tracker.TrackerStateStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * サービス状態を管理するクラス
 * - サービスの開始・停止
 * - 状態の永続化
 * - 実際の実行状態の監視
 *
 * 状態判定の設計思想:
 * - ActivityRecognitionService.isRunning（静的フィールド）は補助的に使用
 * - 最後に位置を採用した時刻（TrackerStateStore）を主たる判定基準とする
 *
 * なぜ isRunning に依存しないか:
 * - 静的フィールドはプロセス再起動時にリセットされる
 * - システムがサービスを強制終了した場合、onDestroy() が呼ばれず isRunning が更新されない
 * - 最後に位置を採用した時刻は TrackerStateStore に永続化されており、プロセス再起動後も有効
 * - 実際に位置を取得できているかどうかが、サービスの「健全性」の真の指標
 * - 復旧の判定では、同じプロセス内のサービスが動いているかを別に確かめる
 *
 * 最後に位置を採用した時刻は、記録側（TrackerController）が採用のたびに TrackerStateStore へ保存している。
 * ここでは別に持たず、そこから読む（別に持つと、書き忘れたときに記録の停止を検知できなくなる）。
 */
@Singleton
class ServiceStateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackerStateStore: TrackerStateStore,
    private val clock: AppClock,
    private val pendingRecords: PendingRecords = PendingRecords()
) {
    companion object {
        private const val TAG = "ServiceStateManager"
        private const val PREFS_NAME = "service_state_prefs"
        private const val KEY_SERVICE_ENABLED = "service_enabled"

        /** 記録をオンにした時刻（オンにし直した直後に、前回の古い位置で「位置が古い」と判定しないため） */
        private const val KEY_ENABLED_AT = "enabled_at"

        /**
         * 位置取得の警告閾値（ミリ秒）
         *
         * なぜ10分か:
         * - 通常の位置取得間隔は最大でも1分（静止時）
         * - 10分間更新がなければ、何らかの問題が発生している可能性が高い
         * - 短すぎると誤警告が増え、長すぎると問題検出が遅れる
         *
         * 記録の状態（RecordingStatusPolicy）の「注意」と同じ値（アプリ・ウィジェット・通知で目安をそろえる）。
         */
        const val LOCATION_WARNING_THRESHOLD_MS = RecordingStatusPolicy.CAUTION_MS

        /**
         * サービスが「活動中」と判断する閾値（ミリ秒）
         *
         * なぜ5分か:
         * - 位置取得間隔の最大値（1分）に対して十分な余裕を持たせる
         * - バックグラウンド制限やDozeモードによる遅延を考慮
         * - この閾値内であれば「正常動作中」と判断
         */
        const val SERVICE_ACTIVE_THRESHOLD_MS = 5 * 60 * 1000L

        /**
         * 開始を頼んでから、サービスが動き出すのを待つ時間（ミリ秒）
         *
         * 開始を頼んでもサービスの onCreate はすぐには呼ばれない。その間に状態を見て
         * 「記録が止まっています」と出さないようにする（ウィジェットは開始の直後に更新する）。
         */
        const val START_GRACE_MS = 60 * 1000L
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _isServiceEnabled = MutableStateFlow(prefs.getBoolean(KEY_SERVICE_ENABLED, false))
    val isServiceEnabled: StateFlow<Boolean> = _isServiceEnabled.asStateFlow()

    private val _isServiceActuallyRunning = MutableStateFlow(false)
    val isServiceActuallyRunning: StateFlow<Boolean> = _isServiceActuallyRunning.asStateFlow()

    private val _lastLocationTime = MutableStateFlow(lastAdoptedAt())

    /** 最後に位置を採用した時刻（記録していなければ 0） */
    val lastLocationTime: StateFlow<Long> = _lastLocationTime.asStateFlow()

    private val _locationWarning = MutableStateFlow<LocationWarning?>(null)
    val locationWarning: StateFlow<LocationWarning?> = _locationWarning.asStateFlow()

    /** 最後に開始を頼んだ時刻（このプロセスで頼んでいなければ 0） */
    @Volatile
    private var lastStartRequestedAt = 0L

    private val _recordingStatus = MutableStateFlow(RecordingSnapshot.STOPPED)

    /**
     * 記録の状態（アプリ・ウィジェット・通知で同じものを使う）
     *
     * 状態を確かめる処理（checkServiceRunning・checkLocationStatus・currentStatus）や開始・停止のたびに新しくなる。
     * 警告のバナーを「後で」で閉じても、問題が続いていれば状態は変わらない。
     */
    val recordingStatus: StateFlow<RecordingSnapshot> = _recordingStatus.asStateFlow()

    init {
        // 初期状態を設定
        // lastLocationTime が最近であれば、isRunning より信頼できる指標として使用
        updateServiceRunningState()
    }

    private fun lastAdoptedAt(): Long = trackerStateStore.loadLastLocation()?.receivedAt ?: 0L

    /**
     * 最後に位置を採用した時刻を読み直す
     *
     * 記録側は SharedPreferences に書くだけで通知しないので、確認の前（画面の表示時・ウォッチドッグ）に呼ぶ。
     */
    fun refreshLastLocationTime() {
        _lastLocationTime.value = lastAdoptedAt()
    }

    /**
     * サービス実行状態を更新
     *
     * なぜ lastLocationTime を主に使うか:
     * - isRunning はプロセス状態に依存し、不安定
     * - lastLocationTime は永続化されており、実際の動作を反映している
     * - 両方をチェックすることで、より正確な状態判定が可能
     */
    private fun updateServiceRunningState() {
        refreshLastLocationTime()
        val staticIsRunning = ActivityRecognitionService.isRunning
        val lastTime = _lastLocationTime.value
        val currentTime = clock.millis()
        val timeSinceLastLocation = currentTime - lastTime

        // 判定ロジック:
        // 1. 静的フィールドがtrueなら、サービスは動作中
        // 2. 静的フィールドがfalseでも、最近位置を取得していればサービスは動作中と判断
        //    （プロセス再起動で静的フィールドがリセットされたケース）
        // 3. 開始を頼んだ直後は、サービスが動き出すのを待つ
        val isActuallyRunning = staticIsRunning ||
                (lastTime > 0 && timeSinceLastLocation < SERVICE_ACTIVE_THRESHOLD_MS) ||
                (lastStartRequestedAt > 0 && currentTime - lastStartRequestedAt in 0 until START_GRACE_MS)

        _isServiceActuallyRunning.value = isActuallyRunning
        publishStatus(currentTime)

        Log.d(TAG, "サービス状態更新: staticIsRunning=$staticIsRunning, " +
                "timeSinceLastLocation=${timeSinceLastLocation / 1000}秒, " +
                "isActuallyRunning=$isActuallyRunning")
    }

    /**
     * サービスを開始
     *
     * 記録に必要な権限が足りなければ開始せず、警告にする（サービスは権限がないと起動直後に止まり、
     * 「記録中」の表示のまま何も記録されなくなるため）。
     *
     * @return 開始を依頼できたか
     */
    fun startService(): Boolean {
        Log.d(TAG, "サービス開始要求")
        if (!RecordingPermissions.allGranted(context)) {
            Log.w(TAG, "記録に必要な権限がないため開始しません: ${RecordingPermissions.missing(context)}")
            _locationWarning.value = LocationWarning(
                type = WarningType.PERMISSION_DENIED,
                message = when {
                    RecordingPermissions.hasLocation(context) -> "記録には身体活動の許可が必要です。"
                    RecordingPermissions.hasActivityRecognition(context) -> "記録には位置情報の許可が必要です。"
                    else -> "記録には位置情報と身体活動の許可が必要です。"
                }
            )
            publishStatus()
            return false
        }
        // 本当の DB を開けない間は、記録を始めない（記録の有効・無効の設定はそのまま）
        val block = DatabaseGate.block(context)
        if (block != null) {
            Log.w(TAG, "本当の DB を開けないため開始しません: $block")
            _locationWarning.value = LocationWarning(
                type = WarningType.SERVICE_START_FAILED,
                message = when (block) {
                    DatabaseGate.Block.RestoreIncomplete -> "復元に失敗した記録を元に戻せていないため、記録を始められません"
                    is DatabaseGate.Block.NewerThanApp -> "記録がこのアプリより新しい版で保存されているため、記録を始められません。新しい版のアプリを入れてください"
                }
            )
            publishStatus()
            return false
        }
        val intent = Intent(context, ActivityRecognitionService::class.java)
        return try {
            context.startForegroundService(intent)
            lastStartRequestedAt = clock.millis()
            setServiceEnabled(true)
            _isServiceActuallyRunning.value = true
            // サービス開始成功時は警告をクリア
            clearLocationWarning()
            Log.d(TAG, "サービス開始成功、isServiceEnabled=${_isServiceEnabled.value}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "サービス開始失敗: ${e.message}")
            _locationWarning.value = LocationWarning(
                type = WarningType.SERVICE_START_FAILED,
                message = "記録を開始できませんでした。もう一度お試しください。"
            )
            publishStatus()
            false
        }
    }

    /**
     * サービスを停止
     */
    fun stopService() {
        Log.d(TAG, "サービス停止要求")
        val intent = Intent(context, ActivityRecognitionService::class.java)
        context.stopService(intent)
        lastStartRequestedAt = 0L
        setServiceEnabled(false)
        _isServiceActuallyRunning.value = false
        clearLocationWarning()
    }

    /**
     * サービス有効状態を永続化
     */
    private fun setServiceEnabled(enabled: Boolean) {
        val editor = prefs.edit().putBoolean(KEY_SERVICE_ENABLED, enabled)
        // オフからオンにしたときだけ記録を始めた時刻にする（復旧・端末の起動での開始し直しでは変えない）
        if (enabled && !_isServiceEnabled.value) editor.putLong(KEY_ENABLED_AT, clock.millis())
        editor.apply()
        _isServiceEnabled.value = enabled
    }

    /** 記録をオンにした時刻（分からなければ 0） */
    private fun enabledAt(): Long = prefs.getLong(KEY_ENABLED_AT, 0L)

    /**
     * 位置取得状態をチェック
     */
    fun checkLocationStatus() {
        refreshLastLocationTime()
        val currentTime = clock.millis()
        if (!_isServiceEnabled.value) {
            publishStatus(currentTime)
            return
        }

        val lastTime = _lastLocationTime.value
        // 記録の状態と同じ数え方にする（記録をオンにし直した・サービスが開始し直した直後は、前回の古い位置ではなく、
        // 開始した時刻から数える）。権限・位置情報オフ・サービスの停止のときも、届いていなければ警告する
        publishStatus(currentTime)
        val timeSinceLastLocation = _recordingStatus.value.silentForMs

        if (timeSinceLastLocation > LOCATION_WARNING_THRESHOLD_MS) {
            _locationWarning.value = LocationWarning(
                type = WarningType.NO_LOCATION_UPDATE,
                message = txtCount(R.plurals.no_location_for_minutes, (timeSinceLastLocation / 60000).toInt(), timeSinceLastLocation / 60000),
                lastLocationTime = lastTime
            )
        } else if (_locationWarning.value?.type == WarningType.NO_LOCATION_UPDATE) {
            // 位置が届くようになった
            clearLocationWarning()
        }
    }

    /**
     * 今の記録の状態を確かめて返す（ウィジェット・通知を作るときに呼ぶ）
     *
     * 最後の位置・サービスが動いているか・権限・端末の位置情報を読み直す。
     * 警告（locationWarning）は出さない（警告を出すかは checkServiceRunning・checkLocationStatus が決める）。
     */
    fun currentStatus(): RecordingSnapshot {
        updateServiceRunningState()
        return _recordingStatus.value
    }

    /** 記録の状態を、今の値から計算し直して流す */
    private fun publishStatus(now: Long = clock.millis()) {
        val inputs = RecordingInputs(
            enabled = _isServiceEnabled.value,
            permissionsGranted = RecordingPermissions.allGranted(context),
            locationEnabled = isLocationEnabled(),
            serviceRunning = _isServiceActuallyRunning.value,
            startFailed = _locationWarning.value?.type == WarningType.SERVICE_START_FAILED,
            saveFailing = pendingRecords.failure.value?.shouldReport(now) == true,
            lastFixAt = _lastLocationTime.value,
            enabledAt = enabledAt(),
            serviceStartedAt = maxOf(lastStartRequestedAt, ActivityRecognitionService.startedAt)
        )
        _recordingStatus.value = RecordingStatusPolicy.evaluate(inputs, now)
    }

    private fun isLocationEnabled(): Boolean =
        context.getSystemService(LocationManager::class.java)?.isLocationEnabled ?: true

    /**
     * サービスが実際に動作しているかチェック
     *
     * なぜ lastLocationTime を主に使うか:
     * - ActivityRecognitionService.isRunning は静的フィールドで、プロセス終了時にリセットされる
     * - システムによるサービス強制終了時、onDestroy() が呼ばれない場合がある
     * - lastLocationTime は永続化されており、実際の動作状態を正確に反映する
     *
     * @return true: サービスは動作中（または最近動作していた）
     */
    fun checkServiceRunning(): Boolean {
        updateServiceRunningState()
        val isRunning = _isServiceActuallyRunning.value

        // 有効なのに動いていない場合は警告
        if (_isServiceEnabled.value && !isRunning) {
            _locationWarning.value = LocationWarning(
                type = WarningType.SERVICE_NOT_RUNNING,
                message = txt(R.string.the_recording_service_has_stopped)
            )
        }

        return isRunning
    }

    /** 復旧用の判定。以前のプロセスで取得した位置では、今のサービスの実行を確認できない。 */
    fun isServiceInstanceRunning(): Boolean {
        val now = clock.millis()
        return ActivityRecognitionService.isRunning ||
                (lastStartRequestedAt > 0 && now - lastStartRequestedAt in 0 until START_GRACE_MS)
    }

    /**
     * サービスの復旧を試行（止めてから開始し直す）
     */
    fun tryRecoverService() {
        Log.d(TAG, "サービス復旧を試行")
        val intent = Intent(context, ActivityRecognitionService::class.java)
        context.stopService(intent)
        startService()
    }

    /**
     * 警告をクリア
     */
    fun clearLocationWarning() {
        _locationWarning.value = null
        publishStatus()
    }

    /**
     * アプリ起動時に呼び出す - 必要ならサービスを復旧
     */
    fun onAppStart() {
        if (_isServiceEnabled.value) {
            checkServiceRunning()
            if (!isServiceInstanceRunning()) {
                Log.d(TAG, "サービスが停止していたため復旧を試行")
                // 起動途中のサービスを止めないよう、停止せずに開始を依頼する
                startService()
            } else {
                checkLocationStatus()
            }
        }
    }
}

/**
 * 位置取得の警告情報
 */
data class LocationWarning(
    val type: WarningType,
    val message: String,
    val lastLocationTime: Long = 0L
)

/**
 * 警告の種類
 */
enum class WarningType {
    NO_LOCATION_UPDATE,     // 位置更新がない
    SERVICE_NOT_RUNNING,    // サービスが動いていない
    SERVICE_START_FAILED,   // サービス開始失敗
    PERMISSION_DENIED       // 権限がない
}
