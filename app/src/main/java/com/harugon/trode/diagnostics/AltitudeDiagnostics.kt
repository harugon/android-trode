package com.harugon.trode.diagnostics

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PressureSampleEntity
import java.time.LocalDate

/**
 * 1日の高さと気圧の診断（海面からの高さと気圧が記録されているかを、実機で確かめる）
 *
 * @property total その日の位置の数（却下した点も含む。読み込みに失敗したら -1）
 * @property withAltitude 高度（楕円体からの高さ）の付いた点の数
 * @property withMsl 海面からの高さの付いた点の数
 * @property medianSeparation 楕円体からの高さと海面からの高さの差（ジオイドの高さ）の中央値（メートル。日本では 30〜40m）
 * @property pressureCount 残した気圧の数
 * @property pressureMin / pressureMax その日の気圧の最低・最高（hPa）
 */
data class AltitudeDiagnostics(
    val date: LocalDate,
    val total: Int,
    val withAltitude: Int,
    val withMsl: Int,
    val medianSeparation: Double?,
    val pressureCount: Int,
    val pressureMin: Float?,
    val pressureMax: Float?
) {
    val failed: Boolean get() = total < 0

    /** 気圧の幅を高さに直したもの（メートル。天気による変化も入る。気圧がなければ null） */
    val pressureRangeMeters: Double?
        get() = if (pressureMin == null || pressureMax == null) null else (pressureMax - pressureMin) * METERS_PER_HPA

    companion object {
        /** 地上近くで気圧 1hPa あたりの高さ（メートル） */
        const val METERS_PER_HPA = 8.4

        /** 読み込みに失敗したとき */
        fun failed(date: LocalDate) = AltitudeDiagnostics(date, -1, 0, 0, null, 0, null, null)

        fun of(date: LocalDate, points: List<LocationEntity>, pressures: List<PressureSampleEntity>): AltitudeDiagnostics {
            val separations = points.mapNotNull { p ->
                val ellipsoid = p.altitude ?: return@mapNotNull null
                p.mslAltitude?.let { ellipsoid - it }
            }.sorted()
            val values = pressures.map { it.pressure }
            return AltitudeDiagnostics(
                date = date,
                total = points.size,
                withAltitude = points.count { it.altitude != null },
                withMsl = points.count { it.mslAltitude != null },
                medianSeparation = separations.getOrNull(separations.size / 2),
                pressureCount = pressures.size,
                pressureMin = values.minOrNull(),
                pressureMax = values.maxOrNull()
            )
        }
    }
}
