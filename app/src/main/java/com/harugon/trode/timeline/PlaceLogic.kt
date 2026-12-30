package com.harugon.trode.timeline

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.data.local.VisitEntity
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/**
 * 滞在を既存の場所に割り当てる
 *
 * 候補は今までどおり「場所の半径（[MATCH_MIN_RADIUS_M] 以上）の内側」に限り、候補が複数あるときの選び方だけを
 * 確率で決める（[PlacePriors] を渡したとき）。半径の外の場所に割り当てたり、新しい場所を作らなくなったりはしない。
 *
 * 選び方（対数で足し合わせ、最も大きい場所を選ぶ）:
 * - 距離: 滞在の中心と場所の中心の差が、2つの中心の不確かさ（[distanceSigma]）の正規分布に従うとした尤度。
 *   近いほど尤もらしいが、数十 m の差は「ほぼ同じ」として扱う
 * - 訪れた回数: よく訪れる場所ほど尤もらしい（[FREQUENCY_WEIGHT] で弱めた ln(回数+1)）
 * - 時間帯: その場所を訪れたことの多い曜日（平日・休日）と時刻ほど尤もらしい（[TIME_WEIGHT] で弱める）
 * - 正誤: ユーザーが近くの滞在を「正しい」とした場所ほど選びやすく、「正しくない」とした場所ほど選びにくくする（[PlaceFeedback]）。
 *   その滞在そのものに付けた正誤は、ほかの項より優先する（「正しくない」とした場所は選ばない）
 *
 * 同じ建物の店や隣り合う場所のように、半径が重なる場所の取り違えを減らすためのもの。
 * 離れた候補は距離の項で大きく下がるので、近い方が選ばれる（訪れた回数だけで遠い場所を選ばない）。
 */
object PlaceMatcher {

    /** 場所の半径が小さくても、この距離以内なら同じ場所とみなす（メートル） */
    const val MATCH_MIN_RADIUS_M = 80.0

    /** 新しく作る場所の半径の範囲（メートル） */
    const val NEW_PLACE_MIN_RADIUS_M = 50.0
    const val NEW_PLACE_MAX_RADIUS_M = 120.0

    /**
     * 訪れた回数の重み
     *
     * 1 だと、100回訪れた場所が1回の場所より ln(101/2) ≒ 3.9 有利になり、隣の店に入っても自宅や職場に
     * 吸い込まれやすい。半分にして、距離の差がはっきりしないときの決め手にとどめる。
     */
    const val FREQUENCY_WEIGHT = 0.5

    /**
     * 時間帯の重み
     *
     * 訪問が1つの時間帯に集まっている場所では、時間帯の項が最大 ln 48 ≒ 3.9 になり、距離の差を打ち消してしまう。
     * 訪れた回数と同じく半分にする。
     */
    const val TIME_WEIGHT = 0.5

    /** 滞在の中心の不確かさ（メートル。滞在の半径からの見積もりの範囲） */
    const val VISIT_SIGMA_MIN_M = 10.0
    const val VISIT_SIGMA_MAX_M = 40.0

    /** 場所の中心の不確かさ（メートル。場所の半径からの見積もりの範囲） */
    const val PLACE_SIGMA_MIN_M = 10.0
    const val PLACE_SIGMA_MAX_M = 30.0

    /** 滞在の半径が分からないときに仮定する、滞在の中心の不確かさ（メートル） */
    const val DEFAULT_VISIT_SIGMA_M = 20.0

    /**
     * 場所を選ぶ
     *
     * @param visitRadius 滞在の半径（分かれば。距離の項の不確かさに使う）
     * @param time 滞在の時刻（時間帯の項に使う。null なら使わない）
     * @param priors 訪問の履歴（null、または候補のどれにも訪問がなければ最も近い場所を選ぶ。従来の選び方）
     * @param range 滞在の時間帯（この滞在に付けた「正しい」「正しくない」を引くのに使う）
     * @param context 高さと、店の集まる場所か（駅ナカ・高層ビルで候補を絞る。[range]・[priors] と一緒に渡す）
     * @param ongoing 続いている滞在か
     * @return 選んだ場所（半径の内側に場所がないか、すべて「正しくない」とされていれば null）
     */
    fun findPlace(
        latitude: Double,
        longitude: Double,
        places: List<PlaceEntity>,
        visitRadius: Double? = null,
        time: Long? = null,
        priors: PlacePriors? = null,
        range: TimeRange? = null,
        context: PlaceContext? = null,
        ongoing: Boolean = false
    ): PlaceEntity? {
        val feedback = priors?.feedback
        val around = near(latitude, longitude, places)
            .filterNot { (place, _) -> range != null && feedback?.isRejected(place.placeId, range.start, range.end) == true }
        // 「正しい」と確かめた滞在は、ほかの日の訪問が増えて判定が変わっても、確かめた場所のままにする
        val confirmed = range?.let { feedback?.confirmedPlace(it.start, it.end) }
        around.firstOrNull { it.first.placeId == confirmed }?.let { return it.first }
        val candidates = if (context == null || range == null || priors == null) around else {
            val open = context.narrow(around.map { it.first }, range, ongoing, priors).mapTo(HashSet()) { it.placeId }
            around.filter { it.first.placeId in open }
        }
        val learned = candidates.associate { (place, _) -> place.placeId to (feedback?.score(place.placeId, latitude, longitude) ?: 0.0) }
        // 候補のどれにも訪問の履歴も正誤もなければ、履歴の項はどの候補にも同じなので、距離だけで選ぶ従来の選び方にする
        // （距離の尤度は場所の半径で σ が変わるので、中心がぴったりの大きい場所より、少し離れた小さい場所を選びうる）
        if (priors == null || candidates.size < 2 || candidates.all { priors.visitCount(it.first.placeId) == 0 && learned[it.first.placeId] == 0.0 }) {
            return candidates.minByOrNull { it.second }?.first
        }
        return candidates
            .maxWithOrNull(
                compareBy<Pair<PlaceEntity, Double>> { (place, d) -> score(place, d, visitRadius, time, priors) + learned.getValue(place.placeId) }
                    // 同点なら近い方
                    .thenByDescending { it.second }
            )
            ?.first
    }

    /** 滞在の候補になる場所（半径の内側の場所と距離） */
    fun near(latitude: Double, longitude: Double, places: List<PlaceEntity>): List<Pair<PlaceEntity, Double>> = places
        .map { it to GeoMath.distance(latitude, longitude, it.latitude, it.longitude) }
        .filter { (place, d) -> d <= max(place.radiusMeters, MATCH_MIN_RADIUS_M) }

    /**
     * 滞在に当てはめた場所 [place] を、近くのほかの場所と比べる（確認の画面に、判定の理由を出すため。選び方は変えない）
     *
     * 確定した日の場所は、そのときの履歴で選んである。いまの履歴ではほかの場所のほうが選ばれるなら、[PlaceDecision.margin] が負になる。
     * その滞在に「正しい」を付けていれば、付ける前と同じ比べ方をする（付けたとたんに候補でなくなると、取り消せなくなるため）。
     */
    fun compare(
        visit: VisitSegment, place: PlaceEntity, places: List<PlaceEntity>, priors: PlacePriors, context: PlaceContext = PlaceContext()
    ): PlaceDecision {
        val time = visit.startTime + (visit.endTime - visit.startTime) / 2
        val range = TimeRange(visit.startTime, visit.endTime)
        val feedback = priors.feedback?.takeUnless { it.confirmedPlace(visit.startTime, visit.endTime) == place.placeId }
        fun candidate(p: PlaceEntity): PlaceCandidate {
            val distance = GeoMath.distance(visit.latitude, visit.longitude, p.latitude, p.longitude)
            val learned = feedback?.score(p.placeId, visit.latitude, visit.longitude) ?: 0.0
            return PlaceCandidate(
                p, distance, priors.visitCount(p.placeId), priors.timeOfWeekLogRatio(p.placeId, time), learned,
                score(p, distance, visit.radiusMeters, time, priors) + learned
            )
        }
        val around = (near(visit.latitude, visit.longitude, places).map { it.first } + place).distinctBy { it.placeId }
            .filterNot { it.placeId != place.placeId && priors.feedback?.isRejected(it.placeId, visit.startTime, visit.endTime) == true }
        val open = context.narrow(around, range, visit.isOngoing, priors).mapTo(HashSet()) { it.placeId }
        val others = around.filter { it.placeId != place.placeId && it.displayName != place.displayName }.map(::candidate)
        return PlaceDecision(
            chosen = candidate(place),
            rival = others.filter { it.place.placeId in open }.maxByOrNull { it.score },
            hold = context.hold(place, range, visit.isOngoing, priors),
            // 名前のない場所になった滞在では、手がかりが足りずに見送った店を知らせる（その場所だと答えてあれば、聞き直さない）
            skipped = others.filter { context.hold(it.place, range, visit.isOngoing, priors) == PlaceHold.CROWDED }.maxByOrNull { it.score }
                ?.takeIf { place.name.isNullOrBlank() && place.poiName.isNullOrBlank() && place.effectiveCategory == PlaceEntity.CATEGORY_NONE }
                ?.takeIf { priors.chosen(place.placeId, range).none { c -> PlaceContext.isSimilar(c, range, visit.isOngoing) } },
            isReplaced = place.placeId !in open,
            sameWifi = context.matchesWifi(place.placeId, range),
            timesChosen = priors.chosen(place.placeId, range).size
        )
    }

    /** 場所 [place] を選ぶ対数尤度（候補どうしの差だけが意味を持つ） */
    internal fun score(place: PlaceEntity, distance: Double, visitRadius: Double?, time: Long?, priors: PlacePriors): Double {
        val sigma = distanceSigma(place, visitRadius)
        // 2次元の正規分布の対数密度（定数は除く）。不確かさの小さい場所ほど、近くにあるときの尤度が高い
        val distanceTerm = -distance * distance / (2 * sigma * sigma) - 2 * kotlin.math.ln(sigma)
        val frequencyTerm = FREQUENCY_WEIGHT * kotlin.math.ln(priors.visitCount(place.placeId) + 1.0)
        val timeTerm = TIME_WEIGHT * (time?.let { priors.timeOfWeekLogRatio(place.placeId, it) } ?: 0.0)
        return distanceTerm + frequencyTerm + timeTerm
    }

    /** 滞在の中心と場所の中心の差の、1軸あたりの標準偏差（メートル） */
    internal fun distanceSigma(place: PlaceEntity, visitRadius: Double?): Double {
        val visitSigma = visitRadius?.takeIf { it.isFinite() && it > 0 }
            ?.let { (it / 3).coerceIn(VISIT_SIGMA_MIN_M, VISIT_SIGMA_MAX_M) }
            ?: DEFAULT_VISIT_SIGMA_M
        val placeSigma = (place.radiusMeters / 4).coerceIn(PLACE_SIGMA_MIN_M, PLACE_SIGMA_MAX_M)
        return kotlin.math.sqrt(visitSigma * visitSigma + placeSigma * placeSigma)
    }

    fun newPlaceRadius(visitRadius: Double): Double =
        visitRadius.coerceIn(NEW_PLACE_MIN_RADIUS_M, NEW_PLACE_MAX_RADIUS_M)
}

/**
 * 滞在に当てはめる場所の候補と、選ぶ手がかり
 *
 * @property visits その場所の、ほかの日の訪問の回数
 * @property timeRatio その時間帯に訪れやすいか（対数）
 * @property learned ユーザーが付けた「正しい」「正しくない」から学んだ点（対数）
 */
data class PlaceCandidate(
    val place: PlaceEntity, val distance: Double, val visits: Int, val timeRatio: Double, val learned: Double, val score: Double
)

/**
 * 当てはめた場所 [chosen] と、ほかでいちばんありそうな場所 [rival]（近くになければ null）
 *
 * @property hold いまなら [chosen] を自動では当てはめないわけ（なければ null）
 * @property skipped 手がかりが足りずに見送った、近くの店（名前のない場所になったときだけ）
 * @property timesChosen ほかの滞在で、ユーザーが [chosen] だと答えた回数
 * @property sameWifi 見えた Wi-Fi が、前に [chosen] を選んだときとはっきり似ているか
 * @property isReplaced いまなら [chosen] は候補に残らないか（ほかの候補があれば、点によらずそちらになる）
 */
data class PlaceDecision(
    val chosen: PlaceCandidate, val rival: PlaceCandidate?,
    val hold: PlaceHold? = null, val skipped: PlaceCandidate? = null, private val isReplaced: Boolean = false,
    val sameWifi: Boolean = false, val timesChosen: Int = 0
) {
    /** [rival] との点の差（小さいほど取り違えやすい） */
    val margin: Double get() = when {
        rival == null -> Double.POSITIVE_INFINITY
        isReplaced -> Double.NEGATIVE_INFINITY
        else -> chosen.score - rival.score
    }
}

/**
 * 場所ごとの訪問の履歴（訪れた回数と、曜日・時刻ごとの回数）
 *
 * 時刻は「平日・休日 × 0〜23時」の48の枠で数える。1回の訪問は、滞在していた時間が少しでもかかる各時刻の枠に
 * 1つずつ数える（9:50〜10:40 なら 9時と10時。長い滞在で数えすぎないよう、[MAX_HOURS_PER_VISIT] 時間まで）。
 *
 * @param zone 曜日・時刻を決めるタイムゾーン
 * @property feedback ユーザーが「正しい」「正しくない」とした滞在から学んだこと（なければ null）
 */
class PlacePriors(visits: List<VisitEntity>, private val zone: java.time.ZoneId, val feedback: PlaceFeedback? = null) {

    private val counts: Map<Long, Int> = visits.groupingBy { it.placeId }.eachCount()
    private val hourCounts: Map<Long, IntArray> = buildMap {
        for (visit in visits) {
            val buckets = getOrPut(visit.placeId) { IntArray(BUCKETS) }
            val seen = HashSet<Int>()
            // 滞在の始まりの時刻から、現地の正時ごとに進める（始まりから1時間ずつ進めると、9:50〜10:40 の10時台が抜ける）
            var hour = java.time.Instant.ofEpochMilli(visit.startTime).atZone(zone).truncatedTo(java.time.temporal.ChronoUnit.HOURS)
            var hours = 0
            while (hours < MAX_HOURS_PER_VISIT) {
                // 終わりがちょうど正時なら、その時刻の枠には滞在していない（始まりの枠だけは必ず数える）
                if (hours > 0 && hour.toInstant().toEpochMilli() >= visit.endTime) break
                val bucket = bucketOf(hour)
                if (seen.add(bucket)) buckets[bucket]++
                hour = hour.plusHours(1)
                hours++
            }
        }
    }

    private val staysByPlace: Map<Long, List<TimeRange>> = visits.groupBy({ it.placeId }) { TimeRange(it.startTime, it.endTime) }

    /** 場所を訪れた滞在 */
    fun stays(placeId: Long): List<TimeRange> = staysByPlace[placeId].orEmpty()

    /** ユーザーが場所 [placeId] と決めた滞在（[except] に重なるものは除く） */
    fun chosen(placeId: Long, except: TimeRange): List<TimeRange> =
        feedback?.chosen(placeId).orEmpty().filterNot { it.start < except.end && it.end > except.start }

    /** 場所を訪れた回数 */
    fun visitCount(placeId: Long): Int = counts[placeId] ?: 0

    /**
     * その場所の訪問のうち時刻 [time] の枠に入る割合を、どの枠にも同じだけ訪れた場合と比べた対数（ラプラス平滑化）
     *
     * 訪問がなければ 0（どちらとも言えない）。よく訪れる時間帯なら正、訪れたことのない時間帯なら負。
     */
    fun timeOfWeekLogRatio(placeId: Long, time: Long): Double {
        val buckets = hourCounts[placeId] ?: return 0.0
        val total = buckets.sum()
        val inBucket = buckets[bucketOf(time)]
        return kotlin.math.ln((inBucket + 1.0) / (total + BUCKETS) * BUCKETS)
    }

    private fun bucketOf(time: Long): Int = bucketOf(java.time.Instant.ofEpochMilli(time).atZone(zone))

    private fun bucketOf(local: java.time.ZonedDateTime): Int {
        val weekend = local.dayOfWeek == java.time.DayOfWeek.SATURDAY || local.dayOfWeek == java.time.DayOfWeek.SUNDAY
        return (if (weekend) 24 else 0) + local.hour
    }

    companion object {
        private const val BUCKETS = 48

        /** 1回の訪問で数える時刻の枠の上限（時間） */
        const val MAX_HOURS_PER_VISIT = 24

        /** 割り当てに使う訪問の履歴の長さ（これより古い訪問は、今の生活の手がかりとして使わない） */
        const val HISTORY_MS = 365L * 24 * 60 * 60 * 1000L

        /**
         * 割り当てに使う訪問の履歴を読む（[HISTORY_MS] 以内。[excludeStart]〜[excludeEnd] に重なる訪問は除く）
         *
         * 作り直す日・表示する日の訪問を除くのは、その日の割り当て自身を根拠にしないため。ユーザーが付けた正誤は、その日のものも使う。
         * 確定処理と画面が同じ選び方になるよう、どちらもこれで読む。
         */
        suspend fun load(
            placeDao: com.harugon.trode.data.local.PlaceDao,
            now: Long,
            zone: java.time.ZoneId,
            excludeStart: Long,
            excludeEnd: Long
        ): PlacePriors {
            val since = now - HISTORY_MS
            val visits = placeDao.getVisitsSince(since)
            val feedback = PlaceFeedback(placeDao.getPlaceMarks(minOf(since, excludeStart)), placeDao.getPlaceCorrections(since), visits, placeDao.getNamedSingleVisits(since))
            return PlacePriors(excluding(visits, excludeStart, excludeEnd), zone, feedback.takeUnless { it.isEmpty })
        }

        /** [excludeStart]〜[excludeEnd] に重なる訪問を除く（読むときと、画面で履歴の変化を監視するときで同じものを選ぶ） */
        fun excluding(visits: List<VisitEntity>, excludeStart: Long, excludeEnd: Long): List<VisitEntity> =
            visits.filter { it.endTime < excludeStart || it.startTime > excludeEnd }
    }
}

/**
 * 滞在履歴から自宅・職場を推定する
 *
 * - 自宅: 夜間（22時〜翌6時）に最も長く滞在した場所
 * - 職場: 平日の日中（9時〜18時）に最も長く滞在した、自宅以外の場所
 *
 * いずれも複数日の実績を条件にし、1日だけの外泊・出張で誤認しないようにする。
 *
 * ユーザーが手動で設定した自宅・職場（fixedHomeId / fixedWorkId）は常に優先し、
 * その種別は推定しない。また手動設定済みの場所が、もう一方の種別に推定されることもない。
 */
object PlaceInference {

    private const val HOUR = 60 * 60 * 1000L

    const val NIGHT_START_HOUR = 22
    const val NIGHT_END_HOUR = 6
    const val WORK_START_HOUR = 9
    const val WORK_END_HOUR = 18

    /** 自宅と認める夜間滞在の合計 */
    const val HOME_MIN_TOTAL_MS = 4 * HOUR

    /** 職場と認める平日日中滞在の合計 */
    const val WORK_MIN_TOTAL_MS = 6 * HOUR

    /** 実績として数える1日あたりの最小滞在 */
    const val MIN_DAILY_MS = 1 * HOUR

    /** 必要な実績日数 */
    const val MIN_DAYS = 2

    data class Result(val homePlaceId: Long?, val workPlaceId: Long?)

    fun infer(
        visits: List<VisitEntity>,
        timeZone: TimeZone,
        fixedHomeId: Long? = null,
        fixedWorkId: Long? = null
    ): Result {
        val nightTotals = mutableMapOf<Long, Long>()
        val nightDays = mutableMapOf<Long, MutableSet<Long>>()
        val workTotals = mutableMapOf<Long, Long>()
        val workDays = mutableMapOf<Long, MutableSet<Long>>()

        val calendar = Calendar.getInstance(timeZone)
        for (visit in visits) {
            if (visit.endTime <= visit.startTime) continue

            // 夜間ウィンドウは前日22時から始まるため、開始日の前日から走査する
            calendar.timeInMillis = visit.startTime
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            calendar.add(Calendar.DAY_OF_YEAR, -1)

            while (calendar.timeInMillis <= visit.endTime) {
                val dayStart = calendar.timeInMillis
                val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)

                val nightStart = at(calendar, NIGHT_START_HOUR)
                calendar.add(Calendar.DAY_OF_YEAR, 1)
                val nightEnd = at(calendar, NIGHT_END_HOUR)
                calendar.add(Calendar.DAY_OF_YEAR, -1)
                val night = overlap(visit.startTime, visit.endTime, nightStart, nightEnd)
                if (night > 0) {
                    nightTotals.merge(visit.placeId, night, Long::plus)
                    if (night >= MIN_DAILY_MS) nightDays.getOrPut(visit.placeId) { mutableSetOf() }.add(dayStart)
                }

                if (dayOfWeek != Calendar.SATURDAY && dayOfWeek != Calendar.SUNDAY) {
                    val work = overlap(
                        visit.startTime, visit.endTime,
                        at(calendar, WORK_START_HOUR), at(calendar, WORK_END_HOUR)
                    )
                    if (work > 0) {
                        workTotals.merge(visit.placeId, work, Long::plus)
                        if (work >= MIN_DAILY_MS) workDays.getOrPut(visit.placeId) { mutableSetOf() }.add(dayStart)
                    }
                }

                calendar.timeInMillis = dayStart
                calendar.add(Calendar.DAY_OF_YEAR, 1)
            }
        }

        val home = fixedHomeId ?: nightTotals.entries
            .filter { it.key != fixedWorkId }
            .filter { it.value >= HOME_MIN_TOTAL_MS && (nightDays[it.key]?.size ?: 0) >= MIN_DAYS }
            .maxByOrNull { it.value }
            ?.key

        val work = fixedWorkId ?: workTotals.entries
            .filter { it.key != home }
            .filter { it.value >= WORK_MIN_TOTAL_MS && (workDays[it.key]?.size ?: 0) >= MIN_DAYS }
            .maxByOrNull { it.value }
            ?.key

        return Result(homePlaceId = home, workPlaceId = work)
    }

    /**
     * 滞在のうち夜間（22時〜翌6時）に重なる時間
     *
     * 自宅と推定されるには複数日の実績が要るため、推定前の「自宅かもしれない場所」を
     * 見分けるのに使う（周辺施設の問い合わせで自宅の位置を送らないため）。
     */
    fun nightOverlapMs(startTime: Long, endTime: Long, timeZone: TimeZone): Long {
        if (endTime <= startTime) return 0L
        val calendar = Calendar.getInstance(timeZone)
        // 夜間ウィンドウは前日22時から始まるため、開始日の前日から走査する
        calendar.timeInMillis = startTime
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        calendar.add(Calendar.DAY_OF_YEAR, -1)

        var total = 0L
        while (calendar.timeInMillis <= endTime) {
            val nightStart = at(calendar, NIGHT_START_HOUR)
            calendar.add(Calendar.DAY_OF_YEAR, 1)
            total += overlap(startTime, endTime, nightStart, at(calendar, NIGHT_END_HOUR))
        }
        return total
    }

    private fun at(calendar: Calendar, hour: Int): Long {
        val copy = calendar.clone() as Calendar
        copy.set(Calendar.HOUR_OF_DAY, hour)
        return copy.timeInMillis
    }

    private fun overlap(start: Long, end: Long, windowStart: Long, windowEnd: Long): Long =
        max(0L, min(end, windowEnd) - max(start, windowStart))
}

/**
 * 場所の中心を訪問から育てる
 *
 * 場所は最初の滞在の中心で作られるため、そのときの測位がずれていると、以後ずっとずれた中心で
 * 照合することになる。訪問が増えたら、訪問の中心の重み付き平均に寄せる。
 */
object PlaceRefiner {

    /** 中心を動かすのに必要な訪問の数と合計時間 */
    const val MIN_VISITS = 2
    const val MIN_TOTAL_MS = 30 * 60 * 1000L

    /** 1回の訪問の重みの上限（自宅の長い夜1回に引っ張られすぎない） */
    const val MAX_VISIT_WEIGHT_MS = 4 * 60 * 60 * 1000L

    /** これより小さい動きでは中心を書き換えない（場所の一覧の送り直しを増やさない） */
    const val MIN_MOVE_M = 10.0

    /**
     * 訪問から求めた新しい中心（動かさなくてよければ null）
     */
    fun refinedCenter(place: PlaceEntity, visits: List<VisitEntity>): Pair<Double, Double>? {
        val own = visits.filter { it.placeId == place.placeId && it.endTime > it.startTime }
        if (own.size < MIN_VISITS || own.sumOf { it.endTime - it.startTime } < MIN_TOTAL_MS) return null

        var sumW = 0.0
        var sumLat = 0.0
        var sumLon = 0.0
        for (v in own) {
            val w = min(v.endTime - v.startTime, MAX_VISIT_WEIGHT_MS).toDouble()
            sumW += w
            sumLat += v.latitude * w
            sumLon += GeoMath.unwrapLongitude(place.longitude, v.longitude) * w
        }
        val lat = sumLat / sumW
        val lon = GeoMath.normalizeLongitude(sumLon / sumW)
        return if (GeoMath.distance(place.latitude, place.longitude, lat, lon) >= MIN_MOVE_M) lat to lon else null
    }
}
