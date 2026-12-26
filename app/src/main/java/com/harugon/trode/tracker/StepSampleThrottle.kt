package com.harugon.trode.tracker

/**
 * 歩数センサーの値（1回の通知）
 *
 * @property time センサーがその値を数えた時刻（epoch ミリ秒）
 * @property elapsedMs センサーの時刻（端末の起動からのミリ秒）
 * @property receivedAt アプリが受け取った時刻
 * @property steps 端末の起動からの累積歩数
 */
data class StepReading(
    val time: Long,
    val elapsedMs: Long,
    val receivedAt: Long,
    val steps: Long
)

/**
 * 歩数センサーの通知のうち、保存するものを選ぶ（1回のセンサーの登録ごとに作る）
 *
 * 歩いている間は1歩ごとに通知が来るので、全部は保存せず [minIntervalMs] ごとに間引く。
 * ただし歩き出し（静かな時間の後の最初の値）と歩き終わり（静かになる前の最後の値）は残し、
 * 差分から歩いた時間が分かるようにする（StepCounts）。時刻はセンサーの時刻で比べる
 * （端末がまとめて届けても、いつ数えたかで間引く）。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class StepSampleThrottle(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val quietMs: Long = DEFAULT_QUIET_MS
) {
    companion object {
        /** 歩いている間に保存する間隔 */
        const val DEFAULT_MIN_INTERVAL_MS = 10_000L

        /** これだけ次の値が来なければ、歩き終わったとみなす */
        const val DEFAULT_QUIET_MS = 10_000L
    }

    private var lastSaved: StepReading? = null
    private var pending: StepReading? = null

    /** 保存を見送った値があるか（しばらく次が来なければ [flush] で保存する） */
    val hasPending: Boolean get() = pending != null

    /** 最後に受け取った値（保存を見送った値を含む。まだ何も受け取っていなければ null） */
    val latest: StepReading? get() = pending ?: lastSaved

    /**
     * 新しい値を受け取り、いま保存するもの（0〜2件、古い順）を返す
     */
    fun offer(reading: StepReading): List<StepReading> {
        val last = lastSaved
        if (last == null) {
            // 登録して最初の値は、差分の起点として必ず残す
            lastSaved = reading
            return listOf(reading)
        }
        // 値が変わらない通知（登録し直した直後など）は残さない
        if (reading.steps == (pending ?: last).steps) return emptyList()

        val out = mutableListOf<StepReading>()
        val held = pending
        if (held != null && reading.time - held.time >= quietMs) {
            // 静かな時間をはさんだ: 歩き終わりの値を先に残す
            out += held
            lastSaved = held
            pending = null
        }
        if (reading.time - lastSaved!!.time >= minIntervalMs) {
            out += reading
            lastSaved = reading
            pending = null
        } else {
            pending = reading
        }
        return out
    }

    /** 保存を見送った値を返す（センサーの登録をやめる前、しばらく次の値が来ないとき） */
    fun flush(): StepReading? {
        val held = pending ?: return null
        pending = null
        lastSaved = held
        return held
    }
}
