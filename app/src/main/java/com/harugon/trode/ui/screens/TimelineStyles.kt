package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.GeoMath
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import com.harugon.trode.ui.theme.ActivityColor
import com.harugon.trode.ui.theme.ActivityColors
import com.harugon.trode.ui.theme.LocalActivityColors
import com.harugon.trode.ui.theme.LocalDarkTheme
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.timeline.ImportedTripTypes
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.timeline.isPositionGap
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.ReplayFrame
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.TripProfiles
import com.harugon.trode.ui.components.MapCursor
import com.harugon.trode.ui.components.ReplayRouteProgress
import com.harugon.trode.ui.components.MapCursorIcon
import com.harugon.trode.ui.replay.ReplayCameraPolicy
import com.harugon.trode.ui.components.MapMarker
import com.harugon.trode.ui.components.MapMarkerKind
import com.harugon.trode.ui.components.MapRoute
import com.harugon.trode.ui.track.TrackShape
import kotlin.math.max
import kotlin.math.min
import org.maplibre.android.geometry.LatLng

// タイムライン画面の配色・アイコンと、地図に描く経路・滞在マーカー

/**
 * 滞在・移動手段のアイコンと色
 *
 * @property solid アイコンを載せる塗りの色（場所の一覧とタイムラインの滞在のアイコン。載せる色は iconOn で決める。[com.harugon.trode.ui.theme.PlaceColor.solid]）
 */
data class ActivityStyle(
    val icon: ImageVector,
    val color: Color,
    val lightColor: Color,
    val solid: Color = color
) {
    /** アイコンの背景・縦線などの薄い色（ダークでは、明るい薄色ではなく色を透かして暗い背景になじませる） */
    @Composable
    @ReadOnlyComposable
    fun containerColor(): Color = if (LocalDarkTheme.current) color.copy(alpha = 0.24f) else lightColor

    /**
     * 移動手段の色で書く文字の色（場所のラベル・距離など）
     *
     * 移動手段の色そのままでは、薄い背景（[containerColor]）や画面の背景の上で文字のコントラストが足りない
     * （黄の札は 2:1 を切っていた）。本文の色（onSurface）へ寄せ、色合いを残したまま読める濃さにする
     * （ライトでは暗く、ダークでは明るくなる）。
     */
    @Composable
    @ReadOnlyComposable
    fun contentColor(): Color = activityContentColor(color, MaterialTheme.colorScheme.onSurface)
}

/**
 * 移動手段の色 [color] で書く文字の色（本文の色 [onSurface] へ寄せる）
 *
 * 寄せる割合は、アプリの配色のライト・ダークで、どの手段も薄い背景の上で 4.5:1（WCAG AA）を超える値にしている
 * （ActivityContentColorTest）。
 */
internal fun activityContentColor(color: Color, onSurface: Color): Color = lerp(color, onSurface, CONTENT_TOWARD_ON_SURFACE)

/** 移動手段の色を、文字に使うときに本文の色へ寄せる割合 */
private const val CONTENT_TOWARD_ON_SURFACE = 0.45f

/** 場所の種類の配色とアイコン（場所の一覧・検索・統計で共通） */
internal fun placeStyle(look: PlaceLook, colors: ActivityColors): ActivityStyle =
    colors.place(look).let { ActivityStyle(look.icon, it.color, it.lightColor, it.solid) }

@Composable
@ReadOnlyComposable
internal fun placeStyle(look: PlaceLook): ActivityStyle = placeStyle(look, LocalActivityColors.current)

/** 滞在をまとめて表す配色（統計の「滞在」など、場所を分けないところ。土の色。Material You では壁紙の色） */
internal fun visitStyle(colors: ActivityColors): ActivityStyle = colors.visit.style(placeIcon(null))

/**
 * タイムラインの滞在の配色とアイコン
 *
 * 色はどの場所も土の色にそろえ、絵も自宅・職場・ほかの3つだけにする（色は移動手段のために空けておくと、
 * 1日の流れが跡の色と形だけで読み取れる。場所の種類は、名前の横のラベルで伝える）。
 */
internal fun visitStyle(item: TimelineItem, colors: ActivityColors): ActivityStyle =
    colors.visit.style(placeIcon(item.placeCategory))

/** 滞在先の種別に応じたアイコン */
internal fun placeIcon(category: String?): ImageVector = when (category) {
    PlaceEntity.CATEGORY_HOME -> Icons.Default.Home
    PlaceEntity.CATEGORY_WORK -> Icons.Default.Work
    else -> Icons.Default.LocationOn
}

private fun ActivityColor.style(icon: ImageVector) = ActivityStyle(icon, color, lightColor)

/** 移動手段の配色とアイコン */
internal fun modeStyle(mode: MovementMode?, colors: ActivityColors): ActivityStyle = when (mode) {
    MovementMode.WALKING -> colors.walking.style(Icons.AutoMirrored.Filled.DirectionsWalk)
    MovementMode.RUNNING -> colors.running.style(Icons.AutoMirrored.Filled.DirectionsRun)
    MovementMode.BICYCLE -> colors.bicycle.style(Icons.AutoMirrored.Filled.DirectionsBike)
    // 車と電車をまとめた合計（統計など）。1つの移動の色は [vehicleStyle] で決める
    MovementMode.VEHICLE -> colors.vehicle.style(Icons.Default.Commute)
    null -> colors.unknown.style(Icons.AutoMirrored.Filled.Help)
}

/**
 * 移動の配色とアイコン
 *
 * 「車/電車」は、地図で見分けた・手で直した乗り物のアイコン（電車・車）にする。決めきれない・推定の移動は
 * 「乗り物」のアイコン（車と電車を並べた絵）のまま、淡い色にする。
 */
internal fun tripStyle(item: TimelineItem, colors: ActivityColors): ActivityStyle =
    if (item.carrier != null) vehicleStyle(item.mode, item.carrier, null, colors)
    else if (item.inferenceLabel != null) vehicleStyle(item.mode, null, null, colors)
    else vehicleStyle(item.mode, item.vehicleKind, item.importedDetail, colors)

/** 移動手段と、分かっていれば乗り物の種類から決める配色とアイコン（[tripStyle] と「ここにいつ来た」の通過の行） */
internal fun vehicleStyle(
    mode: MovementMode?,
    vehicleKind: VehicleKind?,
    importedDetail: ImportedTripTypes.Detail?,
    colors: ActivityColors
): ActivityStyle {
    val style = modeStyle(mode, colors)
    if (mode != MovementMode.VEHICLE) return style
    when (importedDetail) {
        ImportedTripTypes.Detail.AIRPLANE -> return style.copy(icon = Icons.Default.Flight)
        ImportedTripTypes.Detail.SHIP -> return style.copy(icon = Icons.Default.DirectionsBoat)
        ImportedTripTypes.Detail.BUS -> return style.copy(icon = Icons.Default.DirectionsBus)
        ImportedTripTypes.Detail.MOTORCYCLE -> return style.copy(icon = Icons.Default.TwoWheeler)
        else -> Unit
    }
    return when (vehicleKind) {
        VehicleKind.TRAIN -> colors.train.style(Icons.Default.Train)
        VehicleKind.ROAD_VEHICLE -> style.copy(icon = Icons.Default.DirectionsCar)
        VehicleKind.PLANE -> style.copy(icon = Icons.Default.Flight)
        VehicleKind.SHIP -> style.copy(icon = Icons.Default.DirectionsBoat)
        // 取り込み元の種類（ロープウェイなど）が分かっていれば、決めきれない移動ではない
        null -> if (importedDetail != null) style else colors.unknownVehicle.style(style.icon)
    }
}

/**
 * 移動の跡の形（地図の線・タイムラインの縦の線で共通）
 *
 * 地図で見分けた・手で直した乗り物は線路か車の線にし、決めきれない・推定の移動は細めの1本の線にする。
 */
internal fun trackShape(item: TimelineItem): TrackShape = when {
    item.isGap || item.isFlight -> TrackShape.GAP
    item.inferenceLabel != null -> TrackShape.of(item.mode)
    else -> trackShape(item.mode, item.vehicleKind, item.importedDetail)
}

/** 移動手段と、分かっていれば乗り物の種類から決める跡の形（色は [vehicleStyle]） */
internal fun trackShape(mode: MovementMode?, vehicleKind: VehicleKind?, importedDetail: ImportedTripTypes.Detail?): TrackShape =
    if (importedDetail == ImportedTripTypes.Detail.AIRPLANE) TrackShape.GAP
    else if (importedDetail == ImportedTripTypes.Detail.BUS || importedDetail == ImportedTripTypes.Detail.MOTORCYCLE) TrackShape.ROAD
    else TrackShape.of(mode, vehicleKind)

/** 地図の線の形（飛行機は、位置が測れた区間を1本の線にし、途切れた区間だけを点の並びにする） */
private fun mapTrackShape(item: TimelineItem): TrackShape = if (item.isFlight) TrackShape.VEHICLE else trackShape(item)

/** タイムラインの1区間の配色（滞在・移動手段・記録なし） */
@Composable
@ReadOnlyComposable
internal fun activityStyle(item: TimelineItem): ActivityStyle {
    val colors = LocalActivityColors.current
    return when (item.kind) {
        TimelineItem.Kind.VISIT -> visitStyle(item, colors)
        TimelineItem.Kind.TRIP -> tripStyle(item, colors)
        TimelineItem.Kind.GAP -> colors.gap.style(Icons.Default.LocationOff)
    }
}

/** 地図に渡す色（#RRGGBB） */
internal fun Color.toHex(): String = String.format("#%06X", toArgb() and 0xFFFFFF)

private const val INFERRED_ROUTE_HEX = "#8A7C82"

/** 地図に描く滞在のマーカーの色 */
internal fun visitMarkerHex(colors: ActivityColors): String = colors.visitOnMap.toHex()

/**
 * タイムラインから地図用の色分け経路を作る
 *
 * 位置が取れず前後を直線で結んだ区間（トンネル・地下など。isPositionGap）は灰色の点の並びにして、実際に測った経路と区別する。
 * 推定の移動（表示名が「乗り物（推定）」）でも、途中で実際に測れた部分（駅のWi-Fiなど）は移動手段の色で描く。
 * 飛行機・船は、途切れた区間もその色の点の並びにする（飛行機の点は地球の丸みに沿った弧に並んでいる。[FlightPaths]）。
 */
internal fun buildMapRoutes(items: List<TimelineItem>, colors: ActivityColors): List<MapRoute> =
    items.filter { it.kind == TimelineItem.Kind.TRIP && it.locations.size >= 2 }
        .flatMap { item -> tripRoutes(routePoints(item.locations), tripRouteHex(item, colors), mapTrackShape(item), gapHex(item, colors)) }

/** 記録の点を経路の点にする（次の点との間が推定の区間かどうかも求める） */
private fun routePoints(points: List<LocationEntity>): List<RoutePoint> =
    points.mapIndexed { i, p -> RoutePoint(p.latitude, p.longitude, p.fixTime, i < points.lastIndex && isPositionGap(p, points[i + 1])) }

/**
 * 経路の1点（リプレイで区間の端や今いる位置で切った点も表す）
 *
 * @property gapAfter 次の点との間が、位置が取れずに結んだ推定の区間か（切った点は、もとの点の間の値を引き継ぐ）
 */
private data class RoutePoint(val latitude: Double, val longitude: Double, val time: Long, val gapAfter: Boolean)

/** 位置が途切れた区間の色 */
private fun gapHex(item: TimelineItem, colors: ActivityColors): String = if (item.carrier != null) tripRouteHex(item, colors) else INFERRED_ROUTE_HEX

/** 1つの移動の点を、測った経路（[hex] の色・[track] の形）と、位置が取れずに前後を結んだ推定の区間（点の並び）に分ける */
private fun tripRoutes(points: List<RoutePoint>, hex: String, track: TrackShape, gapHex: String): List<MapRoute> {
    val routes = ArrayList<MapRoute>()
    var part = ArrayList<LatLng>()
    for (i in points.indices) {
        val p = points[i]
        part += LatLng(p.latitude, p.longitude)
        if (i == points.lastIndex || p.gapAfter) {
            if (part.size >= 2) routes += MapRoute(part, hex, track = track)
            part = ArrayList()
        }
    }
    // 続けて途切れた区間は1本につなぐ（点の間が、継ぎ目で乱れないようにする）
    var i = 0
    while (i < points.lastIndex) {
        if (!points[i].gapAfter) {
            i++
            continue
        }
        val from = i
        while (i < points.lastIndex && points[i].gapAfter) i++
        routes += MapRoute(points.subList(from, i + 1).map { LatLng(it.latitude, it.longitude) }, gapHex, isInferred = true)
    }
    return routes
}

/**
 * 1日のリプレイで、これから進む経路と、通った経路（描き方に合わせて、地図にどちらかを重ねる）
 *
 * 毎フレーム呼ぶので、移動ごとの経路は作るときに求めておく。今の移動より前・後の移動の経路は
 * 今の移動が変わったときだけ作り直し、今の移動の中の分かれ目（今いる位置）だけを作る。同じ時刻なら前の結果をそのまま返す
 * （一時停止中は作り直さない。地図は同じものなら書き直さない）。
 *
 * 点は区間の始め・終わりの時刻で切る（0時をまたぐ移動は日付の外の点も持つので、切らないと区間の終わりで
 * 日付の外の分までまとめて描いてしまう）。切った点の位置は、地図の印と同じく前後の点を時刻の割合で結んだ位置。
 */
internal class ReplayRoutes(items: List<TimelineItem>, colors: ActivityColors) {
    /** この経路の組を見分ける番号（記録が増えて作り直したら変わる。地図は番号が変わったら書き直す） */
    val generation: Int = nextGeneration.incrementAndGet()

    private val trips = items.filter { it.kind == TimelineItem.Kind.TRIP && it.locations.size >= 2 }
        .sortedBy { it.startTime }
        .mapNotNull { item -> clip(item)?.let { item to it } }
    private val hexes = trips.map { (item, _) -> tripRouteHex(item, colors) }
    private val tracks = trips.map { (item, _) -> mapTrackShape(item) }
    private val gapHexes = trips.map { (item, _) -> gapHex(item, colors) }
    private val clipped = trips.map { it.second }
    private val routes = clipped.mapIndexed { i, points -> tripRoutes(points, hexes[i], tracks[i], gapHexes[i]) }
    private val later = SuffixCache { from -> routes.drop(from).flatten() }
    private val earlier = SuffixCache { until -> routes.take(until).flatten() }
    private var lastTime: Long? = null
    private var last: ReplayRouteProgress? = null

    /** 時刻 [time] で分けた経路（リプレイしていなければ null。同じ時刻なら前と同じものを返す） */
    fun at(time: Long?): ReplayRouteProgress? {
        if (time == null) return null
        if (time == lastTime) return last
        return compute(time).also {
            lastTime = time
            last = it
        }
    }

    private fun compute(time: Long): ReplayRouteProgress {
        val index = clipped.indexOfFirst { it.last().time > time }
        if (index < 0) return progress(clipped.size, clipped.size, emptyList(), emptyList())
        val points = clipped[index]
        // まだ動き始めていない移動は、まるごとこれから進む経路
        if (time <= points.first().time) return progress(index, index, emptyList(), emptyList())
        val next = indexAfter(points, time)
        val a = points[next - 1]
        val b = points[next]
        val here = between(a, b, time)
        // 毎フレーム書き直すのは、今いる位置の近くの点だけにする（長い移動をまるごと書き直すと重い）。
        // 遠い部分は後・前の移動の経路と一緒に、[BLOCK] 点進むごとに書き直す
        val block = next / BLOCK
        val aheadEnd = min((block + 2) * BLOCK, points.lastIndex)
        val passedStart = max((block - 1) * BLOCK, 0)
        val ahead = ArrayList<RoutePoint>(aheadEnd - next + 2).apply {
            add(here.copy(gapAfter = a.gapAfter))
            for (i in next..aheadEnd) add(points[i])
            this[lastIndex] = last().copy(gapAfter = false)
        }
        val passed = ArrayList<RoutePoint>(next - passedStart + 1).apply {
            for (i in passedStart until next) add(points[i])
            add(here.copy(gapAfter = false))
        }
        val far = farRoutes(index, block, points, aheadEnd, passedStart)
        val track = tracks[index]
        return progress(index + 1, index, tripRoutes(ahead, hexes[index], track, gapHexes[index]), tripRoutes(passed, hexes[index], track, gapHexes[index]), block, far)
    }

    /** 今の移動のうち、今いる位置から遠い部分（先・通った側） */
    private class FarRoutes(val index: Int, val block: Int, val ahead: List<MapRoute>, val passed: List<MapRoute>)

    private var farCache: FarRoutes? = null

    private fun farRoutes(index: Int, block: Int, points: List<RoutePoint>, aheadEnd: Int, passedStart: Int): FarRoutes {
        farCache?.let { if (it.index == index && it.block == block) return it }
        val ahead = if (aheadEnd < points.lastIndex) tripRoutes(points.subList(aheadEnd, points.size), hexes[index], tracks[index], gapHexes[index]) else emptyList()
        val passed = if (passedStart > 0) {
            tripRoutes(points.subList(0, passedStart) + points[passedStart].copy(gapAfter = false), hexes[index], tracks[index], gapHexes[index])
        } else {
            emptyList()
        }
        return FarRoutes(index, block, later[index + 1].let { if (ahead.isEmpty()) it else ahead + it }, earlier[index].let { if (passed.isEmpty()) it else it + passed })
            .also { farCache = it }
    }

    private fun progress(
        laterFrom: Int,
        earlierUntil: Int,
        aheadCurrent: List<MapRoute>,
        passedCurrent: List<MapRoute>,
        block: Int = 0,
        far: FarRoutes? = null
    ) = ReplayRouteProgress(
        generation = generation,
        key = (laterFrom * 2 + if (earlierUntil == laterFrom) 0 else 1) * MAX_BLOCKS + block,
        aheadLater = far?.ahead ?: later[laterFrom],
        aheadCurrent = aheadCurrent,
        passedEarlier = far?.passed ?: earlier[earlierUntil],
        passedCurrent = passedCurrent
    )

    /** 番目ごとの経路のまとまり（同じ番目なら前に作ったものを使い回す） */
    private class SuffixCache(private val build: (Int) -> List<MapRoute>) {
        private var at = -1
        private var value: List<MapRoute> = emptyList()
        operator fun get(index: Int): List<MapRoute> {
            if (index != at) {
                value = build(index)
                at = index
            }
            return value
        }
    }

    companion object {
        /** 今いる位置の近くとして毎フレーム書き直す点の数の単位（前後に1〜2つ分） */
        internal const val BLOCK = 200
        private const val MAX_BLOCKS = 100_000

        private val nextGeneration = java.util.concurrent.atomic.AtomicInteger()

        /** 移動の点を、区間の始め・終わりの時刻で切る（区間の中に2点できなければ null） */
        private fun clip(item: TimelineItem): List<RoutePoint>? {
            val all = routePoints(item.locations)
            val start = item.startTime
            val end = item.endTime
            val out = ArrayList<RoutePoint>(all.size + 2)
            for (i in all.indices) {
                val p = all[i]
                val prev = all.getOrNull(i - 1)
                // 区間の始めが点の間にあれば、始めの時刻の位置から始める
                if (prev != null && prev.time < start && p.time > start) out += between(prev, p, start)
                if (p.time in start..end) out += p
                // 区間の終わりが点の間にあれば、終わりの時刻の位置で終える
                if (prev != null && prev.time < end && p.time > end) {
                    out += between(prev, p, end).copy(gapAfter = false)
                    break
                }
            }
            if (out.isNotEmpty()) out[out.lastIndex] = out.last().copy(gapAfter = false)
            if (out.size < 2) return null
            return out
        }

        /** 2点の間の、時刻 [time] の位置（推定の区間かどうかは [a] から引き継ぐ） */
        private fun between(a: RoutePoint, b: RoutePoint, time: Long): RoutePoint {
            val f = if (b.time == a.time) 0.0 else ((time - a.time).toDouble() / (b.time - a.time)).coerceIn(0.0, 1.0)
            return RoutePoint(a.latitude + (b.latitude - a.latitude) * f, GeoMath.interpolateLongitude(a.longitude, b.longitude, f), time, a.gapAfter)
        }

        /** [time] より後の最初の点の番号 */
        private fun indexAfter(points: List<RoutePoint>, time: Long): Int {
            var low = 0
            var high = points.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (points[mid].time <= time) low = mid + 1 else high = mid
            }
            return low
        }
    }
}

/** 移動の経路の色（移動手段の色） */
private fun tripRouteHex(item: TimelineItem, colors: ActivityColors): String = tripStyle(item, colors).color.toHex()

/**
 * 移動の詳細のグラフで選んだ時刻にいた地点の、地図の印（経路と同じ色）
 *
 * 移動でない・点がない・時刻を選んでいなければ null。
 */
internal fun buildMapCursor(item: TimelineItem?, time: Long?, colors: ActivityColors): MapCursor? {
    if (item == null || time == null || item.kind != TimelineItem.Kind.TRIP) return null
    val position = TripProfiles.positionAt(item.locations, time) ?: return null
    val icon = cursorIcon(item)
    return MapCursor(LatLng(position.latitude, position.longitude), tripRouteHex(item, colors), icon, cursorBearing(item, icon, time), cursorHeading(item, icon, time))
}

/**
 * 印のアイコンを回して向ける方角（上を向いた絵の飛行機だけ。ほかの手段・向きの決まらないときは null で、回さない）
 */
internal fun cursorBearing(item: TimelineItem, icon: MapCursorIcon?, time: Long): Double? =
    if (icon?.facing == MapCursorIcon.Facing.UP) flightHeading(item, time) else null

/**
 * 印のアイコンが進んでいる方角（度。北が 0 で時計回り。アイコンのない印・向きの決まらないときは null）
 *
 * - 飛行機: 前後 [CURSOR_BEARING_SPAN_MS] の位置を結んだ方角（[flightHeading]。点がまばらなので、少し離れた位置で測る）
 * - そのほか: 今の位置から経路を少し先へたどった方角（[ReplayCameraPolicy.headingAt]。短い往復でも、帰り道では帰る向きになる）。
 *   止まっている・記録の空いた間は null で、リプレイの印は直前の向きのまま
 */
internal fun cursorHeading(item: TimelineItem, icon: MapCursorIcon?, time: Long): Double? = when (icon?.facing) {
    null -> null
    MapCursorIcon.Facing.UP -> flightHeading(item, time)
    else -> ReplayCameraPolicy.headingAt(item, time)
}

/**
 * 飛行機の進む方角（前後 [CURSOR_BEARING_SPAN_MS] の位置を結んだ方角）
 *
 * 前後で位置が変わらなければ、移動の始めから終わりへの方角にする。
 */
private fun flightHeading(item: TimelineItem, time: Long): Double? {
    val points = item.locations
    val from = TripProfiles.positionAt(points, (time - CURSOR_BEARING_SPAN_MS).coerceAtLeast(item.startTime))
    val to = TripProfiles.positionAt(points, (time + CURSOR_BEARING_SPAN_MS).coerceAtMost(item.endTime))
    if (from != null && to != null && (from.latitude != to.latitude || from.longitude != to.longitude)) {
        return ReplayCameraPolicy.bearing(from.latitude, from.longitude, to.latitude, to.longitude)
    }
    val first = points.firstOrNull() ?: return null
    val last = points.last()
    if (first.latitude == last.latitude && first.longitude == last.longitude) return null
    return ReplayCameraPolicy.bearing(first.latitude, first.longitude, last.latitude, last.longitude)
}

/** 進む方角を測る、前後の時間 */
private const val CURSOR_BEARING_SPAN_MS = 60_000L

/**
 * 移動の印に入れる移動手段のアイコン（移動でない・手段が分からなければ null で、丸い点のまま）
 *
 * タイムラインのアイコン（[tripStyle]）と同じ見分け方にする。
 */
internal fun cursorIcon(item: TimelineItem): MapCursorIcon? {
    if (item.kind != TimelineItem.Kind.TRIP) return null
    if (item.isFlight) return MapCursorIcon.PLANE
    if (item.isShip) return MapCursorIcon.SHIP
    return when (item.mode) {
        MovementMode.WALKING -> MapCursorIcon.WALK
        MovementMode.RUNNING -> MapCursorIcon.RUN
        MovementMode.BICYCLE -> MapCursorIcon.BICYCLE
        // 車か電車か決めきれない・推定の移動は「乗り物」（タイムラインのアイコンと同じ）
        MovementMode.VEHICLE -> when (item.vehicleKind.takeIf { item.inferenceLabel == null }) {
            VehicleKind.TRAIN -> MapCursorIcon.TRAIN
            VehicleKind.ROAD_VEHICLE -> MapCursorIcon.CAR
            VehicleKind.PLANE -> MapCursorIcon.PLANE
            VehicleKind.SHIP -> MapCursorIcon.SHIP
            null -> MapCursorIcon.VEHICLE
        }
        null -> null
    }
}

/**
 * 1日のリプレイで、今いる地点の地図の印（移動中は移動手段の色、滞在中は滞在のマーカーの色）
 *
 * 記録なしの区間・点のない移動では null（印を消す）。
 */
internal fun buildReplayCursor(frame: ReplayFrame?, colors: ActivityColors): MapCursor? {
    val position = frame?.position ?: return null
    val hex = if (frame.item.kind == TimelineItem.Kind.TRIP) tripRouteHex(frame.item, colors) else visitMarkerHex(colors)
    val icon = cursorIcon(frame.item)
    // 手段の分からない移動（アイコンなし）でも、ナビの矢印を向けるために進む方角を持つ
    val heading = if (icon == null) ReplayCameraPolicy.headingAt(frame.item, frame.time) else cursorHeading(frame.item, icon, frame.time)
    return MapCursor(LatLng(position.latitude, position.longitude), hex, icon, cursorBearing(frame.item, icon, frame.time), heading)
}

/** 場所の種別から、地図のマーカーの形とアイコンの種類を決める */
internal fun mapMarkerKind(category: String?): MapMarkerKind = when (category) {
    PlaceEntity.CATEGORY_HOME -> MapMarkerKind.HOME
    PlaceEntity.CATEGORY_WORK -> MapMarkerKind.WORK
    else -> MapMarkerKind.PLACE
}

/**
 * タイムラインから滞在地点マーカーを作る（場所の表示名をラベルに、タイムラインの項目の key を id にする）
 *
 * 番号はその日に訪れた順（古い順に1から。一覧が新しい順でも、地図では朝からの順に読める）。
 */
internal fun buildMapMarkers(items: List<TimelineItem>, colors: ActivityColors): List<MapMarker> =
    items.filter { it.isVisit && it.centerLatitude != null && it.centerLongitude != null }
        .sortedBy { it.startTime }
        .mapIndexed { index, it ->
            MapMarker(
                position = LatLng(it.centerLatitude!!, it.centerLongitude!!),
                colorHex = visitMarkerHex(colors),
                id = timelineKey(it),
                label = it.placeName,
                kind = mapMarkerKind(it.placeCategory),
                order = index + 1
            )
        }

/** 場所1つの地図のマーカー（場所タブ・場所の詳細） */
internal fun placeMarker(place: PlaceEntity, colors: ActivityColors, id: String? = null, label: String? = null): MapMarker =
    MapMarker(LatLng(place.latitude, place.longitude), visitMarkerHex(colors), id, label, mapMarkerKind(place.effectiveCategory))

/** タイムラインの項目の識別子（一覧の key と同じ。種類と開始時刻で一意になる） */
internal fun timelineKey(item: TimelineItem): String = "${item.kind}:${item.startTime}"
