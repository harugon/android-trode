package com.harugon.trode.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 確定した日のタイムライン（スナップショット）の見出し
 *
 * 設計思想:
 * - 生の位置（raw_locations）はすべて残し、タイムラインはそこから計算する（判定を直せば過去にも効く）
 * - ただし確定した日（日付が変わって4時間後）の判定結果は保存し、以後は計算し直さない。
 *   判定の設定やエンジンを変えても過去の日が黙って変わらず、Webhook の送信先とも食い違わない
 * - 作り直しは明示的に行う（stale にして確定処理に任せる）: 記録の削除・「過去の日にも適用」
 * - 経路の形は保存せず、表示のたびに生の位置から描き直す（保存するのは「判定」だけ）
 *
 * 日の区切り（タイムゾーンが変わったとき）:
 * - 確定した日は、作ったときの区切り（[dayStart]〜[dayEnd]）と日付（[localDate]）を持ち、以後は日付で引く。
 *   旅行などでタイムゾーンが変わっても、確定した日を今の区切りで作り直さない（DayBoundaries）
 * - 新しく確定する日は、隣の日が保存済みならその境目に合わせ、確定した日どうしが重ならず、すき間もできないようにする
 *
 * @property dayStart その日の始まり（主キー。ふつうはその日の0時）。[dayEnd] は次の日の始まりの1ms前
 * @property localDate その日の日付（LocalDate の epochDay。1日に1行）
 * @property zoneId 区切りを決めたタイムゾーン（例: Asia/Tokyo）
 * @property engineVersion 作ったときの判定の版（TimelineEngine.VERSION）
 * @property builtAt スナップショットを作った（作り直した）時刻
 * @property revisedAt 確定後に中身が変わった時刻（作り直しで判定が変わった・移動手段の修正・場所の統合）。
 *                     Webhook はこれを見て確定版を送り直す。初めて作ったときは null
 * @property stayMinDurationMs / maxAccuracyM / smoothing 作ったときの判定の設定（経路を描き直すときにも使う）
 * @property stale 作り直しが必要（作り直すまでは、その日は計算した結果を表示する）
 * @property keepParams 作り直すとき、今の設定ではなく作ったときの設定（[stayMinDurationMs] など）を使う。
 *                      滞在の修正・記録の削除で作り直す日が、判定の設定の変更まで巻き込んで黙って変わらないようにする。
 *                      「過去の日にも適用」は今の設定で作り直す（false）
 */
@Entity(
    tableName = "timeline_days",
    indices = [Index(value = ["localDate"], unique = true)]
)
data class TimelineDayEntity(
    @PrimaryKey
    val dayStart: Long,
    val dayEnd: Long,
    @ColumnInfo(defaultValue = "0")
    val localDate: Long,
    @ColumnInfo(defaultValue = "''")
    val zoneId: String,
    val builtAt: Long,
    val revisedAt: Long? = null,
    val stayMinDurationMs: Long,
    val maxAccuracyM: Float,
    val smoothing: Boolean,
    val stale: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val keepParams: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val engineVersion: Int = 0
)

/**
 * 確定した日のタイムラインの1区間（滞在・移動・記録なし）
 *
 * itemId は日を作り直さない限り変わらない。
 * 移動の手段はエンジンの判定のまま保存し、ユーザーの修正（mode_corrections）は読むときに重ねる。
 */
@Entity(
    tableName = "timeline_items",
    indices = [Index("dayStart"), Index("placeId")]
)
data class TimelineItemEntity(
    @PrimaryKey(autoGenerate = true)
    val itemId: Long = 0,
    val dayStart: Long,
    /** VISIT / TRIP / GAP */
    val kind: String,
    val startTime: Long,
    val endTime: Long,

    // 滞在
    val placeId: Long? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Double? = null,

    // 移動
    /** MovementMode の名前（エンジンの判定） */
    val mode: String? = null,
    /** TripInference の名前（推定した移動のとき） */
    val inference: String? = null,
    val distanceMeters: Double? = null,
    val medianSpeedMps: Double? = null,
    val maxSpeedMps: Double? = null
) {
    companion object {
        const val KIND_VISIT = "VISIT"
        const val KIND_TRIP = "TRIP"
        const val KIND_GAP = "GAP"
    }
}

/**
 * 移動手段の修正（ユーザーが「この移動は電車ではなく車」のように直したもの）
 *
 * 区間の ID ではなく時刻の範囲で持つ。今日のタイムラインは記録が増えるたびに組み直され、
 * 移動の境目が少しずれたり分かれたりするため、範囲の大半が重なる移動に当てはめる。
 */
@Entity(
    tableName = "mode_corrections",
    indices = [Index("startTime")]
)
data class ModeCorrectionEntity(
    @PrimaryKey(autoGenerate = true)
    val correctionId: Long = 0,
    val startTime: Long,
    val endTime: Long,
    /** MovementMode の名前 */
    val mode: String,
    val createdAt: Long
)

/**
 * 滞在の修正（ユーザーが「この時間はここにいた」と決めたもの）
 *
 * 滞在を分ける・つなげる・時刻を直す・別の場所にする、をすべて「[startTime]〜[endTime] は1つの滞在」という
 * 時刻の範囲で持つ（移動手段の修正と同じく、区間の ID ではなく時刻で持つ。判定を作り直しても残る）。
 * - 分ける: 分けた点の前後の2つの範囲
 * - つなげる: 2つの滞在（と間の移動）を覆う1つの範囲
 * - 時刻を直す: 直した後の範囲
 *
 * [asTrip] だけは反対に、「この範囲は滞在ではなく移動」とする（行列や待ち時間など、滞在と呼ばない時間）。
 * わけは残さず、ほかの日の判定や場所の選び方にも使わない。
 *
 * 判定（TimelineEngine）の出力に VisitCorrections で重ねる。
 *
 * @property placeId 滞在先をこの場所にする（null なら位置から場所を当てはめる）
 * @property openEnd 進行中の滞在の修正。滞在が続いている間は [endTime] を滞在の終わりまで伸ばす
 * @property asTrip この範囲の滞在を、前後の移動の一部にする（[placeId] と [openEnd] は使わない）
 */
@Entity(
    tableName = "visit_corrections",
    indices = [Index("startTime")]
)
data class VisitCorrectionEntity(
    @PrimaryKey(autoGenerate = true)
    val correctionId: Long = 0,
    val startTime: Long,
    val endTime: Long,
    val placeId: Long? = null,
    val openEnd: Boolean = false,
    @ColumnInfo(defaultValue = "0")
    val asTrip: Boolean = false,
    val createdAt: Long
)
