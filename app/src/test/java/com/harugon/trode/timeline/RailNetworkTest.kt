package com.harugon.trode.timeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 同梱した線路の読み込みと、路線の長さ・道のり */
class RailNetworkTest {
    private val network = RailFixtures.network

    private fun km(name: String, operator: String) = network.lengthOf(RailFixtures.line(name, operator)) / 1000.0

    @Test
    fun 全国の路線と主な駅がそろっている() {
        assertEquals(595, network.lines.size)
        assertEquals(27_206.0, network.totalMeters / 1000.0, 50.0)
        for ((line, operator, station) in listOf(
            Triple("東北新幹線", "JR東日本", "仙台"), Triple("御堂筋線", "Osaka Metro", "梅田"), Triple("函館線", "JR北海道", "札幌"),
            Triple("鹿児島線", "JR九州", "博多"), Triple("予讃線", "JR四国", "松山"), Triple("名古屋本線", "名古屋鉄道", "名鉄名古屋")
        )) assertNotNull(RailFixtures.station(RailFixtures.line(line, operator), station))
        // 廃止された路線・貨物線だけの会社は入っていない
        assertTrue(network.lines.none { it.operator.contains("貨物") })
    }

    @Test
    fun 路線の長さは線路の本数によらず営業キロに近い() {
        // 上りと下り・急行線と緩行線・ホームの先の線を重ねて数えると、数%から2割長くなる
        for ((name, operator, official) in listOf(
            Triple("東海道新幹線", "JR東海", 515.4), Triple("山手線", "JR東日本", 20.6), Triple("江ノ島電鉄線", "江ノ島電鉄", 10.0),
            Triple("小田原線", "小田急電鉄", 82.5), Triple("江ノ島線", "小田急電鉄", 27.6), Triple("東横線", "東急電鉄", 24.2),
            Triple("京阪本線", "京阪電気鉄道", 49.3), Triple("石北線", "JR北海道", 234.0), Triple("海峡線", "JR北海道", 87.8),
            Triple("大阪環状線", "JR西日本", 21.7), Triple("高崎線", "JR東日本", 74.7), Triple("羽越線", "JR東日本", 271.7),
            Triple("日豊線", "JR九州", 462.6)
        )) assertEquals(name, official, km(name, operator), official * 0.03)
    }

    @Test
    fun 並んで走る別の線路に乗ったら同じ区間の数える線路に乗ったとみなす() {
        // 上越線の土合〜湯檜曽は、下り（ループと新清水トンネル）と上りが離れている
        val line = RailFixtures.line("上越線", "JR東日本")
        val all = (0 until network.edgeCount).filter { line in network.linesOf(it) }
        val counted = network.edgesOf(line).toSet()
        val others = all - counted
        assertTrue(others.isNotEmpty())
        assertTrue(others.any { network.counted(line, it).isNotEmpty() })
        for (edge in all) {
            assertTrue(network.counted(line, edge).all { it in counted })
            if (edge in counted) assertArrayEquals(intArrayOf(edge), network.counted(line, edge))
        }
    }

    @Test
    fun 数えない線路の置き換え先はどの路線でもその路線の数える線路になる() {
        for (edge in 0 until network.edgeCount) for (line in network.linesOf(edge)) {
            for (other in network.counted(line, edge)) assertArrayEquals(intArrayOf(other), network.counted(line, other))
        }
    }

    @Test
    fun 線路をたどった道のりと乗り換えが分かる() {
        val enoden = RailFixtures.line("江ノ島電鉄線", "江ノ島電鉄")
        val fujisawa = RailFixtures.station(enoden, "藤沢")
        val kamakura = RailFixtures.station(enoden, "鎌倉")
        val route = checkNotNull(network.route(fujisawa, kamakura, 20_000.0, enoden))
        assertEquals(10_000.0, route.meters, 300.0)
        assertEquals(15, route.nodes.count(network::isStation))
        assertNull(network.route(fujisawa, kamakura, 5_000.0, enoden))

        // 渋谷で半蔵門線から銀座線へ、ホームの違う駅を歩いて乗り換える
        val hanzomon = RailFixtures.station(RailFixtures.line("半蔵門線", "東京メトロ"), "半蔵門")
        val ginza = RailFixtures.station(RailFixtures.line("銀座線", "東京メトロ"), "外苑前")
        val change = checkNotNull(network.route(hanzomon, ginza, 20_000.0))
        assertTrue(change.edges.contains(-1))
    }

    @Test
    fun 近くの線路と駅を近い順に引ける() {
        val spots = network.near(35.6812, 139.7671, 300.0, 100) // 東京駅
        assertEquals(spots.sortedBy { it.distance }.map { it.edge }, spots.map { it.edge })
        assertTrue(spots.flatMap { network.linesOf(it.edge).toList() }.map { network.lines[it].name }.containsAll(listOf("東海道新幹線", "丸ノ内線")))
        assertTrue(network.stationsNear(35.6812, 139.7671, 300.0).all { network.stationName(it.first) != null && it.second <= 300.0 })
        assertTrue(network.near(34.9, 139.4, 300.0, 100).isEmpty()) // 相模湾
    }

    @Test
    fun 本線だけの名前には会社名を付ける() {
        assertEquals("京浜急行電鉄本線", network.lines.single { it.name == "本線" && it.operator == "京浜急行電鉄" }.title)
        assertEquals("東海道線", network.lines.first { it.name == "東海道線" }.title)
    }
}
