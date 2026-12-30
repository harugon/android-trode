package com.harugon.trode.timeline

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.StepSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.random.Random

/**
 * TimelineEngine のシナリオテスト
 *
 * 合成データで「現実に起きる1日」を再現し、滞在・移動の判定が正しいかを検証する。
 */
class TimelineEngineTest {

    private val minute = 60_000L
    private val hour = 60 * minute

    // 東京駅付近を原点にした平面近似（テスト用）
    private val originLat = 35.681236
    private val originLon = 139.767125

    private fun latOf(northM: Double) = originLat + northM / 111_320.0
    private fun lonOf(eastM: Double) = originLon + eastM / (111_320.0 * cos(Math.toRadians(originLat)))

    /**
     * 位置を順に積み上げるビルダー
     */
    private inner class Track(startTime: Long, seed: Int = 1) {
        val points = mutableListOf<LocationEntity>()
        val activities = mutableListOf<ActivityEntity>()
        var time = startTime
        var north = 0.0
        var east = 0.0
        private val random = Random(seed)

        private fun add(n: Double, e: Double, accuracy: Float, speed: Float?) {
            points += LocationEntity(
                fixTime = time,
                receivedAt = time,
                savedAt = time,
                latitude = latOf(n),
                longitude = lonOf(e),
                accuracy = accuracy,
                speed = speed,
                provider = LocationEntity.PROVIDER_FUSED
            )
        }

        /**
         * その場に滞在（屋内Wi-Fi測位相当の揺れ）
         *
         * @param speed 各点のGPS速度（止まっていても揺れで0にならないことがある）
         */
        fun stay(
            duration: Long,
            interval: Long = minute,
            jitterM: Double = 20.0,
            accuracy: Float = 25f,
            speed: Float? = 0f
        ) {
            val end = time + duration
            while (time < end) {
                add(
                    north + (random.nextDouble() * 2 - 1) * jitterM,
                    east + (random.nextDouble() * 2 - 1) * jitterM,
                    accuracy,
                    speed
                )
                time += interval
            }
        }

        /**
         * 北東方向へ一定速度で移動
         *
         * @param noiseM 各点の位置のずれの幅（±noiseM/2 の一様分布、南北・東西それぞれ）
         * @param reportSpeed GPS速度（ドップラー）を付けるか
         */
        fun move(
            duration: Long,
            speedMps: Double,
            interval: Long,
            arType: String? = null,
            accuracy: Float = 8f,
            eastward: Boolean = true,
            noiseM: Double = 3.0,
            reportSpeed: Boolean = true
        ) {
            val end = time + duration
            while (time < end) {
                time += interval
                val step = speedMps * interval / 1000.0
                if (eastward) east += step else north += step
                add(
                    north + (random.nextDouble() - 0.5) * noiseM,
                    east + (random.nextDouble() - 0.5) * noiseM,
                    accuracy,
                    if (reportSpeed) speedMps.toFloat() else null
                )
                if (arType != null) {
                    activities += ActivityEntity(
                        eventId = "e",
                        detectedAt = time,
                        receivedAt = time,
                        savedAt = time,
                        mostType = arType,
                        mostConfidence = 80,
                        source = ActivityEntity.SOURCE_AR_UPDATES
                    )
                }
            }
        }

        /** 1点だけ大きく跳ぶ外れ値 */
        fun spike(distanceM: Double, accuracy: Float = 30f) {
            time += minute
            add(north + distanceM, east, accuracy, null)
        }

        /** 記録なし（端末のDoze等） */
        fun silence(duration: Long) {
            time += duration
        }
    }

    private fun build(track: Track, rangeStart: Long = 0L, rangeEnd: Long = Long.MAX_VALUE / 2, now: Long = Long.MAX_VALUE / 2) =
        TimelineEngine.build(track.points, track.activities, rangeStart, rangeEnd, now)

    private fun List<TimelineSegment>.describe(): String = joinToString(" → ") {
        when (it) {
            is VisitSegment -> "滞在(${it.durationMs / minute}分)"
            is TripSegment -> "${it.mode.label}(${it.durationMs / minute}分,${it.distanceMeters.toInt()}m)"
            is GapSegment -> "記録なし(${it.durationMs / minute}分)"
        }
    }

    @Test
    fun 通勤日は_自宅_徒歩_電車_徒歩_職場_に分割される() {
        val t = Track(startTime = 0L)
        t.stay(2 * hour)
        t.move(12 * minute, 1.4, 30_000L, ActivityEntity.TYPE_WALKING)
        t.move(20 * minute, 15.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.move(6 * minute, 1.3, 30_000L, ActivityEntity.TYPE_WALKING, eastward = false)
        t.stay(3 * hour)

        val segments = build(t)
        val description = segments.describe()

        assertEquals(description, 5, segments.size)
        assertTrue(description, segments[0] is VisitSegment)
        assertEquals(description, MovementMode.WALKING, (segments[1] as TripSegment).mode)
        assertEquals(description, MovementMode.VEHICLE, (segments[2] as TripSegment).mode)
        assertEquals(description, MovementMode.WALKING, (segments[3] as TripSegment).mode)
        assertTrue(description, segments[4] is VisitSegment)

        val train = segments[2] as TripSegment
        assertTrue("電車の距離 ${train.distanceMeters}", train.distanceMeters in 16_000.0..20_000.0)
    }

    @Test
    fun 測位ノイズが変わっても通勤日の判定は安定している() {
        for (seed in 1..30) {
            val t = Track(startTime = 0L, seed = seed)
            t.stay(2 * hour, jitterM = 35.0, accuracy = 40f)
            t.move(12 * minute, 1.4, 30_000L, ActivityEntity.TYPE_WALKING, accuracy = 15f)
            t.move(20 * minute, 15.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE, accuracy = 20f)
            t.move(6 * minute, 1.3, 30_000L, ActivityEntity.TYPE_WALKING, eastward = false, accuracy = 15f)
            t.stay(3 * hour, jitterM = 35.0, accuracy = 40f)

            val segments = build(t)
            val description = "seed=$seed: ${segments.describe()}"
            assertEquals(description, 2, segments.count { it is VisitSegment })
            assertEquals(
                description,
                listOf(MovementMode.WALKING, MovementMode.VEHICLE, MovementMode.WALKING),
                segments.filterIsInstance<TripSegment>().map { it.mode }
            )
        }
    }

    @Test
    fun 日付境界ちょうどで終わる滞在の切れ端は表示しない() {
        val dayStart = 24 * hour
        val t = Track(startTime = dayStart - 1 * hour)
        t.stay(1 * hour) // 23:00〜23:59
        t.move(20 * minute, 15.0, 10_000L)
        t.stay(1 * hour)

        val segments = build(t, rangeStart = dayStart, rangeEnd = dayStart + 24 * hour - 1)
        assertTrue(segments.describe(), segments.none { it is VisitSegment && it.durationMs < minute })
    }

    @Test
    fun 静止から急に車で動き出しても出発時刻と経路を取りこぼさない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute) // 静止中は1分間隔
        val departure = t.time
        // プローブにより動き出し直後から5秒間隔で記録される
        t.move(5 * minute, 12.0, 5_000L, accuracy = 6f)
        t.stay(20 * minute)

        val segments = build(t)
        val description = segments.describe()
        val firstVisit = segments.first() as VisitSegment
        val trip = segments.filterIsInstance<TripSegment>().single()

        // 滞在の終わりは実際の出発から1分以内
        assertTrue(description, departure - firstVisit.endTime <= minute)
        assertEquals(description, MovementMode.VEHICLE, trip.mode)
        // 5分 × 12m/s = 3.6km をほぼ取りこぼさない
        assertTrue("距離 ${trip.distanceMeters}", trip.distanceMeters in 3_300.0..3_900.0)
    }

    @Test
    fun ARがなくても速度だけで移動手段を推定できる() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        t.move(10 * minute, 1.3, 30_000L)
        t.stay(30 * minute)
        t.move(15 * minute, 4.5, 20_000L)
        t.stay(30 * minute)
        t.move(15 * minute, 16.0, 10_000L)
        t.stay(30 * minute)

        val segments = build(t)
        val modes = segments.filterIsInstance<TripSegment>().map { it.mode }
        assertEquals(segments.describe(), listOf(MovementMode.WALKING, MovementMode.BICYCLE, MovementMode.VEHICLE), modes)
        assertEquals(segments.describe(), 4, segments.count { it is VisitSegment })
    }

    @Test
    fun 屋内でGPSが一時的に跳んでも滞在は分断されない() {
        val t = Track(startTime = 0L)
        t.stay(40 * minute)
        // 2分間だけ200m先に跳ぶ（屋内GPSのマルチパス）
        t.spike(200.0, accuracy = 60f)
        t.spike(210.0, accuracy = 60f)
        t.stay(40 * minute)

        val segments = build(t)
        assertEquals(segments.describe(), 1, segments.size)
        assertTrue(segments.first() is VisitSegment)
    }

    @Test
    fun 単発の外れ点はスパイクとして除去される() {
        val t = Track(startTime = 0L)
        t.move(10 * minute, 10.0, 10_000L)
        t.spike(2_000.0)
        t.move(10 * minute, 10.0, 10_000L)

        val cleaned = TimelineEngine.preprocess(t.points)
        assertEquals(t.points.size - 1, cleaned.size)
    }

    @Test
    fun 同じ場所で記録が途切れても一続きの滞在になる() {
        val t = Track(startTime = 0L)
        t.stay(1 * hour)
        t.silence(7 * hour) // 就寝中にDozeで記録が止まる
        t.stay(1 * hour)

        val segments = build(t)
        assertEquals(segments.describe(), 1, segments.size)
        val visit = segments.first() as VisitSegment
        assertTrue(visit.durationMs >= 8 * hour)
    }

    @Test
    fun ドリフトで分断された同じ場所の滞在は結合される() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        // 屋内で6分間、150m程度の範囲をうろつくように誤測位
        repeat(6) { t.spike(120.0 + it * 5, accuracy = 70f) }
        t.stay(30 * minute)

        val segments = build(t)
        assertEquals(segments.describe(), 1, segments.count { it is VisitSegment })
        assertEquals(segments.describe(), 0, segments.count { it is TripSegment })
    }

    @Test
    fun 近くの店への4分の立ち寄りは滞在として残る() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        t.move(3 * minute, 1.2, 10_000L, ActivityEntity.TYPE_WALKING)
        t.stay(5 * minute, interval = 30_000L, jitterM = 5.0, accuracy = 15f)
        t.move(3 * minute, -1.2, 10_000L, ActivityEntity.TYPE_WALKING)
        t.stay(30 * minute)

        val segments = build(t)
        assertEquals(segments.describe(), 3, segments.count { it is VisitSegment })
    }

    @Test
    fun 車を止めた4分は既定の設定で滞在になり_2分の停車はならない() {
        fun visits(stop: Long): Int {
            val t = Track(startTime = 0L)
            t.stay(20 * minute)
            t.move(8 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
            t.stay(stop, interval = 10_000L, jitterM = 3.0, accuracy = 8f)
            t.move(8 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
            t.stay(20 * minute)
            return build(t).count { it is VisitSegment }
        }
        assertEquals("給油・コンビニ", 3, visits(4 * minute))
        assertEquals("信号待ち", 2, visits(2 * minute))
    }

    @Test
    fun 日付をまたぐ滞在は0時から始まる() {
        val dayStart = 24 * hour
        val t = Track(startTime = dayStart - 2 * hour)
        t.stay(10 * hour) // 22:00〜翌8:00
        t.move(15 * minute, 1.4, 30_000L, ActivityEntity.TYPE_WALKING)
        t.stay(2 * hour)

        val segments = build(t, rangeStart = dayStart, rangeEnd = dayStart + 24 * hour - 1)
        val first = segments.first() as VisitSegment
        assertEquals(dayStart, first.startTime)
        assertTrue(first.durationMs >= 7 * hour)
    }

    @Test
    fun 信号待ちで車の移動が分断されない() {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(8 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.stay(90_000L, interval = 10_000L, jitterM = 3.0, accuracy = 8f) // 90秒の信号待ち
        t.move(8 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.stay(20 * minute)

        val segments = build(t)
        val trips = segments.filterIsInstance<TripSegment>()
        assertEquals(segments.describe(), 1, trips.size)
        assertEquals(MovementMode.VEHICLE, trips.first().mode)
    }

    @Test
    fun 数分の立ち止まりは滞在にならない() {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(10 * minute, 1.4, 30_000L)
        t.stay(3 * minute, interval = 30_000L, jitterM = 5.0, accuracy = 10f)
        t.move(10 * minute, 1.4, 30_000L)
        t.stay(20 * minute)

        val segments = build(t)
        assertEquals(segments.describe(), 2, segments.count { it is VisitSegment })
    }

    @Test
    fun 移動中の長い記録欠落は記録なしとして分離される() {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(10 * minute, 15.0, 10_000L)
        t.silence(1 * hour)
        t.move(10 * minute, 15.0, 10_000L)
        t.stay(20 * minute)

        val segments = build(t)
        assertEquals(segments.describe(), 1, segments.count { it is GapSegment })
    }

    @Test
    fun 最新の点が直近なら滞在中として現在時刻まで延長される() {
        val t = Track(startTime = 0L)
        t.move(10 * minute, 1.4, 30_000L)
        t.stay(30 * minute)
        val now = t.time + 5 * minute

        val segments = build(t, rangeStart = 0L, rangeEnd = 24 * hour, now = now)
        val last = segments.last() as VisitSegment
        assertTrue(last.isOngoing)
        assertEquals(now, last.endTime)
    }

    @Test
    fun 古いデータは進行中にならない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        val segments = build(t, rangeStart = 0L, rangeEnd = 24 * hour, now = t.time + 3 * hour)
        assertFalse((segments.last() as VisitSegment).isOngoing)
    }

    @Test
    fun 却下済みや低精度の点は使われない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        val rejected = t.points.map { it.copy(isAdopted = false) }
        assertTrue(TimelineEngine.preprocess(rejected).isEmpty())

        val inaccurate = t.points.map { it.copy(accuracy = 500f) }
        assertTrue(TimelineEngine.preprocess(inaccurate).isEmpty())
    }

    @Test
    fun 信号待ちの揺れで距離が水増しされない() {
        val t = Track(startTime = 0L)
        t.stay(10 * minute, interval = 10_000L, jitterM = 6.0, accuracy = 10f)
        val length = TimelineEngine.pathLength(t.points)
        assertTrue("揺れによる距離 $length", length < 50.0)
    }

    @Test
    fun 速度が自転車でありえなければARより乗り物を優先する() {
        val mode = TimelineEngine.classify(
            medianSpeed = 10.0,
            p85Speed = 14.0,
            arVotes = mapOf(MovementMode.BICYCLE to 100.0)
        )
        assertEquals(MovementMode.VEHICLE, mode)
    }

    @Test
    fun 渋滞中でもARが乗り物なら乗り物と判定する() {
        val mode = TimelineEngine.classify(
            medianSpeed = 1.2,
            p85Speed = 3.5,
            arVotes = mapOf(MovementMode.VEHICLE to 300.0, MovementMode.WALKING to 40.0)
        )
        assertEquals(MovementMode.VEHICLE, mode)
    }

    @Test
    fun 歩行中の5秒ごとの測位で屋内の跳びが数十秒続いても_滞在は途切れず出発の時刻もずれない() {
        val t = Track(startTime = 0L)
        // 職場の中を歩き回っている（歩行と判定され、5秒ごとに高精度で測位）
        t.stay(hour, interval = 5_000L, jitterM = 15.0, accuracy = 12f)
        // 屋内でGPSが200m跳び、40秒（8点）そのまま
        t.north += 200.0
        t.stay(40_000L, interval = 5_000L, jitterM = 15.0, accuracy = 12f)
        t.north -= 200.0
        // 跳びが戻ってから3分後に出発
        t.stay(3 * minute, interval = 5_000L, jitterM = 15.0, accuracy = 12f)
        val departure = t.time
        t.move(10 * minute, 1.4, 5_000L, ActivityEntity.TYPE_WALKING)
        t.stay(30 * minute)

        val segments = build(t)
        val description = segments.describe()

        assertEquals(description, 3, segments.size)
        assertTrue(description, segments[0] is VisitSegment)
        assertEquals(description, MovementMode.WALKING, (segments[1] as TripSegment).mode)
        assertTrue(description, segments[2] is VisitSegment)
        // 跳びの時点で滞在が切れると、出発が4分ほど早く見える
        assertTrue(description, departure - segments[0].endTime < minute)
    }

    @Test
    fun GPS速度のない5秒ごとの点でも_位置のずれで徒歩が自転車や乗り物にならない() {
        listOf(1.4 to MovementMode.WALKING, 4.5 to MovementMode.BICYCLE).forEach { (speed, mode) ->
            val t = Track(startTime = 0L, seed = 5)
            t.stay(30 * minute)
            // 屋外の高精度測位でも5秒の間に10〜20mずれると、点の間の速度は2〜4m/sになる
            t.move(20 * minute, speed, 5_000L, accuracy = 12f, noiseM = 20.0, reportSpeed = false)
            t.stay(30 * minute)

            val segments = build(t)
            val description = segments.describe()

            assertEquals(description, 3, segments.size)
            assertEquals(description, mode, (segments[1] as TripSegment).mode)
        }
    }

    @Test
    fun 歩いて出発したら_精度の良い点のGPS速度で1分以内に移動として表示する() {
        val t = Track(startTime = 0L, seed = 3)
        t.stay(hour)
        val departure = t.time
        // 位置は20mほどばらつき、半径の内側に戻る点もある
        t.move(minute, 1.5, 5_000L, ActivityEntity.TYPE_WALKING, accuracy = 15f, noiseM = 40.0)

        val now = t.time
        val segments = TimelineEngine.build(t.points, t.activities, 0L, now, now)
        val description = segments.describe()

        val trip = segments.last()
        assertTrue(description, trip is TripSegment)
        assertTrue(description, trip.startTime - departure < minute)
    }

    @Test
    fun 徒歩を5秒ごとに測っても_出発と到着の近くが滞在に吸収されず_距離が短くならない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        val departure = t.time
        t.move(24 * minute, 1.4, 5_000L, ActivityEntity.TYPE_WALKING)
        val arrival = t.time
        t.stay(30 * minute)
        val truth = 1.4 * 24 * 60

        val segments = build(t)
        val description = segments.describe()

        assertEquals(description, 3, segments.size)
        val trip = segments[1] as TripSegment
        // 半径内の歩いている点が滞在に入ると、両端で70mずつ（計7%）短くなっていた
        assertTrue(description, trip.distanceMeters in truth * 0.97..truth * 1.03)
        assertTrue(description, trip.startTime - departure < 30_000L)
        assertTrue(description, arrival - trip.endTime < 30_000L)
    }

    @Test
    fun GPS速度のない点で直角に曲がり続けても_自転車が徒歩にならない() {
        val t = Track(startTime = 0L, seed = 7)
        t.stay(30 * minute)
        // 45mごとに東・北へ交互に曲がる（30秒前の点との直線距離は道のりより短くなる）
        repeat(60) { k ->
            t.move(10_000L, 4.5, 5_000L, accuracy = 12f, eastward = k % 2 == 0, noiseM = 20.0, reportSpeed = false)
        }
        t.stay(30 * minute)

        val segments = build(t)
        val description = segments.describe()

        assertEquals(description, 3, segments.size)
        assertEquals(description, MovementMode.BICYCLE, (segments[1] as TripSegment).mode)
    }

    @Test
    fun ゆっくり歩いて出発しても_GPS速度で動いている点を滞在に戻さず_移動として表示する() {
        listOf(0.9, 1.0, 1.3).forEach { speed ->
            val t = Track(startTime = 0L)
            t.stay(30 * minute)
            val departure = t.time
            // 1分歩いても、滞在の中心から半径の2倍（100m）までは離れない
            t.move(minute, speed, 5_000L, ActivityEntity.TYPE_WALKING)

            val now = t.time
            val segments = TimelineEngine.build(t.points, t.activities, 0L, now, now)
            val description = "${speed}m/s: ${segments.describe()}"

            val trip = segments.last()
            assertTrue(description, trip is TripSegment)
            // 滞在中は1分ごとの測位なので、移動は出発直前の滞在の点から始まる
            assertTrue(description, departure - trip.startTime <= minute)
        }
    }

    @Test
    fun 滞在の最後の1点だけGPS速度が揺れても_移動中にしない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute, interval = 5_000L, jitterM = 10.0, accuracy = 12f)
        // 止まっていても、精度の良い点のGPS速度が一瞬0.9m/sになることがある
        t.stay(5_000L, interval = 5_000L, jitterM = 10.0, accuracy = 12f, speed = 0.9f)

        val now = t.time
        val segments = TimelineEngine.build(t.points, t.activities, 0L, now, now)
        val description = segments.describe()

        assertEquals(description, 1, segments.size)
        assertTrue(description, segments.single() is VisitSegment)
    }

    @Test
    fun GPS速度のない点は_半径の2倍まで離れないうちは_はみ出しとして滞在に含める() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        // 半径（50m）の外へ出ているが、屋内の跳びと区別できないので出発とはみなさない
        t.move(80_000L, 1.0, 5_000L, reportSpeed = false)

        val now = t.time
        val segments = TimelineEngine.build(t.points, t.activities, 0L, now, now)
        val description = segments.describe()

        assertEquals(description, 1, segments.size)
        assertTrue(description, segments.single() is VisitSegment)
    }

    // ---- 歩数で、乗り物の途中の「徒歩」を見直す ----

    /** 歩数の値（起動は記録の1時間前、同じ登録） */
    private fun stepSample(time: Long, steps: Long, session: Long = 1) =
        StepSampleEntity(time = time, elapsedMs = time + hour, receivedAt = time, steps = steps, sessionId = session)

    /** 車 → 渋滞・停車でゆっくり動く数分 → 車（その数分は、速度とARでは徒歩に見える） */
    private fun rideWithSlowStop(): Pair<Track, LongRange> {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(10 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        val stopStart = t.time
        t.move(4 * minute, 1.0, 10_000L, ActivityEntity.TYPE_WALKING)
        val stopEnd = t.time
        t.move(10 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.stay(20 * minute)
        return t to stopStart..stopEnd
    }

    private fun buildWithSteps(t: Track, steps: StepEvidence?, corrections: List<ModeCorrectionEntity> = emptyList()) =
        TimelineEngine.build(
            t.points, t.activities, 0L, Long.MAX_VALUE / 2, Long.MAX_VALUE / 2,
            steps = steps, modeCorrections = corrections
        )

    /** 画面と同じく、組み立てた判定にユーザーの修正を重ねる */
    private fun withCorrections(t: Track, steps: StepEvidence?, corrections: List<ModeCorrectionEntity>) =
        ModeCorrections.apply(buildWithSteps(t, steps, corrections).map { TimelineEntry(it) }, corrections)
            .map { it.segment }

    @Test
    fun 乗り物の途中で歩数がほぼ0の短い徒歩は_乗り物の一部にする() {
        val (t, _) = rideWithSlowStop()
        // 前提: 歩数がなければ、停車中の数分は徒歩として分かれる
        val without = buildWithSteps(t, null).filterIsInstance<TripSegment>()
        assertTrue(without.describe(), without.any { it.mode == MovementMode.WALKING })

        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5003)), recordedBefore = true)
        val segments = buildWithSteps(t, steps)
        val trips = segments.filterIsInstance<TripSegment>()

        assertEquals(segments.describe(), 1, trips.size)
        assertEquals(segments.describe(), MovementMode.VEHICLE, trips.single().mode)
    }

    @Test
    fun 乗り物の途中でも歩数のある徒歩は_徒歩のまま() {
        val (t, stop) = rideWithSlowStop()
        // 停車中の4分に400歩（実際に降りて歩いた。歩いている間は10秒ごとに値が残る）
        val walking = (stop.first..stop.last step 10_000L).map { time ->
            stepSample(time, 5000 + (time - stop.first) * 400 / (stop.last - stop.first))
        }
        val steps = StepEvidence.of(
            listOf(stepSample(0L, 5000)) + walking + listOf(stepSample(stop.last, 5400), stepSample(t.time, 5400)),
            recordedBefore = true
        )
        val segments = buildWithSteps(t, steps)

        assertTrue(segments.describe(), segments.any { it is TripSegment && it.mode == MovementMode.WALKING })
    }

    @Test
    fun 歩数を数えていたか分からない時間帯の徒歩は_変えない() {
        val (t, stop) = rideWithSlowStop()
        // 停車の前に歩数の登録をやめ、あとで登録し直した（その間は数えていない）
        val steps = StepEvidence.of(
            listOf(
                stepSample(0L, 5000),
                stepSample(stop.first - minute, 5000, session = -1),
                stepSample(t.time, 5000, session = 2)
            ),
            recordedBefore = true
        )
        val segments = buildWithSteps(t, steps)

        assertTrue(segments.describe(), segments.any { it is TripSegment && it.mode == MovementMode.WALKING })
    }

    @Test
    fun 滞在の間の歩数のない短い徒歩は_乗り物にしない() {
        val t = Track(startTime = 0L)
        t.stay(30 * minute)
        t.move(4 * minute, 1.2, 10_000L)
        t.stay(30 * minute)
        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5000)), recordedBefore = true)

        val segments = buildWithSteps(t, steps)

        assertEquals(segments.describe(), buildWithSteps(t, null).describe(), segments.describe())
        assertTrue(segments.describe(), segments.none { it is TripSegment && it.mode != MovementMode.WALKING })
    }

    @Test
    fun 歩数のない短い徒歩とみなす長さと歩数の境目() {
        val limit = TimelineConfig.STEPLESS_WALK_MAX_DURATION_MS
        // 長さ: ちょうど5分までは見直し、5分を超えたら見直さない
        assertTrue(TimelineEngine.isSteplessWalk(limit, 0.0))
        assertFalse(TimelineEngine.isSteplessWalk(limit + 1, 0.0))
        assertFalse(TimelineEngine.isSteplessWalk(0L, 0.0))
        // 歩数: 1分あたり10歩未満なら見直し、ちょうど10歩なら見直さない（5分で50歩）
        assertTrue(TimelineEngine.isSteplessWalk(limit, 49.9))
        assertFalse(TimelineEngine.isSteplessWalk(limit, 50.0))
    }

    @Test
    fun 両隣が乗り物と自転車なら_長い方の手段にする() {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(15 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.move(4 * minute, 1.0, 10_000L, ActivityEntity.TYPE_WALKING)
        t.move(6 * minute, 5.0, 10_000L, ActivityEntity.TYPE_ON_BICYCLE)
        t.stay(20 * minute)
        // 前提: 歩数がなければ、車・徒歩・自転車に分かれる
        val without = buildWithSteps(t, null).filterIsInstance<TripSegment>().map { it.mode }
        assertTrue(without.toString(), MovementMode.WALKING in without && MovementMode.BICYCLE in without && MovementMode.VEHICLE in without)

        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5000)), recordedBefore = true)
        val segments = buildWithSteps(t, steps)
        val modes = segments.filterIsInstance<TripSegment>().map { it.mode }

        assertFalse(segments.describe(), MovementMode.WALKING in modes)
        assertTrue(segments.describe(), MovementMode.BICYCLE in modes)
        assertEquals(segments.describe(), MovementMode.VEHICLE, segments.filterIsInstance<TripSegment>().first().mode)
    }

    @Test
    fun 片側だけが乗り物の歩数のない短い徒歩も_乗り物の一部にする() {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(10 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.move(2 * minute, 1.0, 10_000L, ActivityEntity.TYPE_WALKING)
        t.stay(20 * minute)
        // 前提: 歩数がなければ、車のあとに徒歩が分かれる（到着の前後の数分）
        val without = buildWithSteps(t, null).filterIsInstance<TripSegment>()
        assertTrue(without.describe(), without.any { it.mode == MovementMode.WALKING })

        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5000)), recordedBefore = true)
        val segments = buildWithSteps(t, steps)

        assertTrue(segments.describe(), segments.none { it is TripSegment && it.mode == MovementMode.WALKING })
    }

    @Test
    fun 手で直した徒歩は_歩数がなくても前後の乗り物とつながない() {
        val (t, stop) = rideWithSlowStop()
        // 停車中の数分だけを自転車に直した
        val corrections = listOf(ModeCorrectionEntity(1, stop.first, stop.last, MovementMode.BICYCLE.name, 0L))
        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5003)), recordedBefore = true)

        val trips = withCorrections(t, steps, corrections).filterIsInstance<TripSegment>()

        // 直したのは数分だけなので、前後の車まで自転車にしない
        assertEquals(trips.describe(), listOf(MovementMode.VEHICLE, MovementMode.BICYCLE, MovementMode.VEHICLE), trips.map { it.mode })
        val bicycle = trips.single { it.mode == MovementMode.BICYCLE }
        assertTrue(trips.describe(), bicycle.durationMs <= 5 * minute)
    }

    @Test
    fun 隣の乗り物を手で直したときも_歩数のない徒歩をつながない() {
        val (t, stop) = rideWithSlowStop()
        val firstRide = buildWithSteps(t, null).filterIsInstance<TripSegment>().first()
        // 前の車の区間だけを自転車に直した
        val corrections = listOf(ModeCorrectionEntity(1, firstRide.startTime, firstRide.endTime, MovementMode.BICYCLE.name, 0L))
        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5003)), recordedBefore = true)

        val trips = withCorrections(t, steps, corrections).filterIsInstance<TripSegment>()

        // 徒歩は前の区間とつながず、直した手段は直した区間にだけ当たる
        assertEquals(trips.describe(), MovementMode.BICYCLE, trips.first().mode)
        assertTrue(trips.describe(), trips.first().endTime <= stop.first + minute)
        assertTrue(trips.describe(), trips.any { it.mode == MovementMode.WALKING })
    }

    @Test
    fun 修正が重ならない時間帯の歩数のない徒歩は_今までどおり乗り物の一部にする() {
        val (t, _) = rideWithSlowStop()
        // 移動のずっと後の別の時間帯の修正
        val corrections = listOf(ModeCorrectionEntity(1, t.time + hour, t.time + 2 * hour, MovementMode.BICYCLE.name, 0L))
        val steps = StepEvidence.of(listOf(stepSample(0L, 5000), stepSample(t.time, 5003)), recordedBefore = true)

        val trips = buildWithSteps(t, steps, corrections).filterIsInstance<TripSegment>()

        assertEquals(trips.describe(), listOf(MovementMode.VEHICLE), trips.map { it.mode })
    }

    // ---- HMM が歩数で残した短い徒歩が、後の処理で消えない ----

    /**
     * 車 → 降りて [walkMs] 歩く → 車（乗り換え。歩いた間だけ歩数が増える）
     *
     * ステップごとの暫定の手段は前後1分の速度で決めるので、徒歩と判定されるのは歩いた時間より約2分短い。
     */
    private fun transferWalk(walkMs: Long): Triple<Track, StepEvidence, LongRange> {
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(10 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        val walkStart = t.time
        t.move(walkMs, 1.3, 10_000L, ActivityEntity.TYPE_WALKING)
        val walkEnd = t.time
        t.move(10 * minute, 12.0, 10_000L, ActivityEntity.TYPE_IN_VEHICLE)
        t.stay(20 * minute)
        // 歩いた間に1分あたり110歩（10秒ごとに値が残る）。前後は増えない
        val samples = listOf(stepSample(0L, 5000)) +
            (walkStart..walkEnd step 10_000L).map { time -> stepSample(time, 5000 + (time - walkStart) * 110 / minute) } +
            stepSample(t.time, 5000 + (walkEnd - walkStart) * 110 / minute)
        return Triple(t, StepEvidence.of(samples, recordedBefore = true)!!, walkStart..walkEnd)
    }

    @Test
    fun 乗り換えで歩数のある短い徒歩は_最後まで徒歩として残る() {
        // 暫定の手段で徒歩になるのは約1分半（2分未満）。短くても、歩数で確かめられれば前後の車に吸収しない
        val (t, steps, walk) = transferWalk(180_000L)
        // 前提: 歩数がなければ、前後の車に吸収される
        val without = buildWithSteps(t, null).filterIsInstance<TripSegment>()
        assertEquals(without.describe(), listOf(MovementMode.VEHICLE), without.map { it.mode })

        val trips = buildWithSteps(t, steps).filterIsInstance<TripSegment>()

        assertEquals(trips.describe(), listOf(MovementMode.VEHICLE, MovementMode.WALKING, MovementMode.VEHICLE), trips.map { it.mode })
        val walking = trips[1]
        // 徒歩の区間は、歩いた時間の近くにある（判定の窓の分だけずれうる）
        assertTrue(trips.describe(), walking.startTime >= walk.first - minute && walking.endTime <= walk.last + minute)
    }

    @Test
    fun 位置の取れない地下鉄の区間は_その間のARで乗り物になる() {
        // 徒歩 → 地下鉄（15分、位置も粗い測位も気圧もない。ARは1分ごとに乗り物） → 徒歩
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        t.move(5 * minute, 1.3, 5_000L, ActivityEntity.TYPE_WALKING)
        val subwayStart = t.time
        while (t.time < subwayStart + 15 * minute) {
            t.time += minute
            t.east += 7.0 * 60
            t.activities += ActivityEntity(
                eventId = "e", detectedAt = t.time, receivedAt = t.time, savedAt = t.time,
                mostType = ActivityEntity.TYPE_IN_VEHICLE, mostConfidence = 80, source = ActivityEntity.SOURCE_AR_UPDATES
            )
        }
        val subwayEnd = t.time
        t.move(5 * minute, 1.3, 5_000L, ActivityEntity.TYPE_WALKING)
        t.stay(20 * minute)

        val trips = build(t).filterIsInstance<TripSegment>()
        val subway = trips.filter { it.startTime < subwayEnd && it.endTime > subwayStart }
            .maxByOrNull { minOf(it.endTime, subwayEnd) - maxOf(it.startTime, subwayStart) }!!
        // 空白の直後の徒歩の AR（前後90秒の窓では多数派）ではなく、空白の間の AR で決める。
        // 速度（約7m/s）だけなら自転車になる
        assertEquals(trips.describe(), MovementMode.VEHICLE, subway.mode)
        assertTrue(trips.describe(), subway.endTime - subway.startTime >= 14 * minute)
    }

    @Test
    fun 走り出しの位置が取れない電車は_空白の平均の速さで自転車にしない() {
        // 滞在 → 電車（最初の13分は位置が取れず、ARも「静止」だけ。その後5分は約18m/sで10秒ごとに位置が取れる） → 徒歩 → 滞在。
        // 空白を直線で結ぶと平均約6.5m/sで、空白の直後の前後1分の速度分布では空白のステップが重く、速さだけなら自転車になる
        val t = Track(startTime = 0L)
        t.stay(20 * minute)
        val gapStart = t.time
        for (offset in listOf(4 * minute, 9 * minute)) {
            t.activities += ActivityEntity(
                eventId = "e", detectedAt = gapStart + offset, receivedAt = gapStart + offset, savedAt = gapStart + offset,
                mostType = ActivityEntity.TYPE_STILL, mostConfidence = 80, source = ActivityEntity.SOURCE_AR_UPDATES
            )
        }
        t.time += 13 * minute
        t.east += 6.5 * 13 * 60
        t.move(5 * minute, 18.0, 10_000L)
        val trainEnd = t.time
        t.move(3 * minute, 1.3, 5_000L, ActivityEntity.TYPE_WALKING)
        t.stay(20 * minute)

        val trips = build(t).filterIsInstance<TripSegment>()
        assertTrue(trips.describe(), trips.none { it.mode == MovementMode.BICYCLE })
        val train = trips.first { it.mode == MovementMode.VEHICLE }
        assertTrue(trips.describe(), train.startTime <= gapStart && train.endTime >= trainEnd - minute)
    }

    @Test
    fun `日付変更線の両側にぶれる静止点は一つの滞在になる`() {
        val points = (0..12).map { i ->
            LocationEntity(
                fixTime = i * 60_000L, receivedAt = i * 60_000L, savedAt = i * 60_000L,
                latitude = 0.1, longitude = if (i % 2 == 0) 179.99998 else -179.99998,
                accuracy = 10f, speed = 0f, provider = LocationEntity.PROVIDER_GPS
            )
        }
        val stay = TimelineEngine.detectStays(points).single()
        assertEquals(0, stay.startIdx)
        assertEquals(points.lastIndex, stay.endIdx)
        assertTrue(GeoMath.distance(stay.lat, stay.lon, 0.1, 180.0) < 3.0)
    }

}
