package com.harugon.trode.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.diagnostics.RecordingEventType
import com.harugon.trode.time.AppClock
import com.harugon.trode.tracker.SensorCollector
import com.harugon.trode.tracker.TrackerStateStore
import com.harugon.trode.tracker.TrackerTrace
import dagger.hilt.android.AndroidEntryPoint
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.inject.Inject

/**
 * アクティビティ（行動）検知を受け取るレシーバー
 *
 * 設計思想:
 * - このクラスは軽量なイベント変換のみを担当
 * - eventId の発行ロジック（タイプ変更時のみ）を保持
 * - 実際の制御・保存は SensorCollector → TrackerController に委譲
 *
 * eventId 発行ルール:
 * - アクティビティタイプが変わった時のみ新規 eventId を発行
 * - 同じタイプが続く場合は既存の eventId を再利用
 * - これにより、同じ行動が続く間は同一 eventId で位置が紐付く
 *
 * 【kill後の状態復元】
 * - staticフィールド（lastActivityType, currentEventId）はプロセス死亡でリセットされる
 * - 初回 onReceive 時に TrackerStateStore から前回状態を復元する
 * - これにより、再起動後に同じアクティビティが続いていても不要な新 eventId を発行しない
 */
@AndroidEntryPoint
class ActivityRecognitionReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "ARReceiver"

        /**
         * 前回のアクティビティタイプ（タイプ変更検知用）
         *
         * なぜ静的フィールドか:
         * - BroadcastReceiver はイベントごとに新規インスタンスが作成される
         * - 前回値を保持するには静的フィールドが必要
         * - プロセス終了時にリセットされるため、初回受信時に TrackerStateStore から復元する
         */
        @Volatile
        private var lastActivityType: String? = null

        /**
         * 現在有効な eventId
         *
         * なぜ静的フィールドか:
         * - アクティビティタイプが変わらない限り、同じeventIdを使い続ける
         * - BroadcastReceiver のライフサイクルをまたいで保持する必要がある
         * - プロセス終了時にリセットされるため、初回受信時に TrackerStateStore から復元する
         */
        @Volatile
        private var currentEventId: String? = null

        /**
         * プロセス起動後に TrackerStateStore から復元済みかどうか
         *
         * 静的フィールドの初期化は1プロセスにつき1回だけ行う。
         */
        @Volatile
        private var stateRestored: Boolean = false

        /** 結果のない配信を記録制御のログに残したか（プロセスにつき1回だけ残す） */
        @Volatile
        private var noResultReported: Boolean = false
    }

    @Inject
    lateinit var sensorCollector: SensorCollector

    @Inject
    lateinit var trackerStateStore: TrackerStateStore

    @Inject
    lateinit var trackerTrace: TrackerTrace

    @Inject
    lateinit var clock: AppClock

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent == null) return

        if (!ActivityRecognitionResult.hasResult(intent)) {
            // 受信用の PendingIntent が IMMUTABLE だと、配信はされても結果の追加データが落ちてここに来る
            Log.w(TAG, "行動認識の配信に結果がありません: action=${intent.action} extras=${intent.extras?.keySet()}")
            if (!noResultReported) {
                noResultReported = true
                trackerTrace.post(RecordingEventType.AR_NO_RESULT, "配信に結果が含まれていません")
            }
            return
        }

        val result = ActivityRecognitionResult.extractResult(intent) ?: run {
            Log.w(TAG, "行動認識の結果を取り出せませんでした")
            return
        }

        val receivedAt = clock.millis()

        // ARの検出時刻を取得（なければ receivedAt）
        val detectedAt = result.time.takeIf { it > 0 } ?: receivedAt

        // 最尤活動を取得
        val mostProbableActivity = result.mostProbableActivity
        val mostType = getActivityType(mostProbableActivity.type)
        val mostConfidence = mostProbableActivity.confidence

        // ── kill後の状態復元（プロセス初回ARイベント時のみ） ───────────────
        // staticフィールドがnullなら前回のプロセスが死んでリセットされた状態。
        // TrackerStateStoreから前回のeventIdとactivityTypeを読み込んで復元する。
        if (!stateRestored) {
            restoreStateFromStore()
        }

        // アクティビティタイプが変わったかチェック
        val typeChanged = (lastActivityType != mostType)

        // eventId の決定
        // タイプが変わった場合のみ新しいeventIdを発行
        val eventId = if (typeChanged || currentEventId == null) {
            val newId = UUID.randomUUID().toString()
            currentEventId = newId
            Log.d(
                TAG,
                "新eventId発行: ${newId.take(8)} " +
                        "(タイプ変更: ${lastActivityType ?: "初回"} -> $mostType, restored=$stateRestored)"
            )
            newId
        } else {
            currentEventId!!
        }

        // 上位3件のJSONを生成（confidence >= 10 のみ）
        val top3Json = buildTop3Json(result.probableActivities)

        Log.d(
            TAG, "行動検知: ${ActivityEntity.typeToJapanese(mostType)} ($mostConfidence%) " +
                    "eventId=${eventId.take(8)} typeChanged=$typeChanged"
        )

        // SensorCollector に ARイベントを送信
        sensorCollector.onActivityRecognitionResult(
            eventId = eventId,
            type = mostType,
            confidence = mostConfidence,
            detectedAt = detectedAt,
            receivedAt = receivedAt,
            top3Json = top3Json,
            source = ActivityEntity.SOURCE_AR_UPDATES
        )

        // 前回タイプを更新
        lastActivityType = mostType
    }

    /**
     * TrackerStateStore からプロセス前回の状態を復元
     *
     * 呼び出しタイミング: プロセス起動後の最初のARイベント受信時
     *
     * 復元ロジック:
     * - 保存済みのeventIdとactivityTypeをstaticフィールドに設定
     * - 次のイベントでタイプ比較に使われ、同じタイプなら継続、変わったなら新規発行
     */
    private fun restoreStateFromStore() {
        stateRestored = true  // 2回目以降はスキップ

        val savedState = trackerStateStore.loadArState()
        if (savedState != null) {
            lastActivityType = savedState.activityType
            currentEventId = savedState.eventId
            Log.d(
                TAG,
                "AR状態復元: type=${savedState.activityType} " +
                        "eventId=${savedState.eventId.take(8)}"
            )
        } else {
            Log.d(TAG, "AR状態復元: 保存なし（初回起動）")
        }
    }

    /**
     * 行動タイプの数値を英語文字列定数に変換
     */
    private fun getActivityType(type: Int): String {
        return when (type) {
            DetectedActivity.STILL -> ActivityEntity.TYPE_STILL
            // ON_FOOT（徒歩か走行か未確定）は歩行として扱う。
            // UNKNOWN にすると、歩き出しを検知しても取得頻度が上がらない
            DetectedActivity.WALKING, DetectedActivity.ON_FOOT -> ActivityEntity.TYPE_WALKING
            DetectedActivity.RUNNING -> ActivityEntity.TYPE_RUNNING
            DetectedActivity.ON_BICYCLE -> ActivityEntity.TYPE_ON_BICYCLE
            DetectedActivity.IN_VEHICLE -> ActivityEntity.TYPE_IN_VEHICLE
            else -> ActivityEntity.TYPE_UNKNOWN
        }
    }

    /**
     * 上位3件の確率分布をJSON形式で生成
     * confidence < 10 のものは除外
     */
    private fun buildTop3Json(activities: List<DetectedActivity>): String? {
        val filtered = activities
            .filter { it.confidence >= 10 }
            .sortedByDescending { it.confidence }
            .take(3)

        if (filtered.isEmpty()) return null

        val jsonArray = JSONArray()
        for (activity in filtered) {
            val obj = JSONObject()
            obj.put("type", getActivityType(activity.type))
            obj.put("confidence", activity.confidence)
            jsonArray.put(obj)
        }

        return jsonArray.toString()
    }
}
