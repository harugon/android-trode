package com.harugon.trode.ui

import androidx.lifecycle.SavedStateHandle
import com.harugon.trode.ask.AskConsent
import com.harugon.trode.ask.AskFixture
import com.harugon.trode.ask.FakeQuestionModel
import com.harugon.trode.ask.HistoryAsk
import com.harugon.trode.ask.HistoryQuestionReader
import com.harugon.trode.ask.QuestionModelStatus
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.photos.DevicePhotos
import com.harugon.trode.photos.PhotoSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 履歴に聞く: 説明を読むまで何も渡さないこと、答え、直した条件、作り直し */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AskViewModelTest {
    private lateinit var fixture: AskFixture
    private lateinit var consent: AskConsent
    private val workReply = """{"subject":"visit","answer":"duration","place":"","kind":"none","base":"work","period":""}"""

    @Before
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        fixture = AskFixture()
        consent = AskConsent(fixture.context)
        runBlocking { fixture.importDay() }
    }

    @After
    fun tearDown() {
        fixture.close()
        Dispatchers.resetMain()
    }

    private fun viewModel(model: FakeQuestionModel, saved: SavedStateHandle = SavedStateHandle()) =
        AskViewModel(saved, HistoryQuestionReader(fixture.records, model), fixture.records, model, consent, DevicePhotos(fixture.context, fixture.db.photoOverrideDao(), PhotoSettingsStore(fixture.context)))

    /**
     * [ready] になるまで待つ
     *
     * 同じ質問をもう一度聞くと、途中の状態が間引かれて前と同じ状態で終わることがあり、そのとき uiState は何も流さない。
     * モデルに渡した回数も見るので、流れてきたときだけでなく、少しずつ間を置いて見直す。
     */
    private fun AskViewModel.await(ready: (AskUiState) -> Boolean): AskUiState = runBlocking {
        val watching = launch { uiState.collect {} }
        try {
            withTimeout(20_000) {
                var state = uiState.value
                while (!ready(state)) {
                    delay(10)
                    state = uiState.value
                }
                state
            }
        } finally {
            watching.cancel()
        }
    }
    private fun AskViewModel.answer() = await { it.result is AskResult.Done }.let { it to (it.result as AskResult.Done).answer }

    @Test
    fun `説明を読むまでは、モデルを確かめることも質問を渡すこともしない`() {
        val model = FakeQuestionModel(workReply)
        val vm = viewModel(model, SavedStateHandle(mapOf(AskViewModel.ARG_QUESTION to "会社にいた時間は？")))
        assertFalse(vm.uiState.value.noticeRead)
        assertEquals(0, model.prepared)
        assertTrue(model.prompts.isEmpty())
        assertNull(vm.uiState.value.asked)

        // 読んだら、検索の画面から持ってきた質問をそのまま聞く
        vm.acceptNotice()
        val (state, answer) = vm.answer()
        assertTrue(state.noticeRead)
        assertTrue(state.asked!!.byModel)
        assertEquals(1, model.prompts.size)
        assertEquals(9.0, answer.totalMs / 3_600_000.0, 0.01)
        assertTrue("次に開いたときは、説明を出さない", AskConsent(fixture.context).accepted.value)
    }

    @Test
    fun `条件を直すと、モデルに聞き直さずに調べ直す`() {
        consent.accept()
        val model = FakeQuestionModel(workReply)
        val vm = viewModel(model)
        vm.ask("  会社にいた時間は？ ")
        val query = vm.answer().first.asked!!.query!!
        vm.setQuery(query.copy(category = PlaceEntity.CATEGORY_HOME, ask = HistoryAsk.COUNT))
        val state = vm.await { it.asked?.edited == true && it.result is AskResult.Done }
        assertEquals(2, (state.result as AskResult.Done).answer.hits.size)
        assertEquals("会社にいた時間は？", state.asked?.text)
        assertEquals(1, model.prompts.size)
    }

    @Test
    fun `開いた日から戻って調べ直す間も、前の答えを出したままにする`() {
        consent.accept()
        val vm = viewModel(FakeQuestionModel(workReply))
        vm.ask("会社にいた時間は？")
        vm.answer()
        val seen = java.util.concurrent.CopyOnWriteArrayList<AskUiState>()
        runBlocking {
            val watching = launch(Dispatchers.Unconfined) { vm.uiState.collect { seen += it } }
            // 離れていて止まっていた流れを、始めから流し直すのと同じ
            vm.retry()
            delay(500)
            fixture.timeline.deleteAllRecords()
            withTimeout(20_000) { while ((vm.uiState.value.result as? AskResult.Done)?.answer?.hits?.isEmpty() != true) delay(10) }
            watching.cancel()
        }
        assertTrue(seen.none { it.result == AskResult.Searching })
    }

    @Test
    fun `使えない端末では、決まった言い方で答える`() {
        consent.accept()
        val model = FakeQuestionModel(workReply, found = QuestionModelStatus.Unsupported)
        val vm = viewModel(model)
        vm.ask("会社にいた時間は？")
        val (state, answer) = vm.answer()
        assertEquals(QuestionModelStatus.Unsupported, state.model)
        assertFalse(state.asked!!.byModel)
        assertEquals(1, answer.hits.size)
        assertTrue(model.prompts.isEmpty())
    }

    @Test
    fun `作り直されても、質問と条件を保つ`() {
        consent.accept()
        val saved = SavedStateHandle()
        val first = viewModel(FakeQuestionModel(workReply), saved)
        first.ask("会社にいた時間は？")
        val asked = first.answer().first.asked

        val model = FakeQuestionModel("読めない返事")
        val again = viewModel(model, SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) }))
        assertEquals(asked, again.answer().first.asked)
        assertTrue("読み終えた質問を、もう一度読ませない", model.prompts.isEmpty())
    }

    /** 会社だった場所に、自分で名前を付ける */
    private fun namePlace(name: String) = runBlocking {
        val dao = fixture.db.placeDao()
        val work = dao.getPlaces().single { it.effectiveCategory == PlaceEntity.CATEGORY_WORK }
        dao.updatePlace(work.copy(name = name, autoCategory = PlaceEntity.CATEGORY_NONE))
    }

    private val dentistReply = """{"subject":"visit","answer":"latest","place":"歯医者","kind":"medical","base":"none","period":""}"""
    private val picked = "近い場所: みほん矯正室=歯並びを治す歯科。同じ\n答え: [1]"

    @Test
    fun `合う場所がなければ、似た名前の場所を挙げ、押したら調べる`() {
        consent.accept()
        namePlace("みほん矯正室")
        val model = FakeQuestionModel(dentistReply, pick = picked, check = "医療")
        val vm = viewModel(model)
        vm.ask("最後に歯医者へ行ったのはいつ？")
        val state = vm.await { it.asked?.suggestions?.isNotEmpty() == true && it.result is AskResult.Done }
        assertTrue("選んだ場所を、勝手に答えにしない", (state.result as AskResult.Done).answer.hits.isEmpty())
        assertFalse(vm.await { !it.suggesting }.suggesting)
        assertEquals(3, model.prompts.size)
        assertTrue("見せるのは、自宅のほかの場所の名前", model.prompts[1].endsWith("\n1. みほん矯正室\n"))
        val suggestion = state.asked!!.suggestions.single()
        assertEquals("みほん矯正室" to 1, suggestion.name to suggestion.count)

        vm.setQuery(suggestion.query)
        val found = vm.await { it.asked?.query == suggestion.query && it.result is AskResult.Done }
        assertEquals("みほん矯正室", (found.result as AskResult.Done).answer.hits.single().place?.name)
        assertTrue(found.asked!!.suggestions.isEmpty())
        assertEquals("押したあとは、モデルに聞き直さない", 3, model.prompts.size)
    }

    @Test
    fun `何の場所か分からない名前・違う種類の場所と、選ばなかったときは、何も挙げない`() {
        consent.accept()
        namePlace("みほんビル")
        val model = FakeQuestionModel(dentistReply, pick = "近い場所: みほんビル=歯科医院。同じ\n答え: [1]", check = "みほんビル = 不明")
        val vm = viewModel(model)
        fun askAgain(prompts: Int) {
            vm.ask("最後に歯医者へ行ったのはいつ？")
            val state = vm.await { model.prompts.size == prompts && !it.suggesting && it.result is AskResult.Done }
            assertTrue(state.asked!!.suggestions.isEmpty())
        }
        askAgain(3)
        model.check = "みほんビル = 買い物"
        askAgain(6)
        model.pick = "近い場所: みほんビル=オフィスビル。違う\n答え: []"
        askAgain(8)
        model.pick = null
        askAgain(10)
    }

    @Test
    fun `合う場所があれば、場所の名前をモデルに渡さない`() {
        consent.accept()
        namePlace("みほん歯科医院")
        val model = FakeQuestionModel(dentistReply, pick = picked, check = "医療")
        val vm = viewModel(model)
        vm.ask("最後に歯医者へ行ったのはいつ？")
        assertEquals(1, vm.answer().second.hits.size)
        assertEquals(1, model.prompts.size)
    }

    @Test
    fun `記録をタップしたら、その日の、その訪問を開く`() {
        consent.accept()
        val vm = viewModel(FakeQuestionModel(workReply))
        vm.ask("会社にいた時間は？")
        val hit = vm.answer().second.hits.single()
        var opened: TimelineTarget? = null
        vm.openHit(hit) { opened = it }
        val target = opened!!
        assertEquals(fixture.day, target.date)
        assertEquals(TimelineItem.Kind.VISIT, target.focus?.kind)
        assertEquals(hit.start, target.focus?.start)
    }
}
