package com.harugon.trode.demo

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.GeoMath
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * ストアのスクリーンショットに写す、見本の3日分の記録
 *
 * 道の形（[DemoRoutes]）と下の予定から、位置と行動の記録を作る。誰かの記録ではなく、時刻・速さ・誤差は作ったもの。
 * 場所と道路の名前は、日本語と英語を用意している（英語の道路の名前は、アプリが英語の画面で出すものと同じ OpenStreetMap の name:en）。
 * 乱数の種を固定しているので、何度作っても同じになる（画面の時刻・距離・経路が毎回そろう）。
 */
object DemoTrips {

    val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

    /** 高速道路で京都から大阪へ走る日（経路・リプレイ） */
    val HIGHWAY_DAY: LocalDate = LocalDate.of(2026, 12, 26)

    /** 名古屋駅のまわりを車と徒歩で回る日（タイムライン） */
    val CITY_DAY: LocalDate = LocalDate.of(2026, 12, 27)

    /** 岡崎と豊橋へ行く日（市区町村の塗り分け） */
    val MIKAWA_DAY: LocalDate = LocalDate.of(2026, 12, 20)

    /** アプリに「今」と思わせる時刻（日付の見出しの「2日前」などがこれで決まる） */
    val NOW: LocalDateTime = LocalDateTime.of(2026, 12, 29, 17, 50)

    class Records(
        val locations: List<LocationEntity>,
        val activities: List<ActivityEntity>,
        val places: List<PlaceEntity>,
        val stays: List<ConfirmationEntity>,
        val routes: List<TripRouteEntity>
    )

    private sealed interface Leg {
        val start: LocalTime
        val end: LocalTime

        /** [route] に沿って動く。[roads] は経由した道路の名前（車だけ） */
        class Move(
            override val start: LocalTime,
            override val end: LocalTime,
            val route: String,
            val roads: List<Name> = emptyList()
        ) : Leg {
            val byCar: Boolean get() = roads.isNotEmpty()
        }

        class Stay(override val start: LocalTime, override val end: LocalTime, val spot: Spot) : Leg
    }

    /** 日本語と英語の名前 */
    class Name(private val japanese: String, private val english: String) {
        fun text(inEnglish: Boolean): String = if (inEnglish) english else japanese
    }

    enum class Spot(val label: Name, val latitude: Double, val longitude: Double, val radius: Double, val area: Name) {
        LUNCH(Name("名駅でランチ", "Lunch in Meieki"), 35.17228, 136.88492, 40.0, NAKAMURA),
        STATION(Name("名古屋駅", "Nagoya Station"), 35.17080, 136.88304, 50.0, NAKAMURA),
        STATION_FRONT(Name("名古屋駅前", "Nagoya Station Front"), 35.17203, 136.88358, 40.0, NAKAMURA),
        OKAZAKI_CASTLE(Name("岡崎城", "Okazaki Castle"), 34.95630, 137.15880, 100.0, Name("岡崎市康生町", "Koseicho, Okazaki")),
        TOYOHASHI_STATION(Name("豊橋駅", "Toyohashi Station"), 34.76290, 137.38160, 80.0, Name("豊橋市花田町", "Hanadacho, Toyohashi"));

        val placeId: Long get() = ordinal + 1L
    }

    private val TOMEI = Name("東名高速道路", "Tomei Expressway")
    private val MEISHIN = Name("名神高速道路", "Meishin Expressway")
    private val SHIN_MEISHIN = Name("新名神高速道路", "Shin-Meishin Expressway")
    private val ROUTE_22 = Name("国道22号", "National Route 22")

    private fun at(hour: Int, minute: Int) = LocalTime.of(hour, minute)

    private val DAYS: Map<LocalDate, List<Leg>> = mapOf(
        MIKAWA_DAY to listOf(
            Leg.Move(at(9, 30), at(10, 25), DemoRoutes.TO_OKAZAKI, listOf(TOMEI)),
            Leg.Stay(at(10, 25), at(11, 50), Spot.OKAZAKI_CASTLE),
            Leg.Move(at(11, 50), at(12, 40), DemoRoutes.TO_TOYOHASHI, listOf(TOMEI)),
            Leg.Stay(at(12, 40), at(14, 0), Spot.TOYOHASHI_STATION)
        ),
        HIGHWAY_DAY to listOf(
            Leg.Move(at(10, 18), at(11, 28), DemoRoutes.HIGHWAY, listOf(MEISHIN, SHIN_MEISHIN))
        ),
        CITY_DAY to listOf(
            Leg.Move(at(11, 30), at(11, 47), DemoRoutes.CAR_IN, listOf(ROUTE_22)),
            Leg.Move(at(11, 47), at(12, 4), DemoRoutes.WALK_IN),
            Leg.Stay(at(12, 4), at(12, 52), Spot.LUNCH),
            Leg.Move(at(12, 52), at(12, 57), DemoRoutes.WALK_TO_STATION),
            Leg.Stay(at(12, 57), at(13, 56), Spot.STATION),
            Leg.Move(at(13, 56), at(14, 1), DemoRoutes.WALK_TO_FRONT),
            Leg.Stay(at(14, 1), at(14, 13), Spot.STATION_FRONT),
            Leg.Move(at(14, 13), at(14, 26), DemoRoutes.WALK_OUT),
            Leg.Move(at(14, 26), at(14, 46), DemoRoutes.CAR_OUT, listOf(ROUTE_22))
        )
    )

    /** @param inEnglish 場所と道路の名前を英語にするか */
    fun build(inEnglish: Boolean = false): Records {
        val random = Random(26)
        val locations = mutableListOf<LocationEntity>()
        val activities = mutableListOf<ActivityEntity>()
        val stays = mutableListOf<ConfirmationEntity>()
        val routes = mutableListOf<TripRouteEntity>()
        DAYS.forEach { (date, legs) ->
            legs.forEach { leg ->
                val start = millis(date, leg.start)
                val end = millis(date, leg.end)
                when (leg) {
                    is Leg.Move -> {
                        locations += move(leg, start, end, random)
                        activities += samples(start, end, if (leg.byCar) ActivityEntity.TYPE_IN_VEHICLE else ActivityEntity.TYPE_WALKING)
                        if (leg.byCar) routes += TripRouteEntity(
                            startTime = start, endTime = end, kind = "ROAD_VEHICLE", names = leg.roads.joinToString("\n") { it.text(inEnglish) }, checkedAt = end
                        )
                    }
                    is Leg.Stay -> {
                        for (time in start until end step STAY_INTERVAL_MS) {
                            locations += fix(time, leg.spot.latitude, leg.spot.longitude, 0.0, STAY_NOISE_M, random)
                        }
                        activities += samples(start, end, ActivityEntity.TYPE_STILL)
                        // 駅のまわりでは、店の名前は自動では付かない。この場所で合っていると確かめたことにする
                        stays += ConfirmationEntity(
                            target = ConfirmationEntity.VISIT, localDate = date.toEpochDay(),
                            startTime = start, endTime = end, placeId = leg.spot.placeId, createdAt = end
                        )
                    }
                }
            }
        }
        val created = millis(MIKAWA_DAY, LocalTime.MIDNIGHT)
        val places = Spot.entries.map {
            // 住所も施設名も調べ終えたことにして、外へ問い合わせさせない
            PlaceEntity(
                placeId = it.placeId,
                latitude = it.latitude, longitude = it.longitude, radiusMeters = it.radius, name = it.label.text(inEnglish),
                address = if (inEnglish) "${it.area.text(true)}, Aichi, Japan" else "愛知県${it.area.text(false)}",
                addressShort = it.area.text(inEnglish),
                geocodeAttemptedAt = created, poiAttemptedAt = created, imageAttemptedAt = created,
                createdAt = created, updatedAt = created
            )
        }
        return Records(locations, activities, places, stays, routes)
    }

    fun millis(date: LocalDate, time: LocalTime): Long = date.atTime(time).atZone(ZONE).toInstant().toEpochMilli()

    /** 道に沿って、少し速くなったり遅くなったりしながら [start]〜[end] で走り切る */
    private fun move(leg: Leg.Move, start: Long, end: Long, random: Random): List<LocationEntity> {
        val points = DemoRoutes.parse(leg.route)
        val lengths = points.zipWithNext { a, b -> GeoMath.distance(a.first, a.second, b.first, b.second) }
        val total = lengths.sum()
        val duration = (end - start).toDouble()
        val interval = if (leg.byCar) CAR_INTERVAL_MS else WALK_INTERVAL_MS
        val waves = 5
        return (start until end step interval).map { time ->
            val t = (time - start) / duration
            // 進んだ割合。微分した速さは、平均の (1 ± SPEED_SWING) 倍の間を揺れる
            val progress = t + SPEED_SWING * sin(2 * PI * waves * t) / (2 * PI * waves)
            val speed = total / (duration / 1000) * (1 + SPEED_SWING * cos(2 * PI * waves * t))
            var rest = progress * total
            var i = 0
            while (i < lengths.lastIndex && rest > lengths[i]) rest -= lengths[i++]
            val f = if (lengths[i] > 0) (rest / lengths[i]).coerceIn(0.0, 1.0) else 0.0
            val (a, b) = points[i] to points[i + 1]
            fix(
                time, a.first + (b.first - a.first) * f, a.second + (b.second - a.second) * f, speed,
                if (leg.byCar) 0.0 else WALK_NOISE_M, random
            )
        }
    }

    private fun fix(time: Long, latitude: Double, longitude: Double, speed: Double, noise: Double, random: Random) = LocationEntity(
        fixTime = time,
        receivedAt = time,
        savedAt = time,
        latitude = latitude + random.nextGaussian() * noise / METERS_PER_DEGREE,
        longitude = longitude + random.nextGaussian() * noise / (METERS_PER_DEGREE * cos(Math.toRadians(latitude))),
        accuracy = 8f,
        speed = speed.toFloat(),
        provider = LocationEntity.PROVIDER_FUSED
    )

    private fun samples(start: Long, end: Long, type: String) = (start until end step ACTIVITY_INTERVAL_MS).map { time ->
        ActivityEntity(
            eventId = "demo-$start", detectedAt = time, receivedAt = time, savedAt = time, mostType = type, mostConfidence = 95,
            top3Json = """[{"type":"$type","confidence":95}]""", source = ActivityEntity.SOURCE_AR_UPDATES
        )
    }

    private const val CAR_INTERVAL_MS = 3_000L
    private const val WALK_INTERVAL_MS = 8_000L
    private const val STAY_INTERVAL_MS = 60_000L
    private const val ACTIVITY_INTERVAL_MS = 30_000L
    private const val STAY_NOISE_M = 4.0
    private const val WALK_NOISE_M = 1.5
    private const val SPEED_SWING = 0.12
    private const val METERS_PER_DEGREE = 111_195.0
}

/**
 * [DemoTrips.NOW] で止まっている時計（起動からの経過時間は端末のまま）
 *
 * 進めると、撮るのに時間がかかったときに「位置情報が11分間取得されていません」などの表示が出る。
 */
class DemoClock : AppClock {
    private val now = DemoTrips.NOW.atZone(DemoTrips.ZONE).toInstant().toEpochMilli()

    override fun millis(): Long = now
    override fun zone(): ZoneId = DemoTrips.ZONE
    override fun elapsedRealtime(): Long = android.os.SystemClock.elapsedRealtime()
}

private val NAKAMURA = DemoTrips.Name("名古屋市中村区", "Nakamura Ward, Nagoya")
