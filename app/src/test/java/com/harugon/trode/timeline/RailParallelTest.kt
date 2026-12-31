package com.harugon.trode.timeline

import com.harugon.trode.data.local.RailDecisionEntity
import com.harugon.trode.data.local.VehicleKindCorrectionEntity
import com.harugon.trode.timeline.RailFixtures.Ride
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 別の路線が並んで走る区間の見分け方と、「正しい」「正しくない」からの学習 */
class RailParallelTest {
    private val network = RailFixtures.network
    private val day = 24 * 60 * 60 * 1000L
    private val start = 1_780_000_000_000L
    private val train = RailMatcher.Known.TRAIN

    private fun name(line: Int) = network.lines[line].let { "${it.operator} ${it.name}" }
    private fun lines(legs: List<RailLeg>) = legs.map { name(it.line) }.distinct()

    private fun trip(ride: Ride, shift: Pair<Double, Double> = 0.0 to 0.0, stops: Boolean = true) =
        RailTrip.of(RailFixtures.day(0L to listOf(ride), shift = shift, stops = stops)).single()

    /** 並んで走る路線どうし（一方に乗った移動が、もう一方の線路にも沿っている） */
    private val pairs = listOf(
        Ride("東海道線", "JR東日本", "川崎", "横浜") to "京浜急行電鉄 本線",
        Ride("本線", "京浜急行電鉄", "京急川崎", "横浜") to "JR東日本 東海道線",
        Ride("山陽線", "JR西日本", "明石", "垂水") to "山陽電気鉄道 本線",
        Ride("本線", "山陽電気鉄道", "山陽明石", "山陽垂水") to "JR西日本 山陽線",
        Ride("鹿児島線", "JR九州", "大牟田", "銀水") to "西日本鉄道 天神大牟田線",
        Ride("相模原線", "京王電鉄", "京王多摩センター", "京王永山") to "小田急電鉄 多摩線"
    )

    /** 8つの向きへ 20m ずつ */
    private val shifts = (0 until 8).map { i -> (i * Math.PI / 4).let { 20 * Math.cos(it) to 20 * Math.sin(it) } }

    @Test
    fun 位置がどちらへずれても並んで走る別の路線を黙って塗らない() {
        for ((ride, rival) in pairs) for (shift in shifts) {
            val match = RailMatcher(network).match(trip(ride, shift), train)
            val own = "${ride.operator} ${ride.line}"
            assertFalse("$own $shift → ${lines(match.legs)}", rival in lines(match.legs))
            // 塗らないなら、乗った路線を選択肢に出す
            if (match.legs.isEmpty()) assertTrue("$own $shift", match.options.any { own in lines(it.legs) })
        }
    }

    @Test
    fun 止まった駅が違えば近いほうの線路ではなく駅のある路線を選ぶ() {
        // 川崎〜横浜は、JR と京急が並び、途中の駅の場所が違う
        val ride = Ride("本線", "京浜急行電鉄", "京急川崎", "横浜")
        for (shift in shifts) assertEquals(listOf("京浜急行電鉄 本線"), lines(RailMatcher(network).match(trip(ride, shift), train).legs))
    }

    @Test
    fun 並んで走る路線がない区間は選択肢を増やさない() {
        val match = RailMatcher(network).match(trip(Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉")), train)
        assertEquals(listOf("江ノ島電鉄 江ノ島電鉄線"), lines(match.legs))
        assertTrue(match.options.isEmpty() && match.rivals.isEmpty())
    }

    @Test
    fun 通った道から離れていても両端の駅を結ぶ路線は選び直すときだけ選べる() {
        // 品川〜横浜の JR と京急は、途中で離れる
        val ride = Ride("東海道線", "JR東日本", "品川", "横浜")
        val m = RailTripMatch(java.time.LocalDate.of(2026, 1, 1), start, start + 900_000, RailMatcher(network).match(trip(ride), train))
        fun check(vararg decisions: RailDecisionEntity) = RailCheck.of(network, m, RailLearning(network, decisions.toList()))
        val auto = check()
        assertEquals("東海道線" to listOf("京浜急行電鉄本線"), auto.current to auto.choices.map { it.first })
        val verdicts = RailRides.wrong(network, RailOption(auto.ride.legs), auto.choices.single().second)
        val saved = verdicts.mapIndexed { i, v -> decision(i + 1L, start, v.accepted, v.route) }
        check(*saved.toTypedArray()).let { assertEquals("京浜急行電鉄本線" to true, it.current to it.confirmed) }
        // 「分からない」とだけ答えても、あとから選べる
        check(saved.first()).let { assertTrue(it.wrong && !it.removed); assertEquals(listOf("京浜急行電鉄本線"), it.choices.map { choice -> choice.first }) }

        // 鉄道かどうかを迷っているだけなら、離れた路線は選択肢に出さない
        val unsure = RailTripMatch(m.date, start, start + 900_000, RailMatch(emptyList(), listOf(RailOption(m.match.legs)), elsewhere = m.match.elsewhere))
        assertEquals(1, answer(unsure).options.size)
    }

    @Test
    fun 駅ではないところで何度も止まった移動は線路の真上でも電車と決めない() {
        val ride = Ride("江ノ島電鉄線", "江ノ島電鉄", "藤沢", "鎌倉")
        val trip = trip(ride, stops = false)
        val path = trip.paths.single()
        val nodes = network.edgesOf(RailFixtures.line(ride.line, ride.operator)).flatMap { listOf(network.startOf(it), network.endOf(it)) }.filter(network::isStation)
        val lights = (0 until path.size step 20).map { path.latitude(it) to path.longitude(it) }
            .filter { (lat, lon) -> nodes.all { GeoMath.distance(lat, lon, network.latitude(it), network.longitude(it)) > 420 } }
        // 駅の間が短い路線なので、駅から離れたところがなければ、遠くの交差点を足す
        val stops = lights + List(4) { path.latitude(0) + 0.01 * (it + 1) to path.longitude(0) }
        val car = RailTrip(trip.start, trip.end, trip.meters, trip.startLatitude, trip.startLongitude, trip.endLatitude, trip.endLongitude, false, trip.paths, stops)
        assertEquals(1, RailMatcher(network).match(trip, RailMatcher.Known.UNKNOWN).legs.size)
        val match = RailMatcher(network).match(car, RailMatcher.Known.UNKNOWN)
        assertTrue(match.legs.isEmpty() && match.options.isNotEmpty())
    }

    // ===== 学習 =====

    private val keikyu = Ride("本線", "京浜急行電鉄", "京急川崎", "横浜")
    private fun leg(ride: Ride) = RailLeg(RailFixtures.line(ride.line, ride.operator), RailFixtures.edges(ride).toList(), ride.from, ride.to)
    private val jrOption = RailOption(listOf(leg(Ride("東海道線", "JR東日本", "川崎", "横浜"))))
    private val keikyuOption = RailOption(listOf(leg(keikyu)))
    private val jr = RailRides.key(network, jrOption)
    private val kq = RailRides.key(network, keikyuOption)

    /** JR が自動で選ばれ、京急は [gap] だけ低い移動 */
    private fun match(at: Long, gap: Double) =
        RailTripMatch(java.time.LocalDate.of(2026, 1, 1), at, at + 900_000, RailMatch(jrOption.legs, rivals = listOf(keikyuOption.copy(score = -gap))))

    private fun decision(id: Long, at: Long, accepted: Boolean, route: String) = RailDecisionEntity(id, at, at + 900_000, accepted, route, id)
    private fun wrong(id: Long, at: Long, key: String) = decision(id, at, false, RailDecisionEntity.wrongLine(key))
    private fun answer(m: RailTripMatch, vararg decisions: RailDecisionEntity) = RailRides.answer(network, m, RailLearning(network, decisions.toList()))

    @Test
    fun 何も答えていなければ自動の路線を塗りほかの路線を選択肢に残す() {
        val ride = answer(match(start, 5.0)).ride!!
        assertEquals(listOf("JR東日本 東海道線"), lines(ride.legs))
        assertFalse(ride.confirmed)
        assertEquals(listOf("京浜急行電鉄 本線"), ride.alternatives.flatMap { lines(it.legs) })
    }

    @Test
    fun 違う路線を選び直すと同じ区間の次の移動もその路線になる() {
        val decisions = arrayOf(wrong(1, start, jr), decision(2, start, true, kq))
        val own = answer(match(start, 5.0), *decisions).ride!!
        assertEquals(listOf("京浜急行電鉄 本線"), lines(own.legs))
        // 消すと自動の判定に戻るよう、「正しくない」のほうも一緒に消せる
        assertEquals(setOf(1L, 2L), own.decisionIds.toSet())
        assertEquals(listOf("京浜急行電鉄 本線"), lines(answer(match(start + day, 5.0), *decisions).ride!!.legs))
        // 経路がはっきり JR なら、学んだ路線には引っぱられない（前に間違いとした路線なので、塗らずに確かめる）
        val other = answer(match(start + 2 * day, 11.5), *decisions)
        assertEquals(null, other.ride)
        assertEquals("JR東日本 東海道線", lines(other.options.first().legs).single())
    }

    @Test
    fun 重なる区間でも前に答えた路線を選びやすくする() {
        // 横浜までを京急と答えたあと、途中の駅までの移動
        val part = Ride("本線", "京浜急行電鉄", "京急川崎", "京急鶴見")
        val jrPart = Ride("東海道線", "JR東日本", "川崎", "鶴見")
        val m = RailTripMatch(
            java.time.LocalDate.of(2026, 1, 2), start + day, start + day + 900_000,
            RailMatch(emptyList(), listOf(RailOption(listOf(leg(jrPart))), RailOption(listOf(leg(part)), -1.0)), isRail = true)
        )
        assertEquals(2, answer(m).options.size)
        assertEquals(listOf("京浜急行電鉄 本線"), lines(answer(m, wrong(1, start, jr), decision(2, start, true, kq)).ride!!.legs))
    }

    @Test
    fun 正しいとした路線をあとから正しくないに変えられ取り消すと元に戻る() {
        val m = match(start, 5.0)
        val correct = decision(1, start, true, jr)
        assertTrue(answer(m, correct).ride!!.confirmed)
        val wrong = wrong(2, start, jr)
        val changed = answer(m, correct, wrong)
        assertEquals(null, changed.ride)
        assertEquals(listOf("京浜急行電鉄 本線"), changed.options.flatMap { lines(it.legs) })
        // もう一度「正しい」にする・「正しくない」を消す
        assertTrue(answer(m, correct, wrong, decision(3, start, true, jr)).ride!!.confirmed)
        assertTrue(answer(m, correct).ride!!.confirmed)
    }

    @Test
    fun 正しくないとした路線は同じ区間の次の移動でも黙って塗らない() {
        val next = answer(match(start + day, 11.0), wrong(1, start, jr))
        assertEquals(null, next.ride)
        assertTrue(next.options.isNotEmpty())
    }

    @Test
    fun 正しくないとしたあとで鉄道ではないと答えても前の路線を塗り直さない() {
        val decisions = arrayOf(wrong(1, start, jr), decision(2, start, false, jr))
        // 答えた移動も、同じ区間の次の移動も、外した移動に入る
        for (at in listOf(start, start + day)) answer(match(at, 5.0), *decisions).let {
            assertEquals(null, it.ride)
            assertTrue(it.options.isEmpty())
            assertEquals(listOf(2L), it.rejectedBy!!.second)
        }
    }

    @Test
    fun ほかに考えられる路線がなければ外した移動に入れて元に戻せる() {
        val m = RailTripMatch(java.time.LocalDate.of(2026, 1, 1), start, start + 900_000, RailMatch(jrOption.legs))
        val records = RailRides.records(network, listOf(m), listOf(wrong(7, start, jr)))
        assertTrue(records.lines.isEmpty() && records.questions.isEmpty())
        assertEquals(listOf(7L), records.rejections.single().decisionIds)
    }

    @Test
    fun 日によって違う路線に乗る区間は両方を正しいとしたら経路で決め近ければ確かめる() {
        val decisions = arrayOf(decision(1, start, true, jr), decision(2, start + day, true, kq))
        assertEquals(listOf("JR東日本 東海道線"), lines(answer(match(start + 2 * day, 5.0), *decisions).ride!!.legs))
        assertEquals(2, answer(match(start + 3 * day, 1.0), *decisions).options.size)
        // それぞれの日は、その日に答えた路線のまま
        assertEquals(listOf("京浜急行電鉄 本線"), lines(answer(match(start + day, 5.0), *decisions).ride!!.legs))
    }

    @Test
    fun 重なる区間に何度答えても1つの答えの重みを超えない() {
        // 同じ路線の、端の駅だけが違う区間
        val longer = RailRides.key(network, RailOption(listOf(leg(Ride("東海道線", "JR東日本", "品川", "横浜")))))
        val longerKq = RailRides.key(network, RailOption(listOf(leg(Ride("本線", "京浜急行電鉄", "品川", "横浜")))))
        val learning = RailLearning(
            network, listOf(wrong(1, start, jr), wrong(2, start + day, longer), decision(3, start, true, kq), decision(4, start + day, true, longerKq))
        )
        assertEquals(RailLearning.WEIGHT, learning.prior(keikyuOption), 1e-9)
        assertEquals(-RailLearning.WEIGHT, learning.prior(jrOption), 1e-9)
    }

    @Test
    fun 路線を選び直している移動は同じ区間のほかの移動と分けて聞く() {
        val ambiguous = { at: Long ->
            RailTripMatch(java.time.LocalDate.of(2026, 1, 1), at, at + 900_000, RailMatch(emptyList(), listOf(jrOption, keikyuOption.copy(score = -1.0)), isRail = true))
        }
        val questions = RailRides.records(network, listOf(ambiguous(start), ambiguous(start + day)), listOf(wrong(1, start, jr))).questions
        assertEquals(questions.size, questions.map { it.id }.distinct().size)
        assertTrue(questions.any { q -> q.rides.any { it.start == start } && q.options.none { "JR東日本 東海道線" in lines(it.legs) } })
    }

    private fun place(line: Int, station: String) = RailFixtures.station(line, station).let { network.latitude(it) to network.longitude(it) }
    private val kawasaki = place(jrOption.legs.single().line, "川崎")
    private val yokohama = place(jrOption.legs.single().line, "横浜")

    /** 京急川崎〜京急鶴見は確かで、横浜までは決めきれない移動 */
    private val part = Ride("本線", "京浜急行電鉄", "京急川崎", "京急鶴見")
    private val pk = RailRides.key(network, RailOption(listOf(leg(part))))
    private fun partial(at: Long, rivals: List<RailOption> = listOf(jrOption.copy(score = -5.0))) =
        RailTripMatch(java.time.LocalDate.of(2026, 1, 1), at, at + 900_000, RailMatch(listOf(leg(part)), listOf(keikyuOption), rivals), kawasaki, yokohama)

    @Test
    fun 一部だけ塗った路線を正しいとするとその区間は確かめたことになり残りの区間は聞き続ける() {
        val auto = answer(partial(start))
        assertFalse(auto.ride!!.confirmed)
        val correct = decision(1, start, true, RailRides.correct(network, RailOption(auto.ride!!.legs)).single().route)
        // 答えた移動も、同じ区間の次の移動も
        for (at in listOf(start, start + day)) answer(partial(at), correct).let {
            assertEquals(listOf(1L), it.ride!!.decisionIds)
            assertEquals(pk, RailRides.key(network, it.ride!!))
            assertEquals(listOf(kq), it.options.map { option -> RailRides.key(network, option) })
        }
        assertTrue(RailCheck.of(network, partial(start), RailLearning(network, listOf(correct))).confirmed)

        // 残りの区間にも乗ったと答えれば全体、乗っていないと答えれば一部のまま
        assertEquals(kq, RailRides.key(network, answer(partial(start), correct, decision(2, start, true, kq)).ride!!))
        answer(partial(start), correct, decision(2, start, false, kq)).let {
            assertEquals(pk to listOf(1L), RailRides.key(network, it.ride!!) to it.ride!!.decisionIds)
            assertTrue(it.options.isEmpty())
        }
        // 全体は正しくないとしても、正しいとした一部は塗ったまま
        for (rivals in listOf(emptyList(), listOf(jrOption.copy(score = -5.0)))) answer(partial(start, rivals), correct, wrong(2, start, kq)).let {
            assertEquals(pk to setOf(1L, 2L), RailRides.key(network, it.ride!!) to it.ride!!.decisionIds.toSet())
        }
        // 正しいとしたあとで、正しくないに変える
        assertEquals(null, answer(partial(start), correct, wrong(2, start, pk)).ride)
    }

    // ===== 画面に出す選択肢 =====

    @Test
    fun ほかの日に正しくないとした路線は候補が1つでも経由に残さない() {
        fun via(m: RailTripMatch, vararg decisions: RailDecisionEntity) = RailCheck.of(network, m, RailLearning(network, decisions.toList())).let { it.choices.size to it.via("地図の路線 経由") }
        val only = RailTripMatch(java.time.LocalDate.of(2026, 1, 2), start + day, start + day + 900_000, RailMatch(jrOption.legs))
        assertEquals(0 to "東海道線 経由", via(only))
        assertEquals(1 to null, via(only, wrong(1, start, jr)))
        assertEquals("一部だけ塗れる区間を正しくないとした", 1 to null, via(partial(start + day, emptyList()), wrong(1, start, pk)))
        // 鉄道かどうかだけを迷っているときは、地図との照合の名前を使う
        val unsure = RailTripMatch(java.time.LocalDate.of(2026, 1, 2), start + day, start + day + 900_000, RailMatch(emptyList(), listOf(jrOption)))
        assertEquals(1 to "地図の路線 経由", via(unsure))
    }

    @Test
    fun 乗った駅と降りた駅は移動の全体が分かるときだけ出す() {
        val whole = RailTripMatch(java.time.LocalDate.of(2026, 1, 1), start, start + 900_000, RailMatch(jrOption.legs), kawasaki, yokohama)
        fun span(m: RailTripMatch, vararg decisions: RailDecisionEntity) = RailCheck.of(network, m, RailLearning(network, decisions.toList())).span
        assertEquals("川崎 → 横浜", span(whole))
        assertEquals("移動の終わりが分からない", null, span(RailTripMatch(whole.date, whole.start, whole.end, whole.match, kawasaki)))
        // 途中の区間だけ塗れた移動では、その端を乗った駅・降りた駅とは言わない。残りにも乗ったと答えれば出す
        val correct = decision(1, start, true, pk)
        assertEquals(null, span(partial(start)))
        assertEquals(null, span(partial(start), correct))
        assertEquals("京急川崎 → 横浜", span(partial(start), correct, decision(2, start, true, kq)))
        // 路線を決めていない・正しくないとした
        assertEquals(null, span(RailTripMatch(whole.date, whole.start, whole.end, RailMatch(emptyList(), listOf(jrOption, keikyuOption)))))
        assertEquals(null, span(whole, wrong(1, start, jr)))
        // 片方の駅が分からない・同じ駅に戻った
        val leg = jrOption.legs.single()
        assertEquals(null, RailRides.ends(listOf(leg.copy(to = null))))
        assertEquals(null, RailRides.ends(listOf(leg.copy(to = leg.from))))
        assertEquals("川崎 → 鎌倉", RailRides.ends(listOf(leg, leg.copy(from = null, to = "鎌倉"))))
    }

    /** [ride] に乗り、経路の [cut] にあたる部分だけ、線路から北へ [north] メートルずれて記録された移動の、駅の表示（路線は決まることも確かめる） */
    private fun recordedSpan(ride: Ride, north: Int = 330, cut: (Double) -> Boolean): String? {
        val day = RailFixtures.day(start to listOf(ride))
        val path = day.paths.single()
        val moved = path.coordinates.copyOf().also { for (i in 0 until path.size) if (cut(i / (path.size - 1.0))) it[2 * i + 1] += north / 111_000.0 }
        val v = day.vehicles.single()
        val trip = MovementLines.VehicleTrip(v.startTime, v.endTime, v.meters, moved[1], moved[0], moved[moved.size - 1], moved[moved.size - 2], airborne = false)
        val kinds = VehicleKinds(emptyList(), listOf(VehicleKindCorrectionEntity(startTime = v.startTime, endTime = v.endTime, kind = VehicleKind.TRAIN.name, createdAt = 0)), emptyList())
        val match = RailFixtures.matches(MovementLines.Day(listOf(MovementPath(path.mode, moved, path.startTime, path.endTime)), listOf(trip)), kinds).single()
        assertTrue("$ride", match.match.legs.isNotEmpty() && match.match.options.isEmpty())
        return RailCheck.of(network, match, RailLearning(network, emptyList())).span
    }

    @Test
    fun 線路と合ったのが途中の駅の間だけなら乗った駅と降りた駅を出さない() {
        // 電車と分かっていれば、6割が線路の上なら路線は決まる。端が離れていると、合い始めた国立・東小金井などが端になる
        val chuo = Ride("中央線", "JR東日本", "立川", "三鷹")
        assertEquals("立川 → 三鷹", recordedSpan(chuo) { false })
        assertEquals(null, recordedSpan(chuo) { it < 0.17 })
        assertEquals(null, recordedSpan(chuo) { it > 0.75 })
        assertEquals(null, recordedSpan(chuo) { it < 0.17 || it > 0.83 })
        // 駅からも遠い
        assertEquals(null, recordedSpan(chuo, north = 700) { it < 0.17 })
        // 途中だけが離れていても、両端は分かる
        assertEquals("立川 → 三鷹", recordedSpan(chuo) { it in 0.4..0.6 })
        // 端が少し離れていても、駅までつながれば出す
        assertEquals("藤沢 → 国府津", recordedSpan(Ride("東海道線", "JR東日本", "藤沢", "国府津")) { it < 0.17 })
    }

    @Test
    fun 駅の間が短くても隣の駅を乗った駅とは言わない() {
        // 江ノ電の藤沢と石上は約600m しか離れていないので、どちらも移動の始まりのそばになることがある
        val leg = RailLeg(RailFixtures.line("江ノ島電鉄線", "江ノ島電鉄"), emptyList(), "藤沢", "鎌倉")
        fun at(name: String) = RailFixtures.station(leg.line, name).let { network.latitude(it) to network.longitude(it) }
        val (fujisawa, ishigami) = at("藤沢") to at("石上")
        fun reaches(share: Double, from: String): Boolean {
            val place = fujisawa.first + (ishigami.first - fujisawa.first) * share to fujisawa.second + (ishigami.second - fujisawa.second) * share
            return RailTripMatch(java.time.LocalDate.of(2026, 1, 1), start, start + 900_000, RailMatch(listOf(leg)), place, at("鎌倉")).reachesEnds(network, listOf(leg.copy(from = from)))
        }
        assertEquals(listOf(true, false), listOf(reaches(0.4, "藤沢"), reaches(0.4, "石上")))
        assertEquals(listOf(false, true), listOf(reaches(0.6, "藤沢"), reaches(0.6, "石上")))
    }

    @Test
    fun 自動で塗った移動は正しいと正しくないを付けられほかの路線を選べる() {
        fun check(vararg decisions: RailDecisionEntity) = RailCheck.of(network, match(start, 5.0), RailLearning(network, decisions.toList()))
        fun saved(id: Long, verdicts: List<RailVerdict>) = verdicts.mapIndexed { i, v -> decision(id + i, start, v.accepted, v.route) }.toTypedArray()

        val auto = check()
        assertEquals("東海道線", auto.current)
        assertFalse(auto.confirmed || auto.removed || auto.wrong)
        assertEquals(listOf("京浜急行電鉄本線"), auto.choices.map { it.first })

        val correct = saved(1, RailRides.correct(network, RailOption(auto.ride.legs)))
        assertTrue(check(*correct).confirmed)

        // 正しいとしたあとで、別の路線だったと直す
        val fixed = correct + saved(2, RailRides.wrong(network, RailOption(auto.ride.legs), auto.choices.single().second))
        check(*fixed).let {
            assertEquals("京浜急行電鉄本線", it.current)
            assertTrue(it.confirmed)
            // 直した移動でも、間違いとした路線は選択肢に戻さない
            assertTrue(it.choices.isEmpty())
        }
        // どの路線か分からなければ、残りの路線から選べる
        check(*correct, *saved(2, RailRides.wrong(network, RailOption(auto.ride.legs)))).let {
            assertEquals(null, it.current)
            assertTrue(it.wrong && !it.removed)
            assertEquals(listOf("京浜急行電鉄本線"), it.choices.map { choice -> choice.first })
        }
        check(*saved(1, RailRides.NOT_RAIL)).let {
            assertTrue(it.removed)
            assertEquals(listOf(1L), it.clearIds)
        }
    }
}
