package com.harugon.trode.ui

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.R
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityDay
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.RailRepository
import com.harugon.trode.timeline.RailRides
import com.harugon.trode.timeline.PoiCandidate
import com.harugon.trode.timeline.TimeRange
import com.harugon.trode.timeline.TimelineRepository
import com.harugon.trode.timeline.UndoResult
import com.harugon.trode.ui.screens.PlaceAnswer
import com.harugon.trode.ui.screens.TripModeChoice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/**
 * 1日まとめての確認（終わった日だけ）
 *
 * @property candidates まだ「合っている」としていない候補の数（保留にした [held] 件も含む。まとめて確かめると一緒に印が付く）
 * @property undecided 電車か車か・路線を選んで決めるもの（まとめて確かめても残る。移動手段を確かめたあとに聞くものも数える）
 */
data class DayReview(val state: Confirmations.DayState, val visits: Int, val trips: Int, val candidates: Int, val undecided: Int = 0, val held: Int = 0)

/** 一覧で選んだ1件 */
data class Picked(val date: LocalDate, val issue: QualityIssue) {
    val key: String get() = "$date ${issue.kind} ${issue.start}"
}

/** 答えの状態（一覧の絞り込み） */
enum class QualityFilter(@param:StringRes private val labelRes: Int, @param:StringRes private val emptyRes: Int) {
    /** まだ答えていない（判定が変わって、もう一度確かめるものも入る） */
    OPEN(R.string.not_checked, R.string.nothing_left_to_check_in_this_period),

    /** 自動の判定で合っている、と答えた */
    CONFIRMED(R.string.checked, R.string.no_checked_records_in_this_period),

    /** 合っているとも違うとも決めずに、「未確認」から外した */
    HELD(R.string.on_hold, R.string.no_records_on_hold_in_this_period);

    val label: String get() = txt(labelRes)
    val empty: String get() = txt(emptyRes)
}

/**
 * @property issues まだ答えていない候補（表示するだけの [problems] も入る。読み込み中は null）
 * @property confirmed 「合っている」と確かめた候補
 * @property held 「今回は保留する」とした候補
 * @property changed 前に確かめたあとで判定が変わった候補と、変わったところ
 * @property reviews 1日まとめて確かめられる日
 * @property filter 選んだ絞り込み
 */
data class QualityState(
    val days: Int,
    val end: LocalDate? = null,
    val today: Boolean = false,
    val issues: Map<LocalDate, List<QualityIssue>>? = null,
    val failed: Boolean = false,
    val confirmed: Map<LocalDate, List<QualityIssue>> = emptyMap(),
    val held: Map<LocalDate, List<QualityIssue>> = emptyMap(),
    val changed: Map<Picked, String> = emptyMap(),
    val reviews: Map<LocalDate, DayReview> = emptyMap(),
    val filter: QualityFilter = QualityFilter.OPEN
) {
    /** [filter] で出すもの（日ごと） */
    fun list(filter: QualityFilter): Map<LocalDate, List<QualityIssue>> = when (filter) {
        QualityFilter.OPEN -> unanswered { it.kind.isJudgement }
        QualityFilter.CONFIRMED -> confirmed
        QualityFilter.HELD -> held
    }

    /** 記録の途切れ・測位の問題（起きたことの知らせなので、答えは求めない） */
    val problems: Map<LocalDate, List<QualityIssue>> get() = unanswered { !it.kind.isJudgement }

    private fun unanswered(shown: (QualityIssue) -> Boolean) = issues.orEmpty().mapValues { (_, found) -> found.filter(shown) }.filterValues { it.isNotEmpty() }
}

/** 特定できていない滞在先を「このままでよい」としたときの知らせ */
internal val KEPT_UNKNOWN_PLACE: String get() = txt(R.string.marked_as_checked_without_choosing_a)

/** 画面の下に出す知らせ（[undo] があれば、元に戻せる） */
class QualityMessage(val text: String, val undo: (() -> Unit)? = null)

/** 読み込んだ日 [found] に、付けた印 [marks] を重ねる。[today] より前の日だけまとめて確かめられる */
internal fun QualityState.reviewed(
    found: List<QualityDay>,
    marks: List<ConfirmationEntity>,
    filter: QualityFilter,
    today: LocalDate
): QualityState {
    val open = LinkedHashMap<LocalDate, List<QualityIssue>>()
    val confirmed = LinkedHashMap<LocalDate, List<QualityIssue>>()
    val reviews = LinkedHashMap<LocalDate, DayReview>()
    val held = LinkedHashMap<LocalDate, List<QualityIssue>>()
    val changed = HashMap<Picked, String>()
    for (quality in found) {
        val date = quality.day.date
        val (done, left) = Confirmations.inOrder(quality.issues, marks).partition { Confirmations.isConfirmed(it, marks) }
        val (hidden, visible) = left.partition { Confirmations.isSkipped(it, marks) }
        if (hidden.isNotEmpty()) held[date] = hidden
        visible.forEach { issue -> Confirmations.changedSince(issue, marks)?.let { changed[Picked(date, issue)] = it } }
        if (visible.isNotEmpty()) open[date] = visible
        if (done.isNotEmpty()) confirmed[date] = done
        if (date < today && quality.segments.isNotEmpty()) {
            reviews[date] = DayReview(
                Confirmations.dayState(date, quality.segments, marks),
                visits = quality.segments.count { it.target == ConfirmationEntity.VISIT },
                trips = quality.segments.count { it.target == ConfirmationEntity.TRIP },
                candidates = left.count { it.kind.hasAnswer },
                undecided = quality.issues.count { it.kind.isJudgement && !it.kind.hasAnswer && !Confirmations.isSkipped(it, marks) },
                held = hidden.count { it.kind.hasAnswer }
            )
        }
    }
    return copy(issues = open, confirmed = confirmed, held = held, changed = changed, reviews = reviews, filter = filter)
}

/** 直すダイアログに渡す滞在・移動 */
internal fun QualityIssue.toItem() = TimelineItem(
    kind = if (mode == null) TimelineItem.Kind.VISIT else TimelineItem.Kind.TRIP, startTime = start, endTime = end,
    placeId = placeId, placeName = title.takeIf { mode == null }, isPlaceUnknown = isPlaceUnknown, centerLatitude = position?.first, centerLongitude = position?.second,
    mode = mode?.let { name -> MovementMode.entries.firstOrNull { it.name == name } }
)

internal fun QualityIssue.target(date: LocalDate): TimelineTarget {
    val focus = when (kind) {
        QualityKind.VISIT, QualityKind.PLACE -> TimelineFocus(TimelineItem.Kind.VISIT, start, end, placeId)
        QualityKind.MODE, QualityKind.VEHICLE, QualityKind.RAIL -> TimelineFocus(TimelineItem.Kind.TRIP, start, end)
        else -> null
    }
    // 途切れや却下された測位点には詳細画面がないので、その時刻に一覧を合わせる。
    return TimelineTarget(date, focus, if (focus == null) start + (end - start) / 2 else null)
}

@HiltViewModel
class QualityViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val quality: QualityRepository,
    private val timeline: TimelineRepository,
    private val rails: RailRepository,
    clock: AppClock
) : ViewModel() {
    private val stayFixes = StayFixes(timeline, clock)
    private val anchor = saved.get<String>("qualityDate")?.toLongOrNull()?.let(LocalDate::ofEpochDay)
    private val refresh = MutableStateFlow(0)

    /** 今の一覧を出したまま読み直すか（判定を直したあと。読み込み中の表示に替えると、一覧の位置が先頭に戻る） */
    @Volatile private var quiet = false
    private val days = saved.getStateFlow("qualityDays", saved.get<String>("qualityPeriod")?.toIntOrNull() ?: if (anchor == null) 7 else 1)

    private val filter = saved.getStateFlow("qualityFilter", QualityFilter.OPEN.name)

    @Volatile private var loaded: List<QualityDay> = emptyList()
    @Volatile private var marks: List<ConfirmationEntity> = emptyList()

    private val _messages = MutableSharedFlow<QualityMessage>(extraBufferCapacity = 1)
    val messages: SharedFlow<QualityMessage> = _messages.asSharedFlow()

    private val _placeSave = MutableStateFlow<VisitSave>(VisitSave.Idle)

    /** 「ここはどこ？」の画面の保存の状態 */
    val placeSave: StateFlow<VisitSave> = _placeSave.asStateFlow()

    /** 「滞在先を変更」の画面を閉じた（前の保存の結果を残さない） */
    fun leavePlaceEdit() {
        if (_placeSave.value != VisitSave.Saving) _placeSave.value = VisitSave.Idle
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state = combine(days, refresh) { period, _ -> period }.flatMapLatest { period ->
        flow {
            val zone = clock.zone()
            val today = timeline.today(zone)
            val end = anchor ?: today
            val loading = QualityState(period, end, end == today)
            if (!quiet) emit(loading)
            quiet = false
            val found = quality.load(end, period, zone)
            loaded = found
            // 候補は開いた時点の値のまま、確認済みの印だけをその場で重ね直す（読み込み直さないので、一覧の位置が動かない）
            emitAll(
                combine(
                    quality.observeConfirmations(found.last().day.start, found.first().day.end), filter
                ) { marks, name ->
                    this@QualityViewModel.marks = marks
                    loading.reviewed(found, marks, QualityFilter.entries.firstOrNull { it.name == name } ?: QualityFilter.OPEN, today)
                }
            )
        }.catch { emit(QualityState(period, failed = true)) }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), QualityState(days.value))

    fun setDays(value: Int) {
        quiet = false
        saved["qualityDays"] = value
    }

    fun reload() {
        quiet = false
        refresh.value++
    }

    private fun reloadQuietly() {
        quiet = true
        refresh.value++
    }

    /** 候補を開いて、地図で見ている間か */
    private var away = false

    /** 候補を開く */
    fun open() {
        away = true
        quiet = true
    }

    /** 開いた候補から戻った（そこで答えた・直したことを、一覧の位置を保ったまま反映する） */
    fun returned() {
        if (!away) return
        away = false
        reloadQuietly()
    }

    /** 候補をまとめて「合っている」と確かめる（記録も判定も変えない）。電車か車か・路線・特定できていない場所のように答えを選んでもらうものは、そのまま残す */
    fun confirm(picked: List<Picked>) = edit { confirmed(picked) }

    /** 特定できていない滞在先を、決めないままでよいとする */
    fun keepUnknown(one: Picked) = edit { keptUnknown(one) }

    /** 合っているとも違うとも決めずに、「未確認」から外す（次に開いたときも出さない。判定が変わればまた出る） */
    fun hold(picked: List<Picked>) = edit { held(picked) }

    private suspend fun confirmed(picked: List<Picked>): QualityMessage {
        val (answered, left) = picked.partition { it.issue.hasAnswer }
        return mark(answered, Confirmations::of) { count ->
            (if (count == 1) txt(R.string.marked_as_correct) else txt(R.string.marked_as_checked, count)) + if (left.isEmpty()) "" else txt(R.string.that_need_a_choice_were_left, left.size)
        }
    }

    private suspend fun keptUnknown(one: Picked) = mark(listOf(one), Confirmations::of) { KEPT_UNKNOWN_PLACE }

    private suspend fun held(picked: List<Picked>) = mark(picked, Confirmations::skipOf) { count -> if (count == 1) txt(R.string.put_on_hold) else txt(R.string.put_on_hold_2, count) }

    private suspend fun mark(picked: List<Picked>, target: (QualityIssue) -> Confirmations.Target, message: (Int) -> String): QualityMessage {
        val ids = picked.mapNotNull { timeline.confirm(it.date, target(it.issue)) }
        return when {
            picked.isEmpty() -> QualityMessage(txt(R.string.answer_the_ones_that_need_a_choice_one))
            ids.isEmpty() -> DELETED
            else -> QualityMessage(message(ids.size), undoMarks(ids))
        }
    }

    private fun undoMarks(ids: List<Long>): () -> Unit = { edit { timeline.clearConfirmations(ids); null } }

    /** 滞在先に選べる場所（近い順に、場所と距離） */
    suspend fun placeChoices(issue: QualityIssue): List<Pair<PlaceEntity, Double>> = choices { stayFixes.places(issue.toItem()) }

    /** 滞在先に選べる、近くの施設（自動で決められなかったときの候補と、端末内のデータから） */
    suspend fun facilityChoices(issue: QualityIssue): List<PoiCandidate> = choices { stayFixes.facilities(issue.toItem()) }

    /** 候補を読めなければ、空の一覧にする（新しい場所か「現在の候補ではない」は選べる） */
    private suspend fun <T> choices(load: suspend () -> List<T>): List<T> = try {
        load()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

    /** 「ここはどこ？」の画面に渡す滞在（ほかの訪問も変えるかを、タイムラインから直すときと同じ条件で聞けるよう、自動の施設名も添える） */
    suspend fun placeItem(issue: QualityIssue): TimelineItem {
        val item = issue.toItem()
        return try {
            item.copy(autoPoiName = item.placeId?.let { timeline.getPlace(it) }?.poiName)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            item
        }
    }

    /** 同じ場所へ、ほかに来た回数 */
    suspend fun otherVisits(issue: QualityIssue): Int = stayFixes.otherVisits(issue.toItem())

    /** 「ここはどこ？」の画面で選んだことを保存する（続けて押しても1回だけ。結果は [placeSave] で知らせる。[everyVisit] は [StayFixes] を参照） */
    internal fun answerPlace(one: Picked, answer: PlaceAnswer, everyVisit: Boolean? = null) {
        if (_placeSave.value.isBusy) return
        _placeSave.value = VisitSave.Saving
        viewModelScope.launch {
            _placeSave.value = try {
                val message = when (answer) {
                    is PlaceAnswer.Known -> fixed(stayFixes.assignPlace(one.issue.toItem(), answer.placeId, everyVisit))
                    is PlaceAnswer.Facility -> fixed(stayFixes.assignFacility(one.issue.toItem(), answer.poi, everyVisit, one.date))
                    is PlaceAnswer.New -> fixed(stayFixes.assignNew(one.issue.toItem(), answer.place, everyVisit, one.date))
                    PlaceAnswer.NotHere -> rejectPlace(one)
                    PlaceAnswer.Correct -> if (one.issue.isPlaceUnknown) keptUnknown(one) else confirmed(listOf(one))
                    PlaceAnswer.Hold -> held(listOf(one))
                }
                if (message == null || message === DELETED) VisitSave.Failed(txt(R.string.the_place_wasnt_found_choose_again))
                else {
                    _messages.emit(message)
                    VisitSave.Saved()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                VisitSave.Failed(txt(R.string.couldnt_save_your_choice_is_still_here))
            }
        }
    }

    /** 場所を直した知らせ（元に戻すと、一緒に付けた名前と印も外す） */
    private fun fixed(fix: PlaceFix?): QualityMessage? = fix?.let {
        changed(txt(R.string.changed_the_place_of_the_stay)) { stayFixes.revert(it)?.let { blocked -> _messages.emit(QualityMessage(blocked.reason)) } }
    }

    /** 現在の候補ではない（どこかは分からない）、と決めて選び直す */
    private suspend fun rejectPlace(one: Picked): QualityMessage? {
        val issue = one.issue
        val rejection = issue.placeId?.let { timeline.rejectPlace(one.date, TimeRange(issue.start, issue.end), it) } ?: return null
        return changed(txt(R.string.noted_that_it_wasnt, issue.title)) { timeline.undoRejection(rejection) }
    }

    /** 移動手段（電車・車）を直す */
    fun correctTrip(issue: QualityIssue, choice: TripModeChoice) = edit {
        val item = issue.toItem()
        val correction = TripModeChoice.correctionFor(item, choice) ?: return@edit null
        changed(txt(R.string.changed_to_2, choice.label), timeline.correctTrip(issue.start, issue.end, correction, item.tripTitle))
    }

    /** 乗った路線を決める（[choice] は [RailCheck.choices] の番号。null なら鉄道ではない） */
    fun chooseRail(issue: QualityIssue, choice: Int?) = edit {
        val check = issue.rail ?: return@edit null
        val picked = choice?.let { check.choices.getOrNull(it) ?: return@edit null }
        val verdicts = picked?.let { RailRides.correct(rails.network(), it.second) } ?: RailRides.NOT_RAIL
        val ids = timeline.decideRail(check.ride.start, check.ride.end, verdicts)
        changed(picked?.let { txt(R.string.remembered_as, it.first) } ?: txt(R.string.removed_the_rail_line)) { timeline.clearRailDecisions(ids) }
    }

    private fun changed(text: String, editId: Long) = changed(text) { undo(editId) }

    private suspend fun undo(editId: Long) {
        (timeline.undo(editId) as? UndoResult.Blocked)?.let { _messages.emit(QualityMessage(it.reason)) }
    }

    /** 判定を直したので、候補を読み直す（[revert] で元に戻したときも） */
    private fun changed(text: String, revert: suspend () -> Unit): QualityMessage {
        reloadQuietly()
        return QualityMessage(text) { edit { revert(); reloadQuietly(); null } }
    }

    fun setFilter(value: QualityFilter) { saved["qualityFilter"] = value.name }

    /** 確認済み・保留を、「未確認」に戻す */
    fun restore(picked: List<Picked>) = edit {
        val targets = picked.flatMap { Confirmations.answersTo(it.issue) }
        timeline.clearConfirmations(marks.filter { mark -> targets.any { Confirmations.matches(mark, it) } }.map { it.confirmationId })
        QualityMessage(if (picked.size == 1) txt(R.string.set_back_to_not_checked) else txt(R.string.set_back_to_not_checked_2, picked.size))
    }

    /** [date] の、この画面で見た滞在・移動と候補をまとめて確認済みにする（記録も、ほかの日の場所の選び方も変えない） */
    fun confirmDay(date: LocalDate) = edit {
        loaded.firstOrNull { it.day.date == date }?.let { timeline.confirmDay(it.day, Confirmations.ofDay(it)) }
        null
    }

    fun clearDay(date: LocalDate) = edit {
        timeline.clearDayConfirmations(date)
        null
    }

    private fun edit(action: suspend () -> QualityMessage?) {
        viewModelScope.launch {
            val message = try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                QualityMessage(txt(R.string.couldnt_save))
            }
            message?.let { _messages.emit(it) }
        }
    }

    private companion object {
        val DELETED get() = QualityMessage(txt(R.string.the_place_has_been_deleted_check_again))
    }
}
