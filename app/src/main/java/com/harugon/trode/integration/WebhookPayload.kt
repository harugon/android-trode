package com.harugon.trode.integration

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.DaySummaries
import com.harugon.trode.timeline.GapSegment
import com.harugon.trode.timeline.TimelineDay
import com.harugon.trode.timeline.TimelineEntry
import com.harugon.trode.timeline.TimelineSegment
import com.harugon.trode.timeline.TripSegment
import com.harugon.trode.timeline.VisitSegment
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 送る位置の詳しさ
 *
 * MCP で「どこにいたか・何をしたか」を答えるだけなら場所の名前と住所で足り、
 * 地図に描くなら座標、経路を描くなら経路が要る。用途とプライバシーに合わせて選ぶ。
 */
enum class WebhookDetail(val key: String, @param:StringRes private val labelRes: Int, @param:StringRes private val descriptionRes: Int) {
    FULL(
        "full", R.string.include_routes_standard,
        R.string.sends_trip_routes_thinned_to_about_10_m
    ),
    PLACES(
        "places", R.string.place_coordinates_only,
        R.string.sends_the_coordinates_of_places_and
    ),
    NAMES(
        "names", R.string.names_and_addresses_only,
        R.string.never_sends_coordinates_places_are_shown
    );

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    companion object {
        fun fromKey(key: String?): WebhookDetail = entries.firstOrNull { it.key == key } ?: FULL
    }
}

/**
 * Webhook で送る本文（JSON）
 *
 * MCP（LLM）から使うことを前提に、次の方針で組み立てる。仕様は docs/webhook.md。
 * - 生の測位点は送らない。画面と同じ判定を通した「滞在」「移動」「記録なし」を送る
 * - 場所（places）を ID つきの実体として送る。名前の変更や自宅の推定は places の更新で届き、
 *   過去の日にも反映できる（日の本文にも、読みやすさのため当時の名前を入れる）
 * - 時刻は端末のタイムゾーンのオフセットつき（2026-10-05T09:12:00+09:00）。UTC から変換させない
 * - 移動には前後の滞在先（fromPlaceId / toPlaceId）を付け、「自宅→職場 電車 35分」と読めるようにする
 * - 日付で切った滞在には startsBeforeDay / endsAfterDay を付け、0時を到着時刻と誤読させない
 * - 1日分ごとに要約（手段別の距離・時間、場所の種別ごとの滞在時間）を付ける
 * - 「今どこ」は軽い status で頻繁に送り、重い timeline.day は中身が変わったときだけ送る
 *
 * android.* に依存しないため、JVMユニットテストで書式を検証できる。
 */
object WebhookPayload {

    /** 本文の形式のバージョン（互換性のない変更をしたら上げる） */
    const val FORMAT_VERSION = 1

    const val EVENT_DAY = "timeline.day"
    const val EVENT_PLACES = "places.snapshot"
    const val EVENT_STATUS = "status"
    const val EVENT_PING = "ping"

    private const val APP_NAME = "Trode"

    /**
     * 本文の JSON 設定
     *
     * 既定値のある項目は既定値のとき書かない（WebhookModels.kt の決まり）。
     * 受け取る側の Kotlin 実装が同じモデルで読めるよう、知らない項目は無視する。
     */
    val json = Json {
        encodeDefaults = false
        ignoreUnknownKeys = true
    }

    /**
     * 送信内容（envelope の data 部分）
     *
     * @property contentHash 前回送った内容と同じか判定するハッシュ（送信IDや時刻を含まない）
     */
    class Content(val contentHash: String, internal val data: JsonElement)

    // ============================================================
    // places.snapshot
    // ============================================================

    /** 場所の一覧（場所が増えた・名前や種別が変わったときに送る） */
    fun places(places: List<PlaceEntity>, detail: WebhookDetail): Content {
        val data = json.encodeToJsonElement(
            WebhookPlacesData.serializer(),
            WebhookPlacesData(detail.key, places.sortedBy { it.placeId }.map { place(it, detail) })
        )
        return Content(sha256Hex(data.toString()), data)
    }

    private fun place(p: PlaceEntity, detail: WebhookDetail): WebhookPlace {
        val withCoordinates = detail != WebhookDetail.NAMES
        return WebhookPlace(
            id = p.placeId,
            name = p.displayName,
            nameSource = nameSource(p),
            category = p.effectiveCategory,
            categorySource = when {
                p.category != PlaceEntity.CATEGORY_NONE -> "user"
                p.autoCategory != PlaceEntity.CATEGORY_NONE -> "auto"
                else -> null
            },
            userName = p.name,
            poiName = p.poiName,
            poiType = p.poiType,
            address = p.address,
            addressShort = p.addressShort,
            latitude = if (withCoordinates) coordinate(p.latitude) else null,
            longitude = if (withCoordinates) coordinate(p.longitude) else null,
            radiusMeters = if (withCoordinates) Math.round(p.radiusMeters) else null
        )
    }

    /** 表示名がどこから来たか（PlaceEntity.displayName と同じ優先順位） */
    private fun nameSource(p: PlaceEntity): String = when {
        !p.name.isNullOrBlank() -> "user"
        PlaceEntity.categoryLabel(p.effectiveCategory) != null -> "category"
        !p.poiName.isNullOrBlank() -> "poi"
        p.addressShort != null || p.address != null -> "address"
        else -> "none"
    }

    // ============================================================
    // timeline.day
    // ============================================================

    /**
     * 1日分のタイムラインから送信内容を作る
     *
     * @param rangeStart その日の0時、[nextDayStart] 翌日の0時（エンジンは翌日0時の1ms前で切る）
     * @param isFinal この日の記録が確定したか（以後この日は送らない）
     */
    fun day(
        date: LocalDate,
        zone: ZoneId,
        rangeStart: Long,
        nextDayStart: Long,
        entries: List<TimelineEntry>,
        isFinal: Boolean,
        detail: WebhookDetail
    ): Content {
        val time = Times(zone)
        // 前後の滞在先（移動に「どこからどこへ」を付ける）
        val visitIndexes = entries.indices.filter { entries[it].segment is VisitSegment }
        val placeIdAround = { index: Int, before: Boolean ->
            val i = if (before) visitIndexes.lastOrNull { it < index } else visitIndexes.firstOrNull { it > index }
            i?.let { entries[it].place?.placeId }
        }

        val day = WebhookDayData(
            date = date.toString(),
            timezone = zone.id,
            detail = detail.key,
            isFinal = isFinal,
            summary = summary(entries, nextDayStart),
            places = entries.mapNotNull { it.place }.distinctBy { it.placeId }.map { place(it, detail) },
            timeline = entries.mapIndexed { i, entry ->
                timelineItem(entry, rangeStart, nextDayStart, time, detail, placeIdAround(i, true), placeIdAround(i, false))
            }
        )
        val data = json.encodeToJsonElement(WebhookDayData.serializer(), day)
        return Content(sha256Hex(daySignature(entries, isFinal, detail, placeIdAround)), data)
    }

    /**
     * 1日分の「中身が変わったか」を表す文字列
     *
     * 続いている滞在・移動は、時間が経つだけで終了時刻・長さ・中心がわずかに変わる。
     * それを変化とみなすと今日の分を毎回まるごと送り直すことになるので、続いている区間は
     * 開始時刻と行き先（場所・手段）だけで比べる。「今どこ・いつから」は status で届く。
     * 滞在が終わる・移動手段が変わる・場所の名前が変わる・確定する、といった変化で送る。
     */
    private fun daySignature(
        entries: List<TimelineEntry>,
        isFinal: Boolean,
        detail: WebhookDetail,
        placeIdAround: (Int, Boolean) -> Long?
    ): String = buildString {
        append(detail.key).append('|').append(isFinal)
        entries.forEachIndexed { i, entry ->
            val s = entry.segment
            append('\n').append(s::class.simpleName).append(',').append(s.startTime).append(',')
            append(if (s.isOngoing()) "ongoing" else s.endTime.toString())
            when (s) {
                is VisitSegment -> append(',').append(entry.place?.placeId)
                    .append(',').append(entry.place?.displayName)
                    .append(',').append(entry.place?.effectiveCategory)
                is TripSegment -> append(',').append(s.mode).append(',').append(s.inference).append(',').append(s.isCorrected)
                    .append(',').append(placeIdAround(i, true)).append(',').append(placeIdAround(i, false))
                is GapSegment -> {}
            }
        }
    }

    private fun TimelineSegment.isOngoing(): Boolean = when (this) {
        is VisitSegment -> isOngoing
        is TripSegment -> isOngoing
        is GapSegment -> false
    }

    private fun timelineItem(
        entry: TimelineEntry,
        rangeStart: Long,
        nextDayStart: Long,
        time: Times,
        detail: WebhookDetail,
        fromPlaceId: Long?,
        toPlaceId: Long?
    ): WebhookTimelineItem {
        val s = entry.segment
        // エンジンは翌日0時の1ms前で切るので、日付で切れた終わりは翌日0時として書く
        val endsAfterDay = s.endTime >= nextDayStart - 1
        val end = if (endsAfterDay) nextDayStart else s.endTime
        val start = time.format(s.startTime)
        val endText = time.format(end)
        val minutes = minutes(end - s.startTime)
        val startsBeforeDay = s.startTime <= rangeStart

        return when (s) {
            is VisitSegment -> WebhookVisit(
                start = start, end = endText, minutes = minutes,
                startsBeforeDay = startsBeforeDay, endsAfterDay = endsAfterDay,
                ongoing = s.isOngoing,
                placeId = entry.place?.placeId,
                placeName = entry.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME,
                category = entry.place?.effectiveCategory ?: PlaceEntity.CATEGORY_NONE,
                latitude = if (detail != WebhookDetail.NAMES) coordinate(s.latitude) else null,
                longitude = if (detail != WebhookDetail.NAMES) coordinate(s.longitude) else null
            )
            is TripSegment -> {
                val path = if (detail == WebhookDetail.FULL && s.points.size >= 2) {
                    PathEncoding.simplify(s.points.map { it.latitude to it.longitude })
                } else {
                    null
                }
                WebhookTrip(
                    start = start, end = endText, minutes = minutes,
                    startsBeforeDay = startsBeforeDay, endsAfterDay = endsAfterDay,
                    ongoing = s.isOngoing,
                    mode = s.mode.name,
                    modeLabel = s.displayLabel,
                    inferred = s.inference?.name,
                    distanceMeters = Math.round(s.distanceMeters),
                    averageSpeedKmh = Math.round(s.averageSpeedKmh * 10) / 10.0,
                    fromPlaceId = fromPlaceId,
                    toPlaceId = toPlaceId,
                    path = path?.let { PathEncoding.encode(it) },
                    pathPoints = path?.size,
                    corrected = s.isCorrected
                )
            }
            is GapSegment -> WebhookGap(
                start = start, end = endText, minutes = minutes,
                startsBeforeDay = startsBeforeDay, endsAfterDay = endsAfterDay
            )
        }
    }

    private fun summary(entries: List<TimelineEntry>, nextDayStart: Long): WebhookDaySummary {
        // 集計は画面と共通（DaySummaries）。ここでは送る形（分・メートルの整数）にするだけ
        val summary = DaySummaries.of(entries, nextDayStart)
        return WebhookDaySummary(
            visits = summary.visitCount,
            trips = summary.tripCount,
            distanceMeters = Math.round(summary.distanceMeters),
            gapMinutes = minutes(summary.gapMs),
            // 移動手段ごとの時間と距離（例: 「今週は何km歩いた？」）
            byMode = summary.byMode.entries.associate { (mode, total) ->
                mode.name to WebhookModeSummary(
                    minutes = minutes(total.durationMs),
                    distanceMeters = Math.round(total.distanceMeters)
                )
            },
            // 場所の種別ごとの滞在時間（例: 「今月は職場に何時間いた？」）。種別なしは OTHER にまとめる
            minutesByCategory = summary.visitMsByCategory.entries.associate { (category, ms) -> category to minutes(ms) }
        )
    }

    // ============================================================
    // status（今どこ）
    // ============================================================

    /**
     * 今の状態（最後の滞在・移動と、最後に位置が記録された時刻）
     *
     * 小さいので頻繁に送ってよい。lastLocationAt が古ければ、受け取る側は
     * 「記録が止まっている（電池切れ・圏外など）かもしれない」と判断できる。
     *
     * @param todayEntries 今日のタイムライン
     * @param trackingEnabled アプリで記録がオンになっているか
     */
    fun status(
        todayEntries: List<TimelineEntry>,
        lastLocation: LocationEntity?,
        trackingEnabled: Boolean,
        zone: ZoneId,
        detail: WebhookDetail
    ): Content {
        val time = Times(zone)
        val last = todayEntries.lastOrNull()
        val segment = last?.segment
        // 位置の詳しさが「名前と住所だけ」なら、最後の位置の座標は送らない
        val position = lastLocation?.takeIf { detail != WebhookDetail.NAMES }
        val status = WebhookStatusData(
            state = when (segment) {
                is VisitSegment -> "visit"
                is TripSegment -> "trip"
                else -> "unknown"
            },
            since = segment?.let { time.format(it.startTime) },
            ongoing = segment?.isOngoing(),
            placeId = (segment as? VisitSegment)?.let { last.place?.placeId },
            placeName = (segment as? VisitSegment)?.let { last.place?.displayName ?: PlaceEntity.UNKNOWN_PLACE_NAME },
            category = (segment as? VisitSegment)?.let { last.place?.effectiveCategory ?: PlaceEntity.CATEGORY_NONE },
            mode = (segment as? TripSegment)?.mode?.name,
            modeLabel = (segment as? TripSegment)?.displayLabel,
            fromPlaceId = (segment as? TripSegment)?.let {
                todayEntries.lastOrNull { it.segment is VisitSegment }?.place?.placeId
            },
            lastLocationAt = lastLocation?.let { time.format(it.fixTime) },
            latitude = position?.let { coordinate(it.latitude) },
            longitude = position?.let { coordinate(it.longitude) },
            accuracyMeters = position?.accuracy?.let { Math.round(it.toDouble()) },
            trackingEnabled = trackingEnabled
        )
        val data = json.encodeToJsonElement(WebhookStatusData.serializer(), status)
        return Content(sha256Hex(data.toString()), data)
    }

    // ============================================================
    // 外側（エンベロープ）
    // ============================================================

    /**
     * @param installationId データの持ち主を表す ID（DB が作り直されて場所の ID が振り直されても区別できる）
     */
    fun body(
        event: String,
        content: Content,
        installationId: String,
        deliveryId: String,
        sentAt: Long,
        zone: ZoneId
    ): String = envelope(event, installationId, deliveryId, sentAt, zone, content.data)

    /** 接続確認用の本文（受け取る側は 2xx を返すだけでよい） */
    fun pingBody(installationId: String, deliveryId: String, sentAt: Long, zone: ZoneId): String =
        envelope(
            EVENT_PING, installationId, deliveryId, sentAt, zone,
            json.encodeToJsonElement(WebhookPingData.serializer(), WebhookPingData(txt(R.string.this_is_a_test_from_trode)))
        )

    private fun envelope(
        event: String,
        installationId: String,
        deliveryId: String,
        sentAt: Long,
        zone: ZoneId,
        data: JsonElement
    ): String = json.encodeToString(
        WebhookEnvelope.serializer(),
        WebhookEnvelope(
            event = event,
            formatVersion = FORMAT_VERSION,
            app = APP_NAME,
            installationId = installationId,
            deliveryId = deliveryId,
            sentAt = Times(zone).format(sentAt),
            data = data
        )
    )

    // ============================================================
    // 共通
    // ============================================================

    /** 端末のタイムゾーンのオフセットつき時刻（秒まで） */
    private class Times(private val zone: ZoneId) {
        fun format(epochMs: Long): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(
            OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).truncatedTo(ChronoUnit.SECONDS)
        )
    }

    private fun minutes(ms: Long): Long = Math.round(ms / 60_000.0)

    /** 座標は小数6桁（約10cm）に丸める */
    private fun coordinate(value: Double): Double = Math.round(value * 1e6) / 1e6

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).toHex()
}

/**
 * Webhook の署名（HMAC-SHA256）
 *
 * 署名対象は「タイムスタンプ（秒）.本文」。タイムスタンプを含めることで、
 * 盗み見た送信をそのまま再送する攻撃（リプレイ）を受け取る側で弾ける。
 * ヘッダーには "sha256=<16進>" の形で入れる。
 */
object WebhookSignature {
    const val PREFIX = "sha256="

    fun sign(secret: String, timestampSeconds: Long, body: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return PREFIX + mac.doFinal("$timestampSeconds.$body".toByteArray(Charsets.UTF_8)).toHex()
    }
}

/**
 * どの日を送るか
 *
 * 送信済みの最後の確定日の翌日（cursor）から今日までを送る。
 * 日付が変わってしばらく経てば、その日の記録はもう変わらないので「確定」として最後に1回送り、
 * cursor を進める。確定前の日は内容が変わるたびに送り直す。
 */
object WebhookSchedule {

    /** 日付が変わってから確定とみなすまでの時間（タイムラインの確定と同じ） */
    const val FINALIZE_DELAY_MS = TimelineDay.FINALIZE_DELAY_MS

    /** 初めて送るときに、今日に加えて何日前まで送るか */
    const val INITIAL_BACKFILL_DAYS = 1L

    /** 定期送信1回で送る最大日数（長くオフラインだったときは次回以降に続きを送る） */
    const val MAX_DAYS_PER_RUN = 14

    fun daysToSend(cursor: LocalDate?, today: LocalDate, maxDays: Int = MAX_DAYS_PER_RUN): List<LocalDate> {
        val first = cursor ?: today.minusDays(INITIAL_BACKFILL_DAYS)
        if (first.isAfter(today)) return emptyList()
        return generateSequence(first) { it.plusDays(1) }
            .takeWhile { !it.isAfter(today) }
            .take(maxDays)
            .toList()
    }

    /** 翌日0時（[nextDayStart]）から十分に経ち、記録が確定したか */
    fun isFinal(nextDayStart: Long, now: Long): Boolean = TimelineDay.isFinal(nextDayStart, now)
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
