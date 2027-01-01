package com.harugon.trode.ask

import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.TimelineDayEntity
import com.harugon.trode.data.local.VisitEntity
import com.harugon.trode.timeline.ArrivalBand
import com.harugon.trode.timeline.DayIndex
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.NoteTags
import com.harugon.trode.timeline.PassName
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.VehicleKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** 条件に合う記録の数え方 */
class HistoryAnswersTest {
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val today = LocalDate.of(2026, 12, 24)
    private val hour = 3_600_000L

    private fun at(text: String, zone: ZoneId = tokyo) = LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()
    private fun place(id: Long, name: String, type: String? = null, category: String = PlaceEntity.CATEGORY_NONE, address: String? = null) =
        PlaceEntity(placeId = id, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, name = name, category = category, poiName = name, poiType = type, address = address, createdAt = 0, updatedAt = 0)

    private val dentist = place(1, "駅前歯科", "amenity=dentist")
    private val cafe = place(2, "喫茶ひなた", "amenity=cafe", address = "東京都渋谷区神南1-1")
    private val home = place(3, "自宅", category = PlaceEntity.CATEGORY_HOME)
    private val places = listOf(dentist, cafe, home)
    private var id = 0L

    private fun visit(place: PlaceEntity, from: String, to: String, zone: ZoneId = tokyo) =
        VisitEntity(visitId = ++id, placeId = place.placeId, startTime = at(from, zone), endTime = at(to, zone), latitude = 35.0, longitude = 139.0)

    private fun trip(from: String, to: String, name: PassName, dest: PlaceEntity? = null, meters: Double = 1000.0) =
        HistoryTrip(LocalDateTime.parse(from).toLocalDate(), at(from), at(to), name.mode, meters, name, dest)

    private fun records(
        visits: List<VisitEntity> = emptyList(), trips: List<HistoryTrip> = emptyList(), notes: List<NoteEntity> = emptyList(),
        zone: ZoneId = tokyo, days: List<TimelineDayEntity> = emptyList()
    ) = HistoryRecords(DayIndex(days, zone), places, visits, trips, notes)

    private fun answer(query: HistoryQuery, records: HistoryRecords, zone: ZoneId = tokyo) = HistoryAnswers.answer(query, records, today, zone)

    private fun period(first: String, last: String) = HistoryPeriod.of("期間", LocalDate.parse(first), LocalDate.parse(last))

    /** 0時で切った2行（訪問の表の形） */
    private fun overnight(place: PlaceEntity, from: String, midnight: String, to: String, zone: ZoneId = tokyo) = listOf(
        visit(place, from, midnight, zone).let { it.copy(endTime = it.endTime - 1) }, visit(place, midnight, to, zone)
    )

    @Test
    fun `0時で切れた滞在は、1回と数える`() {
        val rows = overnight(home, "2026-12-10T20:00", "2026-12-11T00:00", "2026-12-11T07:00")
        val answer = answer(HistoryQuery(category = PlaceEntity.CATEGORY_HOME, ask = HistoryAsk.COUNT), records(rows))
        assertEquals(1, answer.hits.size)
        assertEquals(11 * hour, answer.totalMs + 1)
    }

    @Test
    fun `期間・曜日をまたぐ滞在は、入る分だけを数える`() {
        val rows = overnight(home, "2026-12-11T20:00", "2026-12-12T00:00", "2026-12-12T07:00") // 金曜の夜から土曜の朝
        assertEquals(7 * hour, answer(HistoryQuery(period = period("2026-12-12", "2026-12-12")), records(rows)).totalMs)
        assertEquals(7 * hour, answer(HistoryQuery(weekdays = setOf(6, 7)), records(rows)).totalMs)
        assertTrue(answer(HistoryQuery(weekdays = setOf(1)), records(rows)).hits.isEmpty())
    }

    @Test
    fun `夏時間に変わる日は、その日の実際の長さで数える`() {
        val newYork = ZoneId.of("America/New_York")
        val rows = listOf(visit(home, "2026-03-08T00:00", "2026-03-09T00:00", newYork))
        assertEquals(23 * hour, answer(HistoryQuery(period = period("2026-03-08", "2026-03-08")), records(rows, zone = newYork), newYork).totalMs, 1)
    }

    private fun assertEquals(expected: Long, actual: Long, delta: Long) = assertTrue("$expected と $actual", kotlin.math.abs(expected - actual) <= delta)

    @Test
    fun `時間帯は、着いた時刻で決める`() {
        val rows = overnight(cafe, "2026-12-10T22:00", "2026-12-11T00:00", "2026-12-11T01:00") + visit(cafe, "2026-12-12T09:00", "2026-12-12T10:00")
        assertEquals(1, answer(HistoryQuery(bands = setOf(ArrivalBand.NIGHT)), records(rows)).hits.size)
        assertEquals("日付が変わった分を、深夜の訪問とは数えない", 0, answer(HistoryQuery(bands = setOf(ArrivalBand.LATE_NIGHT)), records(rows)).hits.size)
    }

    @Test
    fun `名前・住所・施設の種類で探す`() {
        val rows = listOf(visit(dentist, "2026-10-14T17:05", "2026-10-14T17:50"), visit(cafe, "2026-12-12T09:00", "2026-12-12T10:00"))
        fun names(query: HistoryQuery) = answer(query, records(rows)).hits.map { it.place?.name }
        assertEquals(listOf("駅前歯科"), names(HistoryQuery(words = listOf(HistoryWords.wordOf("歯医者")))))
        assertEquals(listOf("喫茶ひなた"), names(HistoryQuery(words = listOf(HistoryWord("渋谷")))))
        assertEquals(listOf("駅前歯科"), names(HistoryQuery(kind = PlaceKind.MEDICAL)))
        assertEquals(emptyList<String>(), names(HistoryQuery(words = listOf(HistoryWord("渋谷")), kind = PlaceKind.MEDICAL)))
    }

    /** 自動取得した施設（[poi]・[type]）と違う名前を、自分で付けた場所 */
    private fun renamed(name: String, poi: String?, type: String?) = place(9, name, type).copy(poiName = poi)

    private fun found(question: String, place: PlaceEntity, reply: String? = null): Boolean {
        val vocabulary = HistoryVocabulary(listOf(place))
        val query = if (reply == null) HistoryQuestionRules.read(question, vocabulary, today).query
        else HistoryPrompt.toQuestion(reply, question, vocabulary, today)!!.query
        val records = HistoryRecords(DayIndex(emptyList(), tokyo), listOf(place), listOf(visit(place, "2026-12-01T10:00", "2026-12-01T11:00")), emptyList(), emptyList())
        return HistoryAnswers.answer(query, records, today, tokyo).hits.isNotEmpty()
    }

    @Test
    fun `自分で付けた名前が歯科医院なら、自動取得した隣の店の種類が残っていても、歯医者で見つかる`() {
        val reply = """{"subject":"visit","answer":"latest","place":"歯医者","kind":"medical","base":"none","period":"最近"}"""
        val missed = mutableListOf<String>()
        for ((poi, type) in listOf(
            "見本マート 駅前店" to "openpoi:convenience_store", "喫茶みほん" to "amenity=cafe", "見本ビル" to "openplaces:services_and_business/office",
            "見本駐車場" to "amenity=parking", null to null, null to "shop=convenience"
        )) {
            val place = renamed("見本歯科医院", poi, type)
            for (question in listOf("最近の歯医者について", "最近の歯医者について教えて", "最近の歯医者", "最近歯医者に行ったのはいつ？", "歯科医院に関する記録", "病院に行った回数は？")) {
                if (!found(question, place)) missed += "$question（$type）"
                if ("歯医者" in question && !found(question, place, reply)) missed += "モデル: $question（$type）"
            }
        }
        assertEquals(emptyList<String>(), missed)
    }

    @Test
    fun `自動取得した施設と同じ名前なら、その種類を信じる`() {
        assertEquals("大学病院は、大学ではない", false, found("大学に行ったのはいつ？", renamed("見本大学病院", "見本大学病院", "amenity=hospital")))
        assertEquals(false, found("大学に行ったのはいつ？", renamed("見本大学病院", "見本大学病院 外来棟", "amenity=hospital")))
        assertTrue(found("病院に行ったのはいつ？", renamed("見本大学病院", "見本大学病院", "amenity=hospital")))
    }

    @Test
    fun `名前から種類が分からなければ、自動取得した施設の種類で探す`() {
        assertTrue(found("最後に外食したのはいつ？", renamed("いつもの店", "見本食堂", "amenity=restaurant")))
        assertTrue("名前に別の種類の言葉があっても、施設の種類でも見つかる", found("最後に外食したのはいつ？", renamed("公園前の店", "見本食堂", "amenity=restaurant")))
        assertEquals(false, found("最近の歯医者", renamed("いつもの店", "見本食堂", "amenity=restaurant")))
        assertEquals("動物園は、動物病院ではない", false, found("動物病院に行ったのはいつ？", renamed("見本動物園", "見本公園", "leisure=park")))
        assertTrue(found("動物病院に行ったのはいつ？", renamed("見本動物病院", "見本公園", "leisure=park")))
    }

    @Test
    fun `よく行く場所では、自宅と職場を除く`() {
        val rows = listOf(
            visit(home, "2026-12-01T00:00", "2026-12-01T08:00"), visit(home, "2026-12-02T00:00", "2026-12-02T08:00"),
            visit(cafe, "2026-12-01T09:00", "2026-12-01T10:00")
        )
        assertEquals(listOf("喫茶ひなた"), answer(HistoryQuery(ask = HistoryAsk.TOP_COUNT), records(rows)).ranks.map { it.place?.name })
        assertEquals("聞かれたら答える", 1, answer(HistoryQuery(ask = HistoryAsk.TOP_COUNT, category = PlaceEntity.CATEGORY_HOME), records(rows)).ranks.size)
        assertEquals("ほかの答え方では除かない", 3, answer(HistoryQuery(), records(rows)).hits.size)
    }

    @Test
    fun `よく行く場所に、種別で「その他」を選んだ場所は入れる`() {
        val other = place(4, "行きつけの店", category = PlaceEntity.CATEGORY_OTHER)
        val rows = listOf(
            visit(other, "2026-12-01T09:00", "2026-12-01T12:00"), visit(other, "2026-12-02T09:00", "2026-12-02T12:00"), visit(cafe, "2026-12-01T13:00", "2026-12-01T14:00"),
            visit(home, "2026-12-01T00:00", "2026-12-01T08:00")
        )
        val records = HistoryRecords(DayIndex(emptyList(), tokyo), places + other, rows, emptyList(), emptyList())
        for (ask in listOf(HistoryAsk.TOP_COUNT, HistoryAsk.TOP_DURATION)) {
            assertEquals(listOf("行きつけの店", "喫茶ひなた"), answer(HistoryQuery(ask = ask), records).ranks.map { it.place?.name })
        }
    }

    @Test
    fun `いちばん長くいた日は、0時をまたぐ滞在を日ごとに分けて比べる`() {
        // 22時〜翌7時（9時間）を前の日にまとめると、8時間いた日より長くなってしまう
        val rows = overnight(cafe, "2026-12-10T22:00", "2026-12-11T00:00", "2026-12-11T07:00") + visit(cafe, "2026-12-15T09:00", "2026-12-15T17:00")
        val ranks = answer(HistoryQuery(ask = HistoryAsk.TOP_DAY), records(rows)).ranks
        assertEquals(listOf(15, 11, 10), ranks.map { it.date?.dayOfMonth })
        assertEquals(listOf(8L, 7L, 2L), ranks.map { (it.durationMs + 1) / hour })
        assertEquals("回数は、分けても1回", 2, answer(HistoryQuery(ask = HistoryAsk.COUNT), records(rows)).hits.size)
    }

    @Test
    fun `0時をまたぐ移動は1回と数え、距離は日ごとに分ける`() {
        val trips = listOf(
            trip("2026-12-10T23:30", "2026-12-11T00:00", train, meters = 20_000.0).let { it.copy(end = it.end - 1) },
            trip("2026-12-11T00:00", "2026-12-11T00:20", vehicle, home, meters = 12_000.0),
            trip("2026-12-11T08:00", "2026-12-11T08:30", train, cafe, meters = 5_000.0)
        )
        val records = records(trips = trips)
        val count = answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.COUNT, mode = MovementMode.VEHICLE, vehicle = VehicleKind.TRAIN), records)
        assertEquals(2, count.hits.size)
        assertEquals("続きの分の種類が分からなくても、同じ1回", 0, count.unknownVehicles)
        assertEquals(37_000.0, count.totalMeters, 1e-6)
        assertEquals("行き先は、日付が変わってから着いた場所", listOf(home, cafe), count.hits.sortedBy { it.start }.map { it.place })
        assertEquals(12_000.0 + 5_000.0, answer(HistoryQuery(HistorySubject.TRIP, period = period("2026-12-11", "2026-12-11")), records).totalMeters, 1e-6)
        assertEquals(
            listOf(10 to 20_000.0, 11 to 17_000.0), answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.TOP_DAY), records).ranks.map { it.date?.dayOfMonth to it.meters }
        )
    }

    @Test
    fun `期間・曜日・日ごとの集計は、保存した日の日付で数える`() {
        // 東京の12月12日(土)として保存した日を、ニューヨークで聞く（今のタイムゾーンでは、朝の訪問が11日(金)の夜になる）
        val newYork = ZoneId.of("America/New_York")
        val saturday = LocalDate.of(2026, 12, 12)
        val range = com.harugon.trode.timeline.TimelineDay.of(saturday, tokyo)
        val saved = TimelineDayEntity(
            dayStart = range.start, dayEnd = range.end, localDate = saturday.toEpochDay(), zoneId = tokyo.id, engineVersion = 1, builtAt = 0,
            stayMinDurationMs = 0, maxAccuracyM = 0f, smoothing = true
        )
        val rows = listOf(visit(cafe, "2026-12-12T09:00", "2026-12-12T10:00"), visit(cafe, "2026-12-12T20:00", "2026-12-12T21:00"))
        val records = records(rows, zone = newYork, days = listOf(saved))
        assertEquals(2, answer(HistoryQuery(period = period("2026-12-12", "2026-12-12")), records, newYork).hits.size)
        assertTrue(answer(HistoryQuery(period = period("2026-12-11", "2026-12-11")), records, newYork).hits.isEmpty())
        assertEquals(2, answer(HistoryQuery(weekdays = setOf(6)), records, newYork).hits.size)
        assertEquals(listOf(saturday), answer(HistoryQuery(ask = HistoryAsk.TOP_DAY), records, newYork).ranks.map { it.date })
    }

    @Test
    fun `いちばん新しい日を聞かれたら、今年の回数も数える`() {
        val rows = listOf(
            visit(dentist, "2025-12-01T17:00", "2025-12-01T17:30"), visit(dentist, "2026-02-18T17:10", "2026-02-18T17:50"), visit(dentist, "2026-10-14T17:05", "2026-10-14T17:50")
        )
        val latest = answer(HistoryQuery(ask = HistoryAsk.LATEST, words = listOf(HistoryWord("歯科"))), records(rows))
        assertEquals(at("2026-10-14T17:05"), latest.hits.first().start)
        assertEquals(2, latest.thisYear)
        assertNull(answer(HistoryQuery(ask = HistoryAsk.LATEST, period = period("2025-01-01", "2025-12-31")), records(rows)).thisYear)
    }

    private val train = PassName("電車", MovementMode.VEHICLE, VehicleKind.TRAIN)
    private val vehicle = PassName("乗り物", MovementMode.VEHICLE)
    private val walk = PassName("徒歩", MovementMode.WALKING)

    @Test
    fun `種類の分からない乗り物は、数えずに伝える`() {
        val trips = listOf(trip("2026-12-01T08:00", "2026-12-01T08:30", train), trip("2026-12-02T08:00", "2026-12-02T08:30", vehicle), trip("2026-12-03T08:00", "2026-12-03T08:30", walk))
        val answer = answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.COUNT, mode = MovementMode.VEHICLE, vehicle = VehicleKind.TRAIN), records(trips = trips))
        assertEquals(1, answer.hits.size)
        assertEquals(1, answer.unknownVehicles)
        assertEquals("種類を決めない質問では断らない", 0, answer(HistoryQuery(HistorySubject.TRIP, mode = MovementMode.VEHICLE), records(trips = trips)).unknownVehicles)
    }

    @Test
    fun `移動の場所の条件は、行き先に当てはめる`() {
        val trips = listOf(trip("2026-12-01T08:00", "2026-12-01T08:30", walk, cafe), trip("2026-12-01T10:00", "2026-12-01T10:30", walk, home), trip("2026-12-02T10:00", "2026-12-02T10:30", walk))
        assertEquals(1, answer(HistoryQuery(HistorySubject.TRIP, words = listOf(HistoryWord("渋谷"))), records(trips = trips)).hits.size)
        assertEquals("いちばん歩いた日は、日の合計で決める", LocalDate.of(2026, 12, 1), answer(HistoryQuery(HistorySubject.TRIP, HistoryAsk.TOP_DAY), records(trips = trips)).ranks.first().date)
    }

    private fun note(target: String, tag: String, date: String? = null, visit: VisitEntity? = null, place: PlaceEntity? = null, text: String = "") = NoteEntity(
        noteId = ++id, target = target, localDate = date?.let { LocalDate.parse(it).toEpochDay() }, startTime = visit?.startTime ?: date?.let { at("${it}T00:00") },
        endTime = visit?.endTime ?: date?.let { at("${it}T23:59") }, placeId = place?.placeId, text = text, tags = NoteTags.encode(listOf(tag)), createdAt = 0, updatedAt = 0
    )

    @Test
    fun `タグは、訪問・その日・その場所のどのメモに付けたものでも効く`() {
        val rows = listOf(
            visit(cafe, "2026-12-01T09:00", "2026-12-01T10:00"), visit(cafe, "2026-12-05T09:00", "2026-12-05T10:00"),
            visit(dentist, "2026-12-08T09:00", "2026-12-08T10:00"), visit(dentist, "2026-12-09T09:00", "2026-12-09T10:00")
        )
        fun days(notes: List<NoteEntity>) = answer(HistoryQuery(tags = listOf("旅行")), records(rows, notes = notes)).hits.map { it.date.dayOfMonth }
        assertEquals(listOf(5), days(listOf(note(NoteEntity.VISIT, "旅行", "2026-12-05", rows[1], cafe))))
        assertEquals(listOf(8), days(listOf(note(NoteEntity.DAY, "旅行", "2026-12-08"))))
        assertEquals(listOf(9, 8), days(listOf(note(NoteEntity.PLACE, "旅行", place = dentist))))
        assertEquals(emptyList<Int>(), days(listOf(note(NoteEntity.DAY, "仕事", "2026-12-08"))))
    }

    @Test
    fun `メモを探す`() {
        val notes = listOf(
            note(NoteEntity.DAY, "花見", "2026-04-01", text = "桜が満開"), note(NoteEntity.DAY, "仕事", "2026-05-01", text = "会議"),
            note(NoteEntity.PLACE, "花見", place = cafe, text = "桜のラテ")
        )
        val answer = answer(HistoryQuery(HistorySubject.NOTE, noteText = "桜"), records(notes = notes))
        assertEquals("日付のない場所のメモは含めない", listOf("桜が満開"), answer.hits.map { it.note?.text })
    }

    @Test
    fun `見つからないとき、外すと見つかる条件を、近い順に出す`() {
        val rows = listOf(
            visit(cafe, "2026-11-01T09:00", "2026-11-01T10:00"), visit(cafe, "2026-11-02T09:00", "2026-11-02T10:00"), visit(dentist, "2026-12-08T20:00", "2026-12-08T20:30")
        )
        val query = HistoryQuery(words = listOf(HistoryWord("ひなた")), period = period("2026-12-01", "2026-12-31"))
        assertTrue(answer(query, records(rows)).hits.isEmpty())
        assertEquals(listOf(HistoryField.WORD to 1, HistoryField.PERIOD to 2), HistoryAnswers.relax(query, records(rows), tokyo).map { it.part.field to it.count })
    }

    /** 自分で名前を付けた場所（自動取得した施設は、[neighbor] の種類の隣の店） */
    private fun named(id: Long, name: String, neighbor: String? = null, address: String? = null) =
        place(id, name, neighbor, address = address).copy(poiName = neighbor?.let { "隣の店" })

    private fun candidates(query: HistoryQuery, places: List<PlaceEntity>, visits: List<VisitEntity>): HistoryCandidates? =
        HistoryAnswers.candidates(query, HistoryRecords(DayIndex(emptyList(), tokyo), places, visits, emptyList(), emptyList()), tokyo)

    @Test
    fun `施設の種類で探すとき、分類の名前の一部が同じだけの施設は拾わない`() {
        fun finds(word: String, type: String) = HistoryWords.wordOf(word).matches(
            PlaceEntity(placeId = 1, latitude = 35.0, longitude = 139.0, radiusMeters = 50.0, poiName = "見本", poiType = type, createdAt = 0, updatedAt = 0)
        )
        for (type in listOf("fsq:travel_and_transportation/transport_hub/rail_station", "railway=station", "openpoi:station", "wikipedia:station", "openplaces:travel_and_transportation/train_station")) {
            assertTrue(type, finds("駅", type))
        }
        for (type in listOf("fsq:travel_and_transportation/fuel_station", "fsq:travel_and_transportation/electric_vehicle_charging_station")) {
            assertFalse(type, finds("駅", type))
        }
        for (type in listOf("fsq:business_and_professional_services/health_and_beauty_service/spa", "amenity=public_bath", "openplaces:lifestyle_services/onsen")) {
            assertTrue(type, finds("温泉", type))
        }
        assertFalse("スペイン料理", finds("温泉", "fsq:dining_and_drinking/restaurant/spanish_restaurant"))
        assertTrue(finds("役所", "fsq:community_and_government/government_building/city_hall"))
        assertFalse("墓地", finds("役所", "fsq:community_and_government/cemetery"))
    }

    private val dental = HistoryQuery(words = listOf(HistoryWords.wordOf("歯医者")), kind = PlaceKind.MEDICAL)

    @Test
    fun `合う場所がなければ、よく行く順に、名前のある場所を候補にする`() {
        val clinic = named(11, "みほん矯正室", neighbor = "shop=convenience")
        val usual = named(12, "いつもの所")
        val noName = place(13, "", address = "東京都文京区").copy(name = null, poiName = null)
        val all = listOf(cafe, home, clinic, usual, noName)
        val visits = listOf(
            visit(cafe, "2026-12-01T10:00", "2026-12-01T11:00"), visit(home, "2026-12-01T20:00", "2026-12-01T23:00"), visit(noName, "2026-12-02T10:00", "2026-12-02T11:00"),
            visit(clinic, "2026-12-03T10:00", "2026-12-03T11:00"), visit(usual, "2026-12-04T10:00", "2026-12-04T11:00"), visit(usual, "2026-12-05T10:00", "2026-12-05T11:00")
        )
        val found = candidates(dental, all, visits)!!
        assertEquals("歯科", found.target)
        assertTrue(found.facility)
        assertEquals(
            "カフェ・自宅・名前のない場所は見せず、隣の店の種類も見せない",
            listOf(HistoryCandidate("いつもの所", null), HistoryCandidate("みほん矯正室", null)), found.places
        )
        assertEquals("期間に合う記録のある場所だけ", listOf("みほん矯正室"), candidates(dental.copy(period = period("2026-12-03", "2026-12-03")), all, visits)!!.places.map { it.name })
        assertNull(candidates(dental.copy(period = period("2026-11-01", "2026-11-30")), all, visits))

        // 候補を押すと、件数のとおりに見つかる
        found.places.forEach { place ->
            val suggestion = found.suggestion(place)
            val answer = answer(suggestion.query, HistoryRecords(DayIndex(emptyList(), tokyo), all, visits, emptyList(), emptyList()))
            assertEquals(suggestion.count, answer.hits.size)
            assertEquals(listOf(place.name), suggestion.query.parts().map { it.label })
        }
    }

    @Test
    fun `合う場所があれば、その期間に行っていなくても候補を出さない`() {
        val usual = named(12, "いつもの所")
        val visits = listOf(visit(dentist, "2026-06-01T10:00", "2026-06-01T11:00"), visit(usual, "2026-12-04T10:00", "2026-12-04T11:00"))
        assertNull(candidates(dental.copy(period = period("2026-12-01", "2026-12-31")), listOf(dentist, usual), visits))
        assertNull("場所の条件がない", candidates(HistoryQuery(), listOf(usual), visits))
        assertNull("自宅・職場は種別で探す", candidates(HistoryQuery(category = PlaceEntity.CATEGORY_WORK), listOf(usual), visits))
        assertNull("メモ", candidates(HistoryQuery(HistorySubject.NOTE, noteText = "桜"), listOf(usual), visits))
    }

    @Test
    fun `地名の条件は残し、記録にない地名の店は探さない`() {
        val near = named(11, "みほん矯正室", address = "東京都渋谷区神南1-2")
        val far = named(12, "さくら矯正室", address = "東京都文京区見本1-1")
        val visits = listOf(visit(near, "2026-12-03T10:00", "2026-12-03T11:00"), visit(far, "2026-12-04T10:00", "2026-12-04T11:00"))
        fun at(area: String) = candidates(dental.copy(words = listOf(HistoryWord(area)) + dental.words), listOf(near, far), visits)
        val shibuya = at("渋谷")!!
        assertEquals("歯科" to listOf("みほん矯正室"), shibuya.target to shibuya.places.map { it.name })
        assertEquals(listOf("渋谷", "みほん矯正室"), shibuya.suggestion(shibuya.places.single()).query.words.map { it.label })
        assertNull("札幌に行った記録がないので、東京の歯科を挙げない", at("札幌"))
    }

    @Test
    fun `同じ名前の場所は1つにまとめ、件数は押したあとの数と同じにする`() {
        val a = named(11, "みほん矯正室")
        val b = named(12, "みほん矯正室 ")
        val branch = named(13, "みほん矯正室 分室")
        val other = named(14, "").copy(name = null, poiName = "みほんの湯", category = PlaceEntity.CATEGORY_OTHER)
        val all = listOf(a, b, branch, other)
        val visits = all.mapIndexed { i, place -> visit(place, "2026-12-0${i + 1}T10:00", "2026-12-0${i + 1}T11:00") }
        val found = candidates(dental, all, visits)!!
        assertEquals("種別が「その他」でも、施設の名前を見せる", listOf("みほん矯正室", "みほん矯正室 分室", "みほんの湯"), found.places.map { it.name })
        val counts = found.places.map { place ->
            val suggestion = found.suggestion(place)
            assertEquals(suggestion.count, answer(suggestion.query, HistoryRecords(DayIndex(emptyList(), tokyo), all, visits, emptyList(), emptyList())).hits.size)
            suggestion.count
        }
        assertEquals("名前の一部が同じ分室も、押すと見つかる", listOf(3, 1, 1), counts)
        assertFalse("人の家などの名前は、施設の種類ではない", candidates(HistoryQuery(words = listOf(HistoryWord("おばあちゃんち"))), listOf(a), visits)!!.facility)
    }
}
