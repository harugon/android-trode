package com.harugon.trode.diagnostics

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt
import java.time.LocalDate

/**
 * 衛星の受信の強さの帯（測位点を分ける）
 */
enum class GnssBand(@param:StringRes private val labelRes: Int) {
    /** 衛星の状態がない（GNSS が動いていなかった測位・おおよその位置だけの権限） */
    NO_STATUS(R.string.no_satellite_status_wi_fi_cell_towers),

    /** GNSS は動いていたが、衛星で位置を出せなかった */
    NO_FIX(R.string.no_satellite_fix_0_satellites),

    /** 上位4機の平均 C/N0 が 25dB-Hz 未満（屋内・ビルの谷間・ポケットの中など。反射した電波を拾いやすい） */
    WEAK(R.string.weak_under_25_db_hz),

    /** 25〜35dB-Hz */
    FAIR(R.string.fair_25_35_db_hz),

    /** 35dB-Hz 以上（空が開けている） */
    STRONG(R.string.strong_35_db_hz_or_more);

    val label: String get() = txt(labelRes)

    companion object {
        const val WEAK_BELOW = 25f
        const val STRONG_FROM = 35f

        fun of(p: LocationEntity): GnssBand {
            val used = p.gnssUsed ?: return NO_STATUS
            val cn0 = p.gnssCn0
            return when {
                used == 0 || cn0 == null -> NO_FIX
                cn0 < WEAK_BELOW -> WEAK
                cn0 < STRONG_FROM -> FAIR
                else -> STRONG
            }
        }
    }
}

/**
 * 1つの帯の点の数と、精度の申告・保存時の判定
 *
 * @property medianAccuracy 申告された精度の中央値（メートル）
 * @property rejected 保存時の判定で却下した点の数
 * @property medianElevation 使った衛星の高さの中央値（度）
 */
data class GnssBandStats(
    val band: GnssBand,
    val count: Int,
    val medianAccuracy: Float?,
    val rejected: Int,
    val medianElevation: Float? = null
)

/**
 * 1日の衛星の受信の診断
 *
 * 受信の強さの帯ごとに、申告された精度と却下の割合を並べ、精度の申告が受信の状態と合っているかを見る。
 *
 * @property total その日の位置の数（却下した点も含む）
 * @property withStatus 衛星の状態が付いた点の数
 * @property medianUsed 位置の計算に使った衛星の数の中央値（衛星で測れた点だけ）
 * @property medianCn0 上位4機の平均 C/N0 の中央値（dB-Hz）
 * @property withL5 L5 帯の衛星を使った点の数（衛星で測れて、周波数も分かる点がなければ null）
 * @property withQzss みちびきを使った点の数
 * @property medianElevation 使った衛星の高さの中央値（度）
 * @property bands 帯ごと（点のない帯は除く）
 */
data class GnssDiagnostics(
    val date: LocalDate,
    val total: Int,
    val withStatus: Int,
    val medianUsed: Int?,
    val medianCn0: Float?,
    val withL5: Int?,
    val bands: List<GnssBandStats>,
    val withQzss: Int = 0,
    val medianElevation: Float? = null
) {
    companion object {
        /** 読み込みに失敗したとき */
        fun failed(date: LocalDate) = GnssDiagnostics(date, -1, 0, null, null, 0, emptyList())

        fun of(date: LocalDate, points: List<LocationEntity>): GnssDiagnostics {
            val fixed = points.filter { (it.gnssUsed ?: 0) > 0 }
            return GnssDiagnostics(
                date = date,
                total = points.size,
                withStatus = points.count { it.gnssUsed != null },
                medianUsed = median(fixed.mapNotNull { it.gnssUsed?.toFloat() })?.toInt(),
                medianCn0 = median(fixed.mapNotNull { it.gnssCn0 }),
                withL5 = fixed.mapNotNull { it.gnssL5Used }.takeIf { it.isNotEmpty() }?.count { it > 0 },
                bands = points.groupBy { GnssBand.of(it) }.toSortedMap().map { (band, ps) ->
                    GnssBandStats(
                        band = band,
                        count = ps.size,
                        medianAccuracy = median(ps.mapNotNull { it.accuracy }),
                        rejected = ps.count { !it.isAdopted },
                        medianElevation = median(ps.mapNotNull { it.gnssElevation })
                    )
                },
                withQzss = points.count { (it.gnssQzssUsed ?: 0) > 0 },
                medianElevation = median(fixed.mapNotNull { it.gnssElevation })
            )
        }

        private fun median(values: List<Float>): Float? {
            val sorted = values.filter { it.isFinite() }.sorted()
            if (sorted.isEmpty()) return null
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2
        }
    }

    val failed: Boolean get() = total < 0
}
