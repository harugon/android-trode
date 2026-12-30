package com.harugon.trode.ui.movie

import com.harugon.trode.timeline.GeoMath
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.MovementPath
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.*

/** Web Mercator の1枚の大きさ（ズーム0で世界が入る大きさ。動画の論理画素） */
internal const val TILE = 512

/** 緯度を、世界の上端 0・下端 1 の Web Mercator の位置にする */
internal fun mercatorY(lat: Double) = (1 - asinh(tan(Math.toRadians(lat.coerceIn(-85.05, 85.05)))) / PI) / 2

internal fun mercatorLatitude(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))

internal fun mercatorLongitude(x: Double) = GeoMath.normalizeLongitude(x * 360 - 180)

/**
 * 地名
 *
 * @property region 都道府県（海外は国）
 */
internal data class MovieArea(val name: String, val region: String) {
    /** 左上に出す地名。年まとめのような長い期間では都道府県だけにする */
    fun label(regionOnly: Boolean) = if (regionOnly || name == region) region else region + name
}

/** 線の色分け（重ねる順。後のものほど上） */
internal enum class MoveKind {
    FLIGHT, VEHICLE, BICYCLE, FOOT;

    companion object {
        fun of(path: MovementPath) = when {
            path.airborne -> FLIGHT
            path.mode == MovementMode.VEHICLE -> VEHICLE
            path.mode == MovementMode.BICYCLE -> BICYCLE
            else -> FOOT
        }
    }
}

/**
 * 途切れずに描ける移動1本
 *
 * @property x 横の位置（世界の幅を1とする。日付変更線をまたいでも続くように、0〜1 の外にもなる）
 * @property along 各点までの道のりの割合（0〜1）
 * @property fresh 初めて通った所の長さ（km）
 */
internal class MovieMove(
    val kind: MoveKind, val start: Long, val end: Long,
    val x: DoubleArray, val y: DoubleArray, val along: DoubleArray, val km: Double, val fresh: Double
) {
    val size get() = x.size
}

/** 下の帯の1区切り（日・月・年のどれか） */
internal class MovieCell(val start: Long, val end: Long, val first: LocalDate, val unit: ChronoUnit)

/**
 * 再生中のある瞬間
 *
 * @property done 描き終えた移動の数
 * @property move 描いている途中の移動（滞在中なら -1）
 * @property point [move] のうち、通り過ぎた最後の点
 * @property gliding 記録のない所を越えている（どこを通ったかは分からない）
 */
internal class MovieMoment(
    val done: Int, val move: Int, val point: Int, val x: Double, val y: Double, val time: Long, val km: Double,
    val gliding: Boolean = false
)

/**
 * 旅のムービーの筋書き（いつ・どこにいて、どの線まで描くか）
 *
 * 動画は「全体を見せる [INTRO] → 本編 → 全体と訪れた所を見せる [OUTRO]」の順。
 * 本編の時間は、初めて通る所の移動に多く割り当てる。通勤のような同じ道の繰り返しは早送りになるので、
 * 1年分をまとめても旅が埋もれない。
 */
internal class MovieTrack private constructor(
    val moves: List<MovieMove>, val first: LocalDate, val last: LocalDate, val body: Double,
    val cells: List<MovieCell>, private val zone: ZoneId,
    /** 滞在・移動・滞在…の順に交互に並べた、本編での始まりの秒 */
    private val starts: DoubleArray,
    /** 滞在のうち、次の移動の始点まで動くのに使う割合（記録のない所をまたぐとき） */
    private val glides: DoubleArray,
    private val periodStart: Long, private val periodEnd: Long
) {
    val total = INTRO + body + OUTRO
    private val kmBefore = DoubleArray(moves.size + 1).also { for (i in moves.indices) it[i + 1] = it[i] + moves[i].km }

    val west = moves.minOf { it.x.min() }
    val east = moves.maxOf { it.x.max() }
    val north = moves.minOf { it.y.min() }
    val south = moves.maxOf { it.y.max() }

    /** 年まとめのような長い期間か（地名は都道府県だけにする） */
    val long = ChronoUnit.DAYS.between(first, last) >= 31

    private var labels: List<Pair<Double, String>> = emptyList()

    fun dateAt(time: Long): LocalDate =
        Instant.ofEpochMilli(time).atZone(zone).toLocalDate().coerceIn(first, last)

    /** 再生位置 [seconds]（動画の始まりから）での状態 */
    fun at(seconds: Double): MovieMoment {
        val s = (seconds - INTRO).coerceIn(0.0, body)
        val found = starts.binarySearch(s)
        val k = (if (found >= 0) found else found.inv() - 1).coerceIn(0, starts.size - 2)
        val length = starts[k + 1] - starts[k]
        val f = if (length > 0) ((s - starts[k]) / length).coerceIn(0.0, 1.0) else 1.0
        val i = k / 2
        if (k % 2 == 1) {
            val move = moves[i]
            val index = move.along.binarySearch(f)
            val j = (if (index >= 0) index else index.inv() - 1).coerceIn(0, move.size - 2)
            val q = ((f - move.along[j]) / max(1e-12, move.along[j + 1] - move.along[j])).coerceIn(0.0, 1.0)
            return MovieMoment(
                i, i, j, move.x[j] + (move.x[j + 1] - move.x[j]) * q, move.y[j] + (move.y[j + 1] - move.y[j]) * q,
                move.start + ((move.end - move.start) * f).toLong(), kmBefore[i] + move.km * f
            )
        }
        val from = if (i > 0) moves[i - 1].end else min(periodStart, moves[0].start)
        val to = max(from, if (i < moves.size) moves[i].start else periodEnd)
        val before = moves[max(0, i - 1)]
        val at = if (i > 0) before.size - 1 else 0
        var x = before.x[at]
        var y = before.y[at]
        var gliding = false
        if (i in 1 until moves.size && glides[i] > 0) {
            // 記録のない所には線を引かず、印だけを次の始点へ動かす
            val t = ((f - (1 - glides[i])) / glides[i]).coerceIn(0.0, 1.0)
            val q = t * t * (3 - 2 * t)
            gliding = t > 0 && t < 1
            x += (moves[i].x[0] - x) * q
            y += (moves[i].y[0] - y) * q
        }
        return MovieMoment(i, -1, 0, x, y, from + ((to - from) * f).toLong(), kmBefore[i], gliding)
    }

    /** [seconds] に出す地名（分からなければ null） */
    fun labelAt(seconds: Double): String? = labels.lastOrNull { it.first <= seconds }?.second

    /** 移動 [move] の [along] の割合の所を通る、動画の始まりからの秒 */
    fun secondsAt(move: Int, along: Double): Double =
        INTRO + starts[move * 2 + 1] + (starts[move * 2 + 2] - starts[move * 2 + 1]) * along

    /**
     * 地名の時間割。市や県の境を越えるたびに文字がちらつかないよう、前後あわせて [LABEL_HOLD] 秒のうち
     * いちばん長くいた所を出し、それでもすぐ変わるものは前の地名のままにする。通勤のような繰り返しの移動は軽く数え、
     * 通り道ではなく、暮らしている所の名前が出るようにする。
     */
    private fun schedule(locate: (Double, Double) -> MovieArea?) {
        val rate = 120 // 通勤の合間の滞在は1コマに満たないので、細かく見る
        val count = ceil(body * rate).toInt() + 1
        val raw = arrayOfNulls<String>(count)
        val weights = IntArray(count)
        for (i in 0 until count) {
            val now = at(INTRO + i.toDouble() / rate)
            val flying = now.move >= 0 && moves[now.move].kind == MoveKind.FLIGHT
            val area = if (flying || now.gliding) null else locate(mercatorLatitude(now.y), mercatorLongitude(now.x))
            weights[i] = if (now.move >= 0 && moves[now.move].run { km < COMMUTE_KM && fresh < km * 0.1 }) 1 else 6
            raw[i] = area?.label(long) ?: raw.getOrNull(i - 1)
        }
        val radius = (LABEL_HOLD * rate / 2).roundToInt()
        val runs = mutableListOf<Pair<Double, String>>()
        for (i in 0 until count) {
            val near = linkedMapOf<String, Int>()
            for (k in max(0, i - radius)..min(count - 1, i + radius)) raw[k]?.let { near.merge(it, weights[k], Int::plus) }
            val most = near.values.maxOrNull() ?: continue
            val current = runs.lastOrNull()?.second
            if (current != null && near[current] == most) continue
            runs += INTRO + i.toDouble() / rate to near.entries.first { it.value == most }.key
        }
        val kept = mutableListOf<Pair<Double, String>>()
        for ((i, run) in runs.withIndex()) {
            val until = runs.getOrNull(i + 1)?.first ?: total
            if (kept.isNotEmpty() && (until - run.first < LABEL_HOLD * 0.65 || kept.last().second == run.second)) continue
            kept += if (kept.isEmpty()) 0.0 to run.second else run
        }
        // 全体を見せている冒頭と最後は、そのとき実際にいた所を出す
        val start = raw.firstNotNullOfOrNull { it } ?: return
        val main = (INTRO + LABEL_HOLD)..(INTRO + body - LABEL_HOLD)
        labels = buildList {
            add(0.0 to start)
            add(main.start to kept.last { it.first <= main.start }.second)
            kept.filterTo(this) { it.first > main.start + LABEL_HOLD && it.first <= main.endInclusive }
            add(INTRO + body to raw.last()!!)
        }
    }

    companion object {
        const val INTRO = 2.5
        const val OUTRO = 6.0
        private const val LABEL_HOLD = 0.6

        /** 同じ道の繰り返しのうち、これより短いものは通勤のようなふだんの移動とみなす */
        private const val COMMUTE_KM = 100.0

        /** 日付だけが進む時間（滞在）に使う割合 */
        private const val IDLE_SHARE = 0.2

        /** 移動の長さと時間の関係（0 に近いほどどの移動も同じ長さに、1 に近いほど長距離ばかりが長くなる） */
        private const val DISTANCE_POWER = 0.55

        /** 前に通った所の長さを、これだけ割り引いて数える */
        private const val REPEATED = 0.03

        /** 初めての所へ [ARRIVAL_KM] 以上進んだあとの滞在で、止まって見せる秒数（あわせて本編の [HOLD_SHARE] まで） */
        private const val ARRIVAL_HOLD = 0.5
        private const val ARRIVAL_KM = 40.0
        private const val ARRIVAL_STAY_MS = 30 * 60_000L
        private const val HOLD_SHARE = 0.25

        /** これより離れた所から記録が再開したら、印を滑らせる */
        private const val GLIDE_KM = 10.0

        /** 通ったかどうかを見る区画（世界の幅に対する割合。日本では約4km） */
        private const val CELL = 1.0 / 8192
        private const val EQUATOR_KM = 40_075.0

        /** いちばん寄っても見分けられない細かさ（世界の幅に対する割合）。点を間引く */
        private const val DETAIL = 0.35 / (TILE * 330.0)

        /** 本編の長さ（秒）。移動の本数で決める */
        internal fun length(moves: Int): Double = when {
            moves < 30 -> 15.0
            moves < 200 -> 30.0
            else -> 60.0
        }

        fun build(
            paths: List<MovementPath>, zone: ZoneId, first: LocalDate, last: LocalDate,
            locate: (Double, Double) -> MovieArea? = { _, _ -> null }
        ): MovieTrack? {
            val sorted = paths.filter { it.size > 1 }.sortedBy { it.startTime }
            if (sorted.isEmpty()) return null
            // 日付変更線の両側に分かれていても、いちばん狭い範囲に並べる
            val span = GeoMath.longitudeSpan(sorted.flatMap { path -> (0 until path.size).map(path::longitude) })
            val middle = (span.start + span.endInclusive) / 2
            fun x(longitude: Double) = (middle + 180 + GeoMath.longitudeDelta(middle, longitude)) / 360
            val lengths = sorted.map { path ->
                (1 until path.size).sumOf { GeoMath.distance(path.latitude(it - 1), path.longitude(it - 1), path.latitude(it), path.longitude(it)) }
            }
            val visited = HashSet<Long>()
            fun fresh(x0: Double, y0: Double, x1: Double, y1: Double, km: Double): Double {
                val steps = ceil(hypot(x1 - x0, y1 - y0) / CELL).toInt().coerceAtLeast(1)
                val new = (1..steps).count {
                    val t = it.toDouble() / steps
                    visited.add(floor((x0 + (x1 - x0) * t) / CELL).toLong() * 100_000 + floor((y0 + (y1 - y0) * t) / CELL).toLong())
                }
                return km * new / steps
            }
            val moves = mutableListOf<MovieMove>()
            // 1つの移動が途中で切れているときは、道のりの割合で時刻を分ける（経路が持つのは、移動全体の時刻だけ）
            var from = 0
            while (from < sorted.size) {
                var to = from
                while (to < sorted.size && sorted[to].startTime == sorted[from].startTime) to++
                val sum = lengths.subList(from, to).sum()
                var before = 0.0
                for (index in from until to) {
                    val path = sorted[index]
                    val length = lengths[index]
                    if (length <= 0 || !length.isFinite()) continue
                    fun time(meters: Double) = path.startTime + ((path.endTime - path.startTime).coerceAtLeast(0) * meters / sum).roundToLong()
                    val xs = mutableListOf(x(path.longitude(0)))
                    val ys = mutableListOf(mercatorY(path.latitude(0)))
                    val along = mutableListOf(0.0)
                    var meters = 0.0
                    var new = 0.0
                    for (i in 1 until path.size) {
                        meters += GeoMath.distance(path.latitude(i - 1), path.longitude(i - 1), path.latitude(i), path.longitude(i))
                        val px = x(path.longitude(i))
                        val py = mercatorY(path.latitude(i))
                        if (i < path.size - 1 && hypot(px - xs.last(), py - ys.last()) < DETAIL) continue
                        new += fresh(xs.last(), ys.last(), px, py, (meters / length - along.last()) * length / 1000)
                        xs += px
                        ys += py
                        along += meters / length
                    }
                    moves += MovieMove(MoveKind.of(path), time(before), time(before + length),
                        xs.toDoubleArray(), ys.toDoubleArray(), along.toDoubleArray(), length / 1000, new)
                    before += length
                }
                from = to
            }
            if (moves.isEmpty()) return null

            val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = max(last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1, moves.last().end)
            val body = length(moves.size)
            val count = moves.size * 2 + 1
            val travel = DoubleArray(count)
            val idle = DoubleArray(count)
            val hold = DoubleArray(count)
            fun weight(km: Double, new: Double) = (new + (km - new).coerceAtLeast(0.0) * REPEATED).pow(DISTANCE_POWER)
            var progress = 0.0
            for (i in 0..moves.size) {
                val a = moves.getOrNull(i - 1)
                val b = moves.getOrNull(i)
                val stay = ((b?.start ?: end) - (a?.end ?: min(start, moves[0].start))).coerceAtLeast(0)
                idle[i * 2] = stay.toDouble()
                if (a != null && b != null) {
                    val km = hypot(b.x[0] - a.x.last(), b.y[0] - a.y.last()) * EQUATOR_KM * cos(Math.toRadians(mercatorLatitude(b.y[0])))
                    if (km > GLIDE_KM) {
                        val new = fresh(a.x.last(), a.y.last(), b.x[0], b.y[0], km)
                        travel[i * 2] = weight(km, new)
                        progress += new
                    }
                }
                if (a != null && progress >= ARRIVAL_KM && stay >= ARRIVAL_STAY_MS) {
                    hold[i * 2] = ARRIVAL_HOLD
                    progress = 0.0
                }
                if (b != null) {
                    travel[i * 2 + 1] = weight(b.km, b.fresh)
                    progress += b.fresh
                }
            }
            val holds = min(hold.sum(), body * HOLD_SHARE)
            val holdScale = if (holds > 0) holds / hold.sum() else 0.0
            val idleSum = idle.sum()
            val idleTime = if (idleSum > 0) (body - holds) * IDLE_SHARE else 0.0
            val travelTime = body - holds - idleTime
            val travelSum = travel.sum()
            val starts = DoubleArray(count + 1)
            val glides = DoubleArray(moves.size + 1)
            for (k in 0 until count) {
                val moving = travel[k] / travelSum * travelTime
                val seconds = moving + hold[k] * holdScale + if (idleSum > 0) idle[k] / idleSum * idleTime else 0.0
                starts[k + 1] = starts[k] + seconds
                if (k % 2 == 0 && seconds > 0) glides[k / 2] = moving / seconds
            }
            return MovieTrack(moves, first, last, body, cells(first, last, zone), zone, starts, glides, start, end)
                .apply { schedule(locate) }
        }

        /** 下の帯の区切り。期間の長さに合わせて、日・月・年のどれかで刻む */
        private fun cells(first: LocalDate, last: LocalDate, zone: ZoneId): List<MovieCell> {
            val days = ChronoUnit.DAYS.between(first, last) + 1
            val unit = if (days <= 31) ChronoUnit.DAYS else if (days <= 731) ChronoUnit.MONTHS else ChronoUnit.YEARS
            return buildList {
                var day = first
                while (day <= last) {
                    val next = when (unit) {
                        ChronoUnit.DAYS -> day.plusDays(1)
                        ChronoUnit.MONTHS -> day.withDayOfMonth(1).plusMonths(1)
                        else -> day.withDayOfYear(1).plusYears(1)
                    }
                    add(MovieCell(day.atStartOfDay(zone).toInstant().toEpochMilli(),
                        minOf(next, last.plusDays(1)).atStartOfDay(zone).toInstant().toEpochMilli(), day, unit))
                    day = next
                }
            }
        }
    }
}
