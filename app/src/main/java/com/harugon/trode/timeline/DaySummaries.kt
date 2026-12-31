package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity

/**
 * 移動手段ごとの合計
 */
data class ModeTotal(
    val durationMs: Long = 0L,
    val distanceMeters: Double = 0.0
)

/**
 * 1日の集計（滞在・移動の数、距離、時間、手段別・場所の種別ごとの内訳）
 *
 * @property movingMs 移動の合計時間
 * @property visitMs 滞在の合計時間
 * @property gapMs 記録なしの合計時間
 * @property byMode 移動手段ごとの合計（MovementMode の定義順。移動のない手段は含まない）
 * @property flight [byMode] の「車/電車」のうち、飛行機とみなした移動の合計（[Flights]。画面では車・電車と分けて出す）
 * @property voyage 同じく、船の合計（[Voyages]。どちらも、手で飛行機・船に直した移動を含む）
 * @property visitMsByCategory 場所の種別ごとの滞在時間（HOME / WORK / OTHER の名前順。種別のない場所は OTHER）
 * @property placeCount 滞在した場所の数（同じ場所は1つ。場所が決まっていない滞在は1回ずつ数える）
 */
data class DaySummary(
    val visitCount: Int = 0,
    val tripCount: Int = 0,
    val distanceMeters: Double = 0.0,
    val movingMs: Long = 0L,
    val visitMs: Long = 0L,
    val gapMs: Long = 0L,
    val byMode: Map<MovementMode, ModeTotal> = emptyMap(),
    val visitMsByCategory: Map<String, Long> = emptyMap(),
    val placeCount: Int = 0,
    val flight: ModeTotal = ModeTotal(),
    val voyage: ModeTotal = ModeTotal()
) {
    /** 地上の移動だけの、移動手段ごとの合計（飛行機・船しか乗っていなければ「車/電車」は含まない） */
    val byGroundMode: Map<MovementMode, ModeTotal>
        get() = if (flight == ModeTotal() && voyage == ModeTotal()) byMode else byMode.mapNotNull { (mode, total) ->
            if (mode != MovementMode.VEHICLE) return@mapNotNull mode to total
            val rest = ModeTotal(
                total.durationMs - flight.durationMs - voyage.durationMs,
                (total.distanceMeters - flight.distanceMeters - voyage.distanceMeters).coerceAtLeast(0.0)
            )
            (mode to rest).takeIf { rest.durationMs > 0 }
        }.toMap()
}

/**
 * 1日のタイムラインを集計する（画面・統計・Webhook で共通）
 *
 * 場所の数え方や時間の丸め方が食い違わないよう、集計はここだけで行う。
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object DaySummaries {

    /** 統計用のコピーだけ、日末で切れた区間の終端を翌日開始（排他的）にする。 */
    fun forStats(entries: List<TimelineEntry>, nextDayStart: Long): List<TimelineEntry> = entries.map { entry ->
        val segment = entry.segment
        if (segment.endTime != nextDayStart - 1) entry else entry.copy(segment = when (segment) {
            is VisitSegment -> segment.copy(endTime = nextDayStart)
            is TripSegment -> segment.copy(endTime = nextDayStart)
            is GapSegment -> segment.copy(endTime = nextDayStart)
        })
    }

    /**
     * @param nextDayStart 翌日の0時。0時で切った最後の区間（終わりが翌日0時の1ms前）を、翌日0時までとして数える
     *   （23:59:59.999 で終わると1分足りなくなるため）。null なら区間の時刻のまま
     */
    fun of(entries: List<TimelineEntry>, nextDayStart: Long? = null): DaySummary {
        fun duration(segment: TimelineSegment): Long {
            val end = if (nextDayStart != null && segment.endTime >= nextDayStart - 1) nextDayStart else segment.endTime
            return end - segment.startTime
        }

        var visitCount = 0
        var tripCount = 0
        // 距離は区間の順に足す（丸めの誤差で Webhook の本文の値が変わらないよう、足す順番を決めておく）
        var distance = 0.0
        var movingMs = 0L
        var visitMs = 0L
        var gapMs = 0L
        val byMode = sortedMapOf<MovementMode, ModeTotal>(compareBy { it.ordinal })
        var flight = ModeTotal()
        var voyage = ModeTotal()
        val byCategory = sortedMapOf<String, Long>()
        val placeIds = mutableSetOf<Long>()
        var unknownPlaces = 0

        for (entry in entries) {
            when (val segment = entry.segment) {
                is VisitSegment -> {
                    visitCount++
                    val ms = duration(segment)
                    visitMs += ms
                    val category = when (val c = entry.place?.effectiveCategory) {
                        PlaceEntity.CATEGORY_HOME, PlaceEntity.CATEGORY_WORK -> c
                        else -> PlaceEntity.CATEGORY_OTHER
                    }
                    byCategory[category] = (byCategory[category] ?: 0L) + ms
                    val placeId = entry.place?.placeId
                    if (placeId != null) placeIds += placeId else unknownPlaces++
                }
                is TripSegment -> {
                    tripCount++
                    val ms = duration(segment)
                    movingMs += ms
                    distance += segment.distanceMeters
                    val total = byMode[segment.mode] ?: ModeTotal()
                    byMode[segment.mode] = ModeTotal(total.durationMs + ms, total.distanceMeters + segment.distanceMeters)
                    when (segment.carrier) {
                        VehicleKind.PLANE -> flight = ModeTotal(flight.durationMs + ms, flight.distanceMeters + segment.distanceMeters)
                        VehicleKind.SHIP -> voyage = ModeTotal(voyage.durationMs + ms, voyage.distanceMeters + segment.distanceMeters)
                        else -> Unit
                    }
                }
                is GapSegment -> gapMs += duration(segment)
            }
        }

        return DaySummary(
            visitCount = visitCount,
            tripCount = tripCount,
            distanceMeters = distance,
            movingMs = movingMs,
            visitMs = visitMs,
            gapMs = gapMs,
            byMode = LinkedHashMap(byMode),
            visitMsByCategory = LinkedHashMap(byCategory),
            placeCount = placeIds.size + unknownPlaces,
            flight = flight,
            voyage = voyage
        )
    }
}
