package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.timeline.VehicleKind.ROAD_VEHICLE
import com.harugon.trode.timeline.VehicleKind.TRAIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 同じ区間の移動からの推定: 1つずつの決まりと、根拠 → 推定 → 手直し・照合 → 根拠 の循環を何日も回したときのふるまい
 */
class SectionKindsTest {

    private val minute = 60_000L
    private val day = 24 * 60 * minute

    private val home = place(1)
    private val work = place(2)
    private val gym = place(3)

    private fun place(id: Long) = PlaceEntity(placeId = id, latitude = 35.0 + id, longitude = 139.0, radiusMeters = 50.0, createdAt = 0, updatedAt = 0)

    private fun visit(start: Long, end: Long, place: PlaceEntity?) =
        TimelineEntry(VisitSegment(start, end, 35.0, 139.0, 50.0, emptyList()), place)

    private fun trip(start: Long, minutes: Long, meters: Double, mode: MovementMode = MovementMode.VEHICLE) = TimelineEntry(
        TripSegment(start, start + minutes * minute, mode, emptyList(), meters, 1.0, 2.0)
    )

    /** 1日の通勤: [from] → 徒歩5分 → 乗り物（8:05から [minutes] 分・[meters]）→ 徒歩5分 → [to] */
    private inner class Commute(
        n: Int, val minutes: Long = 20, val meters: Double = 10_000.0, val from: PlaceEntity? = home, val to: PlaceEntity? = work
    ) {
        private val base = n * day
        val start = base + (8 * 60 + 5) * minute
        val end = start + minutes * minute
        val entries = listOf(
            visit(base, start - 5 * minute, from), trip(start - 5 * minute, 5, 400.0, MovementMode.WALKING),
            trip(start, minutes, meters), trip(end, 5, 400.0, MovementMode.WALKING), visit(end + 5 * minute, base + 18 * 60 * minute, to)
        )

        fun mapped(kind: VehicleKind?) = TripRouteEntity(startTime = start, endTime = end, kind = kind?.name, names = "", checkedAt = end)
        fun corrected(kind: VehicleKind) = VehicleKindCorrectionEntity(startTime = start, endTime = end, kind = kind.name, createdAt = end)
    }

    private fun kinds(days: List<Commute>, routes: List<TripRouteEntity> = emptyList(), corrections: List<VehicleKindCorrectionEntity> = emptyList()) =
        SectionKinds(days.flatMap { SectionKinds.tripsOf(it.entries) }, routes, corrections)

    private fun SectionKinds.of(commute: Commute): SectionEstimate? = estimates(commute.entries)[commute.start]

    // ============================================================
    // 推定するとき・しないとき
    // ============================================================

    @Test
    fun `調べた1日の結果を、開かなかった前の日にも後の日にも使い回す`() {
        val checked = Commute(11)
        val sections = kinds(listOf(checked), listOf(checked.mapped(TRAIN)))

        for (n in listOf(6, 10, 12, 40)) {
            val estimate = sections.of(Commute(n))!!
            assertEquals(TRAIN, estimate.kind)
            assertEquals(checked.start, estimate.evidenceStart)
            assertEquals(1, estimate.count)
            assertEquals(0, estimate.corrected)
            assertFalse(estimate.settled)
        }
        // 徒歩には付けない
        assertEquals(setOf(Commute(10).start), sections.estimates(Commute(10).entries).keys)
    }

    @Test
    fun `場所か向きが違う・距離か時間が大きく違う・時期が離れた移動には使わない`() {
        val checked = Commute(1)
        val sections = kinds(listOf(checked), listOf(checked.mapped(TRAIN)))

        assertNull(sections.of(Commute(2, to = gym)))
        assertNull(sections.of(Commute(2, from = work, to = home)))
        assertNull(sections.of(Commute(2, meters = 13_000.0)))
        assertNull(sections.of(Commute(2, minutes = 35)))
        assertNull(sections.of(Commute(200)))
        assertEquals(TRAIN, sections.of(Commute(2, meters = 11_500.0, minutes = 27))!!.kind)
    }

    @Test
    fun `前後の場所が分からない移動は、根拠にも推定の相手にもしない`() {
        val unknown = Commute(1, from = null)
        assertTrue(kinds(listOf(unknown), listOf(unknown.mapped(TRAIN))).isEmpty)
        val checked = Commute(1)
        val sections = kinds(listOf(checked), listOf(checked.mapped(TRAIN)))
        assertNull(sections.of(Commute(2, to = null)))

        // 間に記録なしがあれば、どこから来たか分からない
        val c = Commute(2)
        val gap = listOf(c.entries[0], TimelineEntry(GapSegment(c.start - 5 * minute, c.start))) + c.entries.drop(2)
        assertTrue(sections.estimates(gap).isEmpty())
        // まだ着いていない（続いている）移動も、行き先が分からない
        assertTrue(sections.estimates(c.entries.take(3)).isEmpty())
    }

    @Test
    fun `地下などで推定した移動には付けず、根拠にもしないが、何回目の乗り物かには数える`() {
        fun day(n: Int, underground: Boolean) = Commute(n).let { c ->
            c.entries.flatMap { e ->
                val ride = e.segment as? TripSegment
                if (ride?.mode != MovementMode.VEHICLE) listOf(e)
                // 地下鉄 → 徒歩 → 電車
                else listOf(
                    TimelineEntry(ride.copy(endTime = c.start + 8 * minute, distanceMeters = 4_000.0, inference = TripInference.UNDERGROUND.takeIf { underground })),
                    trip(c.start + 8 * minute, 2, 100.0, MovementMode.WALKING),
                    TimelineEntry(ride.copy(startTime = c.start + 10 * minute, distanceMeters = 6_000.0))
                )
            }
        }
        fun route(n: Int, from: Long, to: Long, kind: VehicleKind) =
            TripRouteEntity(startTime = Commute(n).start + from * minute, endTime = Commute(n).start + to * minute, kind = kind.name, names = "", checkedAt = 1)
        val sections = SectionKinds(
            SectionKinds.tripsOf(day(10, underground = false)), listOf(route(10, 0, 8, TRAIN), route(10, 10, 20, TRAIN)), emptyList()
        )
        val start = Commute(11).start
        assertEquals(setOf(start, start + 10 * minute), sections.estimates(day(11, underground = false)).keys)
        // タイムラインは「乗り物（推定）」のままなので、履歴の検索でも電車に数えない。あとの電車は2回目の乗り物のまま
        assertEquals(setOf(start + 10 * minute), sections.estimates(day(11, underground = true)).keys)
    }

    @Test
    fun `駅まで車、そこから電車の移動で、車と電車を取り違えない`() {
        fun entries(n: Int): List<TimelineEntry> {
            val t = n * day
            return listOf(
                visit(t, t + 60 * minute, home), trip(t + 60 * minute, 20, 9_000.0), trip(t + 80 * minute, 3, 100.0, MovementMode.WALKING),
                trip(t + 83 * minute, 20, 9_500.0), visit(t + 103 * minute, t + 600 * minute, work)
            )
        }
        fun route(entry: TimelineEntry, kind: VehicleKind) =
            TripRouteEntity(startTime = entry.segment.startTime, endTime = entry.segment.endTime, kind = kind.name, names = "", checkedAt = 0)
        val known = entries(1)
        val sections = SectionKinds(SectionKinds.tripsOf(known), listOf(route(known[1], ROAD_VEHICLE), route(known[3], TRAIN)), emptyList())

        assertEquals(listOf(ROAD_VEHICLE, TRAIN), sections.estimates(entries(2)).toSortedMap().values.map { it.kind })
        // 乗った回数が違う日（まるごと車で行った日など）には使わない
        assertNull(sections.of(Commute(2, meters = 9_200.0)))
    }

    @Test
    fun `決めきれなかった結果は根拠にしないが、決めきれなかった移動も推定する`() {
        val undecided = Commute(1)
        assertTrue(kinds(listOf(undecided), listOf(undecided.mapped(null))).isEmpty)

        val checked = Commute(2)
        val sections = kinds(listOf(undecided, checked), listOf(undecided.mapped(null), checked.mapped(TRAIN)))
        assertEquals(TRAIN, sections.of(undecided)!!.kind)
    }

    // ============================================================
    // 手直しと地図の食い違い
    // ============================================================

    @Test
    fun `手直しは1回で次の日から効く`() {
        val fixed = Commute(1)
        val estimate = kinds(listOf(fixed), corrections = listOf(fixed.corrected(ROAD_VEHICLE))).of(Commute(2))!!
        assertEquals(ROAD_VEHICLE, estimate.kind)
        assertEquals(1, estimate.corrected)
    }

    @Test
    fun `地図の古い間違いが1つ残っていても、手直しを採る`() {
        val mistaken = Commute(1)
        val fixed = Commute(50)
        assertEquals(TRAIN, kinds(listOf(mistaken, fixed), listOf(mistaken.mapped(ROAD_VEHICLE)), listOf(fixed.corrected(TRAIN))).of(Commute(51))!!.kind)
        // 手直しどうしが食い違うなら、どちらとも言わない
        val both = kinds(listOf(mistaken, fixed), corrections = listOf(mistaken.corrected(ROAD_VEHICLE), fixed.corrected(TRAIN)))
        assertNull(both.of(Commute(51)))
    }

    @Test
    fun `地図の結果を打ち消したら、その区間の地図の同じ結果も信じない`() {
        val days = (1..6).map { Commute(it) }
        // 線路沿いの道なので、地図はいつも電車と答える。6日目に車だと直した
        val sections = kinds(days, days.map { it.mapped(TRAIN) }, listOf(days.last().corrected(ROAD_VEHICLE)))
        assertEquals(ROAD_VEHICLE, sections.of(Commute(7))!!.kind)
        assertEquals(1, sections.of(Commute(7))!!.count)
    }

    @Test
    fun `一日だけの例外は、次の日を間違えず、確かめればすぐ元に戻る`() {
        val trains = (1..5).map { Commute(it) }
        val car = Commute(6)
        val before = kinds(trains + car, trains.map { it.mapped(TRAIN) }, listOf(car.corrected(ROAD_VEHICLE)))
        // 昨日は車だった。電車とも車とも言わず、地図に確かめてもらう
        assertNull(before.of(Commute(7)))

        val checked = Commute(7)
        val after = kinds(trains + car + checked, (trains + checked).map { it.mapped(TRAIN) }, listOf(car.corrected(ROAD_VEHICLE)))
        assertEquals(TRAIN, after.of(Commute(8))!!.kind)
        assertEquals(4, after.of(Commute(8))!!.count)
        // 例外が混ざっている間は、地図への問い合わせを省かない
        assertFalse(after.of(Commute(8))!!.settled)
    }

    @Test
    fun `電車の日と車の日で時間が違えば、それぞれに推定する`() {
        val train = Commute(1, minutes = 15)
        val car = Commute(2, minutes = 35)
        val sections = kinds(listOf(train, car), listOf(train.mapped(TRAIN), car.mapped(ROAD_VEHICLE)))
        assertEquals(TRAIN, sections.of(Commute(3, minutes = 16))!!.kind)
        assertEquals(ROAD_VEHICLE, sections.of(Commute(3, minutes = 33))!!.kind)
    }

    // ============================================================
    // 問い合わせを省く
    // ============================================================

    @Test
    fun `問い合わせを省くのは、最近の根拠が3回そろい、距離も時間もほとんど同じときだけ`() {
        val days = (1..3).map { Commute(it) }
        val sections = kinds(days, days.map { it.mapped(TRAIN) })
        assertTrue(sections.of(Commute(4))!!.settled)
        assertFalse(kinds(days.take(2), days.take(2).map { it.mapped(TRAIN) }).of(Commute(4))!!.settled)
        // 1週間は省き、それより間が空いたら確かめ直す
        assertTrue(sections.of(Commute(10))!!.settled)
        assertFalse(sections.of(Commute(11))!!.settled)
        // 推定はできるくらい似ていても、いつもと違う移動（車で通った日かもしれない）は確かめる
        assertFalse(sections.of(Commute(4, minutes = 28))!!.settled)
        assertFalse(sections.of(Commute(4, meters = 11_800.0))!!.settled)
    }

    // ============================================================
    // 循環を何日も回す
    // ============================================================

    /**
     * アプリの循環のまね: 毎日の移動を画面で開き、推定が十分でなければ地図に問い合わせ、表示が違えば直す
     *
     * @property wrong 実際と違う乗り物を出した日
     */
    private inner class Loop(val truth: (Int) -> VehicleKind, val map: (Int) -> VehicleKind?, val fix: Boolean = true, val open: (Int) -> Boolean = { true }) {
        val days = mutableListOf<Commute>()
        val routes = mutableListOf<TripRouteEntity>()
        val corrections = mutableListOf<VehicleKindCorrectionEntity>()
        val asked = mutableListOf<Int>()
        val wrong = mutableListOf<Int>()
        val shown = mutableMapOf<Int, VehicleKind?>()

        fun run(count: Int) = apply {
            for (n in 1..count) {
                val commute = Commute(n)
                val estimate = kinds(days, routes, corrections).of(commute)
                days += commute
                var found: VehicleKind? = null
                if (open(n) && estimate?.settled != true) {
                    asked += n
                    found = map(n)
                    routes += commute.mapped(found)
                }
                shown[n] = found ?: estimate?.kind
                if (shown[n] != null && shown[n] != truth(n)) {
                    wrong += n
                    if (fix && open(n)) corrections += commute.corrected(truth(n))
                }
            }
        }
    }

    @Test
    fun `着く場所しだいで推定で足りる移動は、着くまで問い合わせを待つ`() {
        val days = (7..9).map { Commute(it) }
        val sections = kinds(days, days.map { it.mapped(TRAIN) })
        val today = Commute(10)
        fun withheld(entries: List<TimelineEntry>, isOver: Boolean = false) = sections.withheld(entries, isOver)

        // 電車を降りて歩いている間・着いたばかりで場所が決まっていない間は待ち、会社に着けば推定で足りる
        assertEquals(setOf(today.start), withheld(today.entries.dropLast(1)))
        assertEquals(setOf(today.start), withheld(today.entries.dropLast(1) + visit(today.end + 5 * minute, today.end + 6 * minute, null)))
        assertEquals(setOf(today.start), withheld(today.entries))
        // 別の場所に着いた・記録が途切れた・その日が終わったら、待たずに問い合わせる
        assertEquals(emptySet<Long>(), withheld(Commute(10, to = gym).entries))
        assertEquals(emptySet<Long>(), withheld(today.entries.dropLast(1) + TimelineEntry(GapSegment(today.end + 5 * minute, today.end + 60 * minute))))
        assertEquals(emptySet<Long>(), withheld(today.entries.dropLast(1), isOver = true))
        // どこに着いても推定で足りない移動は、着くのを待たない（別の場所から・距離や時間が違う・根拠が足りない）
        assertEquals(emptySet<Long>(), withheld(Commute(10, from = gym).entries.dropLast(1)))
        assertEquals(emptySet<Long>(), withheld(Commute(10, meters = 14_000.0).entries.dropLast(1)))
        assertEquals(emptySet<Long>(), withheld(Commute(10, minutes = 35).entries.dropLast(1)))
        assertEquals(emptySet<Long>(), kinds(days.take(2), days.take(2).map { it.mapped(TRAIN) }).withheld(today.entries.dropLast(1), false))
    }

    @Test
    fun `毎日の電車通勤は、問い合わせを大きく減らしても表示が途切れず、確かめるのをやめない`() {
        val loop = Loop(truth = { TRAIN }, map = { TRAIN }).run(90)
        assertTrue(loop.shown.values.all { it == TRAIN })
        // 90回の移動で13回。はじめの3回のあとは、8日に1回ずつ確かめ続ける
        assertEquals(listOf(1, 2, 3, 11, 19, 27, 35, 43, 51, 59, 67, 75, 83), loop.asked)
    }

    @Test
    fun `一度の間違いを直さずに放っておいても、推定が推定を呼んで強まらない`() {
        // 地図が1日目だけ間違え、あとは決めきれない。推定は1つの根拠のまま増えず、時期が離れれば消える
        val loop = Loop(truth = { TRAIN }, map = { if (it == 1) ROAD_VEHICLE else null }, fix = false).run(220)
        assertEquals(1, loop.routes.count { it.kind != null })
        val sections = kinds(loop.days, loop.routes)
        assertEquals(1, sections.of(Commute(100))!!.count)
        assertFalse(sections.of(Commute(100))!!.settled)
        assertNull(sections.of(Commute(221)))
        // 1回直せば、その日から正しくなる
        val fixed = kinds(loop.days, loop.routes, listOf(loop.days[99].corrected(TRAIN)))
        assertEquals(TRAIN, fixed.of(Commute(101))!!.kind)
    }

    @Test
    fun `地図がいつも間違える区間は、1回直せば、もう間違えない`() {
        val loop = Loop(truth = { ROAD_VEHICLE }, map = { TRAIN }).run(1)
        assertEquals(listOf(1), loop.wrong)
        // 開かなかった日も、直した結果から車と推定する
        val sections = kinds(loop.days, loop.routes, loop.corrections)
        assertTrue((2..30).all { sections.of(Commute(it))!!.kind == ROAD_VEHICLE })
    }

    @Test
    fun `電車通勤から車通勤に変わったら、手で直さなくても1週間のうちに気づき、また間違えることはない`() {
        // 距離も時間も電車とまったく同じ、いちばん気づきにくい場合を、切り替えの日をずらしてすべて試す
        for (change in 4..30) {
            val truth = { n: Int -> if (n < change) TRAIN else ROAD_VEHICLE }
            val loop = Loop(truth, map = truth, fix = false).run(80)
            assertTrue("$change 日目に変えたら ${loop.wrong} を間違えた", loop.wrong.all { it in change until change + 7 })
            assertEquals(ROAD_VEHICLE, loop.shown[80])
        }
        // 直せば、その次の日からもう間違えない
        val fixed = Loop({ if (it < 5) TRAIN else ROAD_VEHICLE }, map = { if (it < 5) TRAIN else ROAD_VEHICLE }).run(80)
        assertEquals(listOf(5), fixed.wrong)
        // 所要時間が変われば（多くの切り替えはこちら）、初日から地図で確かめるので間違えない
        val days = (1..5).map { Commute(it) }
        assertNull(kinds(days, days.map { it.mapped(TRAIN) }).of(Commute(6, minutes = 35)))
    }

    @Test
    fun `見分けのつかない例外の日は間違えるが、ほかの日には広がらない`() {
        // 10日に1回、電車とまったく同じ距離・時間で車を使う（推定では原理的に見分けられない）
        val truth = { n: Int -> if (n % 10 == 0) ROAD_VEHICLE else TRAIN }
        for (open in listOf<(Int) -> Boolean>({ true }, { it % 7 == 1 }, { it % 7 == 1 || it % 7 == 4 })) {
            val loop = Loop(truth, map = truth, open = open).run(120)
            assertTrue("${loop.wrong}", loop.wrong.all { it % 10 == 0 })
            assertTrue(loop.shown.values.count { it == null } <= 7)
        }
    }
}
