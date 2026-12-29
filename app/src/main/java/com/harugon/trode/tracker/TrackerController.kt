package com.harugon.trode.tracker

import android.util.Log
import androidx.annotation.VisibleForTesting
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationDao
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.service.filter.FilterIssue
import com.harugon.trode.service.filter.FilterIssueType
import com.harugon.trode.service.filter.RejectReason
import com.harugon.trode.service.filter.StorageFilter
import com.harugon.trode.service.filter.StorageFilterResult
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.GeoMath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * TrackerController: 状態機械・制御の中枢
 *
 * 【書き込みの仕方】
 * PersistenceWriter の suspend 関数を直接呼び出す。同じコルーチンの中でDB書き込みまで完結するため、
 * コルーチンが完了した時点でDBには必ず書かれている（Channelに貯めると、killされたときに消える）。
 *
 * 【kill後の状態復元】
 * ServiceStartイベント受信時にDBとTrackerStateStoreから状態を復元:
 * - lastSavedLocationSummary: DBのgetLatestAdoptedLocation()から
 * - lastActivityType/eventId: TrackerStateStoreから
 * 時間ギャップに応じてeventIdを継続するか新規発行するかを判断。
 *
 * 設計原則:
 * - TrackerStateの更新は唯一この箇所で行う
 * - AR/GPSの入力を統合し、最終状態とinterval/priorityを決定
 * - Room操作は PersistenceWriter に委譲（直接suspend呼び出し）
 * - FusedLocationProviderClientの直接呼び出しも禁止（TrackingCommandで依頼）
 *
 * 責務:
 * - 降格ゲート・GPS昇格（連続証拠）のロジック
 * - 動き出しの兆候を検知したときのプローブ（一時的な高頻度測位）
 * - ワープ却下が続いたときの参照点の再設定
 * - LocationRequest更新のコマンド発行
 * - 永続化の直接実行（PersistenceWriter呼び出し）
 * - kill後の状態復元
 */
@Singleton
class TrackerController @Inject constructor(
    private val storageFilter: StorageFilter,
    private val persistenceWriter: PersistenceWriter,
    private val trackerStateStore: TrackerStateStore,
    private val locationDao: LocationDao,
    private val trackerTrace: TrackerTrace,
    private val mslAltitudeResolver: MslAltitudeResolver,
    private val applicationScope: CoroutineScope,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "TrackerController"

        /**
         * kill後に「同じセグメントを継続する」とみなすギャップの閾値
         *
         * これより短い空白なら前の eventId を引き継ぐ（連続性重視）。
         * これより長い空白なら新しい eventId を発行（ギャップ明示）。
         */
        private const val CONTINUITY_GAP_MS = 10 * 60 * 1000L  // 10分

        /** ワープ却下した点を参照点の再設定候補として保持する時間 */
        private const val REANCHOR_WINDOW_MS = 2 * 60 * 1000L
    }

    // ═══════════════════════════════════════════════════════════
    // Single Source of Truth
    // ═══════════════════════════════════════════════════════════

    private val _state = MutableStateFlow(TrackerState())
    val state: StateFlow<TrackerState> = _state.asStateFlow()

    // ═══════════════════════════════════════════════════════════
    // Output Channels（制御コマンドとジオコードリクエストのみ）
    // ※ 永続化コマンドChannelは廃止（直接呼び出しに変更）
    // ═══════════════════════════════════════════════════════════

    private var retryAfterMs = 0L
    private var retryDelayMs = TrackingConfig.LOCATION_STALE_THRESHOLD_MS

    private fun resetRetries() {
        retryAfterMs = 0L
        retryDelayMs = TrackingConfig.LOCATION_STALE_THRESHOLD_MS
    }

    private val _trackingCommands = Channel<TrackingCommand>(Channel.BUFFERED)
    val trackingCommands = _trackingCommands.receiveAsFlow()

    private val _geocodeRequests = Channel<GeocodeRequest>(Channel.BUFFERED)
    val geocodeRequests = _geocodeRequests.receiveAsFlow()

    // ═══════════════════════════════════════════════════════════
    // STILL中の位置リスト（ジオコード用）
    // ═══════════════════════════════════════════════════════════

    private val stillLocations = mutableListOf<android.location.Location>()

    /** 位置のズレをきっかけに最後にプローブした時刻（elapsedRealtime） */
    private var lastLocationProbeElapsedMs = 0L

    /** 記録を始めてから行動認識を保存できたか（最初の1件だけ記録制御のログに残す） */
    private var arResultSaved = false

    // ═══════════════════════════════════════════════════════════
    // Event Processing (Input)
    // ═══════════════════════════════════════════════════════════

    /**
     * 受信順に1件ずつ処理するためのキュー
     *
     * イベントごとに別コルーチンを起動すると、IOスレッド上で並行に処理され、
     * 処理順が受信順と一致しない。位置の時刻順チェック（逆転・古いキャッシュの除外）や
     * 参照点の更新は順序に依存するため、単一の消費者で直列に処理する。
     * キューに残ったイベントがkillで失われるリスクは、未実行のコルーチンと同等で増えない。
     */
    private val eventQueue = Channel<SensorEvent>(Channel.UNLIMITED)

    /** テスト用: 処理を終えたイベントの数（キューの処理が追いついたかを待つのに使う） */
    @VisibleForTesting
    internal val processedEventCount = MutableStateFlow(0L)

    init {
        applicationScope.launch {
            for (event in eventQueue) {
                try {
                    processSensorEvent(event)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 1件の失敗で以降の処理が止まらないようにする
                    Log.e(TAG, "センサーイベント処理失敗: ${event::class.simpleName} ${e.message}", e)
                } finally {
                    processedEventCount.value++
                }
            }
        }
    }

    /**
     * センサーイベントを処理
     *
     * コールバックから呼ばれる軽量なエントリポイント。
     * 受信順にキューへ積み、単一の消費者が状態更新と永続化を行う。
     */
    fun onSensorEvent(event: SensorEvent) {
        eventQueue.trySend(event)
    }

    // ═══════════════════════════════════════════════════════════
    // Internal Event Processing
    // ═══════════════════════════════════════════════════════════

    private suspend fun processSensorEvent(event: SensorEvent) {
        when (event) {
            is SensorEvent.ServiceStart -> handleServiceStart(event)
            is SensorEvent.ServiceStop -> handleServiceStop()
            is SensorEvent.ActivitySample -> handleActivitySample(event)
            is SensorEvent.LocationSample -> handleLocationSample(event)
            is SensorEvent.HealthTick -> handleHealthTick(event)
            is SensorEvent.MotionTrigger -> handleMotionTrigger(event)
            is SensorEvent.FastFixes -> handleFastFixes(event)
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Event Handlers
    // ═══════════════════════════════════════════════════════════

    /**
     * サービス開始ハンドラ
     *
     * kill後の状態復元を行う:
     * 1. TrackerStateStoreからAR状態（eventId, activityType）を復元
     * 2. DBから最後に採用した位置を復元（フィルタ基準点）
     * 3. ギャップが短ければeventIdを継続、長ければ新規発行
     */
    private suspend fun handleServiceStart(event: SensorEvent.ServiceStart) {
        val now = clock.millis()

        // ── 1. 最後の位置をDBから復元 ──────────────────────────────────
        val lastLocation = locationDao.getLatestAdoptedLocation()
        val locationSummary = lastLocation?.let { LocationSummary.from(it) }

        // ── 2. 前回AR状態をStoreから復元 ──────────────────────────────
        val savedArState = trackerStateStore.loadArState()
        val savedLocState = trackerStateStore.loadLastLocation()

        // ── 3. ギャップ判定 ────────────────────────────────────────────
        //   位置の空白が短ければ前回のeventIdを引き継ぐ（連続性）
        //   空白が長ければ新規発行（ギャップを明示）
        val lastFixTime = lastLocation?.fixTime ?: savedLocState?.fixTime ?: 0L
        val gapMs = if (lastFixTime > 0) now - lastFixTime else Long.MAX_VALUE

        val resolvedEventId: String
        val resolvedActivityType: String

        if (savedArState != null && gapMs < CONTINUITY_GAP_MS) {
            // ギャップ小 + AR状態あり: eventId・activityType を継続
            resolvedEventId = savedArState.eventId
            resolvedActivityType = savedArState.activityType
            Log.d(TAG, "状態復元: gap=${gapMs / 1000}秒 → eventId継続 ${resolvedEventId.take(8)}")
        } else if (gapMs < CONTINUITY_GAP_MS && savedLocState?.eventId != null) {
            // ギャップ小 + AR状態欠落: 位置状態の eventId をフォールバック採用
            // AR SharedPreferences が破損・未保存でも連続性を維持する
            // activityType は AR が正とするため初期値のままにする
            resolvedEventId = savedLocState.eventId
            resolvedActivityType = event.initialActivityType
            Log.d(TAG, "状態復元(AR欠落): gap=${gapMs / 1000}秒 → eventIdフォールバック ${resolvedEventId.take(8)}")
        } else {
            // ギャップ大または履歴なし: 新規 eventId を発行
            resolvedEventId = event.initialEventId
            resolvedActivityType = savedArState?.activityType ?: event.initialActivityType
            if (savedArState != null || savedLocState != null) {
                Log.d(TAG, "状態復元: gap=${gapMs / 1000}秒 → 新eventId ${resolvedEventId.take(8)}")
            } else {
                Log.d(TAG, "初回起動 → 新eventId ${resolvedEventId.take(8)}")
            }
        }

        resetRetries()
        val initialInterval = getIntervalForActivity(resolvedActivityType)
        val initialPriority = getPriorityForActivity(resolvedActivityType, initialInterval)
        arResultSaved = false

        // 再起動を繰り返しても、行動認識が届いていない時間と、位置がとどまっている時間を数え直さない
        val elapsedOffset = clock.elapsedRealtime() - now
        val lastArReceivedAt = trackerStateStore.loadLastArReceivedAt()?.takeIf { it <= now } ?: now
        val settled = locationDao.getAdoptedLocationsBetween(now - TrackingConfig.AR_SILENT_TO_STILL_MS - TrackingConfig.SETTLED_MAX_GAP_MS, now)
            .fold(null as SettledFix?) { previous, fix ->
                SettledFix.next(previous, fix.latitude, fix.longitude, fix.accuracy, fix.speed, fix.fixTime + elapsedOffset)
            }

        updateState { currentState ->
            var newState = currentState.copy(
                isTracking = true,
                session = currentState.session + 1,
                trackingStartedMs = clock.elapsedRealtime(),
                lastGpsElapsedMs = 0L,
                eventId = resolvedEventId,
                activityType = resolvedActivityType,
                intervalMs = initialInterval,
                priority = initialPriority,
                lastArElapsedMs = lastArReceivedAt + elapsedOffset,
                lastSavedLocationSummary = locationSummary,  // ← DB復元（フィルタ基準点）
                settled = settled
            )

            // STILL状態なら開始時刻をセット
            if (resolvedActivityType == ActivityEntity.TYPE_STILL) {
                newState = newState.copy(stillStartElapsedMs = clock.elapsedRealtime())
                stillLocations.clear()
            }

            newState
        }

        // LocationRequest開始コマンド発行
        _trackingCommands.send(
            TrackingCommand.StartLocationUpdates(initialInterval, initialPriority)
        )

        Log.d(
            TAG, "サービス開始: eventId=${resolvedEventId.take(8)}, " +
                    "activity=$resolvedActivityType, " +
                    "interval=${initialInterval / 1000}秒, " +
                    "lastLocation=${if (locationSummary != null) "復元" else "なし"}"
        )
    }

    private suspend fun handleServiceStop() {
        updateState { currentState ->
            currentState.copy(
                isTracking = false,
                stillStartElapsedMs = 0L,
                probeUntilElapsedMs = 0L,
                pendingWarp = null,
                fastFixes = false
            )
        }
        stillLocations.clear()

        // 明示的停止時にストア状態をクリア
        // OOM kill では onDestroy() が呼ばれないためここには到達しない。
        // つまり実質「ユーザーが意図した停止」のみでクリアされる。
        // クリアしないと次回起動時に古い eventId/activityType が復元されセッションが混在する。
        trackerStateStore.clear()

        _trackingCommands.send(TrackingCommand.StopLocationUpdates)
        Log.d(TAG, "サービス停止")
    }

    /** 1秒ごとの測位の切り替え（移動中でなければ、次に車の移動になったときから効く） */
    private suspend fun handleFastFixes(event: SensorEvent.FastFixes) {
        val state = _state.value
        if (!state.isTracking || state.fastFixes == event.enabled) return
        updateState { it.copy(fastFixes = event.enabled) }
        sendEffectiveRequest()
    }

    /**
     * アクティビティサンプルハンドラ
     *
     * 【変更点】 _persistCommands.send() → persistenceWriter.persistActivity() 直接呼び出し
     * DB書き込みが同じコルーチン内で完結するため、kill時のデータ消失リスクが最小化される。
     */
    private suspend fun handleActivitySample(event: SensorEvent.ActivitySample) {
        val nowElapsed = event.receivedElapsedMs
        val currentState = _state.value
        // 記録を止めた後に届いた行動認識は保存せず、取得頻度の変更（止まっている位置の取得を
        // 動かしてしまうコマンド）も出さない
        if (!currentState.isTracking) {
            Log.d(TAG, "記録停止中のため行動認識を破棄")
            return
        }

        // eventIdは即座に更新（境界汚染を防ぐ）
        updateState { it.copy(eventId = event.eventId, lastArElapsedMs = nowElapsed) }

        // ── アクティビティを即座にDB保存（Channel排除） ────────────────
        val activityEntity = ActivityEntity(
            eventId = event.eventId,
            detectedAt = event.detectedAt,
            receivedAt = event.receivedAt,
            savedAt = clock.millis(),
            mostType = event.type,
            mostConfidence = event.confidence,
            top3Json = event.top3Json,
            source = event.source
        )
        val saved = persistenceWriter.persistActivity(activityEntity)
        if (saved.state == SavedRecord.State.SAVED && !arResultSaved) {
            // 受信 → 結果の取り出し → 保存まで通ったことの確認（届かない不具合を見つけるため）
            arResultSaved = true
            trackerTrace.record(
                RecordingEventType.AR_FIRST_RESULT,
                "${ActivityEntity.typeToJapanese(event.type)}（${event.confidence}%）を受け取り、保存しました"
            )
        }

        // AR状態をSharedPreferencesに永続化（プロセス再起動後の復元用）
        trackerStateStore.saveArState(eventId = event.eventId, activityType = event.type, receivedAt = event.receivedAt)

        // UNKNOWN（端末を持ち上げた等）は動きの手がかりにならないため、取得頻度は変えない
        if (event.type == ActivityEntity.TYPE_UNKNOWN) return

        // 静止中に移動系のARが来たら、頻度変更の判定を待たずにプローブを始める
        if (currentState.activityType == ActivityEntity.TYPE_STILL && event.type != ActivityEntity.TYPE_STILL) {
            startProbe("AR: ${event.type}", nowElapsed)
            // ARの移動判定は空振りではない根拠になる
            updateState { it.copy(probeSawMovement = true) }
        }

        // ── interval変更判定 ────────────────────────────────────────────
        val newInterval = getIntervalForActivity(event.type)

        // 間隔が同じで移動手段だけが違うときは、降格ゲートを通さずに移動手段を切り替える（間隔の大小だけでは切り替わらないため）
        val sameIntervalOtherType = newInterval == currentState.intervalMs && event.type != currentState.activityType

        val shouldApplyInterval = sameIntervalOtherType || shouldApplyIntervalChange(
            currentInterval = currentState.intervalMs,
            newInterval = newInterval,
            currentEventId = event.eventId,
            nowElapsedMs = nowElapsed,
            toStill = event.type == ActivityEntity.TYPE_STILL
        )

        if (!shouldApplyInterval) {
            Log.d(TAG, "降格スルー: ${currentState.activityType} -> ${event.type} (interval維持)")
            return
        }

        // STILL状態遷移の管理
        handleStillTransition(currentState.activityType, event.type)

        // interval/priorityを更新
        val newPriority = getPriorityForActivity(event.type, newInterval)
        val needsLocationRequestUpdate = event.type != currentState.activityType ||
                newInterval != currentState.intervalMs

        updateState { state ->
            state.copy(
                activityType = event.type,
                intervalMs = newInterval,
                priority = newPriority
            )
        }

        if (needsLocationRequestUpdate) {
            sendEffectiveRequest()
            Log.d(TAG, "位置取得頻度を更新: ${ActivityEntity.typeToJapanese(event.type)} -> ${newInterval / 1000}秒ごと")
        }
    }

    /**
     * 位置サンプルハンドラ
     *
     * 【変更点】 _persistCommands.send() → persistenceWriter.persistLocation() 直接呼び出し
     * 戻り値（wasAdopted）で採用判定し、採用なら状態更新とSharedPreferences保存を行う。
     */
    private suspend fun handleLocationSample(event: SensorEvent.LocationSample) {
        val currentState = _state.value
        // 記録を止めた後に届いた位置（登録解除の前に配信済みだったもの）は保存しない
        if (!currentState.isTracking) {
            Log.d(TAG, "記録停止中のため位置を破棄")
            return
        }
        val nowElapsed = event.receivedElapsedMs

        resetRetries()
        // GPS更新時刻を記録
        updateState { it.copy(lastGpsElapsedMs = nowElapsed) }

        // フィルタで品質検証
        // 未来の時刻の参照点は信用しない（それ以降の点の時間差がマイナスになりワープ判定が効かなくなる）
        val nowWall = clock.millis()
        val reference = currentState.lastSavedLocationSummary
            ?.takeIf { StorageFilter.isUsableReference(it.fixTime, nowWall) }
        val lastSavedEntity = reference?.let {
            LocationEntity(
                eventId = it.eventId,
                fixTime = it.fixTime,
                latitude = it.latitude,
                longitude = it.longitude,
                accuracy = it.accuracy,
                receivedAt = it.receivedAt,
                savedAt = clock.millis(),
                provider = it.provider
            )
        }

        var filterResult = storageFilter.validateLocation(event.location, lastSavedEntity)

        // 時刻の逆転・未来の時刻は採用しない（生データとしては保存する）
        StorageFilter.timestampProblem(event.location.time, reference?.fixTime, nowWall)?.let { problem ->
            Log.d(TAG, "時刻の問題で却下: ${problem.description}")
            filterResult = filterResult.copy(isAdopted = false, rejectReason = problem)
        }

        // ── 参照点の再設定 ────────────────────────────────────────────
        // 参照点（最後に採用した点）自体が誤っていると、以降の正しい点が全てワープ扱いになり
        // 移動を丸ごと取りこぼす。直前に却下した点と今回の点が互いに整合するなら、
        // 直前の却下点を基準に判定し直す。
        val pending = currentState.pendingWarp
        var revived: SavedRecord<LocationEntity>? = null
        if (filterResult.rejectReason == RejectReason.WARP && pending != null &&
            event.location.time - pending.summary.fixTime in 0..REANCHOR_WINDOW_MS &&
            isGpsQuality(pending.summary.accuracy) &&
            isGpsQuality(if (event.location.hasAccuracy()) event.location.accuracy else null)
        ) {
            val distance = GeoMath.distance(
                pending.summary.latitude, pending.summary.longitude,
                event.location.latitude, event.location.longitude
            )
            if (StorageFilter.isConsistentPair(distance, event.location.time - pending.summary.fixTime)) {
                val retry = storageFilter.validateLocation(event.location, pending.summary.toEntity())
                if (retry.isAdopted) {
                    filterResult = retry.copy(
                        issues = retry.issues + FilterIssue(
                            type = FilterIssueType.REANCHORED,
                            actualValue = distance,
                            thresholdValue = 0.0,
                            unit = "m"
                        )
                    )
                    revived = pending.record
                    Log.d(TAG, "参照点を再設定: 直前の却下点 rawId=${pending.record.rowId} を採用に変更")
                }
            }
        }

        // LocationEntityを構築
        val locationEntity = buildLocationEntity(event, filterResult)

        // ── 位置を即座にDB保存（Channel排除） ─────────────────────────
        // DB に書けなくても、書けるようになるまでメモリで待っていれば記録したものとして進める
        // （最後の位置が止まると、「位置を取得できていません」という誤った警告になり、以降のワープ判定も狂う）
        val record = persistenceWriter.persistLocation(locationEntity)
        val wasAdopted = !record.isLost && locationEntity.isAdopted

        if (revived != null && wasAdopted) {
            persistenceWriter.markLocationAdopted(revived)
        }

        // ワープ却下した点は、次の点で参照点を再設定する候補として覚えておく
        if (!record.isLost && filterResult.rejectReason == RejectReason.WARP) {
            updateState { it.copy(pendingWarp = PendingWarp(record, LocationSummary.from(locationEntity))) }
        } else if (wasAdopted) {
            updateState { it.copy(pendingWarp = null) }
        }

        // プローブ中は、届いた位置の数と精度を数え、小さな動きも拾う（空振りか判断不能かの区別に使う）
        if (_state.value.isProbing(nowElapsed)) {
            recordProbeFix(event.location, adopted = filterResult.isAdopted)
        }

        // 採用された場合: 状態更新 + SharedPreferences永続化
        if (wasAdopted) {
            val summary = LocationSummary.from(locationEntity)

            // 静止中に滞在中心から離れた点が来たら、出発の兆候としてプローブを始める
            if (currentState.activityType == ActivityEntity.TYPE_STILL && !_state.value.isProbing(nowElapsed)) {
                val anchor = MotionPolicy.anchorOf(stillLocations.map { it.latitude to it.longitude })
                val departure = MotionPolicy.isDepartureSign(
                    anchorLat = anchor?.first,
                    anchorLon = anchor?.second,
                    latitude = event.location.latitude,
                    longitude = event.location.longitude,
                    accuracy = if (event.location.hasAccuracy()) event.location.accuracy else null,
                    speed = if (event.location.hasSpeed()) event.location.speed else null
                )
                if (departure &&
                    nowElapsed - lastLocationProbeElapsedMs >= TrackingConfig.LOCATION_PROBE_COOLDOWN_MS
                ) {
                    lastLocationProbeElapsedMs = nowElapsed
                    startProbe("位置の変化", nowElapsed)
                }
            }

            updateState {
                it.copy(
                    lastSavedLocationSummary = summary,
                    settled = SettledFix.next(
                        it.settled, event.location.latitude, event.location.longitude,
                        if (event.location.hasAccuracy()) event.location.accuracy else null,
                        if (event.location.hasSpeed()) event.location.speed else null, nowElapsed
                    )
                )
            }

            // プロセス再起動後のフィルタ基準点復元用に保存
            trackerStateStore.saveLastLocation(
                fixTime = locationEntity.fixTime,
                latitude = locationEntity.latitude,
                longitude = locationEntity.longitude,
                accuracy = locationEntity.accuracy,
                provider = locationEntity.provider,
                receivedAt = locationEntity.receivedAt,
                eventId = locationEntity.eventId
            )

            // STILL中ならジオコードリスト管理
            if (currentState.activityType == ActivityEntity.TYPE_STILL) {
                stillLocations.add(event.location)
                trimStillLocations()

                // ジオコードリクエスト発行（条件判定はStillAddressGeocoderで行う）
                val eventId = currentState.eventId
                if (eventId != null && currentState.stillStartElapsedMs > 0) {
                    // trySend: ジオコードは失敗しても致命的ではない。受け手が止まっていても
                    // 直列処理のキュー全体を止めないよう、詰まったら捨てる
                    _geocodeRequests.trySend(
                        GeocodeRequest(
                            eventId = eventId,
                            stillLocations = stillLocations.toList(),
                            currentLocation = event.location,
                            stillStartElapsedMs = currentState.stillStartElapsedMs
                        )
                    )
                }
            }
        }

        // GPS昇格評価（DB成否に関係なく実行。ただし保存時の判定で却下した点は証拠にしない）
        evaluateMotionPromotion(event.location, nowElapsed, adopted = filterResult.isAdopted)

        // プローブの終了判定（位置サンプルごとに確認し、終了したら通常の頻度へ戻す）
        endProbeIfExpired(clock.elapsedRealtime())
    }

    /**
     * 動き出しの兆候（モーションセンサー等）ハンドラ
     *
     * 反応を無視したときも、理由と抑制の残り時間を記録制御のログに残す（出発直後の欠けを調べるため）。
     */
    private suspend fun handleMotionTrigger(event: SensorEvent.MotionTrigger) {
        val currentState = _state.value
        if (!currentState.isTracking) return
        // すでに十分な頻度で測位している（移動中）なら何もしない
        if (currentState.intervalMs <= TrackingConfig.INTERVAL_WALKING &&
            currentState.activityType != ActivityEntity.TYPE_STILL
        ) {
            trackerTrace.record(
                RecordingEventType.MOTION_TRIGGER,
                "${event.reason}: 無視（${ActivityEntity.typeToJapanese(currentState.activityType)}で" +
                        "${currentState.intervalMs / 1000}秒ごとに測位中）"
            )
            return
        }
        if (currentState.isProbing(event.elapsedMs)) {
            trackerTrace.record(RecordingEventType.MOTION_TRIGGER, "${event.reason}: プローブ中")
            startProbe(event.reason, event.elapsedMs)
            return
        }
        // 直前に空振り・判断不能で終わったばかりなら無視する（家の中・会社の中での動きとみなす）
        val remaining = currentState.probeCooldownRemainingMs(event.elapsedMs)
        if (remaining > 0 && !event.ignoresCooldown) {
            trackerTrace.record(
                RecordingEventType.MOTION_TRIGGER,
                "${event.reason}: 無視（${currentState.probeCooldownReason ?: "抑制中"}・残り${(remaining + 999) / 1000}秒）"
            )
            return
        }
        trackerTrace.record(RecordingEventType.MOTION_TRIGGER, "${event.reason}: プローブを開始")
        startProbe(event.reason, event.elapsedMs)
    }

    /**
     * プローブ（一時的な高頻度・高精度測位）を開始
     *
     * 動き出しの確定（AR・連続証拠）を待つ間に経路を取りこぼさないよう、
     * 兆候の時点で即座に5秒間隔・高精度へ切り替え、即時測位も依頼する。
     * 移動が確定すれば通常の移動モードに引き継ぎ、確定しなければ2分で元に戻る。
     */
    private suspend fun startProbe(reason: String, nowElapsedMs: Long) {
        val wasProbing = _state.value.isProbing(nowElapsedMs)
        updateState {
            if (wasProbing) {
                it.copy(
                    probeUntilElapsedMs = nowElapsedMs + TrackingConfig.PROBE_DURATION_MS,
                    downgradeGate = it.downgradeGate.reset()
                )
            } else {
                it.copy(
                    probeUntilElapsedMs = nowElapsedMs + TrackingConfig.PROBE_DURATION_MS,
                    probeStartedElapsedMs = nowElapsedMs,
                    probeSawMovement = false,
                    probeReason = reason,
                    probeFixCount = 0,
                    probeGoodFixCount = 0,
                    probeBestAccuracy = null,
                    probeOriginLat = it.lastSavedLocationSummary?.latitude,
                    probeOriginLon = it.lastSavedLocationSummary?.longitude,
                    // 動き出しの兆候があるので、進行中の静止への降格は取り消す
                    downgradeGate = it.downgradeGate.reset()
                )
            }
        }
        if (wasProbing) return

        Log.d(TAG, "プローブ開始（$reason）: ${TrackingConfig.PROBE_INTERVAL_MS / 1000}秒間隔で高精度測位")
        val (interval, priority) = _state.value.effectiveRequest(nowElapsedMs)
        trackerTrace.record(
            RecordingEventType.PROBE_STARTED,
            "$reason（${ActivityEntity.typeToJapanese(_state.value.activityType)}中・${describeRequest(interval, priority)}）"
        )
        sendEffectiveRequest()
        _state.value.eventId?.let { eventId ->
            _trackingCommands.send(TrackingCommand.RequestSingleFix(TrackingConfig.PRIORITY_HIGH, eventId))
        }
    }

    /**
     * プローブ中に届いた位置を数え、動きがあったかを確かめる
     *
     * 精度の良い採用点の数で、「静止を確認できた空振り」と「測位不足で判断できない」を分ける。
     * 動きは、静止中なら滞在中心から、それ以外（状態不明など）ならプローブを始めた位置から測る。
     */
    private fun recordProbeFix(location: android.location.Location, adopted: Boolean) {
        val accuracy = if (location.hasAccuracy()) location.accuracy else null
        val good = adopted && accuracy != null && accuracy <= TrackingConfig.DEPARTURE_MAX_ACCURACY_M
        val state = _state.value
        val anchor = if (state.activityType == ActivityEntity.TYPE_STILL) {
            MotionPolicy.anchorOf(stillLocations.map { it.latitude to it.longitude })
        } else {
            null
        } ?: state.probeOriginLat?.let { lat -> state.probeOriginLon?.let { lon -> lat to lon } }
        // プローブ中に小さな動きでも確認できれば、空振りではない
        val moved = adopted && MotionPolicy.isMovementDuringProbe(
            anchor?.first, anchor?.second,
            location.latitude, location.longitude,
            accuracy, if (location.hasSpeed()) location.speed else null
        )
        updateState {
            it.copy(
                probeFixCount = it.probeFixCount + 1,
                probeGoodFixCount = it.probeGoodFixCount + if (good) 1 else 0,
                probeBestAccuracy = if (accuracy == null) it.probeBestAccuracy else minOf(accuracy, it.probeBestAccuracy ?: accuracy),
                probeSawMovement = it.probeSawMovement || moved
            )
        }
    }

    /**
     * プローブを終える時なら終了し、通常の頻度に戻す
     *
     * 静止（または状態不明）のまま動きがないとき:
     * - 精度の良い位置で静止を確認できた → 1分で早めに終え、モーションセンサーの反応を3分無視する（空振り）
     * - 測位が足りず判断できない → 早めには終えず、開始から2分で終える。1回目は短い待ちで再試行を許す
     */
    private suspend fun endProbeIfExpired(nowElapsedMs: Long) {
        val state = _state.value
        if (state.probeUntilElapsedMs == 0L) return

        val stationary = state.canPromoteFromGps()
        val verdict = if (stationary) {
            MotionPolicy.probeVerdict(state.probeStartedElapsedMs, state.probeSawMovement, state.probeGoodFixCount, nowElapsedMs)
        } else {
            ProbeVerdict.CONTINUE
        }
        if (state.isProbing(nowElapsedMs) && verdict == ProbeVerdict.CONTINUE) return

        // 期間が過ぎて終わるときも、動きがなかったなら精度の良い位置が届いたかで分ける
        val outcome = when {
            verdict != ProbeVerdict.CONTINUE -> verdict
            !stationary || state.probeSawMovement -> null
            state.probeGoodFixCount >= TrackingConfig.PROBE_MIN_GOOD_FIXES -> ProbeVerdict.STILL_CONFIRMED
            else -> ProbeVerdict.INCONCLUSIVE
        }
        val streak = if (outcome == ProbeVerdict.INCONCLUSIVE) state.probeInconclusiveStreak + 1 else 0
        val cooldownMs = when (outcome) {
            ProbeVerdict.STILL_CONFIRMED -> TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS
            ProbeVerdict.INCONCLUSIVE -> MotionPolicy.cooldownAfterInconclusive(streak)
            else -> 0L
        }
        val cooldownReason = when (outcome) {
            ProbeVerdict.STILL_CONFIRMED -> "静止を確認した直後"
            ProbeVerdict.INCONCLUSIVE -> "測位できなかった直後"
            else -> null
        }
        updateState {
            it.copy(
                probeUntilElapsedMs = 0L,
                probeSawMovement = false,
                probeInconclusiveStreak = if (cooldownMs >= TrackingConfig.PROBE_FALSE_ALARM_COOLDOWN_MS) 0 else streak,
                probeCooldownUntilElapsedMs = if (cooldownMs > 0) nowElapsedMs + cooldownMs else it.probeCooldownUntilElapsedMs,
                probeCooldownReason = cooldownReason ?: it.probeCooldownReason
            )
        }
        val result = when (outcome) {
            ProbeVerdict.STILL_CONFIRMED -> "静止を確認（空振り）"
            ProbeVerdict.INCONCLUSIVE -> "測位不足で判断できず"
            else -> if (state.probeSawMovement) "動きあり" else "${ActivityEntity.typeToJapanese(state.activityType)}へ引き継ぎ"
        }
        val accuracyText = state.probeBestAccuracy?.let { "最良${it.toInt()}m" } ?: "精度なし"
        val detail = "$result: ${(nowElapsedMs - state.probeStartedElapsedMs) / 1000}秒・" +
                "${state.probeFixCount}点（精度の良い点${state.probeGoodFixCount}）・$accuracyText" +
                (if (cooldownMs > 0) "・次のモーション反応まで${cooldownMs / 1000}秒待つ" else "") +
                (state.probeReason?.let { "（きっかけ: $it）" } ?: "")
        Log.d(TAG, "プローブ終了 $detail")
        trackerTrace.record(RecordingEventType.PROBE_ENDED, detail)
        sendEffectiveRequest()
    }

    /**
     * 現在の状態（プローブ考慮）に応じた LocationRequest を発行
     */
    private suspend fun sendEffectiveRequest() {
        val (interval, priority) = _state.value.effectiveRequest(clock.elapsedRealtime())
        _trackingCommands.send(TrackingCommand.UpdateLocationRequest(interval, priority))
    }

    /**
     * 行動認識が届かないまま動いていなければ、静止に切り替える
     *
     * 静止への降格は行動認識が続けて届くのを待つので、行動認識が止まると移動モードのまま残る。
     * 位置で静止を確かめられたときだけにし、確かめられない（精度の良い位置が届かない）ときは変えない。
     */
    private suspend fun settleIfSilent(nowElapsedMs: Long) {
        val state = _state.value
        // 不明のときは、もともと測位の間隔が長い
        if (state.intervalMs > TrackingConfig.INTERVAL_WALKING || state.isProbing(nowElapsedMs)) return
        if (nowElapsedMs - state.lastArElapsedMs < TrackingConfig.AR_SILENT_TO_STILL_MS) return
        val settled = state.settled?.takeIf { it.lasted(TrackingConfig.AR_SILENT_TO_STILL_MS, nowElapsedMs) } ?: return

        handleStillTransition(state.activityType, ActivityEntity.TYPE_STILL)
        // 切り替えた直後に動き出しても、離れたと分かるようにする
        stillLocations.add(android.location.Location(android.location.LocationManager.FUSED_PROVIDER).apply {
            latitude = settled.latitude
            longitude = settled.longitude
            accuracy = settled.accuracy
            time = clock.millis()
        })
        updateState {
            it.copy(
                activityType = ActivityEntity.TYPE_STILL,
                intervalMs = getIntervalForActivity(ActivityEntity.TYPE_STILL),
                priority = getPriorityForActivity(ActivityEntity.TYPE_STILL, getIntervalForActivity(ActivityEntity.TYPE_STILL)),
                downgradeGate = it.downgradeGate.reset(),
                motionEvidence = it.motionEvidence.reset()
            )
        }
        trackerStateStore.saveActivityType(ActivityEntity.TYPE_STILL)
        trackerTrace.record(
            RecordingEventType.GPS_SETTLED,
            "${ActivityEntity.typeToJapanese(state.activityType)} → 静止（行動認識が${(nowElapsedMs - state.lastArElapsedMs) / 60_000}分届かず、" +
                    "位置も${(nowElapsedMs - settled.sinceElapsedMs) / 60_000}分動いていない）"
        )
        sendEffectiveRequest()
    }

    private suspend fun handleHealthTick(event: SensorEvent.HealthTick) {
        val currentState = _state.value
        if (!currentState.isTracking) return

        val timeSinceLastGps = event.elapsedMs - maxOf(currentState.trackingStartedMs, currentState.lastGpsElapsedMs)

        // 位置が来ないままプローブ期間が過ぎた場合もここで終了させる
        endProbeIfExpired(event.elapsedMs)

        settleIfSilent(event.elapsedMs)

        // 位置更新が止まっていたら再リクエスト
        if (timeSinceLastGps > TrackingConfig.LOCATION_STALE_THRESHOLD_MS && event.elapsedMs >= retryAfterMs) {
            _trackingCommands.send(TrackingCommand.RetryLocationUpdates(currentState.session, currentState.lastGpsElapsedMs))
            retryAfterMs = event.elapsedMs + retryDelayMs
            retryDelayMs = (retryDelayMs * 2).coerceAtMost(15 * 60_000L)
        }
    }

    // ═══════════════════════════════════════════════════════════
    // Control Logic
    // ═══════════════════════════════════════════════════════════

    /**
     * GPS昇格評価
     *
     * 行動認識を待たずに、位置の連続した動きから移動モードへ切り替える。
     * 静止中に加えて、行動認識が届かない・判定できない（UNKNOWN）ときも対象にする。
     *
     * 単発ワープでの誤昇格を防ぐ:
     * - 同じ種類の移動の証拠が連続2回必要
     * - 保存時の判定で却下した点・精度の悪い点は証拠にしない
     * - 証拠を集め始めた位置から実際に離れていること（行って戻る跳びを除く）
     */
    private suspend fun evaluateMotionPromotion(
        location: android.location.Location,
        receivedElapsedMs: Long,
        adopted: Boolean
    ) {
        val currentState = _state.value
        val nowElapsed = clock.elapsedRealtime()

        // 発火条件: AR stale または STILL張り付き
        if (!currentState.needsMotionPromotion(nowElapsed)) return

        // やり過ぎ防止（プローブ中は高頻度の測位が来るため、証拠の間隔を短くして早く確定させる）
        val lastDecision = currentState.motionEvidence.lastElapsedMs
        val reevalInterval = if (currentState.isProbing(nowElapsed)) {
            TrackingConfig.PROBE_INTERVAL_MS * 2
        } else {
            TrackingConfig.MOTION_REEVAL_INTERVAL_MS
        }
        if (lastDecision > 0 && nowElapsed - lastDecision < reevalInterval) {
            return
        }

        // 精度が悪い位置・却下した点（ワープ・時刻の逆転など）は証拠として使わない。
        // 速度推定の基準（前回の点）にもしない（跳んだ点からの戻りを速い移動と見誤らないため）
        if (!adopted || !location.hasAccuracy() || location.accuracy > TrackingConfig.GEOCODE_ACCURACY_THRESHOLD) {
            updateState { it.copy(motionEvidence = it.motionEvidence.reset()) }
            return
        }

        // 速度推定（前回の点からの距離は、証拠の点をたどった距離として使う）
        val previous = currentState.lastMotionSnapshot
        val estimatedSpeed = estimateSpeed(location, receivedElapsedMs) ?: return
        val stepM = previous?.let {
            GeoMath.distance(it.latitude, it.longitude, location.latitude, location.longitude)
        } ?: 0.0

        // 速度からアクティビティタイプを推定
        val inferredType = inferActivityFromSpeed(estimatedSpeed)

        // STILL推定なら証拠リセット
        if (inferredType == ActivityEntity.TYPE_STILL) {
            updateState { it.copy(motionEvidence = it.motionEvidence.reset()) }
            return
        }

        // 連続証拠の管理
        val evidence = currentState.motionEvidence

        // 時間が空いたらリセット
        if (evidence.lastElapsedMs > 0 &&
            nowElapsed - evidence.lastElapsedMs > TrackingConfig.MOTION_EVIDENCE_WINDOW_MS
        ) {
            updateState { it.copy(motionEvidence = MotionEvidenceState()) }
        }

        // 推定タイプが揺れたらリセット
        if (evidence.lastType != null && evidence.lastType != inferredType) {
            updateState { it.copy(motionEvidence = MotionEvidenceState()) }
        }

        // 証拠を追加
        updateState { state ->
            state.copy(
                motionEvidence = state.motionEvidence.addEvidence(
                    inferredType, nowElapsed,
                    fromLat = previous?.latitude ?: location.latitude,
                    fromLon = previous?.longitude ?: location.longitude,
                    stepM = stepM
                )
            )
        }

        val updatedEvidence = _state.value.motionEvidence

        // 2回揃うまでは昇格しない
        if (!updatedEvidence.hasEnoughEvidence()) {
            Log.d(TAG, "GPS昇格(保留): evidence=${updatedEvidence.count} type=$inferredType speed=${"%.2f".format(estimatedSpeed)}m/s")
            return
        }

        // 静止・状態不明以外からの昇格はしない（行動認識が移動を判定しているなら、そちらに従う）
        if (!currentState.canPromoteFromGps()) {
            updateState { it.copy(motionEvidence = it.motionEvidence.reset()) }
            return
        }

        // 集め始めた位置から実際に離れているか（行って戻る跳び・その場のぶれを除く）
        val netM = updatedEvidence.originLat?.let { lat ->
            updatedEvidence.originLon?.let { lon -> GeoMath.distance(lat, lon, location.latitude, location.longitude) }
        } ?: 0.0
        if (!MotionPolicy.isConsistentMovement(netM, updatedEvidence.pathM, location.accuracy)) {
            Log.d(
                TAG, "GPS昇格(保留): 移動が筋の通らない動き net=${netM.toInt()}m path=${updatedEvidence.pathM.toInt()}m " +
                        "evidence=${updatedEvidence.count}"
            )
            return
        }

        // 昇格確定
        Log.d(TAG, "GPS昇格: ${currentState.activityType} → $inferredType (speed=${"%.2f".format(estimatedSpeed)}m/s)")
        trackerTrace.record(
            RecordingEventType.GPS_PROMOTION,
            "${ActivityEntity.typeToJapanese(currentState.activityType)} → ${ActivityEntity.typeToJapanese(inferredType)}" +
                    "（${"%.1f".format(estimatedSpeed)}m/s・${netM.toInt()}m移動・" +
                    (if (currentState.isArStale(nowElapsed)) "行動認識なし" else "行動認識あり") + "）"
        )

        // 証拠リセット
        updateState { it.copy(motionEvidence = it.motionEvidence.reset()) }

        // interval/priority更新（eventIdは変更しない）
        val newInterval = getIntervalForActivity(inferredType)
        val newPriority = getPriorityForActivity(inferredType, newInterval)

        handleStillTransition(currentState.activityType, inferredType)

        updateState { state ->
            state.copy(
                activityType = inferredType,
                intervalMs = newInterval,
                priority = newPriority
            )
        }

        sendEffectiveRequest()
    }

    /**
     * 降格ゲート判定
     */
    private suspend fun shouldApplyIntervalChange(
        currentInterval: Long,
        newInterval: Long,
        currentEventId: String,
        nowElapsedMs: Long,
        toStill: Boolean
    ): Boolean {
        // 変更なし
        if (newInterval == currentInterval) return false

        // 昇格（より短い）= 即適用
        if (newInterval < currentInterval) {
            updateState { it.copy(downgradeGate = it.downgradeGate.reset()) }
            return true
        }

        // 降格（より長い）= 安定を待つ
        val gate = _state.value.downgradeGate

        // 候補が変わったらリセット
        if (gate.pendingInterval == null || gate.pendingInterval != newInterval) {
            updateState { state ->
                state.copy(
                    downgradeGate = state.downgradeGate.setPending(newInterval, nowElapsedMs, currentEventId)
                )
            }
            return false
        }

        // 候補が同じならカウント増加
        updateState { it.copy(downgradeGate = it.downgradeGate.incrementCount()) }

        // eventIdが変わったらリセット
        if (gate.pendingEventId != currentEventId) {
            updateState { state ->
                state.copy(
                    downgradeGate = state.downgradeGate.setPending(newInterval, nowElapsedMs, currentEventId)
                )
            }
            return false
        }

        // 安定判定（静止への降格は時間と回数の両方が必要）
        val updated = _state.value.downgradeGate
        return MotionPolicy.shouldApplyDowngrade(
            toStill = toStill,
            pendingSinceElapsedMs = updated.pendingSinceElapsedMs,
            stableCount = updated.pendingStableCount,
            nowElapsedMs = nowElapsedMs
        )
    }

    // ═══════════════════════════════════════════════════════════
    // Helper Methods
    // ═══════════════════════════════════════════════════════════

    private fun handleStillTransition(fromType: String, toType: String) {
        val wasStill = fromType == ActivityEntity.TYPE_STILL
        val willBeStill = toType == ActivityEntity.TYPE_STILL

        if (willBeStill && !wasStill) {
            // STILL開始
            updateState { it.copy(stillStartElapsedMs = clock.elapsedRealtime()) }
            stillLocations.clear()
        } else if (!willBeStill && wasStill) {
            // STILL終了
            updateState { it.copy(stillStartElapsedMs = 0L) }
            stillLocations.clear()
        }
    }

    private fun estimateSpeed(location: android.location.Location, receivedElapsedMs: Long): Float? {
        val currentState = _state.value
        val lastSnapshot = currentState.lastMotionSnapshot

        // 今回のスナップショットを保存
        val newSnapshot = MotionSnapshot.from(location, receivedElapsedMs)
        updateState { it.copy(lastMotionSnapshot = newSnapshot) }

        // センサ速度があればそれを使う
        if (location.hasSpeed() && location.speed > 0f) {
            return location.speed
        }

        // 前回位置がなければ推定不可
        if (lastSnapshot == null) return null

        // 時間差から速度を計算（測位時刻基準: まとめて届いた点でも時間差が0にならない）
        val deltaMs = newSnapshot.fixElapsedMs - lastSnapshot.fixElapsedMs
        if (deltaMs <= 0) return null

        val distance = newSnapshot.distanceTo(lastSnapshot)
        return distance / (deltaMs / 1000f)
    }

    private fun inferActivityFromSpeed(speed: Float): String {
        return when {
            speed <= TrackingConfig.SPEED_STILL_MAX_MPS -> ActivityEntity.TYPE_STILL
            speed <= TrackingConfig.SPEED_WALKING_MAX_MPS -> ActivityEntity.TYPE_WALKING
            speed <= TrackingConfig.SPEED_RUNNING_MAX_MPS -> ActivityEntity.TYPE_RUNNING
            speed <= TrackingConfig.SPEED_BICYCLE_MAX_MPS -> ActivityEntity.TYPE_ON_BICYCLE
            else -> ActivityEntity.TYPE_IN_VEHICLE
        }
    }

    private fun getIntervalForActivity(activityType: String): Long {
        return when (activityType) {
            ActivityEntity.TYPE_STILL -> TrackingConfig.INTERVAL_STILL
            ActivityEntity.TYPE_WALKING -> TrackingConfig.INTERVAL_WALKING
            ActivityEntity.TYPE_RUNNING -> TrackingConfig.INTERVAL_RUNNING
            ActivityEntity.TYPE_ON_BICYCLE -> TrackingConfig.INTERVAL_BICYCLE
            ActivityEntity.TYPE_IN_VEHICLE -> TrackingConfig.INTERVAL_VEHICLE
            else -> TrackingConfig.INTERVAL_UNKNOWN
        }
    }

    private fun getPriorityForActivity(activityType: String, intervalMs: Long): Int {
        return when (activityType) {
            ActivityEntity.TYPE_STILL -> TrackingConfig.PRIORITY_STILL
            // 歩行も高精度にする。バランス（Wi-Fi・基地局測位）は誤差が数十〜100m 出て、
            // 点の間隔（5秒で約7m）よりずっと大きくなり、経路がギザギザになる
            ActivityEntity.TYPE_WALKING,
            ActivityEntity.TYPE_RUNNING,
            ActivityEntity.TYPE_ON_BICYCLE,
            ActivityEntity.TYPE_IN_VEHICLE -> TrackingConfig.PRIORITY_HIGH
            else -> {
                if (intervalMs >= TrackingConfig.INTERVAL_STILL) {
                    TrackingConfig.PRIORITY_STILL
                } else {
                    TrackingConfig.PRIORITY_BALANCED
                }
            }
        }
    }

    private fun buildLocationEntity(
        event: SensorEvent.LocationSample,
        filterResult: StorageFilterResult
    ): LocationEntity {
        val location = event.location
        val msl = mslAltitudeResolver.resolve(location)
        return LocationEntity(
            eventId = event.eventIdSnapshot,
            fixTime = location.time,
            elapsedRealtimeNanos = if (location.elapsedRealtimeNanos > 0) location.elapsedRealtimeNanos else null,
            receivedAt = event.receivedAt,
            savedAt = clock.millis(),
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else null,
            speed = if (location.hasSpeed()) location.speed else null,
            bearing = if (location.hasBearing()) location.bearing else null,
            altitude = if (location.hasAltitude()) location.altitude else null,
            speedAccuracy = if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else null,
            bearingAccuracy = if (location.hasBearingAccuracy()) location.bearingAccuracyDegrees else null,
            verticalAccuracy = if (location.hasVerticalAccuracy()) location.verticalAccuracyMeters else null,
            mslAltitude = msl?.meters,
            mslAltitudeAccuracy = msl?.accuracy,
            gnssUsed = event.gnss?.used,
            gnssVisible = event.gnss?.visible,
            gnssCn0 = event.gnss?.cn0Top4,
            gnssL5Used = event.gnss?.l5Used,
            gnssQzssUsed = event.gnss?.qzssUsed,
            gnssElevation = event.gnss?.elevation,
            provider = LocationEntity.normalizeProvider(location.provider),
            isMock = location.isMock,
            isAdopted = filterResult.isAdopted,
            rejectReason = filterResult.rejectReason?.name,
            // 1秒ごとに測っている間は間隔が短いのが普通なので、点ごとに残さない
            issuesJson = filterResult.issues.filterNot { _state.value.fastFixes && it.type == FilterIssueType.TIME_TOO_SHORT }.takeIf { it.isNotEmpty() }?.let { issues ->
                org.json.JSONArray().apply {
                    issues.forEach { issue ->
                        put(org.json.JSONObject().apply {
                            put("type", issue.type.name)
                            put("actual", issue.actualValue)
                            put("threshold", issue.thresholdValue)
                            put("unit", issue.unit)
                        })
                    }
                }.toString()
            }
        )
    }

    private fun isGpsQuality(accuracy: Float?): Boolean =
        accuracy != null && accuracy <= TrackingConfig.REANCHOR_MAX_ACCURACY_M

    private fun LocationSummary.toEntity(): LocationEntity = LocationEntity(
        eventId = eventId,
        fixTime = fixTime,
        latitude = latitude,
        longitude = longitude,
        accuracy = accuracy,
        receivedAt = receivedAt,
        savedAt = clock.millis(),
        provider = provider
    )

    private fun trimStillLocations() {
        if (stillLocations.size > TrackingConfig.STILL_LOCATIONS_MAX) {
            stillLocations.subList(0, stillLocations.size - TrackingConfig.STILL_LOCATIONS_MAX).clear()
        }
    }

    private inline fun updateState(update: (TrackerState) -> TrackerState) {
        _state.value = update(_state.value)
    }
}
