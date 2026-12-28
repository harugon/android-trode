package com.harugon.trode.analytics

import com.harugon.trode.diagnostics.RemoteCrashReporter

/**
 * 外部へ送る仕組み（任意）の窓口
 *
 * 実装はビルドで選ぶ（app/build.gradle.kts。google-services.json がなければ src/nofirebase になり、送るためのライブラリも入らない）:
 * - src/firebase: Firebase。どれも、ユーザーが同意したときだけ送る
 * - src/nofirebase: 何もしない
 */
interface RemoteServices {
    /** 利用状況の送り先 */
    val usage: AnalyticsSink

    /** クラッシュの送り先 */
    val crashes: RemoteCrashReporter
}
