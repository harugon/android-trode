package com.harugon.trode.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.util.Log
import com.harugon.trode.data.local.DiagnosticsDao
import com.harugon.trode.data.local.RecordingEventEntity
import com.harugon.trode.service.RecordingStatusUpdater
import com.harugon.trode.service.ServiceStateManager
import com.harugon.trode.service.health.HealthIssue
import com.harugon.trode.time.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 記録に関わる出来事を残す（記録の途切れに理由を添えるため。端末の中にだけ残す）
 *
 * - 記録の開始・停止: ServiceStateManager の「記録が有効か」の変化を見る
 * - 端末の起動: BootReceiver から
 * - アプリの終了の理由: 起動のたびに ApplicationExitInfo の新しいものを取り込む
 * - 記録を止める設定: 死活監視（15分ごと）で見つけた問題が変わったとき
 * - 記録の再開: 死活監視が止まっていた記録を再開したとき
 * - 電池まわりの状態（アプリの制限の段階・省電力モード・省電力時の位置情報）: 起動時・死活監視・省電力モードの切り替えで、
 *   前回から変わったとき
 * - 端末のスリープ（Doze）に入った・出た: アプリが動いている間（システムの通知を受け取れる間）だけ
 *
 * 外部へのクラッシュ送信に同意していれば、電池まわりの状態と記録が有効かをエラーのタグに、
 * 記録の途切れの診断にも同意していれば、出来事もエラーに添える（RemoteCrashReporter）。
 */
@Singleton
class RecordingEvents @Inject constructor(
    @ApplicationContext private val context: Context,
    private val diagnosticsDao: DiagnosticsDao,
    private val serviceStateManager: ServiceStateManager,
    private val recordingStatusUpdater: RecordingStatusUpdater,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock,
    private val crashStore: CrashStore,
    private val powerStateReader: PowerStateReader,
    private val remote: RemoteCrashReporter
) {
    companion object {
        private const val TAG = "RecordingEvents"
        private const val PREFS_NAME = "recording_events"
        private const val KEY_LAST_EXIT_AT = "last_exit_at"
        private const val KEY_LAST_ISSUES = "last_issues"
        private const val KEY_LAST_BOOT_AT = "last_boot_at"
        private const val KEY_LAST_POWER_STATE = "last_power_state"
        private const val KEY_LAST_IDLE = "last_device_idle"

        /** 残す期間 */
        private const val KEEP_MS = 180L * 24 * 60 * 60 * 1000

        /** 記録制御のログ（数が多い）を残す期間 */
        private const val TRACE_KEEP_MS = 14L * 24 * 60 * 60 * 1000

        /** 取り込むアプリの終了の数（新しい順） */
        private const val EXIT_LIMIT = 32
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    private var started = false

    /** 見始める（Application.onCreate で1回呼ぶ） */
    fun start() {
        if (started) return
        started = true
        applicationScope.launch {
            // 起動時の値は変化ではないので飛ばす
            serviceStateManager.isServiceEnabled.drop(1).collect { enabled ->
                record(if (enabled) RecordingEventType.RECORDING_STARTED else RecordingEventType.RECORDING_STOPPED)
                // ホーム画面のウィジェットの「記録中・停止中」をすぐ変える
                recordingStatusUpdater.refreshNow(if (enabled) "記録の開始" else "記録の停止")
            }
        }
        applicationScope.launch {
            serviceStateManager.isServiceEnabled.collect { enabled ->
                remote.setTags(mapOf("recording.enabled" to enabled.toString()))
            }
        }
        watchPowerChanges()
        applicationScope.launch {
            importExitReasons()
            recordBootIfNew()
            recordPowerState()
            recordDeviceIdle(powerStateReader.isDeviceIdle())
            diagnosticsDao.deleteEventsBefore(clock.millis() - KEEP_MS)
            diagnosticsDao.deleteEventsOfTypesBefore(RecordingEventType.TRACE_NAMES, clock.millis() - TRACE_KEEP_MS)
        }
    }

    /** 端末が起動した（起動した時刻で残す。同じ起動を二重に残さない） */
    fun recordBootIfNew() {
        val bootAt = clock.millis() - clock.elapsedRealtime()
        // 時計の調整で起動時刻の計算が少しずれても、同じ起動とみなす
        if (kotlin.math.abs(bootAt - prefs.getLong(KEY_LAST_BOOT_AT, 0L)) < 60_000L) return
        prefs.edit().putLong(KEY_LAST_BOOT_AT, bootAt).apply()
        // 初めて動いたときは残さない
        if (prefs.contains(KEY_LAST_EXIT_AT)) applicationScope.launch { insert(RecordingEventEntity(time = bootAt, type = RecordingEventType.DEVICE_BOOT.name)) }
    }

    /** 止まっていた記録を再開した */
    fun recordRecovered() {
        applicationScope.launch { record(RecordingEventType.SERVICE_RECOVERED) }
    }

    /**
     * 記録を止める設定の問題（前回から増えたものだけ残す）
     */
    fun recordIssues(issues: List<HealthIssue>) {
        val current = issues.map { it.name }.toSet()
        val previous = prefs.getStringSet(KEY_LAST_ISSUES, emptySet()).orEmpty()
        if (current == previous) return
        prefs.edit().putStringSet(KEY_LAST_ISSUES, current).apply()
        val added = issues.filter { it.name !in previous }
        if (added.isEmpty()) return
        applicationScope.launch {
            val now = clock.millis()
            insertAll(added.map {
                RecordingEventEntity(time = now, type = RecordingEventType.SETTING_ISSUE.name, detail = it.title)
            })
        }
    }

    /**
     * 電池まわりの状態（前回から変わったときだけ残す。初めて読んだときは基準として残す）
     */
    fun recordPowerState() {
        val state = try {
            powerStateReader.read()
        } catch (e: Exception) {
            Log.w(TAG, "電池まわりの状態を読めませんでした: ${e.message}")
            return
        }
        remote.setTags(RemoteDiagnostics.powerTags(state, idle = null))
        val encoded = state.encode()
        synchronized(this) {
            if (prefs.getString(KEY_LAST_POWER_STATE, null) == encoded) return
            prefs.edit().putString(KEY_LAST_POWER_STATE, encoded).apply()
        }
        applicationScope.launch { record(RecordingEventType.POWER_STATE, encoded) }
    }

    /** 端末のスリープ（Doze）に入った・出た（前回と同じなら残さない） */
    private fun recordDeviceIdle(idle: Boolean) {
        remote.setTags(RemoteDiagnostics.powerTags(state = null, idle = idle))
        val detail = PowerLabels.idleDetail(idle)
        synchronized(this) {
            if (prefs.getString(KEY_LAST_IDLE, null) == detail) return
            prefs.edit().putString(KEY_LAST_IDLE, detail).apply()
        }
        applicationScope.launch { record(RecordingEventType.DEVICE_IDLE, detail) }
    }

    /**
     * 省電力モードの切り替えと、端末のスリープ（Doze）の出入りを受け取る
     *
     * どちらもアプリが動いている間に登録した受け取り口にしか届かない（マニフェストでは受け取れない）。
     * 記録中は常駐サービスがプロセスを保つので、記録している間は受け取れる。
     */
    private fun watchPowerChanges() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> recordPowerState()
                    PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED -> recordDeviceIdle(powerStateReader.isDeviceIdle())
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
        }
        try {
            // システムからの通知は、外部に公開しない受け取り口にも届く
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
            Log.w(TAG, "省電力・スリープの通知を受け取れませんでした: ${e.message}")
        }
    }

    /** アプリが終了した理由のうち、まだ取り込んでいないもの */
    private suspend fun importExitReasons() {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val exits = try {
            am.getHistoricalProcessExitReasons(context.packageName, 0, EXIT_LIMIT)
        } catch (e: Exception) {
            Log.w(TAG, "終了の理由を読めませんでした: ${e.message}")
            return
        }
        val imported = prefs.getStringSet("native_exits", emptySet()).orEmpty().toMutableSet()
        exits.filter { it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE }.forEach { exit ->
            val key = "${exit.timestamp}:${exit.pid}"
            if (key in imported) return@forEach
            try {
                exit.traceInputStream?.let {
                    val summary = NativeTombstone.read(it)
                    if (crashStore.writeNative(exit.timestamp, exit.pid, summary)) {
                        remote.reportNativeCrash(summary)
                        imported.add(key)
                        prefs.edit().putStringSet("native_exits", imported.toSet()).apply()
                    }
                }
            } catch (_: Exception) {
                Log.w(TAG, "ネイティブのトレースを読めませんでした")
            }
        }
        val firstRun = !prefs.contains(KEY_LAST_EXIT_AT)
        val lastAt = prefs.getLong(KEY_LAST_EXIT_AT, 0L)
        val fresh = exits.filter { it.timestamp > lastAt }
        if (fresh.isNotEmpty()) prefs.edit().putLong(KEY_LAST_EXIT_AT, fresh.maxOf { it.timestamp }).apply()
        else if (firstRun) prefs.edit().putLong(KEY_LAST_EXIT_AT, clock.millis()).apply()
        // この機能を入れる前の終了は、記録の途切れとの対応が分からないので取り込まない
        if (firstRun) return
        if (fresh.isEmpty()) return
        insertAll(fresh.map {
            RecordingEventEntity(
                time = it.timestamp,
                type = RecordingEventType.PROCESS_EXIT.name,
                detail = "${it.reason}|${it.description.orEmpty().take(200)}"
            )
        })
        Log.d(TAG, "アプリの終了の理由を ${fresh.size}件取り込んだ")
    }

    private suspend fun record(type: RecordingEventType, detail: String? = null) {
        insert(RecordingEventEntity(time = clock.millis(), type = type.name, detail = detail))
    }

    private suspend fun insert(event: RecordingEventEntity) {
        RemoteDiagnostics.event(event)?.let(remote::addEvent)
        try {
            diagnosticsDao.insertEvent(event)
        } catch (e: Exception) {
            Log.w(TAG, "出来事を残せませんでした: ${e.message}")
        }
    }

    private suspend fun insertAll(events: List<RecordingEventEntity>) {
        events.forEach { e -> RemoteDiagnostics.event(e)?.let(remote::addEvent) }
        try {
            diagnosticsDao.insertEvents(events)
        } catch (e: Exception) {
            Log.w(TAG, "出来事を残せませんでした: ${e.message}")
        }
    }
}
