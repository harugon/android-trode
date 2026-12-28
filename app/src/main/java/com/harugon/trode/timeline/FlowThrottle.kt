package com.harugon.trode.timeline

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest

/**
 * 最初の値はすぐ流し、そのあとは [periodMs] に1回まで、その間に届いた最新の値だけを流す
 *
 * 短い間隔で続けて届く更新（記録中の位置など）から、重い計算を何度も走らせないために使う。
 */
fun <T> Flow<T>.throttleLatest(periodMs: Long): Flow<T> = conflate().transform {
    emit(it)
    delay(periodMs)
}

/**
 * 最初の値はすぐ流し、そのあとは [quietMs] の間に続けて届いた値を最後の1つにまとめる
 *
 * 1回の書き込みで複数の監視が続けて届くとき（位置の採用・却下の両方の監視など）に、計算を1回にする。
 */
@OptIn(FlowPreview::class)
fun <T> Flow<T>.coalesceAfterFirst(quietMs: Long): Flow<T> = flow {
    var first = true
    emitAll(debounce {
        if (first) {
            first = false
            0L
        } else {
            quietMs
        }
    })
}

/**
 * [key] が変わった値はすぐ流し、[key] が同じ値は、次が [quietMs] の間届かなかったときだけ流す
 *
 * 1秒ごとに届く位置から、重い計算を何度も走らせず、記録が止まったら最後の値まで反映するために使う。
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<T>.settleUnlessKeyChanges(quietMs: Long, key: (T) -> Any?): Flow<T> = flow {
    var sent: Pair<Boolean, Any?> = false to null
    emitAll(distinctUntilChanged().transformLatest { value ->
        val current = true to key(value)
        if (current == sent) delay(quietMs)
        emit(value)
        sent = current
    })
}
