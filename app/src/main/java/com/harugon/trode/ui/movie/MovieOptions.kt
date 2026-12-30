package com.harugon.trode.ui.movie

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.map.MapStyle
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementPath
import kotlin.math.*

internal enum class MovieFormat(val width: Int, val height: Int, val ratio: String) {
    SQUARE(720, 720, "1:1"), WIDE(1280, 720, "16:9"), TALL(720, 1280, "9:16");
    val videoWidth get() = width * 3 / 2
    val videoHeight get() = height * 3 / 2
}

internal enum class MovieMap(val url: String) {
    DARK("https://tiles.openfreemap.org/styles/dark"),
    LIGHT("https://tiles.openfreemap.org/styles/positron"),
    COLOR(MapStyle.OPENFREEMAP_LIBERTY.styleUriBase),
    ATLAS("")
}

/**
 * 地図に入れる広さ
 *
 * まとめの動画は人に見せるので、短い旅でも、家のまわりの道が分かるほどは寄らないようにする。
 *
 * @property spanKm 画面の短い辺に、少なくともこの距離を入れる（カメラが寄ったときも。null なら経路の広さに合わせる）
 */
internal enum class MovieRange(val spanKm: Double?) {
    /** 県がひとつ入るくらい */
    PREFECTURE(150.0),

    /** 日本の本州・四国・九州が入るくらい */
    COUNTRY(2_000.0),
    ROUTE(null);

    /** 左上に出す地名（国くらいの広さでは、市区町村ではなく都道府県。海外はどちらも国） */
    fun label(area: MovieArea): String = if (this == COUNTRY) area.region else area.name

    /** 緯度 [latitude] を中心にするとき、寄ってよいズームの上限 */
    fun maxZoom(latitude: Double): Double =
        spanKm?.let { log2(EQUATOR_KM * cos(Math.toRadians(latitude)) * SIZE / (512 * it)).coerceAtLeast(0.0) } ?: Double.POSITIVE_INFINITY

    private companion object {
        const val EQUATOR_KM = 40_075.0
    }
}

internal enum class CameraMode { AUTO, FOLLOW, OVERVIEW }
internal enum class TrailColor { MODE, MONTH, PINK }

internal data class MovieOptions(
    val custom: com.harugon.trode.map.CustomMap? = null,
    val format: MovieFormat = MovieFormat.SQUARE,
    val style: MovieMap = MovieMap.DARK,
    val range: MovieRange = MovieRange.PREFECTURE,
    val camera: CameraMode = CameraMode.AUTO,
    val color: TrailColor = TrailColor.MODE,
    val radius: Int = 500,
    val hideWork: Boolean = false,
    val ending: Boolean = true
)

// Remove whole intersecting segments before fitting the map, counting distance or looking up areas.
// A gap must stay a gap, even when both samples are outside the circle.
internal fun visiblePaths(paths: List<MovementPath>, places: List<PlaceEntity>, radius: Int): List<MovementPath> {
    if (radius == 0 || places.isEmpty()) return paths
    return buildList {
        for (path in paths) {
            var start = 0
            fun emit(end: Int) {
                if (end - start < 2) return
                add(if (start == 0 && end == path.size) path else MovementPath(
                    path.mode, path.coordinates.copyOfRange(2 * start, 2 * end), path.startTime, path.endTime, path.airborne
                ))
            }
            for (i in 1 until path.size) {
                if (places.any { intersects(path, i, it, radius) }) {
                    emit(i)
                    start = i
                }
            }
            emit(path.size)
        }
    }
}

private fun intersects(path: MovementPath, i: Int, place: PlaceEntity, radius: Int): Boolean {
    val lat = place.latitude
    val a = path.latitude(i - 1)
    val b = path.latitude(i)
    val margin = (radius + 5) / 110000.0
    if (lat < min(a,b) - margin || lat > max(a,b) + margin) return false
    val lon = path.longitude(i - 1)
    val x = GeoMath.longitudeDelta(place.longitude, lon)
    val dx = GeoMath.longitudeDelta(lon, path.longitude(i))
    // Intersect the actual Web Mercator line, including on either side of the date line.
    fun y(value: Double) = Math.toDegrees(asinh(tan(Math.toRadians(value.coerceIn(-85.05, 85.05)))))
    val ay = y(a) - y(lat)
    val dy = y(b) - y(a)
    val t = (-(x * dx + ay * dy) / max(1e-24, dx * dx + dy * dy)).coerceIn(0.0, 1.0)
    return hypot(x + t * dx, ay + t * dy) <= margin / cos(Math.toRadians(min(89.99, abs(lat) + margin)))
}
