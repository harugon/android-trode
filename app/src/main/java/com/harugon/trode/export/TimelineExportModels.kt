package com.harugon.trode.export

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * エクスポートの JSON 形式の要素（TimelineExportFormat が1件ずつ書き出す）
 *
 * 既定値のない項目は null でも必ず書き、既定値のある項目（測位点の accuracy / speed）は
 * null なら書かない（encodeDefaults = false）。
 */

@Serializable
data class ExportJsonRange(val start: String, val end: String)

@Serializable
data class ExportJsonPlace(
    val id: Long,
    val name: String,
    val userName: String?,
    val poiName: String?,
    val category: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Long,
    val address: String?
)

/** タイムラインの1要素。JSON では "type" に visit / trip / gap が入る */
@Serializable
sealed class ExportJsonItem {
    abstract val start: String
    abstract val end: String
}

@Serializable
@SerialName("visit")
data class ExportJsonVisit(
    override val start: String,
    override val end: String,
    val placeId: Long?,
    val placeName: String?,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Long
) : ExportJsonItem()

@Serializable
@SerialName("trip")
data class ExportJsonTrip(
    override val start: String,
    override val end: String,
    val mode: String,
    val modeLabel: String,
    val inferred: String?,
    val distanceMeters: Double,
    val averageSpeedKmh: Double,
    val points: List<ExportJsonPoint>
) : ExportJsonItem()

@Serializable
@SerialName("gap")
data class ExportJsonGap(
    override val start: String,
    override val end: String
) : ExportJsonItem()

@Serializable
data class ExportJsonPoint(
    val time: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Double? = null,
    val speed: Double? = null
)
