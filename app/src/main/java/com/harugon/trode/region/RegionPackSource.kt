package com.harugon.trode.region

import android.app.Activity
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** 受け取っている途中 */
data class RegionDownload(val receivedBytes: Long, val totalBytes: Long, val step: Step) {
    enum class Step {
        /** 始まるのを待っている（回線がないときなど。つながれば自動で始まる） */
        WAITING,

        /** モバイル回線で受け取ってよいかの確認を待っている（[RegionPackSource.confirm]） */
        NEEDS_CONFIRMATION,
        RECEIVING,

        /** 受け取ったファイルを確かめて入れている */
        INSTALLING
    }

    val fraction: Float? get() = if (step == Step.RECEIVING && totalBytes > 0) (receivedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}

/** 受け取れなかった理由 */
enum class RegionFailure { NETWORK, STORAGE, BROKEN, UNAVAILABLE }

/**
 * パック1つの状態
 *
 * @property file 端末に入っているファイル（入っていなければ null）
 * @property outdated 入っているのが、一覧にあるものより前の版か
 */
data class RegionStatus(
    val file: File? = null,
    val outdated: Boolean = false,
    val download: RegionDownload? = null,
    val failure: RegionFailure? = null
)

/**
 * 地域データの受け取り元。どこから受け取るかだけを差し替える（trode.play のフラグで選ぶ）
 *
 * - src/direct: GitHub Releases からダウンロードする（APK を直接配る版）
 * - src/play: Google Play の Asset Pack（オンデマンド）
 *
 * どちらも、ユーザーが選ぶまでは何も受け取らない。
 */
interface RegionPackSource {
    /** パックの id → 状態（入っても受け取ってもいないものは、ないことがある） */
    val states: StateFlow<Map<String, RegionStatus>>

    /** 入っているファイルと、受け取っている途中のものを確かめ直す */
    fun refresh()

    /** @param allowMetered モバイル回線（従量制の回線）で受け取ってよいか */
    fun download(pack: RegionPack, allowMetered: Boolean)

    fun cancel(pack: RegionPack)

    fun remove(pack: RegionPack)

    /** モバイル回線で受け取ってよいかを確かめる画面を出す（Google Play だけが使う） */
    fun confirm(activity: Activity)
}
