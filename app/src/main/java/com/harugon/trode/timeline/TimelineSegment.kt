package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt

/**
 * 移動手段
 *
 * label は画面・エクスポート・Webhook の表示用の日本語表記。区別には enum そのものを使い、label を識別子にしない。
 */
enum class MovementMode(@param:StringRes private val labelRes: Int) {
    WALKING(R.string.walking),
    RUNNING(R.string.running),
    BICYCLE(R.string.cycling),
    VEHICLE(R.string.car_train);

    val label: String get() = txt(labelRes)

    companion object {
        /**
         * ARの活動タイプを移動手段へ変換（STILL/UNKNOWN は移動手段ではないので null）
         */
        fun fromActivityType(type: String): MovementMode? = when (type) {
            ActivityEntity.TYPE_WALKING -> WALKING
            ActivityEntity.TYPE_RUNNING -> RUNNING
            ActivityEntity.TYPE_ON_BICYCLE -> BICYCLE
            ActivityEntity.TYPE_IN_VEHICLE -> VEHICLE
            else -> null
        }
    }
}

/**
 * 移動の推定理由（位置が取れなかった区間を前後から推定した場合）
 */
enum class TripInference(@param:StringRes private val labelRes: Int, @param:StringRes private val descriptionRes: Int) {
    /**
     * 地下鉄・トンネル: 基地局・駅Wi-Fiの粗い測位だけが続いた区間
     *
     * 電車か車かは区別できない（トンネルを抜ける車もある）ので、表示名では乗り物の種類を言わない。
     * 名前は保存値（TimelineItemEntity.inference）なので変えない。
     */
    UNDERGROUND(R.string.vehicle_estimated, R.string.accurate_positions_werent_available),

    /** 飛行機: 地上の乗り物では届かない速さで移動した区間（[Flights]。飛行中の位置が取れていることもある） */
    FLIGHT(R.string.plane_estimated, R.string.moved_too_fast_for_a_ground_vehicle),

    /** 船: 岸から離れた海の上を続けて通った区間（[Voyages]。沖で位置が途切れた間も含む） */
    SHIP(R.string.boat_estimated, R.string.moved_over_open_sea);

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)
}

/**
 * タイムラインエンジンの出力単位
 */
sealed interface TimelineSegment {
    val startTime: Long
    val endTime: Long
    val durationMs: Long get() = endTime - startTime
}

/**
 * 滞在（ある場所に一定時間以上とどまった区間）
 *
 * @property latitude 滞在中心（精度で重み付けした重心）
 * @property radiusMeters 滞在点の広がり（80パーセンタイル）
 * @property points 滞在中の点（はみ出し点を含む）
 * @property isOngoing 現在も滞在中
 * @property placeId ユーザーが決めた滞在先（VisitCorrections。null なら位置から場所を当てはめる）
 * @property isCorrected ユーザーが直した滞在（分けた・つなげた・時刻や場所を直した）
 */
data class VisitSegment(
    override val startTime: Long,
    override val endTime: Long,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val points: List<LocationEntity>,
    val isOngoing: Boolean = false,
    val placeId: Long? = null,
    val isCorrected: Boolean = false
) : TimelineSegment

/**
 * 移動（滞在と滞在の間を、移動手段ごとに分割した区間）
 *
 * @property points 経路点（前後の滞在との境界点を含むため地図上で途切れない）
 * @property distanceMeters GPSの揺れを除いた経路長
 */
data class TripSegment(
    override val startTime: Long,
    override val endTime: Long,
    val mode: MovementMode,
    val points: List<LocationEntity>,
    val distanceMeters: Double,
    val medianSpeedMps: Double,
    val maxSpeedMps: Double,
    val isOngoing: Boolean = false,
    /** 推定した移動なら理由（通常の移動は null） */
    val inference: TripInference? = null,
    /** ユーザーが移動手段を修正した（ModeCorrections） */
    val isCorrected: Boolean = false,
    /** ユーザーが移動の一部にした滞在を含む（VisitCorrections.finishTrips） */
    val hasFormerStay: Boolean = false,
    /** ユーザーが手で直した乗り物（ModeCorrections） */
    val correctedKind: VehicleKind? = null,
    /** [correctedKind] より細かい種類（バスだけ。[ChosenVehicle.detail]） */
    val correctedDetail: ImportedTripTypes.Detail? = null,
    /** 取り込んだ移動の、取り込み元での乗り物（ImportedTimeline.withKinds） */
    val importedKind: VehicleKind? = null,
    /** タイムラインの一覧に出ている名前（書き出し・Webhook でだけ付ける。[TripTitles]） */
    val title: String? = null
) : TimelineSegment {
    /**
     * 手で直した乗り物 > 自動で見分けた飛行機・船 > 取り込み元の乗り物（この端末の記録の電車か車かは、地図との照合でしか分からないので入らない）
     *
     * タイムライン・統計・検索・地図の集計は、どれもこの値で飛行機・船を分ける。
     * 前の版の判定で保存した日には飛行機の印がないので、手段を直していなければ、地上の乗り物では届かない速さの移動も飛行機とみなす。
     */
    val carrier: VehicleKind?
        get() = if (mode != MovementMode.VEHICLE) null else correctedKind ?: when (inference) {
            TripInference.FLIGHT -> VehicleKind.PLANE
            TripInference.SHIP -> VehicleKind.SHIP
            TripInference.UNDERGROUND -> null
            // 手段を手で直したら、取り込み元の乗り物も、速さからの見立ても使わない
            null -> if (isCorrected) null
            else importedKind ?: VehicleKind.PLANE.takeIf { Flights.isTooFast(averageSpeedKmh, distanceMeters) }
        }

    /** 飛行機・船なら、その乗り物（車・電車と、どちらか分からない乗り物は null） */
    val craft: VehicleKind? get() = carrier?.takeIf { it.isCraft }

    /** 続いた [next] と、同じ乗り物に乗り続けていたとみなせるか（日付の境目で切れた移動を1回と数える・間の滞在をやめた移動をつなぐ） */
    fun isSameRide(next: TripSegment): Boolean = mode == next.mode && isSameCarrier(carrier, next.carrier)

    /** 表示名（一覧に出ている名前 [title] があればそれ。なければ、推定した移動は「乗り物（推定）」など） */
    val displayLabel: String
        get() = title ?: inference?.label ?: mode.label

    /** 平均速度（km/h） */
    val averageSpeedKmh: Double
        get() = if (durationMs > 0) distanceMeters / (durationMs / 1000.0) * 3.6 else 0.0

    /**
     * 経路のうち、位置が取れず前後の点を直線で結んだ区間（トンネル・地下など）
     *
     * 隣り合う点の間が [TimelineConfig.INFER_MIN_GAP_MS] 以上空いたところ。地図では実際に測った経路と区別して描く。
     */
    val inferredSpans: List<Pair<LocationEntity, LocationEntity>>
        get() = points.zipWithNext().filter { (a, b) -> isPositionGap(a, b) }
}

/** 乗り物 [a]・[b]（分からなければ null）が同じとみなせるか。車・電車は片方が分からなくてもよいが、飛行機・船は両方がそうと分かったときだけ */
internal fun isSameCarrier(a: VehicleKind?, b: VehicleKind?): Boolean =
    a == b || (a == null || b == null) && a?.isCraft != true && b?.isCraft != true

/**
 * 隣り合う経路点の間が、位置が取れなかった空白か（これ以上空いたところは前後を直線で結ぶ）
 *
 * 取り込んだ点はもともと数分おきにしかないので、時間が空いていても、離れすぎていなければ続いた経路とみなす。
 */
fun isPositionGap(a: LocationEntity, b: LocationEntity): Boolean =
    b.fixTime - a.fixTime >= TimelineConfig.INFER_MIN_GAP_MS &&
            (!a.isImported || !b.isImported || GeoMath.distance(a.latitude, a.longitude, b.latitude, b.longitude) >= IMPORTED_GAP_MIN_M)

/** 取り込んだ点どうしの間を空白とみなす距離（新幹線の4分ほど。飛行機の両端の点などを、通った道として扱わない） */
private const val IMPORTED_GAP_MIN_M = 20_000.0

/**
 * 経路を、位置が取れなかった空白（[isPositionGap]）で区切る
 *
 * 区切った各部分は実際に測った経路、部分と部分の間は推定の区間（[TripSegment.inferredSpans]）になる。
 */
fun splitAtPositionGaps(points: List<LocationEntity>): List<List<LocationEntity>> {
    if (points.isEmpty()) return emptyList()
    val parts = mutableListOf(mutableListOf(points.first()))
    for ((a, b) in points.zipWithNext()) {
        if (isPositionGap(a, b)) parts += mutableListOf(b) else parts.last() += b
    }
    return parts
}

/**
 * 記録なし（移動中に位置情報が長時間途切れた区間）
 */
data class GapSegment(
    override val startTime: Long,
    override val endTime: Long
) : TimelineSegment
