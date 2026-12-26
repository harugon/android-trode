package com.harugon.trode.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * eventId に紐づく住所キャッシュテーブル
 *
 * 設計思想:
 * - 住所の正は場所（places.address）。このテーブルは記録中（静止時）に取得した住所のキャッシュ
 * - PlaceGeocoder が場所の住所を補完するとき、近く（80m 以内）のキャッシュがあれば通信せずに使う
 * - 記録側の都合で eventId を主キーにしているが、読むときは位置（緯度経度の範囲）で引く
 *
 * 取得条件（必須制約。閾値は TrackingConfig.GEOCODE_*、判定は StillAddressGeocoder）:
 * - mostType == STILL（静止時のみ）
 * - 連続静止が一定時間以上（3〜5分）
 * - accuracy が許容範囲（中央値 ≤ 50m）
 * - レート制限: 前回取得から30分以上または一定距離以上離れている
 *
 * 座標選定:
 * - 静止期間中の複数点から代表点を選ぶ（中央値点）
 * - 代表点選定ができない場合は最新点で妥協
 */
@Entity(
    tableName = "event_geocode",
    indices = [Index("fixTime")]
)
data class EventGeocodeEntity(
    /** ActivityEntity.eventId と 1:1 */
    @PrimaryKey
    val eventId: String,

    /** 逆ジオに使用した Location.fixTime */
    val fixTime: Long,

    /** 逆ジオに使用した座標（緯度） */
    val latitude: Double,

    /** 逆ジオに使用した座標（経度） */
    val longitude: Double,

    /** 逆ジオ点の精度（メートル） */
    val accuracy: Float? = null,

    // === 住所コンポーネント ===
    /** 都道府県 */
    val prefecture: String? = null,

    /** 市区町村 */
    val city: String? = null,

    /** 町名・番地 */
    val town: String? = null,

    /** フルアドレス（必要なら） */
    val fullAddress: String? = null,

    // === メタ情報 ===
    /** 逆ジオプロバイダ: ANDROID_GEOCODER 等 */
    val geocodeProvider: String,

    /** 生成時刻 */
    val generatedAt: Long,

    /** キャッシュ仕様変更に備えるバージョン */
    val algoVersion: Int = CURRENT_ALGO_VERSION
) {
    companion object {
        // 現在のアルゴリズムバージョン
        const val CURRENT_ALGO_VERSION = 1

        // プロバイダ定数
        const val PROVIDER_ANDROID_GEOCODER = "ANDROID_GEOCODER"
    }

    /**
     * 結合された住所を取得
     */
    fun getFormattedAddress(): String? {
        val parts = listOfNotNull(prefecture, city, town)
        return if (parts.isNotEmpty()) parts.joinToString("") else fullAddress
    }
}
