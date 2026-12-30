package com.harugon.trode.ui.replay

import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.tan

/**
 * リプレイのカメラの決め方（縮尺・向き・傾き・印の高さ・全体表示の範囲）
 *
 * 地図の SDK に依存しない計算だけを置く（JVM ユニットテストで確かめる）。値は初期値で、実機で見て調整する。
 */
object ReplayCameraPolicy {
    /** 傾ける角度の上限（地図の SDK の上限。手段と速さで決める傾き [ReplayNavigation]・[ReplayCinematic] をここまでに収める） */
    const val MAX_NAVIGATION_TILT = 60.0

    /** 見えている高さがこれより低い地図では、傾きを [SMALL_MAP_TILT] までにする（傾けると先が見えなくなる） */
    const val SMALL_MAP_DP = 220.0
    const val SMALL_MAP_TILT = 25.0

    /** 見えている高さがこれより低い地図では傾けない */
    const val FLAT_MAP_DP = 160.0

    /** 2D と全体で印・中心を置く高さ */
    const val CENTER_ANCHOR = 0.5

    /** 追うときの縮尺の下限（ふだんの地図と同じ） */
    const val MIN_ZOOM = 5.0

    /** 全体表示の縮尺の下限（飛行機で遠くへ行った日も収める） */
    const val OVERVIEW_MIN_ZOOM = 2.0

    /** 全体表示で、経路を見えている範囲の端から離す幅 */
    const val OVERVIEW_EDGE_DP = 32.0

    /** 全体表示で、点が1か所しかないときの縮尺 */
    const val SINGLE_POINT_ZOOM = 15.0

    /** 向きを測るため先へたどる距離（歩き・走り / それ以外） */
    const val WALK_HEADING_LOOKAHEAD_M = 10.0
    const val VEHICLE_HEADING_LOOKAHEAD_M = 30.0

    /** これより短い距離では向きを決めない（止まっている・測位の揺れ） */
    const val MIN_HEADING_DISTANCE_M = 5.0

    /** 平均の速さがこれ以上の移動は飛行機とみなす */
    const val FLIGHT_SPEED_KMH = 250.0

    /** 世界の地図の幅（dp、zoom 0）。MapLibre のタイルは 512 */
    private const val WORLD_DP_AT_ZOOM_0 = 512.0
    private const val EARTH_CIRCUMFERENCE_M = 40_075_016.686
    private const val MAX_MERCATOR_LATITUDE = 85.05112878

    /**
     * 区間の基準の縮尺（記録なしは null。直前のカメラを保つ）
     *
     * 表示用の文言ではなく、移動手段（[TimelineItem.mode]）と乗り物（[TimelineItem.vehicleKind]）で決める。
     * 飛行機の手段はないので、平均の速さで見分ける。
     */
    fun baseZoom(item: TimelineItem): Double? = when (item.kind) {
        TimelineItem.Kind.VISIT -> 18.0
        TimelineItem.Kind.GAP -> null
        TimelineItem.Kind.TRIP -> tripZoom(item)
    }

    private fun tripZoom(item: TimelineItem): Double {
        val speed = item.averageSpeedKmh
        if (speed != null && speed >= FLIGHT_SPEED_KMH) return 9.0
        return when (item.mode) {
            MovementMode.WALKING -> 18.0
            MovementMode.RUNNING -> 17.5
            MovementMode.BICYCLE -> 17.0
            MovementMode.VEHICLE -> when (item.vehicleKind) {
                VehicleKind.TRAIN -> 14.5
                VehicleKind.ROAD_VEHICLE -> 16.0
                null -> 15.5
            }
            null -> 16.5
        }
    }

    /** 再生の速さで縮尺をずらす量（速いほど広く見せる） */
    fun speedZoomOffset(speed: ReplaySpeed): Double = speed.zoomOffset

    /** 縮尺を地図の上限・下限に収める（上限は表示中のスタイルの maxZoom） */
    fun clampZoom(zoom: Double, maxZoom: Double, minZoom: Double = MIN_ZOOM): Double =
        zoom.coerceIn(minZoom, max(minZoom, maxZoom))

    /** 1dp が何メートルか */
    fun metersPerDp(latitude: Double, zoom: Double): Double =
        EARTH_CIRCUMFERENCE_M * cos(Math.toRadians(latitude)) / (WORLD_DP_AT_ZOOM_0 * 2.0.pow(zoom))

    /** [meters] を [dp] の幅に収める縮尺 */
    fun zoomFor(latitude: Double, meters: Double, dp: Double): Double =
        log2(EARTH_CIRCUMFERENCE_M * cos(Math.toRadians(latitude)) * dp / (WORLD_DP_AT_ZOOM_0 * meters))

    /** 見せ方ごとの傾きの上限（傾ける見せ方 [ReplayViewMode.tilts] だけ。見えている高さが低い地図では弱める） */
    fun tiltFor(mode: ReplayViewMode, viewport: ReplayViewport): Double {
        if (!mode.tilts) return 0.0
        val height = viewport.visibleHeight
        return when {
            height < FLAT_MAP_DP -> 0.0
            height < SMALL_MAP_DP -> SMALL_MAP_TILT
            else -> MAX_NAVIGATION_TILT
        }
    }

    /** 印から、進む先に見えている幅（dp）。ナビは上端まで、2D は短い辺の半分 */
    fun aheadDp(viewport: ReplayViewport, anchor: Double): Double =
        min(viewport.visibleHeight * anchor, viewport.visibleWidth / 2)

    /**
     * 時刻 [time] の点の間が長く空いているか（3分より長い。向き・縮尺を信じにくいので、回したり寄せたりしない）
     */
    fun isSparseAt(item: TimelineItem, time: Long): Boolean {
        val points = item.locations
        if (item.kind != TimelineItem.Kind.TRIP || points.size < 2) return false
        val next = indexAfter(points, time)
        if (next <= 0 || next >= points.size) return false
        return points[next].fixTime - points[next - 1].fixTime > TripProfiles.MAX_GAP_MS
    }

    /**
     * 移動中の進む向き（度。決められなければ null で、直前の向きを保つ）
     *
     * 今の位置から経路を先へ [lookaheadM]（決めなければ [WALK_HEADING_LOOKAHEAD_M]・[VEHICLE_HEADING_LOOKAHEAD_M]）だけたどった点への方角。
     * 先を遠くまで見せているときは遠くを狙う（小さなカーブで振られず、カーブの手前から曲がり始める）。
     * 移動の終わり近くで先がなければ、後ろへたどった点からの方角にする。3分より長く空いた点の間はたどらない
     * （記録のない間に架空の向きを作らない）。たどった距離が [MIN_HEADING_DISTANCE_M] より短ければ決めない。
     */
    fun headingAt(item: TimelineItem, time: Long, lookaheadM: Double? = null): Double? {
        if (item.kind != TimelineItem.Kind.TRIP) return null
        val points = item.locations
        if (points.size < 2) return null
        val next = indexAfter(points, time)
        if (next <= 0 || next >= points.size) return null
        val a = points[next - 1]
        val b = points[next]
        if (b.fixTime - a.fixTime > TripProfiles.MAX_GAP_MS) return null
        val f = if (b.fixTime == a.fixTime) 0.0 else (time - a.fixTime).toDouble() / (b.fixTime - a.fixTime)
        val lat = a.latitude + (b.latitude - a.latitude) * f
        val lng = GeoMath.interpolateLongitude(a.longitude, b.longitude, f)
        val lookahead = lookaheadM ?: when (item.mode) {
            MovementMode.WALKING, MovementMode.RUNNING -> WALK_HEADING_LOOKAHEAD_M
            else -> VEHICLE_HEADING_LOOKAHEAD_M
        }
        // 先へたどる
        var distance = 0.0
        var endLat = lat
        var endLng = lng
        var i = next
        while (i < points.size) {
            val p = points[i]
            if (p.fixTime - points[i - 1].fixTime > TripProfiles.MAX_GAP_MS) break
            distance += GeoMath.distance(endLat, endLng, p.latitude, p.longitude)
            endLat = p.latitude
            endLng = p.longitude
            if (distance >= lookahead) break
            i++
        }
        if (distance >= MIN_HEADING_DISTANCE_M) return bearing(lat, lng, endLat, endLng)
        // 先がなければ、後ろへたどる
        distance = 0.0
        var startLat = lat
        var startLng = lng
        i = next - 1
        while (i >= 0) {
            val p = points[i]
            if (points[i + 1].fixTime - p.fixTime > TripProfiles.MAX_GAP_MS) break
            distance += GeoMath.distance(startLat, startLng, p.latitude, p.longitude)
            startLat = p.latitude
            startLng = p.longitude
            if (distance >= lookahead) break
            i--
        }
        if (distance >= MIN_HEADING_DISTANCE_M) return bearing(startLat, startLng, lat, lng)
        return null
    }

    /** [time] より後の最初の点の番号（どれも後でなければ点の数。毎フレーム呼ぶので、時刻のリストを作らずに探す） */
    internal fun indexAfter(points: List<LocationEntity>, time: Long): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (points[mid].fixTime <= time) low = mid + 1 else high = mid
        }
        return low
    }

    /** 2点の間の方角（度。0〜360、北が 0 で時計回り） */
    fun bearing(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dl = Math.toRadians(lng2 - lng1)
        val y = sin(dl) * cos(p2)
        val x = cos(p1) * sin(p2) - sin(p1) * cos(p2) * cos(dl)
        return normalizeAngle(Math.toDegrees(atan2(y, x)))
    }

    /** 角度を 0〜360 にする */
    fun normalizeAngle(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0

    /** [from] から [to] へ回る、近い方の向きの角度（-180〜180。359°→1° は +2°） */
    fun shortestDelta(from: Double, to: Double): Double = ((to - from) % 360.0 + 540.0) % 360.0 - 180.0

    /**
     * 印を [anchor] の高さに置くカメラの余白（dp）
     *
     * 見えている範囲（上の見出しと下のカードの間）の中で、上から [anchor] の割合の高さに中心が来るようにする。
     * 余白が地図の大きさを超えるとき（地図がとても小さいとき）は余白をなくす。
     */
    fun padding(viewport: ReplayViewport, anchor: Double): ReplayPadding {
        val height = viewport.heightDp
        val insets = viewport.insets
        var left = insets.start
        var right = insets.end
        if (left + right >= viewport.widthDp) {
            left = 0.0
            right = 0.0
        }
        val visible = height - insets.top - insets.bottom
        if (visible <= 1.0) return ReplayPadding(left, 0.0, right, 0.0)
        val anchorY = insets.top + anchor.coerceIn(0.0, 1.0) * visible
        var bottom = insets.bottom
        var top = 2 * anchorY - height + bottom
        if (top < 0) {
            top = 0.0
            bottom = height - 2 * anchorY
        }
        if (top < 0 || bottom < 0 || top + bottom >= height) return ReplayPadding(left, 0.0, right, 0.0)
        return ReplayPadding(left, top, right, bottom)
    }

    /**
     * 1日の全体を見えている範囲に収めるカメラ（北が上、傾けない。範囲がなければ null）
     */
    fun overviewPose(bounds: ReplayBounds?, viewport: ReplayViewport, maxZoom: Double): ReplayCameraPose? {
        val b = bounds ?: return null
        val x1 = mercatorX(b.west)
        val x2 = mercatorX(b.east)
        val y1 = mercatorY(b.north)
        val y2 = mercatorY(b.south)
        val width = (viewport.visibleWidth - 2 * OVERVIEW_EDGE_DP).takeIf { it > 1.0 } ?: viewport.visibleWidth
        val height = (viewport.visibleHeight - 2 * OVERVIEW_EDGE_DP).takeIf { it > 1.0 } ?: viewport.visibleHeight
        val dx = abs(x2 - x1)
        val dy = abs(y2 - y1)
        val zoom = if (width <= 1.0 || height <= 1.0 || (dx < 1e-12 && dy < 1e-12)) {
            SINGLE_POINT_ZOOM
        } else {
            val zx = if (dx < 1e-12) Double.MAX_VALUE else log2(width / (dx * WORLD_DP_AT_ZOOM_0))
            val zy = if (dy < 1e-12) Double.MAX_VALUE else log2(height / (dy * WORLD_DP_AT_ZOOM_0))
            min(zx, zy)
        }
        return ReplayCameraPose(
            latitude = latitudeOf((y1 + y2) / 2),
            longitude = GeoMath.normalizeLongitude(longitudeOf((x1 + x2) / 2)),
            zoom = clampZoom(zoom, maxZoom, OVERVIEW_MIN_ZOOM),
            bearing = 0.0,
            tilt = 0.0,
            anchor = CENTER_ANCHOR
        )
    }

    /** Web メルカトルの横の位置（0〜1） */
    private fun mercatorX(longitude: Double): Double = (longitude + 180.0) / 360.0

    /** Web メルカトルの縦の位置（0〜1、北が 0） */
    private fun mercatorY(latitude: Double): Double {
        val phi = Math.toRadians(latitude.coerceIn(-MAX_MERCATOR_LATITUDE, MAX_MERCATOR_LATITUDE))
        return (1.0 - ln(tan(phi) + 1.0 / cos(phi)) / PI) / 2.0
    }

    private fun longitudeOf(x: Double): Double = x * 360.0 - 180.0

    private fun latitudeOf(y: Double): Double = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y))))
}
