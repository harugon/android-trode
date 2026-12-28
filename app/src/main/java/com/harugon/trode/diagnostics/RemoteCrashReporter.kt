package com.harugon.trode.diagnostics

import android.content.Context

/**
 * 外部へのクラッシュ送信（任意）
 *
 * 実装はビルドで選ぶ（[com.harugon.trode.analytics.RemoteServices]）。google-services.json を置いたビルドでは Firebase Crashlytics、
 * なければ何もしない。どちらでも、送るのはユーザーが設定で同意したときだけ（初期値はオフ）。
 * 端末内のクラッシュログ（CrashStore）は常に残る。
 *
 * 同意は2段階:
 * - クラッシュの送信: 異常終了・応答なし（ANR）の内容と、そのときの電池まわりの状態（[setTags]）
 * - 記録の途切れの診断（さらに同意したときだけ）: 記録の途切れ（[reportGap]）と、
 *   エラー・途切れの前後の記録の出来事（[addEvent]）
 */
interface RemoteCrashReporter {

    /** このビルドで送信できるか（送信の仕組みが入っていて、送信先が設定されている） */
    val isAvailable: Boolean

    /** 送信先の名前（設定画面に出す。例: Firebase Crashlytics） */
    val serviceName: String

    /** 送信を始める・やめる */
    fun setEnabled(context: Context, enabled: Boolean)

    /** 記録の途切れの診断を送るか（オフなら [reportGap]・[addEvent] は何もしない） */
    fun setRecordingDiagnostics(enabled: Boolean) = Unit

    /** エラーに添える端末の状態（電池まわりの状態など。位置は入れない）。同じキーは上書き */
    fun setTags(tags: Map<String, String>) = Unit

    /** 記録の出来事を、この後に送るエラーに添える（記録の途切れの診断がオンのときだけ） */
    fun addEvent(event: DiagnosticEvent) = Unit

    /**
     * 記録の途切れを送る（記録の途切れの診断がオンのときだけ）
     *
     * @return 送信の仕組みが受け付けたか（送信の仕組みが動いていない・診断がオフなら false。
     *   受け付けた後にサーバーへ届くかは、送信の仕組みの再送に任せる）
     */
    fun reportGap(report: GapReport): Boolean = false

    /** ネイティブのクラッシュの要約（[NativeTombstone]）を送る（クラッシュの送信がオンのときだけ） */
    fun reportNativeCrash(summary: String) = Unit
}
