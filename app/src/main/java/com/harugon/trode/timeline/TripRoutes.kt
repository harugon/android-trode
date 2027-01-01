package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.i18n.isJapaneseText
import com.harugon.trode.i18n.txt
import org.json.JSONException
import org.json.JSONObject
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * 乗り物の種類（「車/電車」の移動を、走った道から見分けた結果）
 *
 * 道路を走ったことは分かっても、自家用車・バス・タクシー・バイクのどれかは分からないので、
 * 道路の乗り物はまとめて [ROAD_VEHICLE]（表示は「車」）とする。手で選ぶときは、バスを分けられる（[ChosenVehicle]）。
 * [PLANE]・[SHIP] は地図とは照らし合わせない（自動では [Flights]・[Voyages] が見分け、手で選ぶこともできる）。
 * 名前は保存値（trip_routes.kind・vehicle_kind_corrections.kind）なので変えない。
 */
enum class VehicleKind(@param:StringRes private val labelRes: Int) {
    ROAD_VEHICLE(R.string.car),
    TRAIN(R.string.train),
    PLANE(R.string.plane),
    SHIP(R.string.boat);

    val label: String get() = txt(labelRes)

    /** 飛行機・船か（地図の道路・線路とは照らし合わせず、統計でも車・電車と分ける） */
    val isCraft: Boolean get() = this == PLANE || this == SHIP

    companion object {
        /** 地図と照らし合わせて見分ける、地上の乗り物（「電車か車か」を聞くときの答え） */
        val GROUND = listOf(ROAD_VEHICLE, TRAIN)
    }
}

/**
 * 手で選んだ乗り物（vehicle_kind_corrections）
 *
 * 車とバスは、地図では見分けられず [kind] はどちらも [VehicleKind.ROAD_VEHICLE] になるが、乗った本人は答えられるので、
 * [detail] で分けて残す（判定・統計・検索は [kind]、表示の名前とアイコンは [detail] を使う）。
 *
 * @property detail 乗り物より細かい種類（バスだけ。ほかは null）
 */
data class ChosenVehicle(val kind: VehicleKind, val detail: ImportedTripTypes.Detail? = null) {
    val label: String get() = detail?.label ?: kind.label

    /** 保存する名前（vehicle_kind_corrections.kind）。バスだけは細かい種類の名前で、ほかは [VehicleKind] の名前 */
    val storedName: String get() = detail?.name ?: kind.name

    companion object {
        val BUS = ChosenVehicle(VehicleKind.ROAD_VEHICLE, ImportedTripTypes.Detail.BUS)

        /** 手で選べる順 */
        val CHOICES = listOf(ChosenVehicle(VehicleKind.ROAD_VEHICLE), BUS, ChosenVehicle(VehicleKind.TRAIN), ChosenVehicle(VehicleKind.PLANE), ChosenVehicle(VehicleKind.SHIP))

        /** 保存した名前から読む（知らない名前は null） */
        fun of(storedName: String): ChosenVehicle? = CHOICES.firstOrNull { it.storedName == storedName }
    }
}

/**
 * 移動の経路を地図と照らし合わせた結果
 *
 * @property kind 見分けた乗り物の種類（線路と道路のどちらに沿っているか決めきれなければ null）
 * @property names 長く通った道路・路線の名前（通った順に最大2つ。名前が分からなければ空）
 */
data class TripRoute(val kind: VehicleKind?, val names: List<String>) {
    /** 経由の表示（例: 国道246号 → 首都高速3号渋谷線 経由。名前がなければ null） */
    val viaLabel: String?
        get() = if (names.isEmpty()) null else txt(R.string.via, names.joinToString(" → "))

    companion object {
        /** [viaLabel] から道路・路線の名前だけを取り出す（「経由」を見出しに出すところで使う） */
        fun viaNames(label: String): String {
            val (before, after) = txt(R.string.via, "\u0000").split('\u0000')
            return label.removePrefix(before).removeSuffix(after)
        }

        val UNKNOWN = TripRoute(null, emptyList())
    }
}

/**
 * 電車か車かを決めた手がかり（決めきれなかったときに、どこで足りなかったかを見せる）
 *
 * 割合は、点の数ではなく点が受け持つ長さで数えたもの（[TripRoutes.match]）。
 *
 * @property samples 照らし合わせた点の数（[TripRoutes.MIN_SAMPLES] 未満なら問い合わせていない）
 * @property railRatio 地上の線路から [TripRoutes.NEAR_M] 以内の割合
 * @property railOnlyRatio 線路の近くで、道路から離れたところの割合
 * @property roadRatio 道路から [TripRoutes.NEAR_M] 以内の割合
 * @property stops 止まった回数（周りの駅を探した場所だけ）
 * @property stationStops そのうち駅で止まった回数
 * @property offStationStops そのうち駅ではないところで止まった回数
 * @property stations 経路の近くで見つかった駅の数
 * @property conflicts 一般道と高速道路が重なっていた区間ごとの、見分けた手がかり（[RoadConflicts]。通った順）
 */
data class RouteEvidence(
    val samples: Int,
    val railRatio: Double = 0.0,
    val railOnlyRatio: Double = 0.0,
    val roadRatio: Double = 0.0,
    val stops: Int = 0,
    val stationStops: Int = 0,
    val offStationStops: Int = 0,
    val stations: Int = 0,
    val conflicts: List<RoadConflict> = emptyList()
) {
    /** 保存する形（trip_routes.evidence） */
    fun encode(): String = String.format(
        Locale.US, "samples=%d;rail=%.3f;railOnly=%.3f;road=%.3f;stops=%d;stationStops=%d;offStationStops=%d;stations=%d",
        samples, railRatio, railOnlyRatio, roadRatio, stops, stationStops, offStationStops, stations
    ) + if (conflicts.isEmpty()) "" else conflicts.joinToString(",", prefix = ";conflicts=") { it.encode() }

    /** 決めきれなかったわけを、ひとことで（確かめてほしいと聞く画面に出す。割合などの数字は、移動の詳細に [undecidedReason] で出す） */
    fun undecidedSummary(): String = when {
        samples < TripRoutes.MIN_SAMPLES -> txt(R.string.too_few_accurate_positions_to_tell_them)
        // 線路の近くを通っていても、道路からも近く、駅での止まり方でも決められなかったとき
        railRatio >= TripRoutes.TRAIN_MIN_RAIL_RATIO -> txt(R.string.the_railway_and_the_road_are_too_close)
        railRatio > TripRoutes.CAR_MAX_RAIL_RATIO -> txt(R.string.some_parts_follow_the_railway_and_some)
        else -> txt(R.string.it_matches_neither_roads_nor_railways_on)
    }

    /**
     * 決めきれなかったわけの、くわしい数字（移動の詳細に出す文）
     *
     * 電車とみなす条件（[TripRoutes.TRAIN_MIN_RAIL_RATIO] など）と並べて、どこが足りなかったかが分かるようにする。
     */
    fun undecidedReason(): String {
        if (samples < TripRoutes.MIN_SAMPLES) return txt(R.string.too_few_accurate_positions_to_compare)
        fun percent(v: Double) = "${Math.round(v * 100)}%"
        return txt(
            R.string.near_a_railway_train_or_more_away_from,
            percent(railRatio),
            percent(TripRoutes.TRAIN_MIN_RAIL_RATIO),
            percent(railOnlyRatio),
            percent(TripRoutes.TRAIN_MIN_RAIL_ONLY_RATIO),
            stationStops,
            stops,
            stations,
        )
    }

    companion object {
        /** 保存した形から読む（読めなければ null） */
        fun decode(text: String?): RouteEvidence? {
            if (text.isNullOrBlank()) return null
            val values = text.split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
            fun int(key: String) = values[key]?.toIntOrNull()
            fun double(key: String) = values[key]?.toDoubleOrNull()
            return RouteEvidence(
                samples = int("samples") ?: return null,
                railRatio = double("rail") ?: 0.0,
                railOnlyRatio = double("railOnly") ?: 0.0,
                roadRatio = double("road") ?: 0.0,
                stops = int("stops") ?: 0,
                stationStops = int("stationStops") ?: 0,
                offStationStops = int("offStationStops") ?: 0,
                stations = int("stations") ?: 0,
                conflicts = values["conflicts"].orEmpty().split(',').mapNotNull(RoadConflict::decode)
            )
        }
    }
}

/**
 * 外へ送る経路の点
 *
 * @property weightM この点が受け持つ経路の長さ（メートル。前後の点までの半分ずつ）。長い移動は点を間引くので、
 *                   1点の長さは一定ではない。乗り物の判定と経由の距離は、点の数ではなくこの長さで数える
 * @property part 位置が途切れずに測れたひと続きの番号。番号の違う点の間は線で結ばない（通っていない道を拾わない）
 * @property time 測った時刻（端末の中の判定だけに使い、送らない）
 * @property openSky 衛星をよく受信できていたか（[RoadConflicts.isOpenSky]。端末の中の判定だけに使い、送らない）
 */
data class RouteSample(
    val latitude: Double,
    val longitude: Double,
    val weightM: Double,
    val part: Int,
    val time: Long = 0,
    val openSky: Boolean = false
) {
    val position: Pair<Double, Double> get() = latitude to longitude
}

/**
 * 線路・道路が属する路線（OSM の route relation のうち、名前に使う項目だけ）
 *
 * @property route 路線の種類（train・subway・road など）
 * @property network 路線の系統（JP:national・JP:prefectural:tokyo・東京メトロなど。なければ空）
 * @property ref 路線の番号（国道の番号など。なければ空）
 * @property name 名前（name:ja を優先。なければ空）
 */
data class RouteRelation(
    val route: String,
    val network: String = "",
    val ref: String = "",
    val name: String = ""
)

/**
 * 道路の上下の重なり（OSM の layer・bridge・tunnel）
 *
 * [layer] は重なりの順番で、高さではない（同じ高架でも区間ごとに 1〜5 と変わる）。違うことだけを使い、大小は比べない。
 */
data class RoadLevel(val layer: Int = 0, val bridge: Boolean = false, val tunnel: Boolean = false)

/**
 * 経路の近くの線路・道路（Overpass の way）
 *
 * @property name 線路・道路そのものの表示名（名前がなければ null。名前のない一般国道は番号から「国道246号」のように作る）
 * @property geometry 線の点（緯度・経度）
 * @property isMotorway 高速道路（motorway・motorway_link）か
 * @property relations この線路・道路を通る路線（鉄道の運行系統、国道・県道など）
 * @property level 上下の重なり（重なって走る一般道と高速道路を見つけるのに使う。[RoadConflicts]）
 */
data class RouteWay(
    val isRail: Boolean,
    val name: String?,
    val geometry: List<Pair<Double, Double>>,
    val isMotorway: Boolean = false,
    val relations: List<RouteRelation> = emptyList(),
    val level: RoadLevel = RoadLevel()
)

/**
 * 経路の近くの地図（線路・道路と、駅の位置）
 *
 * @property ways 地上の線路と、道路（電車か車かの判定・経由の名前に使う）
 * @property stations 経路の近くの駅（緯度・経度）。止まった場所が駅かどうかで、電車か車かを見分ける手がかりにする
 * @property undergroundRails 地下の線路（[TripRoutes.isUnderground]）。電車か車かの判定には使わず、
 *                            線路に乗せるとき（RailPathMatcher）に、短いトンネルで線路をつなぐためだけに使う
 */
data class RouteMap(
    val ways: List<RouteWay>,
    val stations: List<Pair<Double, Double>> = emptyList(),
    val undergroundRails: List<RouteWay> = emptyList()
) {
    /** 線路に乗せるのに使う線路（地上と地下） */
    val allRails: List<RouteWay> get() = ways.filter { it.isRail } + undergroundRails
}

/**
 * 「車/電車」の移動が、線路と道路のどちらに沿っているかを見分け、通った道の名前を求める純粋なロジック
 *
 * 1. 経路から間隔を空けて点を選ぶ（[samplePoints]。前後の滞在の近くは外へ送らない）
 * 2. その点を結んだ線の近くにある線路と道路（と、それを通る路線）、駅を Overpass で1回だけ問い合わせる（[buildQuery]）
 * 3. 各点から一番近い線路・道路までの距離で、電車か車かを決める（[match]）
 *    線路と道路が並んで走っていて決めきれないときは、止まった場所（[findStops]。端末の記録だけで求める）が
 *    駅ばかりか、駅でないところが多いかで決める
 * 4. 決めた種類の名前を、通った距離の長い順に2つまで選び、通った順に並べる
 *    電車は線路の名前より運行系統（山手線など）を、道路は国道の番号・通りの名前・県道の名前の順に使う。
 *    一般道と高速道路が重なって走る区間は、近さではなく実際の走り方で見分ける（[RoadConflicts]）
 *
 * 間違えて「電車」と出すより「車/電車」のままにする方がよいので、決めきれないときは決めない。
 *
 * android.* に依存しないため、JVM ユニットテストで検証できる。通信は TripRouteNamer が担当する。
 */
object TripRoutes {

    /** 点を選ぶ間隔（メートル） */
    const val SAMPLE_SPACING_M = 150.0

    /**
     * 始点・終点からこの距離の内側の点は送らない
     *
     * 移動の両端は滞在先（自宅など）のすぐそば。経路の名前には要らないので、外へ送らない。
     */
    const val END_TRIM_M = 400.0

    /**
     * 隣り合う点がこれより離れていたら、位置が途切れたとみなして線で結ばない
     *
     * トンネルや位置の取れなかった区間を直線で結ぶと、実際には通っていない道を拾ってしまう。
     * 始点・終点の近くを外した穴（[END_TRIM_M] の2倍）をまたぐ線も引かない。
     */
    const val MAX_BRIDGE_M = 500.0

    /** 送る点の最大数（長い移動は間隔を広げて収める） */
    const val MAX_SAMPLES = 100

    /** 判定に要る最小の点の数（短すぎる移動は決めない） */
    const val MIN_SAMPLES = 6

    /** この精度より粗い点は使わない（基地局・Wi-Fi の測位はどの道か分からない） */
    const val MAX_ACCURACY_M = 50f

    /** 線路・道路を探す範囲（経路からのメートル） */
    const val SEARCH_RADIUS_M = 35

    /** 線から点までがこの距離以内なら、その線の上を通ったとみなす */
    const val NEAR_M = 30.0

    /** 経路のうちこの割合以上が線路の近くで… */
    const val TRAIN_MIN_RAIL_RATIO = 0.8

    /**
     * …かつ、線路の近くで道路から離れたところがこの割合以上なら電車
     *
     * 線路沿いの道・高架下の道を車で走ると、線路の近くの割合だけでは電車と区別できない。
     * 道路からも近いところばかりのときは決めない。
     */
    const val TRAIN_MIN_RAIL_ONLY_RATIO = 0.5

    /** 車とみなすには、線路の近くがこの割合以下で… */
    const val CAR_MAX_RAIL_RATIO = 0.4

    /**
     * …かつ道路の近くの点がこの割合以上
     *
     * 名前のない細い道は問い合わせないので（[buildQuery]）、細い道を走った点は道路の近くに数えられない。
     * 長い移動の大半は幹線の道を走るので、少し緩めにする。
     */
    const val CAR_MIN_ROAD_RATIO = 0.6

    /** 経由に出す道の数 */
    const val MAX_NAMES = 2

    /** 経由に出すのは、この距離以上通った道だけ */
    const val MIN_NAME_DISTANCE_M = 500.0

    /** …かつ、名前の分かった区間のうちこの割合以上 */
    const val MIN_NAME_SHARE = 0.15

    /** 緯度1度の長さ（メートル） */
    private const val M_PER_DEG_LAT = 111_320.0

    private val RAIL_TYPES = listOf("rail", "subway", "light_rail", "monorail", "narrow_gauge", "tram")

    /** 自動車が通る幹線の道（名前がなくても取る） */
    private val MAJOR_ROAD_TYPES = listOf(
        "motorway", "trunk", "primary", "secondary", "tertiary",
        "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link"
    )

    /**
     * 自動車が通る細い道（名前のあるものだけ取る）
     *
     * 都市部では数が多く、すべて取ると応答が大きくなって公開サーバーの枠を長くふさぐ。
     * 名前のない細い道は経由にも出せないので、名前のある道（アメリカの通り名など）に絞る。
     * 歩道・自転車道・敷地内の通路は取らない。
     */
    private val MINOR_ROAD_TYPES = listOf("unclassified", "residential", "living_street")

    private val ROAD_TYPES = MAJOR_ROAD_TYPES + MINOR_ROAD_TYPES

    /**
     * 問い合わせの処理時間（秒）と使うメモリ（バイト）の上限
     *
     * Overpass は申告した上限に応じて枠を割り当てるので、既定（180秒・512MB）より小さく申告して、
     * 混んでいるときも受け付けてもらいやすくする。
     * 32MB では都市部の短い移動でも「メモリが足りない」と断られた（around の線の検索は、範囲を絞っても
     * 内部でそれなりにメモリを使う）。範囲（[QUERY_BBOX_MARGIN_DEG]）で絞ったうえで 64MB にする。
     */
    private const val QUERY_TIMEOUT_S = 25
    private const val QUERY_MAX_SIZE_BYTES = 64 * 1024 * 1024

    /**
     * 問い合わせ全体を絞る矩形の、送る点の範囲からの余白（メートル）
     *
     * 矩形で絞ると、サーバーが調べるデータが減って軽くなる。駅を探す範囲（[STATION_SEARCH_RADIUS_M]）より広くする。
     */
    private const val QUERY_BBOX_MARGIN_M = 600.0

    /** 名前に使う路線の種類（鉄道の運行系統と、道路の路線） */
    private val RELATION_ROUTE_TYPES = listOf("train", "subway", "light_rail", "monorail", "tram", "road")

    /**
     * 駅を探す範囲（送る点を結んだ線からのメートル）
     *
     * 止まった場所の近くに駅が「ない」ことも判定に使うので、「駅ではない」とみなす距離（[OFF_STATION_STOP_M]）に、
     * 止まった場所と線とのずれ（[STOP_MAX_OFFSET_M]）を足した範囲を探す。範囲が足りないと、探さなかっただけの駅を
     * 「駅がない」と取り違え、電車を車と判定してしまう。
     */
    const val STATION_SEARCH_RADIUS_M = 500

    /**
     * 運行系統の名前を使うには、2番目に多く通った系統がこの割合より少ない必要がある
     *
     * 同じ線路を複数の系統が走る（山手貨物線の湘南新宿ライン・埼京線など）と、どれに乗ったかは位置からは分からない。
     * そのときは系統の名前ではなく、線路の名前を使う。
     */
    const val SERVICE_MIN_LEAD = 0.8

    /** 近くにその名前の線路がない点を、どれだけ離れているとみなすか（メートル） */
    private const val MISSING_LABEL_M = 60.0

    /** 止まったとみなす、この半径の中にとどまった時間（[STOP_MIN_MS]〜[STOP_MAX_MS]） */
    const val STOP_RADIUS_M = 40.0
    const val STOP_MIN_MS = 20_000L

    /** これより長く止まっていたら、駅での停車や信号ではない（渋滞・運転見合わせなど）ので数えない */
    const val STOP_MAX_MS = 5 * 60_000L

    /** 止まった場所がこの距離以内なら、駅で止まったとみなす */
    const val STATION_STOP_M = 250.0

    /** 止まった場所がこの距離より遠ければ、駅ではないところで止まったとみなす（間はどちらにも数えない） */
    const val OFF_STATION_STOP_M = 400.0

    /**
     * 止まった場所が送る点を結んだ線からこれより離れていたら、判定に使わない
     *
     * その周りは駅を探していない（[STATION_SEARCH_RADIUS_M]）ので、駅があるかどうか分からない。
     */
    const val STOP_MAX_OFFSET_M = STATION_SEARCH_RADIUS_M - OFF_STATION_STOP_M

    /**
     * 止まっていた時間を数えるときに、隣り合う点の間がこれより空いていたらつなげない
     *
     * 位置が途切れた（トンネル・地下など）前後の点がたまたま近いと、止まっていなくても長く止まったように見える。
     * 止まっている間は位置を取る間隔が延びる（静止は1分。TrackingConfig.INTERVAL_STILL）ので、それより少し長くする。
     */
    const val STOP_MAX_GAP_MS = 70_000L

    /** 止まり方から電車とみなすには、止まった回数がこれ以上で、そのうちこの割合以上が駅 */
    const val TRAIN_MIN_STOPS = 2
    const val TRAIN_MIN_STATION_STOP_RATIO = 0.8

    /** 止まり方から車とみなすには、止まった回数がこれ以上で、そのうちこの割合以上が駅ではないところ */
    const val CAR_MIN_STOPS = 3
    const val CAR_MIN_OFF_STATION_STOP_RATIO = 0.5

    /**
     * 日本で、番号から「国道○号」と名前を作る道路の種類
     *
     * 日本の OSM では trunk が一般国道。primary は主要地方道（県道）にも使うので、番号だけでは国道と言えない。
     */
    private val NATIONAL_ROUTE_TYPES = setOf("trunk", "trunk_link")

    /**
     * 経路から、外へ送る点を選ぶ
     *
     * - 始点・終点（精度で絞る前の、経路の本当の両端）から [END_TRIM_M] 以内の点は外す
     * - 精度の粗い点を除く
     * - 隣り合う点が [MAX_BRIDGE_M] より離れたところで、ひと続き（[RouteSample.part]）を分ける
     * - [SAMPLE_SPACING_M] 以上の間隔で選び、長い移動は [MAX_SAMPLES] に収まるよう間引く
     * - 間引いた後の点の間隔から、各点が受け持つ長さ（[RouteSample.weightM]）を決める
     *
     * @param maxSamples 点の数の上限（間引かない点は、端末の中の判定だけに使い、送らない。[RoadConflicts]）
     */
    fun samplePoints(points: List<LocationEntity>, maxSamples: Int = MAX_SAMPLES): List<RouteSample> {
        if (points.size < 2) return emptyList()
        val first = points.first()
        val last = points.last()
        val usable = points.filter {
            (it.accuracy ?: 0f) <= MAX_ACCURACY_M &&
                    GeoMath.distance(it.latitude, it.longitude, first.latitude, first.longitude) > END_TRIM_M &&
                    GeoMath.distance(it.latitude, it.longitude, last.latitude, last.longitude) > END_TRIM_M
        }

        // ひと続きごとに間隔を空けて選ぶ（点 → ひと続きの番号）
        val spaced = mutableListOf<Pair<LocationEntity, Int>>()
        var part = 0
        var previous: LocationEntity? = null
        for (p in usable) {
            val prev = previous
            if (prev != null && GeoMath.distance(prev.latitude, prev.longitude, p.latitude, p.longitude) > MAX_BRIDGE_M) part++
            previous = p
            val kept = spaced.lastOrNull()
            if (kept == null || kept.second != part ||
                GeoMath.distance(kept.first.latitude, kept.first.longitude, p.latitude, p.longitude) >= SAMPLE_SPACING_M
            ) {
                spaced += p to part
            }
        }
        val thinned = if (spaced.size <= maxSamples) spaced else {
            val step = spaced.size.toDouble() / maxSamples
            (0 until maxSamples).map { spaced[(it * step).toInt()] }
        }

        // 各点が受け持つ長さ: 同じひと続きの前後の点までの距離の半分ずつ（端は間隔の半分）
        return thinned.mapIndexed { index, (point, partNo) ->
            fun halfTo(other: Pair<LocationEntity, Int>?): Double =
                if (other == null || other.second != partNo) SAMPLE_SPACING_M / 2
                else GeoMath.distance(point.latitude, point.longitude, other.first.latitude, other.first.longitude) / 2
            RouteSample(
                latitude = point.latitude,
                longitude = point.longitude,
                weightM = halfTo(thinned.getOrNull(index - 1)) + halfTo(thinned.getOrNull(index + 1)),
                part = partNo,
                time = point.fixTime,
                openSky = RoadConflicts.isOpenSky(point)
            )
        }
    }

    /**
     * 選んだ点を結んだ線の近くの、線路と自動車の通る道路（と、それを通る路線）、駅を探すクエリ
     *
     * ひと続き（[RouteSample.part]）ごとに線を分け、途切れたところは結ばない。
     * 細い道は名前のあるものだけにし（[MINOR_ROAD_TYPES]）、全体を点の範囲の矩形で絞り、処理の上限を小さく申告して軽くする。
     *
     * 路線（relation）は、そのまま出すと国道や長い路線のすべての区間が付いてきて応答が何倍にもなる。
     * 路線はタグだけを出し、続けて、近くの線路・道路のうちその路線が通るものの ID だけを出す（[parse] はその ID に路線を付ける）。
     * 線路・道路を1本ずつ回って路線を探すと市街地では数千回の検索になり、制限時間内に終わらないので、路線の側から回る。
     */
    fun buildQuery(samples: List<RouteSample>): String {
        val parts = samples.groupBy { it.part }.values.map { part ->
            part.joinToString(",") { String.format(Locale.US, "%.5f,%.5f", it.latitude, it.longitude) }
        }
        val minLat = samples.minOf { it.latitude }
        val maxLat = samples.maxOf { it.latitude }
        val marginLat = QUERY_BBOX_MARGIN_M / M_PER_DEG_LAT
        // 経度1度の長さは高緯度ほど短いので、範囲の中で一番緯度の高いところに合わせる
        val maxAbsLat = maxOf(kotlin.math.abs(minLat), kotlin.math.abs(maxLat)).coerceAtMost(85.0)
        val marginLon = QUERY_BBOX_MARGIN_M / (M_PER_DEG_LAT * cos(Math.toRadians(maxAbsLat)))
        val span = GeoMath.longitudeSpan(samples.map { it.longitude })
        val ranges = GeoMath.longitudeRanges(span.start - marginLon, span.endInclusive + marginLon)
        // Overpass の bbox は西端 > 東端で日付変更線をまたぐ範囲を表す。
        val bbox = String.format(
            Locale.US, "%.5f,%.5f,%.5f,%.5f",
            (minLat - marginLat).coerceAtLeast(-90.0), ranges.first().start,
            (maxLat + marginLat).coerceAtMost(90.0), ranges.last().endInclusive
        )
        return buildString {
            append("[out:json][timeout:").append(QUERY_TIMEOUT_S).append("][maxsize:").append(QUERY_MAX_SIZE_BYTES)
                .append("][bbox:").append(bbox).append("];\n(\n")
            for (coords in parts) {
                val around = "around:$SEARCH_RADIUS_M,$coords"
                append("  way(").append(around).append(")[\"railway\"~\"^(")
                    .append(RAIL_TYPES.joinToString("|")).append(")$\"];\n")
                append("  way(").append(around).append(")[\"highway\"~\"^(")
                    .append(MAJOR_ROAD_TYPES.joinToString("|")).append(")$\"];\n")
                append("  way(").append(around).append(")[\"highway\"~\"^(")
                    .append(MINOR_ROAD_TYPES.joinToString("|")).append(")$\"][\"name\"];\n")
            }
            append(")->.w;\n")
            // 線路・道路を一度に出す。路線は、線路・道路を1本ずつ回って探すと（foreach）市街地では数千回の検索になり、
            // 制限時間内に終わらないことがあった。路線をまとめて1回で探し、路線ごとに、近くの線路・道路のうちどれを通るかを ID で出す
            append(".w out tags geom qt;\n")
            append("rel(bw.w)[\"route\"~\"^(").append(RELATION_ROUTE_TYPES.joinToString("|")).append(")$\"]->.r;\n")
            append("foreach.r->.x(\n")
            append("  .x out tags;\n")
            append("  way.w(r.x);\n")
            append("  out ids qt;\n")
            append(");\n(\n")
            for (coords in parts) {
                append("  node(around:").append(STATION_SEARCH_RADIUS_M).append(",").append(coords)
                    .append(")[\"railway\"~\"^(station|halt)$\"];\n")
            }
            append(");\nout skel;")
        }
    }

    /**
     * Overpass の応答を、線路・道路（と、それを通る路線）と駅にする
     *
     * 応答は、線路・道路（形つき）、路線ごとに「路線（タグだけ）と、それが通る線路・道路の ID」、駅の順に並ぶ（[buildQuery]）。
     * 路線は、そのあとに並んだ ID の線路・道路に付ける。
     * Overpass は時間切れなどでも 200 で応答し、`remark` にエラーを書いて結果を空や途中までにする。
     * そのまま照合すると「決めきれない」と残して調べ直さなくなるので、失敗として [JSONException] を投げる。
     */
    fun parse(json: String): RouteMap {
        val root = JSONObject(json)
        val remark = root.optString("remark")
        if (remark.contains("error", ignoreCase = true)) throw JSONException(txt(R.string.overpass_returned_an_error, remark))
        val elements = root.optJSONArray("elements") ?: return RouteMap(emptyList())
        // ID ごとの線路・道路と、地下の線路か（使わない way は入れないので、その路線はどこにも付かない）
        val byId = LinkedHashMap<Long, Pair<RouteWay, Boolean>>()
        val stations = mutableListOf<Pair<Double, Double>>()
        var relation: RouteRelation? = null
        for (i in 0 until elements.length()) {
            val element = elements.optJSONObject(i) ?: continue
            when (element.optString("type")) {
                "way" -> {
                    val id = element.optLong("id")
                    if (element.has("geometry")) {
                        relation = null
                        wayOf(element)?.let { byId[id] = it }
                    } else {
                        val current = relation ?: continue
                        val (way, isUnderground) = byId[id] ?: continue
                        if (current !in way.relations) byId[id] = way.copy(relations = way.relations + current) to isUnderground
                    }
                }
                "relation" -> relation = element.optJSONObject("tags")?.let(::relationOf)
                "node" -> {
                    relation = null
                    val lat = element.optDouble("lat")
                    val lon = element.optDouble("lon")
                    if (!lat.isNaN() && !lon.isNaN()) stations += lat to lon
                }
            }
        }
        val ways = byId.values.filter { !it.second }.map { it.first }
        val underground = byId.values.filter { it.second }.map { it.first }
        return RouteMap(ways, stations, underground)
    }

    /** @return 線路・道路と、地下の線路か（使わない way は null） */
    private fun wayOf(element: JSONObject): Pair<RouteWay, Boolean>? {
        val tags = element.optJSONObject("tags") ?: return null
        val geometryJson = element.optJSONArray("geometry") ?: return null
        val geometry = (0 until geometryJson.length()).mapNotNull { j ->
            val point = geometryJson.optJSONObject(j) ?: return@mapNotNull null
            val lat = point.optDouble("lat")
            val lon = point.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) null else lat to lon
        }
        if (geometry.isEmpty()) return null
        val railway = tags.optString("railway")
        val highway = tags.optString("highway")
        val isRail = railway in RAIL_TYPES
        if (!isRail && highway !in ROAD_TYPES) return null
        return RouteWay(
            isRail = isRail,
            name = nameOf(tags, highway, geometry.first()),
            geometry = geometry,
            isMotorway = !isRail && highway.startsWith("motorway"),
            level = levelOf(tags)
        ) to (isRail && isUnderground(tags))
    }

    private fun levelOf(tags: JSONObject): RoadLevel {
        fun has(key: String) = tags.optString(key).let { it.isNotEmpty() && it != "no" }
        return RoadLevel(tags.optString("layer").trim().toIntOrNull() ?: 0, bridge = has("bridge"), tunnel = has("tunnel"))
    }

    /**
     * 地下を通る線路か（トンネル・地下の区間）
     *
     * 地下では位置が測れないので、精度のよい点が近くにあっても、その線路を走ったことにはならない。
     * 地下鉄の上の道路を車で走ると、線路の近くばかりになって車と見分けられなくなるので、照合に使わない
     * （[RouteMap.undergroundRails] に分けておき、線路に乗せるときに線路をつなぐためだけに使う）。
     */
    private fun isUnderground(tags: JSONObject): Boolean {
        val level = levelOf(tags)
        return level.tunnel || level.layer < 0 || tags.optString("location") == "underground"
    }

    private fun relationOf(tags: JSONObject): RouteRelation? {
        val route = tags.optString("route").trim()
        if (route !in RELATION_ROUTE_TYPES) return null
        return RouteRelation(
            route = route,
            network = tags.optString("network").trim(),
            ref = tags.optString("ref").trim(),
            name = tags.optString("name:ja").trim().ifEmpty { tags.optString("name").trim() }
        )
    }

    /**
     * 線路・道路の表示名
     *
     * 日本語名（name:ja）、名前（name）の順に使う。英語の画面では、道路は英語名（name:en）を先に使う
     * （線路の名前は、日本の路線の集計で突き合わせるので変えない）。名前のない日本の一般国道（trunk）は番号から「国道246号」とする。
     * 県道・高速道路は番号だけでは名前にしない（県道の番号は都道府県ごとで、高速道路は名前が付いていることが多い）。
     * 日本以外では、英字を含む番号（例: US 101・I 280）を名前の代わりに使う。
     */
    private fun nameOf(tags: JSONObject, highway: String, at: Pair<Double, Double>): String? {
        if (highway in ROAD_TYPES && !isJapaneseText()) tags.optString("name:en").trim().ifEmpty { null }?.let { return it }
        val name = tags.optString("name:ja").trim().ifEmpty { tags.optString("name").trim() }
        if (name.isNotEmpty()) return name
        val ref = tags.optString("ref").trim().substringBefore(';').trim()
        if (ref.isEmpty()) return null
        return if (isInJapan(at.first, at.second)) {
            if (highway in NATIONAL_ROUTE_TYPES && ref.all { it.isDigit() }) txt(R.string.national_route, ref) else null
        } else {
            ref.takeIf { r -> r.any { it.isLetter() } }
        }
    }

    /**
     * 日本のおおよその範囲（国道の名前の付け方を変える）
     *
     * 矩形なので近くの国の一部も含むが、使うのは「名前がなく番号だけの幹線道路」の名前の付け方だけ。
     */
    private fun isInJapan(lat: Double, lon: Double): Boolean = lat in 20.0..46.0 && lon in 122.0..154.0

    /** [match] の、駅と止まった場所のない版（地図の線だけで決める） */
    fun match(samples: List<RouteSample>, ways: List<RouteWay>): TripRoute = match(samples, RouteMap(ways))

    /**
     * 選んだ点と、その近くの地図から、乗り物の種類と経由する道を求める
     *
     * 割合は点の数ではなく、各点が受け持つ長さ（[RouteSample.weightM]）で数える。
     * 線路と道路が並んで走っていて地図の線だけでは決めきれないときは、止まった場所 [stops]（[findStops]）と
     * 駅の位置から決める（[stopEvidence]）。
     */
    fun match(samples: List<RouteSample>, map: RouteMap, stops: List<Pair<Double, Double>> = emptyList()): TripRoute =
        evaluate(samples, map, stops).first

    /**
     * [match] と、決めた手がかり（[RouteEvidence]。決めきれなかったわけを見せるために残す）
     *
     * @param points 移動のすべての点（重なった一般道と高速道路を見分けるのに使う。[RoadConflicts]）
     * @param pressure 移動とその前後の気圧（同上。記録がなければ null）
     */
    fun evaluate(
        samples: List<RouteSample>,
        map: RouteMap,
        stops: List<Pair<Double, Double>> = emptyList(),
        points: List<LocationEntity> = emptyList(),
        pressure: PressureEvidence? = null
    ): Pair<TripRoute, RouteEvidence> {
        if (samples.size < MIN_SAMPLES) return TripRoute.UNKNOWN to RouteEvidence(samples.size)
        val total = samples.sumOf { it.weightM }
        if (total <= 0.0) return TripRoute.UNKNOWN to RouteEvidence(samples.size)
        val rails = map.ways.filter { it.isRail }
        val roads = map.ways.filter { !it.isRail }
        val nearRail = samples.map { s -> nearest(s.position, rails)?.takeIf { it.second <= NEAR_M } }
        val nearRoad = samples.map { s -> nearest(s.position, roads)?.takeIf { it.second <= NEAR_M } }
        fun ratio(predicate: (Int) -> Boolean): Double = samples.indices.filter(predicate).sumOf { samples[it].weightM } / total
        val railRatio = ratio { nearRail[it] != null }
        val roadRatio = ratio { nearRoad[it] != null }
        val railOnlyRatio = ratio { nearRail[it] != null && nearRoad[it] == null }
        val coveredStops = stops.filter { isCovered(it, samples) }
        val stopDistances = stationDistances(coveredStops, map.stations)
        val evidence = RouteEvidence(
            samples = samples.size,
            railRatio = railRatio,
            railOnlyRatio = railOnlyRatio,
            roadRatio = roadRatio,
            stops = coveredStops.size,
            stationStops = stopDistances.count { it <= STATION_STOP_M },
            offStationStops = stopDistances.count { it > OFF_STATION_STOP_M },
            stations = map.stations.size
        )

        val kind = when {
            railRatio >= TRAIN_MIN_RAIL_RATIO && railOnlyRatio >= TRAIN_MIN_RAIL_ONLY_RATIO -> VehicleKind.TRAIN
            railRatio <= CAR_MAX_RAIL_RATIO && roadRatio >= CAR_MIN_ROAD_RATIO -> VehicleKind.ROAD_VEHICLE
            // 線路沿いの道を走ったのか、道路沿いの線路を走ったのか、地図の線だけでは分からない。止まり方で決める
            railRatio >= TRAIN_MIN_RAIL_RATIO -> when (stopEvidence(coveredStops, map.stations)) {
                VehicleKind.TRAIN -> VehicleKind.TRAIN
                VehicleKind.ROAD_VEHICLE -> VehicleKind.ROAD_VEHICLE.takeIf { roadRatio >= CAR_MIN_ROAD_RATIO }
                VehicleKind.PLANE, VehicleKind.SHIP, null -> null
            } ?: return TripRoute.UNKNOWN to evidence
            else -> return TripRoute.UNKNOWN to evidence
        }
        fun named(labels: List<String?>) = samples.indices.map { labels[it] to samples[it].weightM }
        if (kind == VehicleKind.TRAIN) return TripRoute(kind, routeNames(named(railLabels(samples, rails)))) to evidence
        val labels = RoadConflicts.label(samples, roads, points, pressure)
        return TripRoute(kind, routeNames(named(labels.names), labels.undecidedM)) to evidence.copy(conflicts = labels.conflicts)
    }

    /**
     * 電車の、点ごとの路線の名前
     *
     * 線路の名前（「山手貨物線」「中央緩行線」など、線路の戸籍上の名前のことがある）より、
     * そこを走る運行系統（「JR埼京線」など）の名前を使う。
     *
     * 点ごとに一番近い線路の名前を並べると、別の路線が並んで走るところで、乗っていない路線の名前が混ざる。
     * そこで、移動全体で一番無理のない名前の並びを選ぶ（[labelRuns]）。どの系統に乗ったか決めきれないところは線路の名前を使い、
     * 線路の名前も並んで走る別の路線と決めきれなければ、名前を出さない（違う路線の名前を出すより、出さない方がよい）。
     */
    private fun railLabels(samples: List<RouteSample>, rails: List<RouteWay>): List<String?> {
        class Near(val way: RouteWay, val meters: Double, val services: Set<String>)
        val near = samples.map { s ->
            rails.mapNotNull { way ->
                distanceToLine(s.position, way.geometry).takeIf { it <= NEAR_M }?.let { d -> Near(way, d, way.relations.mapNotNullTo(HashSet(), ::serviceName)) }
            }
        }
        /** 点ごとの、名前とその線路までの距離 */
        fun distances(names: (Near) -> Collection<String>) = near.map { ways ->
            HashMap<String, Double>().also { found -> for (w in ways) for (n in names(w)) found[n] = minOf(found[n] ?: Double.MAX_VALUE, w.meters) }
        }
        val lengths = HashMap<String, Double>()
        val services = distances { w -> w.services.ifEmpty { setOfNotNull(w.way.name) } }
        services.forEachIndexed { i, found -> found.keys.forEach { lengths[it] = (lengths[it] ?: 0.0) + samples[i].weightM } }

        val labels = arrayOfNulls<String>(samples.size)
        for (run in labelRuns(samples, services, lengths)) {
            if (run.others.isEmpty()) { run.range.forEach { labels[it] = run.name }; continue }
            // 同じくらいもっともらしい系統が並ぶ。それらが走る線路の名前が1つに決まれば、それを使う
            val tied = run.others + run.name
            val part = run.range.toList()
            val names = distances { w -> if (w.services.any { it in tied } || w.way.name in tied) setOfNotNull(w.way.name) else emptySet() }
            for (named in labelRuns(part.map { samples[it] }, part.map { names[it] }, emptyMap())) {
                if (named.others.isEmpty()) named.range.forEach { labels[part[it]] = named.name }
            }
        }
        return labels.toList()
    }

    /**
     * 同じ路線の名前が続くところ
     *
     * @property others 同じくらいもっともらしい、並んで走る別の名前（空なら [name] に決まる）
     */
    private class LabelRun(val range: IntRange, val name: String, val others: Set<String>)

    /**
     * 点ごとの名前の候補 [candidates]（名前 → 線路までの距離）から、移動全体で一番無理のない名前の並びを選ぶ（ビタビ法）
     *
     * 線路から離れるほど・路線が替わるほど無理があるとする。重みは鉄道の乗りつぶし（[RailMatcher]）と同じ。
     *
     * @param lengths 名前ごとの、候補にある長さ（同じ線路を走る系統のうち、短い区間だけのものを、決めきれない相手に数えない）
     */
    private fun labelRuns(samples: List<RouteSample>, candidates: List<Map<String, Double>>, lengths: Map<String, Double>): List<LabelRun> {
        val names = candidates.flatMapTo(LinkedHashSet()) { it.keys }.toList()
        if (names.isEmpty()) return emptyList()
        val total = samples.sumOf { it.weightM }
        val scale = (total / RailMatcher.CORRELATION_METERS).coerceIn(1.0, RailMatcher.MAX_INDEPENDENT) / total.coerceAtLeast(1.0)
        fun cost(i: Int, name: String): Double =
            (candidates[i][name] ?: if (candidates[i].isEmpty()) 0.0 else MISSING_LABEL_M).let { d -> 0.5 * d * d / (RailMatcher.LINE_SIGMA * RailMatcher.LINE_SIGMA) * samples[i].weightM * scale }

        val costs = Array(samples.size) { DoubleArray(names.size) }
        val back = Array(samples.size) { IntArray(names.size) { it } }
        for (i in samples.indices) {
            val cheapest = if (i == 0) 0 else names.indices.minBy { costs[i - 1][it] }
            for (n in names.indices) {
                val stay = if (i == 0) 0.0 else costs[i - 1][n]
                val change = if (i == 0) Double.MAX_VALUE else costs[i - 1][cheapest] + RailMatcher.LINE_CHANGE
                back[i][n] = if (stay <= change) n else cheapest
                costs[i][n] = minOf(stay, change) + cost(i, names[n])
            }
        }
        // 同じ無理なら、長く通っている名前にする
        val ends = names.indices.sortedByDescending { lengths[names[it]] ?: 0.0 }.minBy { costs.last()[it] }
        val chosen = IntArray(samples.size)
        var at = ends
        for (i in samples.indices.reversed()) { chosen[i] = at; at = back[i][at] }

        val runs = mutableListOf<LabelRun>()
        var start = 0
        while (start < samples.size) {
            var end = start
            while (end + 1 < samples.size && chosen[end + 1] == chosen[start]) end++
            val name = names[chosen[start]]
            fun sum(n: String) = (start..end).sumOf { cost(it, n) }
            val own = sum(name)
            val others = names.filterTo(HashSet()) { other ->
                other != name && sum(other) - own < RailMatcher.SURE_MARGIN &&
                    (lengths[other] ?: 0.0) >= (lengths[name] ?: 0.0) * SERVICE_MIN_LEAD
            }
            runs += LabelRun(start..end, name, others)
            start = end + 1
        }
        return runs
    }

    /** 運行系統の名前に使わない系統の種類（特急・快速などの列車の種別は、乗った路線の名前ではない） */
    private val TRAIN_SERVICE_TYPES = setOf("普通", "各駅停車", "快速", "急行", "準急", "特急", "快速急行", "通勤急行", "区間急行")

    /**
     * 鉄道の路線（relation）の、表示に使う系統の名前（使えなければ null）
     *
     * 「JR山手線 (内回り)」「東京メトロ半蔵門線 : 渋谷→押上」のような向き・区間の書き添えを除く。
     * 書き添えを除いても向きしか残らない名前（「新宿 => 海老名」）や、直通運転の名前は使わない。
     */
    internal fun serviceName(relation: RouteRelation): String? {
        if (relation.route == "road") return null
        val name = relation.name
            .replace(Regex("[(（][^)）]*[)）]?"), "")
            .let { n -> listOf(" : ", "：", ":").fold(n) { acc, sep -> acc.substringBefore(sep) } }
            .trim()
        if (name.isEmpty() || name in TRAIN_SERVICE_TYPES) return null
        if (listOf("→", "=>", "->", "＝＞", "⇒", "直通").any { it in name }) return null
        return name
    }

    /** 県道の名前（「東京都道413号赤坂杉並線」など）。network の付いていない県道の路線を見分ける */
    private val PREFECTURAL_ROAD_NAME = Regex("^.{1,4}[都道府県]道\\d+号")

    /**
     * 道路の表示名
     *
     * 1. 高速道路は、その道路の名前（「首都高速4号新宿線」など）
     * 2. 一般国道は、通りの名前より番号（「国道246号」）。区間ごとに通りの名前が変わっても、まとめて数えられる
     * 3. 通りの名前（「明治通り」など）
     * 4. 名前のない県道は、県道の名前（都市計画道路・市区町村道の名前は使わない）
     */
    internal fun roadLabel(way: RouteWay): String? {
        if (way.isMotorway) {
            way.name?.let { return it }
            way.relations.firstOrNull { it.route == "road" && it.name.isNotEmpty() && !isNational(it) }?.let { return it.name }
        }
        way.relations.firstOrNull(::isNational)?.let { return txt(R.string.national_route, it.ref.substringBefore(';').trim()) }
        way.name?.let { return it }
        return way.relations.firstOrNull { r ->
            r.route == "road" && r.name.isNotEmpty() && !r.name.contains("都市計画道路") &&
                    (r.network.startsWith("JP:prefectural") || PREFECTURAL_ROAD_NAME.containsMatchIn(r.name))
        }?.name
    }

    private fun isNational(relation: RouteRelation): Boolean =
        relation.route == "road" && relation.network == "JP:national" &&
                relation.ref.substringBefore(';').trim().let { ref -> ref.isNotEmpty() && ref.all { it.isDigit() } }

    /** 止まった場所 [stop] の周りの駅を探したか（送る点を結んだ線から [STOP_MAX_OFFSET_M] 以内か） */
    private fun isCovered(stop: Pair<Double, Double>, samples: List<RouteSample>): Boolean =
        samples.groupBy { it.part }.values.any { part -> distanceToLine(stop, part.map { it.position }) <= STOP_MAX_OFFSET_M }

    /**
     * 止まった場所と駅の位置から、電車らしいか車らしいか（どちらとも言えなければ null）
     *
     * [stops] は、周りの駅を探した場所だけにしておく（探していない場所は、駅がないのか分からない）。
     *
     * 電車は駅で止まり、車は信号や交差点など駅ではないところでも止まる。
     * 駅の近くの信号で止まる車もあるので、駅ばかりで止まったとき・駅ではないところで何度も止まったときだけ決める。
     */
    internal fun stopEvidence(stops: List<Pair<Double, Double>>, stations: List<Pair<Double, Double>>): VehicleKind? {
        if (stops.isEmpty()) return null
        val distances = stationDistances(stops, stations)
        val atStation = distances.count { it <= STATION_STOP_M }
        val offStation = distances.count { it > OFF_STATION_STOP_M }
        return when {
            stops.size >= TRAIN_MIN_STOPS && atStation >= TRAIN_MIN_STATION_STOP_RATIO * stops.size -> VehicleKind.TRAIN
            stops.size >= CAR_MIN_STOPS && offStation >= CAR_MIN_OFF_STATION_STOP_RATIO * stops.size -> VehicleKind.ROAD_VEHICLE
            else -> null
        }
    }

    /** 止まった場所ごとの、一番近い駅までの距離（駅がなければ Double.MAX_VALUE） */
    private fun stationDistances(stops: List<Pair<Double, Double>>, stations: List<Pair<Double, Double>>): List<Double> =
        stops.map { stop ->
            stations.minOfOrNull { GeoMath.distance(stop.first, stop.second, it.first, it.second) } ?: Double.MAX_VALUE
        }

    /**
     * 移動の途中で止まった場所（端末の記録だけで求め、外へは送らない）
     *
     * 半径 [STOP_RADIUS_M] の中に [STOP_MIN_MS]〜[STOP_MAX_MS] とどまったところを、1回止まったとする。
     * 点の間が [STOP_MAX_GAP_MS] より空いたところはつなげない（位置が途切れた間を、止まっていたとはみなさない）。
     * 移動の両端（滞在先のそば。[END_TRIM_M] 以内）と、精度の粗い点は使わない。
     *
     * @return 止まった場所（とどまった点の平均の位置。通った順）
     */
    fun findStops(points: List<LocationEntity>): List<Pair<Double, Double>> = stopsOf(points).map { it.position }

    /** 止まった場所と、とどまっていた時刻 */
    internal data class Stop(val position: Pair<Double, Double>, val start: Long, val end: Long)

    /** [findStops] の、時刻の付いた版（[maxMs] より長い停止は含めない） */
    internal fun stopsOf(points: List<LocationEntity>, maxMs: Long = STOP_MAX_MS): List<Stop> {
        if (points.size < 2) return emptyList()
        val first = points.first()
        val last = points.last()
        val usable = points.filter {
            (it.accuracy ?: 0f) <= MAX_ACCURACY_M &&
                    GeoMath.distance(it.latitude, it.longitude, first.latitude, first.longitude) > END_TRIM_M &&
                    GeoMath.distance(it.latitude, it.longitude, last.latitude, last.longitude) > END_TRIM_M
        }
        val stops = mutableListOf<Stop>()
        var i = 0
        while (i < usable.size) {
            val anchor = usable[i]
            var j = i
            while (j + 1 < usable.size &&
                usable[j + 1].fixTime - usable[j].fixTime <= STOP_MAX_GAP_MS &&
                GeoMath.distance(anchor.latitude, anchor.longitude, usable[j + 1].latitude, usable[j + 1].longitude) <= STOP_RADIUS_M
            ) j++
            val duration = usable[j].fixTime - anchor.fixTime
            if (duration in STOP_MIN_MS..maxMs) {
                val run = usable.subList(i, j + 1)
                val position = run.sumOf { it.latitude } / run.size to GeoMath.meanLongitude(run.map { it.longitude })
                stops += Stop(position, anchor.fixTime, usable[j].fixTime)
            }
            i = if (j > i) j + 1 else i + 1
        }
        return stops
    }

    /**
     * 点ごとの道の名前と受け持つ長さ（通った順）から、経由に出す名前を選ぶ
     *
     * 長く通った順に [MAX_NAMES] つまで選んで、最初に通った順に並べる。
     * 短く通っただけの道（交差点で隣の道に近づいたなど）は出さない。
     *
     * @param undecidedM 名前の候補はあるのに決めきれなかった長さ（[RoadConflicts]）。割合を数えるときに分母に入れ、
     *                   長く走った道が分からないのに、少しだけ通った道を経由した道として出さない
     */
    internal fun routeNames(names: List<Pair<String?, Double>>, undecidedM: Double = 0.0): List<String> {
        val lengths = LinkedHashMap<String, Double>()
        names.forEach { (name, length) -> if (name != null) lengths[name] = (lengths[name] ?: 0.0) + length }
        val named = lengths.values.sum() + undecidedM
        if (named <= 0.0) return emptyList()
        return lengths.entries
            .filter { it.value >= MIN_NAME_DISTANCE_M && it.value / named >= MIN_NAME_SHARE }
            .sortedByDescending { it.value }
            .take(MAX_NAMES)
            .map { it.key }
            .sortedBy { key -> names.indexOfFirst { it.first == key } }
    }

    /** 照合結果を移動に当てはめるのに要る、時間の重なりの割合（移動・結果のどちらから見ても） */
    const val RECORD_MIN_OVERLAP = 0.7

    /**
     * 移動 [start]〜[end] に当てはまる照合結果（範囲の大半が重なるもの。なければ null）
     *
     * 今日のタイムラインは組み直されるたびに移動の境目が少しずれるので、時刻の一致ではなく重なりで探す。
     * 移動が大きく変わった（分かれた・つながった）ときは当てはめず、調べ直す。
     */
    fun findRecord(records: List<TripRouteEntity>, start: Long, end: Long): TripRouteEntity? =
        records.filter { overlapsMostly(it.startTime, it.endTime, start, end) }.maxByOrNull { it.checkedAt }

    /**
     * 移動 [start]〜[end] を直したら置き換える、乗り物の手直し（範囲の大半が重なるものと、大半が移動の中にあるもの）
     *
     * 別々に直した移動を1つにまとめたカード（ModeCorrections）では、元の手直しが移動の中に何件もある。どれも残さない。
     */
    fun matchingCorrections(
        corrections: List<VehicleKindCorrectionEntity>,
        start: Long,
        end: Long
    ): List<VehicleKindCorrectionEntity> = corrections.filter { isMostlyInside(it, start, end) }

    /** 移動 [start]〜[end] を手で直した乗り物（直していなければ null） */
    fun correctedKind(corrections: List<VehicleKindCorrectionEntity>, start: Long, end: Long): VehicleKind? =
        correctedVehicle(corrections, start, end)?.kind

    /**
     * [correctedKind] と同じもの（表示の名前に使う、車とバスの区別も付ける）
     *
     * 範囲の大半が重なる手直しがなければ、移動の中にある手直しを合わせて見る（同じ乗り物に直した移動をまとめたとき）。
     * どれも同じ乗り物で、合わせて移動の大半を占めるときだけ当てはめる。
     */
    fun correctedVehicle(corrections: List<VehicleKindCorrectionEntity>, start: Long, end: Long): ChosenVehicle? {
        corrections.filter { overlapsMostly(it.startTime, it.endTime, start, end) }.maxByOrNull { it.createdAt }
            ?.let { return ChosenVehicle.of(it.kind) }
        val parts = matchingCorrections(corrections, start, end).sortedBy { it.startTime }
        val kind = parts.map { it.kind }.distinct().singleOrNull() ?: return null
        var covered = 0L
        var reached = start
        for (part in parts) {
            val until = minOf(part.endTime, end)
            covered += (until - maxOf(part.startTime, reached)).coerceAtLeast(0)
            reached = maxOf(reached, until)
        }
        return if (covered >= RECORD_MIN_OVERLAP * (end - start).coerceAtLeast(1)) ChosenVehicle.of(kind) else null
    }

    /** 手直し [correction] の大半が、移動 [start]〜[end] の中にあるか */
    private fun isMostlyInside(correction: VehicleKindCorrectionEntity, start: Long, end: Long): Boolean {
        val overlap = minOf(correction.endTime, end) - maxOf(correction.startTime, start)
        return overlap > 0 && overlap >= RECORD_MIN_OVERLAP * (correction.endTime - correction.startTime)
    }

    /** 範囲 [rStart]〜[rEnd] と移動 [start]〜[end] が、どちらから見ても [RECORD_MIN_OVERLAP] 以上重なるか */
    internal fun overlapsMostly(rStart: Long, rEnd: Long, start: Long, end: Long): Boolean {
        val overlap = minOf(rEnd, end) - maxOf(rStart, start)
        return overlap > 0 && overlap >= RECORD_MIN_OVERLAP * (end - start).coerceAtLeast(1) &&
                overlap >= RECORD_MIN_OVERLAP * (rEnd - rStart).coerceAtLeast(1)
    }

    /** 保存した照合結果を表示用にする */
    fun routeOf(record: TripRouteEntity): TripRoute =
        TripRoute(VehicleKind.entries.firstOrNull { it.name == record.kind }, record.nameList)

    /** 点から一番近い線と、その距離（線がなければ null） */
    private fun nearest(point: Pair<Double, Double>, ways: List<RouteWay>): Pair<RouteWay, Double>? {
        var best: RouteWay? = null
        var bestDistance = Double.MAX_VALUE
        for (way in ways) {
            val d = distanceToLine(point, way.geometry)
            if (d < bestDistance) {
                bestDistance = d
                best = way
            }
        }
        return best?.let { it to bestDistance }
    }

    /**
     * 点から折れ線までの距離（メートル）
     *
     * 狭い範囲なので、点の緯度で経度を縮めた平面で計算する。
     */
    internal fun distanceToLine(point: Pair<Double, Double>, line: List<Pair<Double, Double>>): Double = closest(point, line).meters

    /** 線の一番近いところまでの距離と、そこでの線の向き（北から時計回りの度。逆向きは区別しない 0〜180。向きがなければ null） */
    internal class Closest(val meters: Double, val direction: Double?)

    internal fun closest(point: Pair<Double, Double>, line: List<Pair<Double, Double>>): Closest {
        val (lat0, lon0) = point
        val mPerDegLat = M_PER_DEG_LAT
        val mPerDegLon = M_PER_DEG_LAT * cos(Math.toRadians(lat0))
        fun project(p: Pair<Double, Double>) = GeoMath.longitudeDelta(lon0, p.second) * mPerDegLon to (p.first - lat0) * mPerDegLat
        if (line.size == 1) {
            val (x, y) = project(line[0])
            return Closest(sqrt(x * x + y * y), null)
        }
        var best = Double.MAX_VALUE
        var bestDx = 0.0
        var bestDy = 0.0
        for ((a, b) in line.zipWithNext()) {
            val (ax, ay) = project(a)
            val (_, by) = project(b)
            val dx = GeoMath.longitudeDelta(a.second, b.second) * mPerDegLon
            val dy = by - ay
            val lengthSq = dx * dx + dy * dy
            val t = if (lengthSq == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / lengthSq
            val clamped = t.coerceIn(0.0, 1.0)
            val px = ax + clamped * dx
            val py = ay + clamped * dy
            val meters = sqrt(px * px + py * py)
            // 長さのない線（同じ点が続くところ）は向きがないので、同じ近さなら向きの分かる線を使う
            if (meters < best || (meters == best && bestDx == 0.0 && bestDy == 0.0)) {
                best = meters
                bestDx = dx
                bestDy = dy
            }
        }
        val direction = if (bestDx == 0.0 && bestDy == 0.0) null else (Math.toDegrees(atan2(bestDx, bestDy)) + 180.0) % 180.0
        return Closest(best, direction)
    }
}
