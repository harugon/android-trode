package com.harugon.trode.integration

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/*
 * Webhook の本文（JSON）の形。仕様は docs/webhook.md。
 *
 * WebhookPayload.json の設定（encodeDefaults = false）に合わせて、次の決まりで書く。
 * - 既定値のない項目は、null でも必ず書く（例: "placeId": null）
 * - 既定値のある項目は、既定値のときは書かない（例: startsBeforeDay は true のときだけ、
 *   latitude は位置の詳しさが「名前と住所だけ」なら書かない）
 */

/** 共通の外側 */
@Serializable
data class WebhookEnvelope(
    val event: String,
    val formatVersion: Int,
    val app: String,
    val installationId: String,
    val deliveryId: String,
    val sentAt: String,
    val data: JsonElement
)

/** 場所 */
@Serializable
data class WebhookPlace(
    val id: Long,
    val name: String,
    val nameSource: String,
    val category: String,
    val categorySource: String?,
    val userName: String?,
    val poiName: String?,
    val poiType: String?,
    val address: String?,
    val addressShort: String?,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Long? = null
)

/** places.snapshot の data */
@Serializable
data class WebhookPlacesData(
    val detail: String,
    val places: List<WebhookPlace>
)

/** timeline.day の data */
@Serializable
data class WebhookDayData(
    val date: String,
    val timezone: String,
    val detail: String,
    val isFinal: Boolean,
    val summary: WebhookDaySummary,
    val places: List<WebhookPlace>,
    val timeline: List<WebhookTimelineItem>
)

@Serializable
data class WebhookDaySummary(
    val visits: Int,
    val trips: Int,
    val distanceMeters: Long,
    val gapMinutes: Long,
    /** 移動手段（MovementMode の名前）ごとの時間と距離 */
    val byMode: Map<String, WebhookModeSummary>,
    /** HOME / WORK / OTHER ごとの滞在時間（分） */
    val minutesByCategory: Map<String, Long>
)

@Serializable
data class WebhookModeSummary(
    val minutes: Long,
    val distanceMeters: Long
)

/**
 * タイムラインの1要素。JSON では "type" に visit / trip / gap が入る
 *
 * startsBeforeDay / endsAfterDay は0時で切った印（true のときだけ書く）。
 */
@Serializable
sealed class WebhookTimelineItem {
    abstract val start: String
    abstract val end: String
    abstract val minutes: Long
    abstract val startsBeforeDay: Boolean
    abstract val endsAfterDay: Boolean
}

@Serializable
@SerialName("visit")
data class WebhookVisit(
    override val start: String,
    override val end: String,
    override val minutes: Long,
    override val startsBeforeDay: Boolean = false,
    override val endsAfterDay: Boolean = false,
    val ongoing: Boolean = false,
    val placeId: Long?,
    val placeName: String,
    val category: String,
    val latitude: Double? = null,
    val longitude: Double? = null
) : WebhookTimelineItem()

@Serializable
@SerialName("trip")
data class WebhookTrip(
    override val start: String,
    override val end: String,
    override val minutes: Long,
    override val startsBeforeDay: Boolean = false,
    override val endsAfterDay: Boolean = false,
    val ongoing: Boolean = false,
    val mode: String,
    val modeLabel: String,
    val inferred: String?,
    val distanceMeters: Long,
    val averageSpeedKmh: Double,
    val fromPlaceId: Long?,
    val toPlaceId: Long?,
    /** Encoded Polyline（位置の詳しさが「経路まで」のときだけ） */
    val path: String? = null,
    val pathPoints: Int? = null,
    /** ユーザーが移動手段を手で直した（mode はユーザーの指定） */
    val corrected: Boolean = false
) : WebhookTimelineItem()

@Serializable
@SerialName("gap")
data class WebhookGap(
    override val start: String,
    override val end: String,
    override val minutes: Long,
    override val startsBeforeDay: Boolean = false,
    override val endsAfterDay: Boolean = false
) : WebhookTimelineItem()

/** status の data（state に応じて、滞在か移動の項目だけを書く） */
@Serializable
data class WebhookStatusData(
    val state: String,
    val since: String? = null,
    val ongoing: Boolean? = null,
    val placeId: Long? = null,
    val placeName: String? = null,
    val category: String? = null,
    val mode: String? = null,
    val modeLabel: String? = null,
    val fromPlaceId: Long? = null,
    val lastLocationAt: String?,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Long? = null,
    val trackingEnabled: Boolean
)

/** ping の data */
@Serializable
data class WebhookPingData(val message: String)
