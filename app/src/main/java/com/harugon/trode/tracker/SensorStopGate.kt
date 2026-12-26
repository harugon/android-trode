package com.harugon.trode.tracker

/**
 * センサーの登録をやめるまでの間（溜まった値を届けてもらうのを待つ間）の状態と、記録していない間に測った値の除外
 *
 * 位置の記録を止めても、溜まった値（flush）が届き終わるまで、または時間切れまではセンサーの登録を外さない。
 * その間に届く値のうち、止める前に測ったものだけを使い、止めたあとに測ったものは使わない
 * （「記録中だけ」残すため。届いた時刻ではなく、センサーが測った時刻で比べる）。
 * 待つ間にまた記録することになったら、同じ登録で続ける。止めていた間に測った値は、あとで届いても使わない。
 *
 * 届き終わりの知らせ（onFlushCompleted）は、どの flush の分かを区別しないので、頼んだ数を数える。
 * 止める → また記録する → 止める と続いたとき、最初の flush の知らせで2回目の分を待たずに登録をやめると、
 * 2回目の flush で届くはずだった値を受け取れない（StepCounterRecorder と同じ数え方）。
 *
 * 1回のセンサーの登録ごとに [reset] する。android.* に依存しないため、JVMユニットテストで検証できる。
 * スレッド: 呼ぶ側（PressureRecorder）と同じく、メインスレッドだけで使う。
 */
class SensorStopGate {

    /** 登録をやめるのを待っているか（溜まった値が届き終わるのを待つ間） */
    var stopping = false
        private set

    /** 止めた時刻（センサーの時刻。端末の起動からのミリ秒）。止めていなければ null */
    private var stoppedAtElapsedMs: Long? = null

    /** 同じ登録の中で、止めてからまた記録するまでの間（始まりを含み、終わりを含まない） */
    private val paused = mutableListOf<LongRange>()

    /** 届き終わりの知らせを待っている flush の数 */
    private var pendingFlushes = 0

    /** 記録を止めた（[nowElapsedMs] 以降に測った値は使わない） */
    fun requestStop(nowElapsedMs: Long) {
        if (stopping) return
        stopping = true
        stoppedAtElapsedMs = nowElapsedMs
    }

    /**
     * 登録をやめるのを待つ間に、また記録することになった
     *
     * @return 待っていたか（待っていたなら、同じ登録で続ける）
     */
    fun resume(nowElapsedMs: Long): Boolean {
        if (!stopping) return false
        val stoppedAt = stoppedAtElapsedMs ?: nowElapsedMs
        if (nowElapsedMs > stoppedAt) paused += stoppedAt until nowElapsedMs
        stopping = false
        stoppedAtElapsedMs = null
        return true
    }

    /** 溜まった値を届けるよう頼んだ（届き終わりの知らせを待つ） */
    fun flushRequested() {
        pendingFlushes++
    }

    /**
     * 頼んだ flush の1つが届き終わった
     *
     * @return いま登録をやめてよいか（止めるのを待っていて、頼んだ flush がすべて届き終わった）
     */
    fun flushCompleted(): Boolean {
        if (pendingFlushes == 0) return false
        pendingFlushes--
        return stopping && pendingFlushes == 0
    }

    /** [elapsedMs]（センサーが測った時刻）の値を使うか（記録している間に測ったものだけ） */
    fun accepts(elapsedMs: Long): Boolean {
        val stoppedAt = stoppedAtElapsedMs
        if (stoppedAt != null && elapsedMs >= stoppedAt) return false
        return paused.none { elapsedMs in it }
    }

    /** 登録をやめた・新しく登録した */
    fun reset() {
        stopping = false
        stoppedAtElapsedMs = null
        paused.clear()
        pendingFlushes = 0
    }
}
