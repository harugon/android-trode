package com.harugon.trode.ui

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.harugon.trode.ask.AskConsent
import com.harugon.trode.ask.HistoryAnswer
import com.harugon.trode.ask.HistoryHit
import com.harugon.trode.ask.HistoryQuery
import com.harugon.trode.ask.HistoryQuestionReader
import com.harugon.trode.ask.HistoryRank
import com.harugon.trode.ask.HistoryRecordsRepository
import com.harugon.trode.ask.HistorySuggestion
import com.harugon.trode.ask.QuestionModel
import com.harugon.trode.ask.QuestionModelStatus
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PhotoLinks
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject

/**
 * 聞いた質問と、そこから読み取った条件
 *
 * @property query 調べる条件（読み取っている途中は null）
 * @property unread 読み取れず、条件に入れていない言葉
 * @property byModel Gemini Nano が読んだか
 * @property edited 条件を画面で直したか（直したあとは、読み取りについての断りを出さない）
 * @property suggestions 合う場所がなかったとき、Gemini Nano が名前から選んだ似た場所
 */
@Serializable
data class AskedQuestion(
    val text: String,
    val query: HistoryQuery? = null,
    val unread: List<String> = emptyList(),
    val byModel: Boolean = false,
    val edited: Boolean = false,
    val suggestions: List<HistorySuggestion> = emptyList()
)

/** 調べた結果 */
sealed interface AskResult {
    data object Searching : AskResult
    data class Done(val answer: HistoryAnswer) : AskResult
    data object Failed : AskResult
}

/**
 * 「履歴に聞く」の表示
 *
 * @property asked 聞いた質問（まだ聞いていなければ null）
 * @property noticeRead Gemini Nano の説明を読んだか（読むまでは説明を出す）
 * @property suggesting 合う場所がなく、似た名前の場所を探している途中か
 * @property photos 答えの訪問のときに撮った写真（訪問の始まりの時刻ごと。写真の設定がオンのとき）
 */
data class AskUiState(
    val asked: AskedQuestion? = null,
    val result: AskResult = AskResult.Searching,
    val model: QuestionModelStatus = QuestionModelStatus.Unknown,
    val noticeRead: Boolean = true,
    val tags: List<String> = emptyList(),
    val suggesting: Boolean = false,
    val photos: Map<Long, List<LinkedPhoto>> = emptyMap()
)

/**
 * 履歴に聞く（ふだんの言葉の質問を条件に直し、その条件で記録を調べる）
 *
 * Gemini Nano が受け持つのは、質問を条件に直すところと、合う場所がないときに似た場所を挙げるところだけ。答えの数字は記録から計算する。
 * 条件は画面に出し、違っていればその場で直して調べ直せる。
 */
@HiltViewModel
class AskViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val reader: HistoryQuestionReader,
    private val records: HistoryRecordsRepository,
    private val model: QuestionModel,
    private val consent: AskConsent,
    private val devicePhotos: DevicePhotos
) : ViewModel() {

    private val asked: Flow<AskedQuestion?> = saved.getStateFlow<String?>(KEY_ASKED, null).map(::decode)
    private val attempts = MutableStateFlow(0)
    private val suggesting = MutableStateFlow(false)

    /** 前の答え。開いた日から戻って調べ直す間も出しておく（一覧の位置を保つ） */
    @Volatile private var answered: AskResult.Done? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    private val result: Flow<AskResult> = combine(asked.map { it?.query }.distinctUntilChanged(), attempts) { query, _ -> query }
        .flatMapLatest { query ->
            if (query == null) flowOf(AskResult.Searching)
            else flow {
                emit(answered?.takeIf { it.answer.query == query } ?: AskResult.Searching)
                emitAll(records.observeAnswer(query).map { answer -> AskResult.Done(answer).also { answered = it } })
            }.catch { e ->
                Log.w(TAG, "記録を調べられませんでした", e)
                emit(AskResult.Failed)
            }
        }
        // 答えと写真で、記録を2度調べない
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    /** 答えに添える写真（答えを出すのを待たせないよう、あとから足す。読めなくても答えは出す） */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val photos: Flow<Map<Long, List<LinkedPhoto>>> = result
        .map { result -> (result as? AskResult.Done)?.let { AskLayout.of(it.answer).photoHits }.orEmpty().map { PhotoLinks.Slot(it.start, it.start, it.end) } }
        .distinctUntilChanged()
        .flatMapLatest { slots ->
            if (slots.isEmpty()) flowOf(emptyMap())
            else devicePhotos.observeLinks(slots.minOf { it.start }, slots.maxOf { it.end }, slots, longRange = true).onStart { emit(emptyMap()) }
        }
        .catch { e ->
            Log.w(TAG, "写真を読めませんでした", e)
            emit(emptyMap())
        }

    val uiState: StateFlow<AskUiState> = combine(asked, result, model.status, consent.accepted, records.observeTags()) { asked, result, status, read, tags ->
        // 条件を変えた直後は、まだ前の条件の答えが残っていることがある
        val fresh = if (result is AskResult.Done && result.answer.query != asked?.query) AskResult.Searching else result
        AskUiState(asked, fresh, status, read, tags)
    }.combine(suggesting) { state, suggesting -> state.copy(suggesting = suggesting) }.combine(photos) { state, photos -> state.copy(photos = photos) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AskUiState(asked = decode(saved[KEY_ASKED]), noticeRead = consent.accepted.value))

    private var preparing: Job? = null
    private var reading: Job? = null

    init {
        if (consent.accepted.value) start()
    }

    /** Gemini Nano の説明を読んだ */
    fun acceptNotice() {
        consent.accept()
        start()
    }

    private fun start() {
        refreshModel()
        val asked = decode(saved[KEY_ASKED])
        // 検索の画面から持ってきた質問か、読み取りの途中でアプリが終わった質問を、続けて読む
        val question = if (asked == null) saved.get<String>(ARG_QUESTION).orEmpty() else asked.text.takeIf { asked.query == null }.orEmpty()
        if (question.isNotBlank()) ask(question)
    }

    /** 使えるかを確かめる（画面に戻ってきたとき、設定の画面などで変わっていることがある） */
    private fun refreshModel() {
        if (preparing?.isActive != true) preparing = viewModelScope.launch { model.prepare() }
    }

    fun downloadModel() {
        if (preparing?.isActive == true) return
        preparing = viewModelScope.launch { model.download() }
    }

    fun ask(question: String) {
        val text = question.trim()
        if (text.isEmpty()) return
        val previous = decode(saved[KEY_ASKED])?.query
        stopReading()
        save(AskedQuestion(text))
        reading = viewModelScope.launch {
            // モデルの読み込みを待つ（ダウンロードは待たず、その間は決まった言い方だけで読む）
            if (model.status.value == QuestionModelStatus.Unknown) withTimeoutOrNull(PREPARE_TIMEOUT_MS) { preparing?.join() }
            val read = try {
                reader.read(text, previous)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "質問を読めませんでした", e)
                null
            }
            // 記録を読めなければ条件なしで調べにいき、そこで失敗として伝える
            save(AskedQuestion(text, read?.query ?: HistoryQuery(), read?.unread.orEmpty(), read?.byModel == true))
            if (read != null) suggest(text, read.query)
        }
    }

    /** 合う場所がなければ、見つからなかったことを先に出したまま、似た名前の場所を探して足す */
    private suspend fun suggest(text: String, query: HistoryQuery) {
        val found = try {
            reader.suggest(text, query) { suggesting.value = true }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "似た名前の場所を探せませんでした", e)
            emptyList()
        }
        decode(saved[KEY_ASKED])?.let { save(it.copy(suggestions = found)) }
        suggesting.value = false
    }

    private fun stopReading() {
        reading?.cancel()
        suggesting.value = false
    }

    /** 条件を直して調べ直す */
    fun setQuery(query: HistoryQuery) {
        val asked = decode(saved[KEY_ASKED]) ?: return
        stopReading()
        save(asked.copy(query = query.normalized(), unread = emptyList(), edited = true, suggestions = emptyList()))
    }

    fun retry() { attempts.value++ }

    /** その記録のある日のタイムラインを開く */
    fun openHit(hit: HistoryHit, onOpened: (TimelineTarget) -> Unit) {
        val kind = when {
            hit.trip != null || hit.note?.target == NoteEntity.TRIP -> TimelineItem.Kind.TRIP
            hit.note?.target == NoteEntity.DAY -> null
            else -> TimelineItem.Kind.VISIT
        }
        val focus = kind?.let { TimelineFocus(it, hit.start, hit.end, hit.place?.placeId?.takeIf { _ -> it == TimelineItem.Kind.VISIT }) }
        onOpened(TimelineTarget(hit.date, focus))
    }

    /** 日ごとの順位の行から、その日のタイムラインを開く */
    fun openDay(rank: HistoryRank, onOpened: (TimelineTarget) -> Unit) {
        onOpened(TimelineTarget(rank.date ?: return, null))
    }

    override fun onCleared() = model.release()

    private fun save(asked: AskedQuestion) { saved[KEY_ASKED] = Json.encodeToString(asked) }

    private fun decode(json: String?): AskedQuestion? = json?.let {
        try {
            Json.decodeFromString<AskedQuestion>(it)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        const val ARG_QUESTION = "question"
        private const val KEY_ASKED = "asked"
        private const val TAG = "AskViewModel"
        private const val PREPARE_TIMEOUT_MS = 8_000L
    }
}
