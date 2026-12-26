package com.harugon.trode.service.health

/**
 * 端末の「Google 位置情報の精度」をオンにするよう勧めるか（Google の標準ダイアログを出すか）の判定
 *
 * オフだと、高精度を頼んでも Wi-Fi・基地局による測位が使えず GPS だけになり、
 * 屋内や動き出し直後に位置が届きにくくなる。ただし記録そのものは止まらない。
 * また、Wi-Fi・基地局の情報を Google に送る設定なので、あえてオフにしている人もいる。
 * そのため、記録を止める設定の警告（HealthWarningPolicy、24時間ごと）より控えめにし、
 * 断られたら1週間は勧めない。
 */
object LocationAccuracyPromptPolicy {

    /** 断られてから、もう一度勧めるまでの間隔 */
    const val REMIND_INTERVAL_MS = 7 * 24 * 60 * 60 * 1000L

    /**
     * 設定を確かめてよいか（オフならダイアログを出す）
     *
     * 記録していない・位置情報の権限がない・位置情報がオフのときは確かめない
     * （権限と位置情報のオン/オフは、記録を止める設定の警告で知らせる）。
     *
     * @param lastDeclinedAt 最後に断られた時刻（断られていなければ 0）
     */
    fun shouldCheck(
        recordingEnabled: Boolean,
        locationPermitted: Boolean,
        locationEnabled: Boolean,
        lastDeclinedAt: Long,
        now: Long
    ): Boolean {
        if (!recordingEnabled || !locationPermitted || !locationEnabled) return false
        if (lastDeclinedAt == 0L) return true
        val elapsed = now - lastDeclinedAt
        // 端末の時計が戻された場合（elapsed < 0）も確かめる
        return elapsed >= REMIND_INTERVAL_MS || elapsed < 0
    }
}
