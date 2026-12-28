package com.harugon.trode.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 通知・ウィジェットからタイムラインで日を開く依頼（アプリの中のほかの画面からは、その日を上に重ねて開く。Routes.day）
 *
 * 依頼した時点では、タイムライン画面の ViewModel がまだ作られていないこともある。そのためアプリ全体で1つの窓口に最後の依頼を残しておき、
 * タイムライン画面が受け取ったら [consume] で消す。受け取った依頼は画面の状態（SavedStateHandle）に移すので、
 * 消したあとにプロセスが作り直されても表示は保たれる。
 *
 * 依頼ごとに番号を付ける（同じ日・同じ区間を続けて開いても、別の依頼として扱う）。
 */
@Singleton
class TimelineRequests @Inject constructor() {

    data class Request(val id: Long, val target: TimelineTarget)

    private val ids = AtomicLong()
    private val _requested = MutableStateFlow<Request?>(null)
    val requested: StateFlow<Request?> = _requested.asStateFlow()

    fun open(target: TimelineTarget) {
        _requested.value = Request(ids.incrementAndGet(), target)
    }

    /** 受け取った依頼を消す（受け取る間に新しい依頼が来ていたら、そちらは残す） */
    fun consume(request: Request) {
        _requested.compareAndSet(request, null)
    }
}
