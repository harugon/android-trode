package com.harugon.trode.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * アクティビティ（活動イベント）テーブル
 *
 * 設計思想:
 * - 「いつ・どんな活動が推定されたか」というイベントの保存
 * - タイムラインでは時刻の範囲で位置と組み合わせ、移動手段の判定の補助に使う（TimelineEngine）
 * - eventId は記録側（TrackerController）が同じ行動状態の続きをまとめる印
 * - 上位3件の確率分布を top3Json として保存（別テーブルは作らない）
 * - 同じ eventId で複数のサンプルを保持する（ARが定期的に送信するため）
 *
 * タイムスタンプの役割:
 * - detectedAt: AR (Activity Recognition) が示す検出時刻
 * - receivedAt: アプリがイベントを受信した時刻
 * - savedAt: DB保存時刻
 *
 * 注意:
 * - eventId は同じアクティビティタイプが続く間は再利用される（タイムラインの計算には使わない）
 * - sampleId で各サンプルを一意に識別する
 */
@Entity(
    tableName = "activity_events",
    indices = [Index("detectedAt"), Index("receivedAt"), Index("eventId")]
)
data class ActivityEntity(
    /** 自動生成ID（主キー、各サンプルを一意に識別） */
    @PrimaryKey(autoGenerate = true)
    val sampleId: Long = 0,

    /** UUID形式のイベントID（Locationとの結合キー） */
    val eventId: String,

    /** ARが示す検出時刻（なければ receivedAt と同じ） */
    val detectedAt: Long,

    /** アプリがイベントを受信した時刻 */
    val receivedAt: Long,

    /** DB保存時刻 */
    val savedAt: Long,

    /** 最尤活動タイプ（英語表記: STILL, WALKING, RUNNING, ON_BICYCLE, IN_VEHICLE, UNKNOWN） */
    val mostType: String,

    /** 最尤活動の信頼度 (0-100) */
    val mostConfidence: Int,

    /**
     * 上位3件の確率分布JSON
     * 形式: [{"type": "WALKING", "confidence": 45}, {"type": "IN_VEHICLE", "confidence": 40}, ...]
     * confidence < 10 のものは含まない。乗り物の細かい種類（[DETAIL_ROAD_VEHICLE]・[DETAIL_RAIL_VEHICLE]）が届いたら、順位によらず足す
     */
    val top3Json: String? = null,

    /** イベントソース: AR_UPDATES / TRANSITION */
    val source: String
) {
    companion object {
        /** 「乗り物」の細かい種類（道路の乗り物・鉄道）。候補の JSON にだけ残し、最尤の種類は IN_VEHICLE にする */
        const val DETAIL_ROAD_VEHICLE = "IN_ROAD_VEHICLE"
        const val DETAIL_RAIL_VEHICLE = "IN_RAIL_VEHICLE"

        // 活動タイプ定数（英語表記で統一）
        const val TYPE_STILL = "STILL"
        const val TYPE_WALKING = "WALKING"
        const val TYPE_RUNNING = "RUNNING"
        const val TYPE_ON_BICYCLE = "ON_BICYCLE"
        const val TYPE_IN_VEHICLE = "IN_VEHICLE"
        const val TYPE_UNKNOWN = "UNKNOWN"

        // ソース定数
        const val SOURCE_AR_UPDATES = "AR_UPDATES"
        const val SOURCE_TRANSITION = "TRANSITION"

        /**
         * 活動タイプを日本語表記に変換（ログ用。画面の表示は MovementMode.label を使う）
         */
        fun typeToJapanese(type: String): String {
            return when (type) {
                TYPE_STILL -> txt(R.string.still)
                TYPE_WALKING -> txt(R.string.walking)
                TYPE_RUNNING -> txt(R.string.running)
                TYPE_ON_BICYCLE -> txt(R.string.cycling)
                TYPE_IN_VEHICLE -> txt(R.string.car_train)
                else -> txt(R.string.unknown)
            }
        }

    }
}
