package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 取り込んだ移動の種類（Google タイムラインの activity の種類）と、このアプリの移動手段の対応
 *
 * Google の種類は 30 ほどあり、このアプリの移動手段（[MovementMode]）の4つより細かい。移動手段は集計・色分けに使い、
 * 細かい種類は表示の名前（飛行機・バスなど）に使う。保存するのは Google の種類をそのまま（大文字）で、
 * 対応を直したときに取り込み直さなくて済むようにする。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object ImportedTripTypes {

    /**
     * @property mode 移動手段（null なら速さから決める。スキーなど、4つのどれとも言えないもの）
     * @property vehicleKind 乗り物（電車・車・飛行機・船。分からない・どれでもなければ null）
     * @property detail 移動手段・乗り物より細かい種類（なければ null）
     */
    data class Type(val mode: MovementMode?, val vehicleKind: VehicleKind? = null, val detail: Detail? = null)

    /** 移動手段・乗り物より細かい種類（表示の名前とアイコンに使う） */
    enum class Detail(@param:StringRes private val labelRes: Int) {
        WHEELCHAIR(R.string.wheelchair),
        BUS(R.string.bus),
        TAXI(R.string.taxi),
        MOTORCYCLE(R.string.motorcycle),
        SUBWAY(R.string.subway),
        TRAM(R.string.tram),
        FUNICULAR(R.string.cable_car),
        ROPEWAY(R.string.ropeway),
        AIRPLANE(R.string.plane),
        SHIP(R.string.boat),
        SKI(R.string.skiing),
        SNOWBOARD(R.string.snowboarding);

    val label: String get() = txt(labelRes)
    }

    private val types: Map<String, Type> = buildMap {
        fun put(type: Type, vararg names: String) = names.forEach { put(it, type) }

        put(Type(MovementMode.WALKING), "WALKING", "ON_FOOT", "HIKING", "WALKING_NORDIC", "CATCHING_POKEMON", "SNOWSHOEING")
        put(Type(MovementMode.WALKING, detail = Detail.WHEELCHAIR), "IN_WHEELCHAIR")
        put(Type(MovementMode.RUNNING), "RUNNING")
        put(Type(MovementMode.BICYCLE), "CYCLING", "ON_BICYCLE")
        put(Type(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE), "IN_PASSENGER_VEHICLE", "IN_CAR", "IN_ROAD_VEHICLE")
        put(Type(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE, Detail.BUS), "IN_BUS")
        put(Type(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE, Detail.TAXI), "IN_TAXI")
        put(Type(MovementMode.VEHICLE, VehicleKind.ROAD_VEHICLE, Detail.MOTORCYCLE), "MOTORCYCLING", "IN_TWO_WHEELER_VEHICLE")
        put(Type(MovementMode.VEHICLE, VehicleKind.TRAIN), "IN_TRAIN", "IN_RAIL_VEHICLE")
        put(Type(MovementMode.VEHICLE, VehicleKind.TRAIN, Detail.SUBWAY), "IN_SUBWAY")
        put(Type(MovementMode.VEHICLE, VehicleKind.TRAIN, Detail.TRAM), "IN_TRAM")
        put(Type(MovementMode.VEHICLE, detail = Detail.FUNICULAR), "IN_FUNICULAR")
        put(Type(MovementMode.VEHICLE, detail = Detail.ROPEWAY), "IN_CABLECAR", "IN_GONDOLA_LIFT")
        put(Type(MovementMode.VEHICLE, VehicleKind.PLANE, Detail.AIRPLANE), "FLYING")
        put(Type(MovementMode.VEHICLE, VehicleKind.SHIP, Detail.SHIP), "IN_FERRY", "SAILING", "BOATING")
        put(Type(MovementMode.VEHICLE), "IN_VEHICLE")
        put(Type(null, detail = Detail.SKI), "SKIING")
        put(Type(null, detail = Detail.SNOWBOARD), "SNOWBOARDING")
    }

    /** Google の種類を、比べられる形にそろえる（iPhone 版は "in train" のような小文字と空白） */
    fun normalize(type: String): String = type.trim().uppercase().replace(' ', '_').replace('-', '_')

    /** 種類の対応（知らない種類は null） */
    fun of(type: String?): Type? = type?.let { types[normalize(it)] }

    /**
     * 移動手段を決める（種類から分からなければ、平均の速さで歩きか乗り物かを見る）
     *
     * @param distanceMeters 移動の距離（分からなければ null）
     */
    fun modeOf(type: String?, distanceMeters: Double?, durationMs: Long): MovementMode {
        of(type)?.mode?.let { return it }
        if (distanceMeters == null || durationMs <= 0) return MovementMode.VEHICLE
        val kmh = distanceMeters / (durationMs / 1000.0) * 3.6
        return if (kmh <= WALKING_MAX_KMH) MovementMode.WALKING else MovementMode.VEHICLE
    }

    /** 種類の分からない移動を歩きとみなす平均の速さの上限 */
    private const val WALKING_MAX_KMH = 7.0
}
