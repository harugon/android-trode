package com.harugon.trode.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Raw位置ログテーブル
 *
 * 設計思想:
 * - 「その時に観測された位置」を可能な限りそのまま保存
 * - 観測値は原則 Raw として保存し、意味付け・平滑化・区間化は後段で行う
 * - 保存時に不可逆な推定・平滑化・上書きは行わない
 * - タイムラインでは時刻の範囲で AR と組み合わせる（TimelineEngine）。eventId は記録側が
 *   同じ行動状態の続きをまとめる印で、タイムラインの計算には使わない
 *
 * 住所情報について:
 * - このテーブルには住所を保存しない（責務分離）
 * - 記録中の住所は event_geocode に保存し、場所（places）の住所の補完に位置で引いて再利用する
 *
 * タイムスタンプの役割:
 * - fixTime: Location.time（GPS/ネットワークが示す測位時刻）
 * - receivedAt: アプリがイベントを受信した時刻
 * - savedAt: DB保存時刻
 */
@Entity(
    tableName = "raw_locations",
    indices = [Index("fixTime"), Index("eventId"), Index("provider")]
)
data class LocationEntity(
    /** 自動生成ID（主キー） */
    @PrimaryKey(autoGenerate = true)
    val rawId: Long = 0,

    /** Activityとの結合キー（UUID）、nullable（Activity外で位置取得した場合） */
    val eventId: String? = null,

    /** Location.time（GPS/ネットワークが示す測位時刻） */
    val fixTime: Long,

    /** Location.elapsedRealtimeNanos（取得できる場合） */
    val elapsedRealtimeNanos: Long? = null,

    /** アプリがイベントを受信した時刻 */
    val receivedAt: Long,

    /** DB保存時刻 */
    val savedAt: Long,

    // === GPS座標 ===
    val latitude: Double,
    val longitude: Double,

    /** 水平精度（メートル） */
    val accuracy: Float? = null,

    // === 補助情報 ===
    /** 移動速度（m/s） */
    val speed: Float? = null,

    /** ベアリング（方位、度） */
    val bearing: Float? = null,

    /** 高度（メートル） */
    val altitude: Double? = null,

    // === 補助情報の精度（取得できる端末・測位だけ。取れなければ null） ===
    /**
     * 速度の精度（m/s。Location.speedAccuracyMetersPerSecond）
     *
     * GPS の速度を信じてよいかの手がかり。今は判定には使わず、診断情報で比べる（SpeedAccuracyCheck）
     */
    val speedAccuracy: Float? = null,

    /** ベアリングの精度（度。Location.bearingAccuracyDegrees） */
    val bearingAccuracy: Float? = null,

    /** 高度の精度（メートル。Location.verticalAccuracyMeters） */
    val verticalAccuracy: Float? = null,

    // === 海面からの高さ（高度のない点は null） ===
    /**
     * 海面（ジオイド）からの高さ（メートル）
     *
     * [altitude] は GPS の楕円体からの高さで、日本では海面からの高さ（標高）より 30〜40m ほど大きい。
     * 測位に海面からの高さが付いていればその値（Location.mslAltitudeMeters）、なければ端末の換算表
     * （AltitudeConverter）で [altitude] から求める（MslAltitudeResolver）。グラフ・GPX はこちらを使う（TrackAltitudes）。
     */
    val mslAltitude: Double? = null,

    /** [mslAltitude] の精度（メートル。高度の精度に換算表の誤差を足したもの。高度の精度がなければ null） */
    val mslAltitudeAccuracy: Float? = null,

    // === 衛星の受信の状態（GnssStatus。測位のときに GNSS が動いていた点だけ。それ以外は null） ===
    // 前の版で記録した点の gnssUsed・gnssVisible・gnssCn0 は、2つの周波数で受けた衛星を2機と数えている（どの点かは見分けられないので、直さずに残す）
    /**
     * 位置の計算に使った衛星の数
     *
     * 0 なら、GNSS は動いていたが衛星で位置を出せなかった（Wi-Fi・基地局の位置の可能性が高い）。
     */
    val gnssUsed: Int? = null,

    /** 見えている（受信している）衛星の数 */
    val gnssVisible: Int? = null,

    /**
     * 位置の計算に使った衛星のうち、電波の強い上位4機の C/N0 の平均（dB-Hz）
     *
     * 空が開けていれば 35〜50、ビルの谷間・屋内・ポケットの中では低くなる。低いほど反射した電波を拾いやすい。
     */
    val gnssCn0: Float? = null,

    /** 位置の計算に使った衛星のうち、L5 帯で受信したものの数（ビルの反射に強い。周波数が取れなければ null。前の版で記録した点では 0） */
    val gnssL5Used: Int? = null,

    /** 位置の計算に使ったみちびき（QZSS）の数（DB の v2 から。それより前の点は null。今は判定に使わない） */
    val gnssQzssUsed: Int? = null,

    /**
     * 位置の計算に使った衛星の、地平線からの高さの中央値（度。DB の v2 から。今は判定に使わない）
     *
     * 低い衛星の電波は、ビルに反射して届きやすい。
     */
    val gnssElevation: Float? = null,

    // === プロバイダ情報 ===
    /**
     * 正規化済みプロバイダ名
     * 許可値: GPS, NETWORK, FUSED, PASSIVE, UNKNOWN と、取り込んだ点の IMPORT（[PROVIDER_IMPORT]）
     */
    val provider: String,

    /**
     * モック位置かどうか
     * 取得不能な場合は false
     */
    val isMock: Boolean = false,

    // === フィルタ結果 ===
    /**
     * 保存時の判定（StorageFilter）で採用されたか
     *
     * 点は採用・却下に関わらずすべて保存する（Raw）。タイムラインは採用された点だけを使う。
     * 判定は記録した時点の参照点に依存するので、後から再判定はしない（却下した点を参照点の再設定で
     * 採用に戻すことだけはある）。
     */
    @ColumnInfo(name = "shouldSave")
    val isAdopted: Boolean = true,

    /** 採用しない場合の理由（例: "POOR_ACCURACY", "WARP"） */
    val rejectReason: String? = null,

    /** 詳細な問題情報JSON（任意） */
    val issuesJson: String? = null
) {
    /** 他のアプリから取り込んだ点か（この端末で測った点ではない） */
    val isImported: Boolean get() = provider == PROVIDER_IMPORT

    companion object {
        // プロバイダ定数
        const val PROVIDER_GPS = "GPS"
        const val PROVIDER_NETWORK = "NETWORK"
        const val PROVIDER_FUSED = "FUSED"
        const val PROVIDER_PASSIVE = "PASSIVE"
        const val PROVIDER_UNKNOWN = "UNKNOWN"

        /**
         * 他のアプリから取り込んだ点（Google タイムラインの経路。ImportedSegmentEntity）
         *
         * この端末で測った点ではなく、数分おきのまばらな点で精度も分からないので、判定（TimelineEngine）・記録の途切れ・
         * 最後の測位には使わない。取り込んだ日の経路を描くのに使う。
         */
        const val PROVIDER_IMPORT = "IMPORT"

        /**
         * Android Location のプロバイダ名を正規化
         */
        fun normalizeProvider(rawProvider: String?): String {
            return when (rawProvider?.uppercase()) {
                "GPS", "GPS_PROVIDER" -> PROVIDER_GPS
                "NETWORK", "NETWORK_PROVIDER" -> PROVIDER_NETWORK
                "FUSED", "FUSED_PROVIDER" -> PROVIDER_FUSED
                "PASSIVE", "PASSIVE_PROVIDER" -> PROVIDER_PASSIVE
                else -> PROVIDER_UNKNOWN
            }
        }
    }
}
