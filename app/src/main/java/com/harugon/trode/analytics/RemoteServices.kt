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

    /**
     * アプリ内の更新を確かめる前に呼ぶ
     *
     * 更新の確認も Firebase を使うので、どちらにも同意していない人の端末でも Firebase の本体だけは始まる。
     * そのとき、前に同意していた分の計測が動き出さないようにしてから始める。
     */
    fun prepareForUpdates()
}
