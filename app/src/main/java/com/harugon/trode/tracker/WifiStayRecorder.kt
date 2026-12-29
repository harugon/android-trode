package com.harugon.trode.tracker

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.util.Log
import com.harugon.trode.data.local.AccessPoint
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.WifiLinkEntity
import com.harugon.trode.data.local.WifiScanEntity
import com.harugon.trode.diagnostics.WifiTrialStore
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.GeoMath
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max

/**
 * 滞在中の Wi-Fi を残し、判定に使うか（初期値はオン。自分でオフにしたら、更新してもオフのまま）
 *
 * 記録は端末ごとだが、オン・オフの答えは機種変更で移す（オフにした人の新しい端末で、黙ってオンに戻さないため）。
 */
@Singleton
class WifiTrialSettings @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("wifi_trial", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _isNoticePending = MutableStateFlow(!prefs.contains(KEY_ENABLED))

    /** 初めからオンになっていることを、まだ知らせていないか（オン・オフのどちらかを選べば、もう知らせない） */
    val isNoticePending: StateFlow<Boolean> = _isNoticePending.asStateFlow()

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _enabled.value = enabled
        _isNoticePending.value = false
    }

    private companion object {
        const val KEY_ENABLED = "enabled"
    }
}

/**
 * 滞在らしいか・いま Wi-Fi を残すかを決める純粋なロジック
 *
 * 同じ場所（[STAY_RADIUS_M]）に [FIRST_MS] いたら1回目、そのあと [INTERVAL_MS] ごとに、1つの滞在で [MAX_SAMPLES] 回まで残す。
 * 位置が [STALE_MS] より古い（地下鉄で途切れたなど）・粗いときは、同じ場所にいるか分からないので残さない。
 */
class WifiStaySchedule {
    private var anchor: LocationSummary? = null
    private var samples = 0
    private var lastSampleAt = 0L

    /** いま残すときか（[location] は最後に採用した位置、[inVehicle] は乗り物に乗っているか） */
    fun isDue(now: Long, location: LocationSummary?, inVehicle: Boolean): Boolean {
        if (location == null || inVehicle) {
            anchor = null
            return false
        }
        val accuracy = location.accuracy?.toDouble() ?: Double.MAX_VALUE
        if (now - location.fixTime > STALE_MS || accuracy > STAY_RADIUS_M) return false
        val from = anchor
        if (from == null || GeoMath.distance(from.latitude, from.longitude, location.latitude, location.longitude) >
            max(STAY_RADIUS_M, accuracy + (from.accuracy ?: 0f))
        ) {
            anchor = location
            samples = 0
            return false
        }
        return samples < MAX_SAMPLES && now - from.fixTime >= FIRST_MS && (samples == 0 || now - lastSampleAt >= INTERVAL_MS)
    }

    /** 残した */
    fun sampled(now: Long) {
        samples++
        lastSampleAt = now
    }

    companion object {
        const val STAY_RADIUS_M = 100.0
        const val FIRST_MS = 3 * 60_000L
        const val INTERVAL_MS = 10 * 60_000L
        const val MAX_SAMPLES = 6
        const val STALE_MS = 5 * 60_000L
    }
}

/**
 * WifiStayRecorder: 滞在らしいときだけ、見えた Wi-Fi のアクセスポイントを残す（判定での使い方は WifiEvidence・PlaceContext）
 *
 * - 設定がオン（初期値）で、位置の記録中のときだけ動く
 * - 端末やほかのアプリが行ったスキャンの結果を先に使い、新しいものがないときだけ自分でスキャンを頼む（[REQUEST_INTERVAL_MS] に1回まで。
 *   断られたら、ほかのスキャンの結果を待つ）
 * - つないでいる Wi-Fi が変わったときも残す（[WifiLinkWatcher]。滞在に限らず、オンの間ずっと）
 * - しばらくつないでいた Wi-Fi が切れたら、動き出しの兆候として知らせる（[WifiDeparture]。静止中だけ細かく測位する）
 * - 残すのは番号・電波の強さ・周波数だけ。名前（SSID）は残さず、持ち主が位置の利用を断っているもの（名前が _nomap で終わるか _optout を含む）と、
 *   名前でスマートフォンのテザリングと分かるものは除く
 *
 * 状態はメインスレッドだけで読み書きする（start/stop は SensorCollector から、スキャンの知らせもメインスレッドに届く）。
 */
@Singleton
class WifiStayRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: WifiTrialSettings,
    private val trackerController: TrackerController,
    private val store: WifiTrialStore,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    private val wifi by lazy { context.getSystemService(WifiManager::class.java) }
    private var job: Job? = null

    /** 位置の記録を始めたとき（設定を変えれば、記録を止めずに始まり・終わる） */
    fun start() {
        if (job != null) return
        job = applicationScope.launch(Dispatchers.Main) {
            settings.enabled.collectLatest { enabled -> if (enabled) record() }
        }
    }

    /** 位置の記録を止めたとき */
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun record() {
        val schedule = WifiStaySchedule()
        var requestedAt = Long.MIN_VALUE / 2
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)) sample(schedule)
            }
        }
        val links = Channel<WifiLinkEntity>(Channel.UNLIMITED)
        applicationScope.launch { for (link in links) save { store.insert(link) } }
        links.trySend(WifiLinkEntity(time = clock.millis(), event = WifiLinkEntity.START))
        val departure = WifiDeparture()
        var leaving: Job? = null
        val watcher = WifiLinkWatcher(context, clock::millis) { link ->
            links.trySend(link)
            leaving?.cancel()
            leaving = if (departure.onLink(link.event, clock.elapsedRealtime())) applicationScope.launch(Dispatchers.Main) {
                delay(WifiDeparture.SETTLE_MS)
                if (departure.confirm(clock.elapsedRealtime())) {
                    // 空振りした直後の抑制と、移動中は無視する決まりは、ほかの兆候と同じ
                    trackerController.onSensorEvent(SensorEvent.MotionTrigger(reason = "Wi-Fi の切断", elapsedMs = clock.elapsedRealtime()))
                }
            } else null
        }
        val watching = watcher.start()
        val receiving = try {
            context.registerReceiver(receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
            true
        } catch (e: RuntimeException) {
            // 登録の数の上限など。スキャンの知らせがなくても、定期の確認と位置の記録は続ける
            Log.w(TAG, "Wi-Fi のスキャンの知らせを受け取れません: ${e.message}")
            false
        }
        try {
            while (true) {
                delay(CHECK_INTERVAL_MS)
                val now = clock.elapsedRealtime()
                if (isDue(schedule) && !sample(schedule) && now - requestedAt >= REQUEST_INTERVAL_MS) {
                    requestedAt = now
                    requestScan()
                }
            }
        } finally {
            if (receiving) context.unregisterReceiver(receiver)
            if (watching) watcher.stop()
            leaving?.cancel()
            links.trySend(WifiLinkEntity(time = clock.millis(), event = WifiLinkEntity.STOP))
            links.close()
        }
    }

    private fun isDue(schedule: WifiStaySchedule): Boolean {
        val state = trackerController.state.value
        return schedule.isDue(clock.millis(), state.lastSavedLocationSummary, state.activityType == ActivityEntity.TYPE_IN_VEHICLE)
    }

    /** 残すときで、新しい結果があれば残す（残したか） */
    @SuppressLint("MissingPermission")
    private fun sample(schedule: WifiStaySchedule): Boolean {
        if (!isDue(schedule)) return false
        val found = try {
            accessPointsOf(wifi?.scanResults.orEmpty(), clock.elapsedRealtime())
        } catch (e: SecurityException) {
            Log.w(TAG, "Wi-Fi の一覧を読めませんでした: ${e.message}")
            return false
        }
        if (found.isEmpty()) return false
        val now = clock.millis()
        schedule.sampled(now)
        applicationScope.launch { save { store.insert(WifiScanEntity(time = now, accessPoints = WifiScanEntity.encode(found))) } }
        return true
    }

    private suspend fun save(insert: suspend () -> Unit) {
        try {
            insert()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Wi-Fi の記録が残せなくても、位置の記録は続ける
            Log.w(TAG, "Wi-Fi の記録を保存できませんでした: ${e.message}")
        }
    }

    /** スキャンを頼む（結果は知らせで届く。非推奨だが、代わりの方法は用意されていない） */
    @Suppress("DEPRECATION")
    private fun requestScan() {
        val accepted = try {
            wifi?.startScan() == true
        } catch (e: SecurityException) {
            false
        }
        if (!accepted) Log.d(TAG, "Wi-Fi のスキャンを断られました。ほかのスキャンの結果を待ちます")
    }

    companion object {
        private const val TAG = "WifiStayRecorder"
        private const val CHECK_INTERVAL_MS = 60_000L
        private const val REQUEST_INTERVAL_MS = 5 * 60_000L

        /** これより前に見えたアクセスポイントは、いまの場所のものとみなさない */
        private const val FRESH_MS = 60_000L
        private const val MAX_ACCESS_POINTS = 60

        /** スマートフォンなどが、その場だけで出す電波の名前（人と一緒に動くので、場所の手がかりにならない） */
        private val PHONE_NAME = Regex("iphone|ipad|android|galaxy|xperia|pixel|aquos|^direct-", RegexOption.IGNORE_CASE)

        /** 名前から、残さないと決めているもの（持ち主が位置の利用を断っている・スマートフォンのテザリング）か */
        internal fun isExcluded(name: String): Boolean =
            name.endsWith("_nomap", ignoreCase = true) || name.contains("_optout", ignoreCase = true) || PHONE_NAME.containsMatchIn(name)

        /** 新しく見えたアクセスポイント（強い順に [MAX_ACCESS_POINTS] まで） */
        internal fun accessPointsOf(results: List<ScanResult>, elapsedMs: Long): List<AccessPoint> = results
            .filter { elapsedMs - it.timestamp / 1000 <= FRESH_MS && !it.BSSID.isNullOrEmpty() }
            .filterNot { isExcluded(it.wifiSsid?.toString()?.trim('"').orEmpty()) }
            .sortedByDescending { it.level }.take(MAX_ACCESS_POINTS)
            .map { AccessPoint(it.BSSID.lowercase(), it.level, it.frequency) }
    }
}
