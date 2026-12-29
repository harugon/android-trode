package com.harugon.trode.tracker

import kotlin.math.abs

/**
 * 1つの衛星の受信の状態（GnssStatus の1行。1機を2つの周波数で受けると、周波数ごとに1行ずつ届く）
 *
 * @property cn0DbHz 電波の強さ（搬送波対雑音比 C/N0、dB-Hz。空が開けていれば 35〜50、ビルの谷間・屋内では 20 台以下）
 * @property usedInFix 位置の計算に使ったか
 * @property carrierFrequencyHz 受信した周波数（取れない端末では null）
 * @property constellation 衛星の種類（GnssStatus.CONSTELLATION_*。0 は不明）
 * @property svid 種類の中の衛星の番号（[constellation] と合わせて1機を見分ける）
 * @property elevationDegrees 地平線からの高さ（度。真上が 90）
 */
data class GnssSatellite(
    val cn0DbHz: Float,
    val usedInFix: Boolean,
    val carrierFrequencyHz: Float? = null,
    val constellation: Int = 0,
    val svid: Int = 0,
    val elevationDegrees: Float? = null
)

/**
 * ある時点の衛星の受信の要約（測位点に添えて保存する）
 *
 * 数はどれも、受けた電波ではなく衛星の数（2つの周波数で受けた衛星も1機と数える）。
 *
 * @property used 位置の計算に使った衛星の数
 * @property visible 見えている（受信している）衛星の数
 * @property cn0Top4 位置の計算に使った衛星のうち、電波の強い上位4機の C/N0 の平均（dB-Hz。使った衛星がなければ null）。
 *   2つの周波数で受けた衛星は、強いほうの値を使う。
 *   上位だけを平均するのは、見えている衛星の数が端末・場所で大きく違っても比べられるようにするため（Android の GNSS の品質の目安と同じ）
 * @property l5Used 位置の計算に使った衛星のうち、L5 帯（L5・E5a・B2a、1176.45MHz）で受信したものの数。
 *   L5 はビルの反射に強い。周波数が取れなければ、0 と区別して null
 * @property qzssUsed 位置の計算に使ったみちびき（QZSS）の数。日本では真上近くに見えるので、ビルの谷間でも届きやすい
 * @property elevation 位置の計算に使った衛星の、地平線からの高さの中央値（度。分からなければ null）
 * @property elapsedMs 受け取った時刻（起動からの経過時間、ミリ秒）
 */
data class GnssSnapshot(
    val used: Int,
    val visible: Int,
    val cn0Top4: Float?,
    val l5Used: Int?,
    val elapsedMs: Long,
    val qzssUsed: Int = 0,
    val elevation: Float? = null
)

object GnssSnapshots {

    /** 平均する上位の衛星の数 */
    const val TOP_N = 4

    /**
     * 測位点に添えてよい、衛星の状態と測位の時刻の差の上限（ミリ秒）
     *
     * 衛星の状態はふつう1秒ごとに届く。これより古い状態は、その測位のときに GNSS が動いていなかった
     * （Wi-Fi・基地局だけの測位、GNSS が止まっていた）とみなし、添えない。
     */
    const val MAX_AGE_MS = 5_000L

    /** みちびき（GnssStatus.CONSTELLATION_QZSS） */
    const val QZSS = 4

    /** L5 帯（中心 1176.45MHz）とみなす周波数の範囲（Hz） */
    private const val L5_MIN_HZ = 1_164_000_000f
    private const val L5_MAX_HZ = 1_189_000_000f

    fun isL5(carrierFrequencyHz: Float?): Boolean =
        carrierFrequencyHz != null && carrierFrequencyHz in L5_MIN_HZ..L5_MAX_HZ

    /** どの衛星か（番号は衛星の種類ごとに付いている） */
    private val GnssSatellite.id: Pair<Int, Int> get() = constellation to svid

    private val GnssSatellite.isReceived: Boolean get() = cn0DbHz.isFinite() && cn0DbHz > 0f

    /** 衛星の一覧を要約する */
    fun summarize(satellites: List<GnssSatellite>, elapsedMs: Long): GnssSnapshot {
        val used = satellites.filter { it.usedInFix }
        // 1つの衛星を2つの周波数で受けると2行になるので、衛星ごとに1つにする
        val each = used.distinctBy { it.id }
        val top = used.filter { it.isReceived }.groupBy { it.id }.map { (_, signals) -> signals.maxOf { it.cn0DbHz } }.sortedDescending().take(TOP_N)
        val heights = used.filter { (it.elevationDegrees ?: 0f) > 0f }.distinctBy { it.id }.mapNotNull { it.elevationDegrees }.sorted()
        return GnssSnapshot(
            used = each.size,
            visible = satellites.filter { it.isReceived }.distinctBy { it.id }.size,
            cn0Top4 = if (top.isEmpty()) null else top.average().toFloat(),
            // 使った衛星があるのに周波数が1つも分からなければ、L5 を使わなかったとは言えない
            l5Used = if (used.isNotEmpty() && used.all { it.carrierFrequencyHz == null }) null
            else used.filter { isL5(it.carrierFrequencyHz) }.distinctBy { it.id }.size,
            elapsedMs = elapsedMs,
            qzssUsed = each.count { it.constellation == QZSS },
            elevation = if (heights.isEmpty()) null else (heights[(heights.size - 1) / 2] + heights[heights.size / 2]) / 2
        )
    }

    /**
     * 測位の時刻（起動からの経過時間）に添えてよい衛星の状態（古すぎれば null）
     */
    fun forFix(snapshot: GnssSnapshot?, fixElapsedMs: Long): GnssSnapshot? =
        snapshot?.takeIf { abs(it.elapsedMs - fixElapsedMs) <= MAX_AGE_MS }
}
