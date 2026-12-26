package com.harugon.trode.ui.components

/**
 * 地図の印を見えるところに保つための、地図を動かすかどうかの判断
 *
 * - 印が見えている範囲の外に出たら、印へ地図を動かす
 * - 動かしている間は動かし直さない（1日のリプレイでは印が毎フレーム進むので、そのたびに動かし直すと
 *   動き出しをやり直し続けて、地図が印に追いつかない）
 * - 動かしている間に届いた印は覚えておき、動かし終えたときに、その印が見えているかを確かめ直す
 *   （一時停止中にシークで遠くへ2回続けて動かしたとき、最初の地点で止まって、次の印が画面の外に残らない）
 *
 * android.* と地図に依存しないため、JVMユニットテストで検証できる。
 *
 * @param T 印の位置
 */
class CursorFollow<T : Any> {

    private var panning = false
    private var latest: T? = null

    /**
     * 印が [position] に変わった
     *
     * @param isOnScreen 位置が地図の見えている範囲にあるか
     * @return 地図を動かす先（動かさなければ null）
     */
    fun onCursor(position: T?, isOnScreen: (T) -> Boolean): T? {
        latest = position
        if (panning || position == null || isOnScreen(position)) return null
        panning = true
        return position
    }

    /**
     * 地図を動かし終えた（取り消された・動かせなかったときも）
     *
     * @return 続けて動かす先（動かしている間に届いた印が見えていなければ、その位置。なければ null）
     */
    fun onPanEnded(isOnScreen: (T) -> Boolean): T? {
        panning = false
        val position = latest ?: return null
        if (isOnScreen(position)) return null
        panning = true
        return position
    }
}
