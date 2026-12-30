package com.harugon.trode.diagnostics

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.ModeCorrectionEntity
import com.harugon.trode.data.local.VisitCorrectionEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TimeRange
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 見比べる判定のしかた */
enum class JudgementVariant(@param:StringRes private val labelRes: Int) {
    /** 近所の散歩を滞在に含めていたころの判定 */
    BEFORE(R.string.previous_logic),
    CURRENT(R.string.current_logic),

    /** 今の判定に、場所ごとの位置のずれの癖を足したもの（試すだけで、タイムラインには使っていない） */
    DRIFT(R.string.with_drift_considered);

    val label: String get() = txt(labelRes)
}

/**
 * ユーザーが答えた滞在・移動（1日分）
 *
 * @property visits いたと答えた滞在
 * @property trips 移動手段を答えた移動
 * @property notVisits 滞在ではないと答えた時間
 */
data class DayAnswers(val visits: List<Visit>, val trips: List<Trip>, val notVisits: List<TimeRange>) {
    /**
     * @property startGiven 始まりの時刻を自分で決めたか（「合っている」と答えただけの時刻は、そのときの判定の時刻でしかない）
     * @property endGiven 終わりの時刻を自分で決めたか
     */
    data class Visit(val range: TimeRange, val startGiven: Boolean, val endGiven: Boolean)
    data class Trip(val range: TimeRange, val mode: MovementMode)

    val size: Int get() = visits.size + trips.size + notVisits.size
}

/**
 * 答えと判定がどれだけ合ったか
 *
 * @property visits 答えた滞在の数、[visitsFound] はそのうち判定にもあった数
 * @property startErrorsMs 自分で時刻を決めた滞在の、到着のずれ（絶対値）。[endErrorsMs] は出発のずれ
 * @property splits 答えた滞在の中に、判定が出した移動の数（余計な移動）
 * @property notVisits 滞在ではないと答えた時間の数、[wrongVisits] はそのうち判定が滞在にした数
 * @property trips 答えた移動の数、[tripsFound] はそのうち判定でも移動だった数
 * @property tripMs 答えた移動の時間、[rightModeMs] はそのうち移動手段が合っていた時間
 */
data class AnswerScore(
    val visits: Int = 0,
    val visitsFound: Int = 0,
    val startErrorsMs: List<Long> = emptyList(),
    val endErrorsMs: List<Long> = emptyList(),
    val splits: Int = 0,
    val notVisits: Int = 0,
    val wrongVisits: Int = 0,
    val trips: Int = 0,
    val tripsFound: Int = 0,
    val tripMs: Long = 0,
    val rightModeMs: Long = 0
) {
    operator fun plus(o: AnswerScore) = AnswerScore(
        visits + o.visits, visitsFound + o.visitsFound, startErrorsMs + o.startErrorsMs, endErrorsMs + o.endErrorsMs, splits + o.splits,
        notVisits + o.notVisits, wrongVisits + o.wrongVisits, trips + o.trips, tripsFound + o.tripsFound, tripMs + o.tripMs, rightModeMs + o.rightModeMs
    )
}

/** 判定を変えたことで、増えた・消えた移動の1件 */
data class JudgementChange(val date: LocalDate, val trip: SegmentOutline, val added: Boolean)

/**
 * 答え合わせの結果
 *
 * @property days 見比べた日の数、[answeredDays] はそのうち答えのある日の数
 * @property answers 答えの数
 * @property walks 前の判定から今の判定で変わった移動、[drift] は今の判定からずれも考慮して変わる移動（新しい順）
 * @property driftPlaces ずれの癖を覚えられた場所があったか
 */
data class AnswerCheckReport(
    val days: Int,
    val answeredDays: Int,
    val answers: Int,
    val scores: Map<JudgementVariant, AnswerScore>,
    val walks: List<JudgementChange>,
    val drift: List<JudgementChange>,
    val driftPlaces: Boolean
)

/**
 * 答え合わせ: ユーザーの手直し・「合っている」の答えと、判定のしかたごとの結果を比べる
 *
 * 数えるだけで、記録・判定・手直しは変えない。android.* に依存しないため、JVMユニットテストで検証できる。
 */
object AnswerCheck {

    /** 答えがこれより少なければ、数字は参考にとどめるよう知らせる */
    const val FEW_ANSWERS = 20

    /** これより短い移動は、余計な移動に数えない */
    private const val MIN_SPLIT_MS = 60_000L

    /**
     * [day] の答えを集める
     *
     * 手直しと同じ時間に「合っている」の答えもあれば、手直しだけを使う（同じことを二度数えない）。
     */
    fun answers(
        day: TimeRange, marks: List<ConfirmationEntity>, modes: List<ModeCorrectionEntity>, visits: List<VisitCorrectionEntity>
    ): DayAnswers {
        fun clip(start: Long, end: Long) = TimeRange(max(start, day.start), min(end, day.end)).takeIf { it.end - it.start >= MIN_SPLIT_MS }
        val corrected = visits.mapNotNull { c -> clip(c.startTime, c.endTime)?.let { c to it } }
        val modeAnswers = modes.mapNotNull { c ->
            val mode = modeOf(c.mode) ?: return@mapNotNull null
            clip(c.startTime, c.endTime)?.let { DayAnswers.Trip(it, mode) }
        }
        val taken = corrected.map { it.second }

        val foundVisits = corrected.filterNot { it.first.asTrip }.mapTo(mutableListOf()) { (c, range) ->
            DayAnswers.Visit(range, startGiven = c.startTime > day.start, endGiven = !c.openEnd && c.endTime < day.end)
        }
        val foundTrips = modeAnswers.toMutableList()
        // 同じ滞在・移動に何度も答えていれば、新しい答えだけを使う
        for (mark in marks.sortedByDescending { it.createdAt }) {
            val range = clip(mark.startTime, mark.endTime) ?: continue
            if (taken.any { overlap(it, range) > MIN_SPLIT_MS }) continue
            when (mark.target) {
                ConfirmationEntity.VISIT, ConfirmationEntity.DAY_VISIT ->
                    if (foundVisits.none { overlap(it.range, range) > MIN_SPLIT_MS }) foundVisits += DayAnswers.Visit(range, startGiven = false, endGiven = false)
                ConfirmationEntity.TRIP, ConfirmationEntity.DAY_TRIP -> {
                    val mode = mark.mode?.let(::modeOf) ?: continue
                    if (foundTrips.none { overlap(it.range, range) > MIN_SPLIT_MS }) foundTrips += DayAnswers.Trip(range, mode)
                }
            }
        }
        return DayAnswers(
            foundVisits.sortedBy { it.range.start }, foundTrips.sortedBy { it.range.start },
            corrected.filter { it.first.asTrip }.map { it.second }
        )
    }

    /** 答え [answers] と、判定 [judged]（1日分）を比べる */
    fun score(answers: DayAnswers, judged: List<SegmentOutline>): AnswerScore {
        val visits = judged.filter { it.kind == SegmentOutline.Kind.VISIT }
        val trips = judged.filter { it.kind == SegmentOutline.Kind.TRIP }
        var score = AnswerScore(
            visits = answers.visits.size,
            notVisits = answers.notVisits.size,
            wrongVisits = answers.notVisits.count { range -> covers(range, visits.sumOf { overlap(it.range, range) }) },
            trips = answers.trips.size,
            tripsFound = answers.trips.count { answer -> covers(answer.range, trips.sumOf { overlap(it.range, answer.range) }) },
            tripMs = answers.trips.sumOf { it.range.end - it.range.start },
            rightModeMs = answers.trips.sumOf { answer -> trips.filter { it.mode == answer.mode }.sumOf { overlap(it.range, answer.range) } }
        )
        for (answer in answers.visits) {
            // 半分以上がこの滞在に入る判定だけを、同じ滞在とみなす（前後の滞在まで1つにつないだ判定は合っていない）
            val same = visits.filter { covers(it.range, overlap(it.range, answer.range)) }
            score = score.copy(splits = score.splits + trips.count { it.durationMs >= MIN_SPLIT_MS && covers(it.range, overlap(it.range, answer.range)) })
            if (!covers(answer.range, same.sumOf { overlap(it.range, answer.range) })) continue
            score = score.copy(
                visitsFound = score.visitsFound + 1,
                startErrorsMs = if (answer.startGiven) score.startErrorsMs + abs(same.minOf { it.start } - answer.range.start) else score.startErrorsMs,
                endErrorsMs = if (answer.endGiven) score.endErrorsMs + abs(same.maxOf { it.end } - answer.range.end) else score.endErrorsMs
            )
        }
        return score
    }

    /** [before] から [after] で増えた・消えた移動 */
    fun changes(date: LocalDate, before: List<SegmentOutline>, after: List<SegmentOutline>): List<JudgementChange> {
        val delta = TimelineDelta.of(before, after)
        return (delta.addedTrips.map { JudgementChange(date, it, added = true) } + delta.removedTrips.map { JudgementChange(date, it, added = false) })
            .sortedByDescending { it.trip.start }
    }

    private val SegmentOutline.range get() = TimeRange(start, end)

    private fun overlap(a: TimeRange, b: TimeRange): Long = max(0L, min(a.end, b.end) - max(a.start, b.start))

    private fun covers(range: TimeRange, ms: Long): Boolean = ms > 0 && ms * 2 >= range.end - range.start

    private fun modeOf(name: String): MovementMode? = MovementMode.entries.firstOrNull { it.name == name }
}
