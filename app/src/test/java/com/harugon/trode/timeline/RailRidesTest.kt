package com.harugon.trode.timeline

import com.harugon.trode.data.local.ImportedSegmentEntity
import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.TripRouteEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.timeline.RailFixtures.Ride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 乗った路線のまとめと、ユーザーが決めたことの当てはめ */
class RailRidesTest {
    private val network = RailFixtures.network
    private val day = 24 * 60 * 60 * 1000L
    private val start = 1_780_000_000_000L

    private val enoden = Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉")
    private val subway = Ride("半蔵門線", "東京メトロ", "渋谷", "大手町")

    /** 判定を通さず、乗った区間を決める */
    private fun ridden(at: Long, vararg rides: Ride) =
        RailTripMatch(LocalDate.of(2026, 1, 1), at, at + 1_800_000, RailMatch(rides.map { RailLeg(RailFixtures.line(it.line, it.operator), RailFixtures.edges(it).toList(), it.from, it.to) }))

    private fun records(matches: List<RailTripMatch>, vararg decisions: RailDecisionEntity) = RailRides.records(network, matches, decisions.toList())
    private fun decision(id: Long, at: RailTripMatch, accepted: Boolean, route: String) = RailDecisionEntity(id, at.start, at.end, accepted, route, id)

    private fun subwayRides() = RailFixtures.matches(
        RailFixtures.day(start to listOf(subway), start + day to listOf(subway), start + 2 * day to listOf(Ride("半蔵門線", "東京メトロ", "大手町", "渋谷")), kmh = 30.0, hidden = true)
    )

    @Test
    fun 端から端まで乗った路線は完乗になる() {
        val line = records(RailFixtures.matches(RailFixtures.day(start to listOf(enoden)))).lines.single()
        assertEquals("江ノ島電鉄線", line.line.name)
        assertTrue(line.complete)
        assertEquals(line.totalMeters, line.riddenMeters)
        assertEquals(1f, line.share)
    }

    @Test
    fun 複々線とスイッチバックのある路線も端から端までで完乗になる() {
        for (ride in listOf(
            Ride("小田原線", "小田急電鉄", "新宿", "小田原"), Ride("江ノ島線", "小田急電鉄", "相模大野", "片瀬江ノ島"),
            Ride("東海道新幹線", "JR東海", "東京", "新大阪"), Ride("井の頭線", "京王電鉄", "渋谷", "吉祥寺"), Ride("石北線", "JR北海道", "新旭川", "網走")
        )) {
            val line = records(listOf(ridden(start, ride))).lines.single()
            assertTrue(ride.line, line.complete)
            assertEquals(emptyList<RailSection>(), RailRides.rest(network, line.line.id, line.edges))
        }
    }

    @Test
    fun 短い駅間でも1つ残れば完乗にしない() {
        // 新宿三丁目〜新宿は約0.3km
        val line = records(listOf(ridden(start, Ride("丸ノ内線", "東京メトロ", "池袋", "新宿三丁目")), ridden(start + day, Ride("丸ノ内線", "東京メトロ", "新宿", "荻窪")))).lines.single()
        assertFalse(line.complete)
        assertEquals(setOf("新宿", "新宿三丁目"), RailRides.rest(network, line.line.id, line.edges).single().ends.toSet())
    }

    @Test
    fun 同じ区間は何度乗っても1回だけ数え乗った日は新しい順に並べる() {
        val part = Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "江ノ島")
        val result = records(listOf(ridden(start, part), ridden(start + day, part), ridden(start + 2 * day, Ride("江ノ島電鉄線", "江ノ島電鉄", "鎌倉", "長谷"))))
        val line = result.lines.single()
        assertEquals(RailFixtures.edges(part).sumOf { network.lengthOfEdge(it) } + RailFixtures.edges(Ride("江ノ島電鉄線", "江ノ島電鉄", "鎌倉", "長谷")).sumOf { network.lengthOfEdge(it) }, line.riddenMeters.toInt())
        assertEquals(listOf(start + 2 * day, start + day, start), line.rides.map { it.start })
        assertEquals(0, result.completed)
        assertEquals(listOf(setOf("藤沢", "江ノ島"), setOf("鎌倉", "長谷")), RailRides.sections(network, line.line.id, line.edges).map { it.ends.toSet() })
        assertEquals(setOf("江ノ島", "長谷"), RailRides.rest(network, line.line.id, line.edges).single().ends.toSet())
        // 知らせるのは、新しい区間が増えたいちばん新しい移動
        assertEquals(start + 2 * day, result.newest?.first?.start)
    }

    @Test
    fun 同じ区間の地下鉄は1回答えれば行きも帰りも決まる() {
        val rides = subwayRides()
        val before = records(rides)
        assertTrue(before.lines.isEmpty())
        val question = before.questions.single()
        assertEquals(3, question.rides.size)
        assertEquals(start + 2 * day, question.rides.first().start)

        val option = question.options.first { o -> o.legs.map { network.lines[it.line].name } == listOf("半蔵門線") }
        val after = records(rides, decision(1, rides.first(), true, RailRides.key(network, option)))
        assertTrue(after.questions.isEmpty())
        assertEquals(3, after.lines.single().rides.size)
        assertTrue(after.lines.single().rides.all { it.confirmed && it.decisionIds == listOf(1L) })
        // 自分で決めた移動を「自動で塗りました」とは知らせない
        assertNull(after.newest)
    }

    @Test
    fun 鉄道ではないとした区間は外した移動へ移り元に戻せる() {
        val rides = subwayRides()
        val question = records(rides).questions.single()
        val rejected = records(rides, decision(1, rides.last(), false, question.key))
        assertTrue(rejected.questions.isEmpty() && rejected.lines.isEmpty())
        assertEquals(3, rejected.rejections.single().count)
        assertEquals(listOf(1L), rejected.rejections.single().decisionIds)
        assertEquals(1, records(rides).questions.size)
    }

    @Test
    fun 自動で塗った移動を1回だけ外してもほかの日の同じ区間は残る() {
        val rides = listOf(ridden(start, enoden), ridden(start + day, enoden))
        val result = records(rides, decision(1, rides.last(), false, ""))
        assertEquals(listOf(start), result.lines.single().rides.map { it.start })
        assertEquals(start + day, result.rejections.single().ride.start)
        // 記録を消して時刻がずれた移動には当てはめない
        val moved = RailTripMatch(rides.last().date, start + 5 * day, start + 5 * day + 1_800_000, rides.last().match)
        assertEquals(1, records(listOf(moved), decision(1, rides.last(), false, "")).lines.size)
    }

    @Test
    fun あとから決めたほうを使う() {
        val rides = subwayRides()
        val question = records(rides).questions.single()
        val key = RailRides.key(network, question.options.first())
        assertEquals(1, records(rides, decision(1, rides.first(), false, question.key), decision(2, rides.first(), true, key)).lines.size)
        assertEquals(0, records(rides, decision(1, rides.first(), true, key), decision(2, rides.first(), false, question.key)).lines.size)
    }

    @Test
    fun 同じ呼び方の道のりは会社名か区間で見分ける() {
        fun option(vararg rides: Ride) = RailOption(ridden(start, *rides).match.legs)
        assertEquals(listOf("半蔵門線", "江ノ島電鉄線"), RailRides.labels(network, listOf(option(subway), option(enoden))))
        assertEquals(
            listOf("東京メトロ 東西線", "札幌市 東西線"),
            RailRides.labels(network, listOf(option(Ride("東西線", "東京メトロ", "中野", "大手町")), option(Ride("東西線", "札幌市", "宮の沢", "大通"))))
        )
        assertEquals(
            listOf("半蔵門線（渋谷 → 大手町）", "半蔵門線（渋谷 → 九段下）"),
            RailRides.labels(network, listOf(option(subway), option(Ride("半蔵門線", "東京メトロ", "渋谷", "九段下"))))
        )
    }

    @Test
    fun 電車か車かは手直しと地図との照合と取り込み元の順に使う() {
        fun correction(kind: VehicleKind) = VehicleKindCorrectionEntity(startTime = start, endTime = start + 1000, kind = kind.name, createdAt = 0)
        fun route(kind: VehicleKind) = TripRouteEntity(startTime = start, endTime = start + 1000, kind = kind.name, names = "", checkedAt = 0)
        fun imported(type: String) = ImportedSegmentEntity(source = "GOOGLE_TIMELINE", kind = "TRIP", startTime = start, endTime = start + 1000, sourceType = type, importedAt = 0)
        fun known(
            routes: List<TripRouteEntity> = emptyList(), corrections: List<VehicleKindCorrectionEntity> = emptyList(), imported: List<ImportedSegmentEntity> = emptyList()
        ) = VehicleKinds(routes, corrections, imported).of(start, start + 1000)
        assertEquals(RailMatcher.Known.UNKNOWN, known())
        assertEquals(RailMatcher.Known.TRAIN, known(imported = listOf(imported("IN_TRAIN"))))
        assertEquals(RailMatcher.Known.TRAIN, known(imported = listOf(imported("IN_SUBWAY"))))
        assertEquals(RailMatcher.Known.NOT_TRAIN, known(imported = listOf(imported("IN_BUS"))))
        // 取り込んだ船を「車/電車」に直したら、取り込み元の種類は使わず、線路と照らし合わせる
        val ship = VehicleKinds(emptyList(), emptyList(), listOf(imported("IN_FERRY")))
        assertEquals(RailMatcher.Known.NOT_TRAIN, ship.of(start, start + 1000))
        assertEquals(RailMatcher.Known.UNKNOWN, ship.of(start, start + 1000, isModeCorrected = true))
        assertEquals(RailMatcher.Known.NOT_TRAIN, known(listOf(route(VehicleKind.ROAD_VEHICLE)), imported = listOf(imported("IN_TRAIN"))))
        assertEquals(RailMatcher.Known.TRAIN, known(listOf(route(VehicleKind.ROAD_VEHICLE)), listOf(correction(VehicleKind.TRAIN))))
    }
}
