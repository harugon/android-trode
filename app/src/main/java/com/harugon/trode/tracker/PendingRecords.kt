package com.harugon.trode.tracker

import com.harugon.trode.data.local.ActivityEntity
import com.harugon.trode.data.local.LocationEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 保存を頼まれた1件の記録と、その結果
 *
 * @property entity 書く内容（まだ DB に書いていなければ、書く前に変えられる）
 */
class SavedRecord<T>(entity: T) {

    enum class State {
        /** まだ DB に書けていない（書けるようになったら書く） */
        WAITING,

        /** DB に書いた */
        SAVED,

        /** 保存できず、失われた */
        LOST
    }

    var entity: T = entity
        internal set

    @Volatile
    var state: State = State.WAITING
        internal set

    /** DB の行の ID（書いた後だけ） */
    @Volatile
    var rowId: Long? = null
        internal set

    val isLost: Boolean get() = state == State.LOST
}

/**
 * 記録を DB に書けない状態（書けるようになるまで続く）
 *
 * @property since 書けなくなった時刻
 * @property storageFull 端末の空き容量がないのが原因か
 * @property waiting メモリで待っている件数
 * @property lost 待ちきれずに失われた件数
 */
data class SaveFailure(
    val since: Long,
    val storageFull: Boolean,
    val waiting: Int,
    val lost: Int = 0
) {
    companion object {
        /** 空き容量のほかの理由（DB が使用中など）は、これだけ続いたら知らせる（すぐ直ることが多いため） */
        const val REPORT_AFTER_MS = 3 * 60 * 1000L
    }

    /** ユーザーに知らせるか */
    fun shouldReport(now: Long): Boolean = storageFull || now - since >= REPORT_AFTER_MS
}

/**
 * DB に書けるまで、メモリで待たせておく記録（位置・行動認識）
 *
 * 書き込みに失敗しても捨てず、書けるようになってから届いた順に書く（PersistenceWriter）。
 * プロセスが終わると失われるので、空き容量がないときは先に予備（StorageReserve）を使う。
 */
@Singleton
class PendingRecords @Inject constructor() {

    companion object {
        /** 待たせる件数の上限（ふつうの使い方で数日分）。超えたら古いものから捨てる */
        const val MAX_LOCATIONS = 20_000
        const val MAX_ACTIVITIES = 10_000
    }

    private val mutex = Mutex()

    // 読み書きは exclusive の中だけで行う
    internal val locations = ArrayDeque<SavedRecord<LocationEntity>>()
    internal val activities = ArrayDeque<SavedRecord<ActivityEntity>>()

    private val _failure = MutableStateFlow<SaveFailure?>(null)

    /** 書けない状態（書けていれば null） */
    val failure: StateFlow<SaveFailure?> = _failure.asStateFlow()

    /**
     * 待っている記録に触る処理を1つずつ行う
     *
     * 記録の削除も、これで囲んでから DB を消す（書いている途中の記録が、消した後に入らないようにする）。
     */
    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }

    /** [start]〜[end] の記録を捨てる（ユーザーが消した範囲。[exclusive] の中で呼ぶ） */
    fun dropBetween(start: Long, end: Long) {
        locations.removeAll { it.entity.fixTime in start..end }
        activities.removeAll { it.entity.detectedAt in start..end }
        updateWaiting()
    }

    /** 書けた（待っている記録もなくなった） */
    internal fun onSaved() {
        _failure.value = null
    }

    /** 書けなかった。上限を超えた分は、古いものから捨てる */
    internal fun onFailed(now: Long, storageFull: Boolean) {
        val lost = trim(locations, MAX_LOCATIONS) + trim(activities, MAX_ACTIVITIES)
        val previous = _failure.value
        _failure.value = SaveFailure(
            since = previous?.since ?: now,
            storageFull = storageFull,
            waiting = locations.size + activities.size,
            lost = (previous?.lost ?: 0) + lost
        )
    }

    private fun updateWaiting() {
        _failure.value = _failure.value?.copy(waiting = locations.size + activities.size)
    }

    private fun <T> trim(queue: ArrayDeque<SavedRecord<T>>, max: Int): Int {
        var lost = 0
        while (queue.size > max) {
            queue.removeFirst().state = SavedRecord.State.LOST
            lost++
        }
        return lost
    }
}
