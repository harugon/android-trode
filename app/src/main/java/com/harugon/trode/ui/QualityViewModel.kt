package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.data.local.ConfirmationEntity
import com.harugon.trode.diagnostics.Confirmations
import com.harugon.trode.diagnostics.QualityDay
import com.harugon.trode.diagnostics.QualityIssue
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.diagnostics.QualityRepository
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.TimelineRepository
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
 * @property candidates まだ「正しい」としていない候補の数（「あとで」にしたものも含む。まとめて確かめると一緒に印が付く）
 */
data class DayReview(val state: Confirmations.DayState, val visits: Int, val trips: Int, val candidates: Int)

/**
 * @property issues まだ確かめていない候補（「あとで」にしたものは除く。読み込み中は null）
 * @property confirmed 「正しい」と確かめた候補
 * @property later 「あとで」にして隠している候補の数
 * @property reviews 1日まとめて確かめられる日
 */
data class QualityState(
    val days: Int,
    val end: LocalDate? = null,
    val today: Boolean = false,
    val issues: Map<LocalDate, List<QualityIssue>>? = null,
    val failed: Boolean = false,
    val confirmed: Map<LocalDate, List<QualityIssue>> = emptyMap(),
    val later: Int = 0,
    val reviews: Map<LocalDate, DayReview> = emptyMap(),
    val showConfirmed: Boolean = false
)

/** 画面の下に出す知らせ（[undoIds] があれば、その印を外して元に戻せる） */
data class QualityMessage(val text: String, val undoIds: List<Long> = emptyList())

/** 「あとで」にした候補の見分け方（画面を開いている間だけ使う） */
internal val QualityIssue.laterKey: String get() = "${kind.name}|$start|$end"

/** 読み込んだ日 [found] に、確認済みの印 [marks] と「あとで」[later] を重ねる。[today] より前の日だけまとめて確かめられる */
internal fun QualityState.reviewed(
    found: List<QualityDay>,
    marks: List<ConfirmationEntity>,
    later: Set<String>,
    showConfirmed: Boolean,
    today: LocalDate
): QualityState {
    val open = LinkedHashMap<LocalDate, List<QualityIssue>>()
    val confirmed = LinkedHashMap<LocalDate, List<QualityIssue>>()
    val reviews = LinkedHashMap<LocalDate, DayReview>()
    var hidden = 0
    for (quality in found) {
        val date = quality.day.date
        val (done, left) = quality.issues.partition { Confirmations.isConfirmed(it, marks) }
        val visible = left.filterNot { it.laterKey in later }
        hidden += left.size - visible.size
        if (visible.isNotEmpty()) open[date] = visible
        if (done.isNotEmpty()) confirmed[date] = done
        if (date < today && quality.segments.isNotEmpty()) {
            reviews[date] = DayReview(
                Confirmations.dayState(date, quality.segments, marks),
                visits = quality.segments.count { it.target == ConfirmationEntity.VISIT },
                trips = quality.segments.count { it.target == ConfirmationEntity.TRIP },
                candidates = left.size
            )
        }
    }
    return copy(issues = open, confirmed = confirmed, later = hidden, reviews = reviews, showConfirmed = showConfirmed)
}

internal fun QualityIssue.target(date: LocalDate): TimelineTarget {
    val focus = when (kind) {
        QualityKind.VISIT -> TimelineFocus(TimelineItem.Kind.VISIT, start, end, placeId)
        QualityKind.MODE -> TimelineFocus(TimelineItem.Kind.TRIP, start, end)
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
    private val requests: TimelineRequests,
    private val clock: AppClock
) : ViewModel() {
    private val anchor = saved.get<String>("qualityDate")?.toLongOrNull()?.let(LocalDate::ofEpochDay)
    private val refresh = MutableStateFlow(0)
    private val days = saved.getStateFlow("qualityDays", if (anchor == null) 7 else 1)

    // 「あとで」は確認済みにせず、この画面を開いている間だけ隠す（次に開いたときはまた候補に出る）
    private val later = saved.getStateFlow("qualityLater", arrayListOf<String>())
    private val showConfirmed = saved.getStateFlow("qualityShowConfirmed", false)

    @Volatile private var loaded: List<QualityDay> = emptyList()
    @Volatile private var marks: List<ConfirmationEntity> = emptyList()

    private val _messages = MutableSharedFlow<QualityMessage>(extraBufferCapacity = 1)
    val messages: SharedFlow<QualityMessage> = _messages.asSharedFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val state = combine(days, refresh) { period, _ -> period }.flatMapLatest { period ->
        flow {
            val zone = clock.zone()
            val today = timeline.today(zone)
            val end = anchor ?: today
            val loading = QualityState(period, end, end == today)
            emit(loading)
            val found = quality.load(end, period, zone)
            loaded = found
            // 候補は開いた時点の値のまま、確認済みの印だけをその場で重ね直す（読み込み直さないので、一覧の位置が動かない）
            emitAll(
                combine(
                    quality.observeConfirmations(found.last().day.start, found.first().day.end), later, showConfirmed
                ) { marks, hidden, shown ->
                    this@QualityViewModel.marks = marks
                    loading.reviewed(found, marks, hidden.toSet(), shown, today)
                }
            )
        }.catch { emit(QualityState(period, failed = true)) }
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), QualityState(days.value))

    fun setDays(value: Int) { saved["qualityDays"] = value }
    fun reload() { refresh.value++ }
    fun open(date: LocalDate, issue: QualityIssue) = requests.open(issue.target(date))

    /** 候補を「正しい」と確かめる（記録も判定も変えない） */
    fun confirm(date: LocalDate, issue: QualityIssue) = edit {
        val id = timeline.confirm(date, Confirmations.of(issue))
        if (id == null) QualityMessage("場所が削除されています。右上のボタンで調べ直してください")
        else QualityMessage("「正しい」にしました", listOf(id))
    }

    /** 確認済みにはせず、この画面を閉じるまで隠す */
    fun later(issue: QualityIssue) {
        saved["qualityLater"] = ArrayList((later.value + issue.laterKey).distinct())
    }

    fun showLater() { saved["qualityLater"] = arrayListOf<String>() }

    fun setShowConfirmed(value: Boolean) { saved["qualityShowConfirmed"] = value }

    /** 確かめた候補を、もう一度候補に戻す */
    fun restore(issue: QualityIssue) = edit {
        val target = Confirmations.of(issue)
        timeline.clearConfirmations(marks.filter { Confirmations.matches(it, target) }.map { it.confirmationId })
        null
    }

    fun undo(message: QualityMessage) = edit {
        timeline.clearConfirmations(message.undoIds)
        null
    }

    /** [date] の、この画面で見た滞在・移動と候補をまとめて「正しい」と確かめる */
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
                QualityMessage("保存できませんでした")
            }
            message?.let { _messages.emit(it) }
        }
    }
}
