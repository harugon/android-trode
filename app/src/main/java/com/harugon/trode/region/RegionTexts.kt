package com.harugon.trode.region

/** 地域データを画面と通知に出すときの文 */
object RegionTexts {
    /** 例: 日本・アメリカ合衆国（西部） */
    fun name(pack: RegionPack): String {
        val names = pack.countries.map { countryName(it) }
        val shown = if (names.size <= MAX_NAMES) names.joinToString("・") else names.take(MAX_NAMES).joinToString("・") + "など"
        return when (pack.part) {
            "west" -> "$shown（西部）"
            "central" -> "$shown（中部）"
            "east" -> "$shown（東部）"
            null -> shown
            // 4つ以上に分けたとき（例: 1/4）
            else -> "$shown（西から ${pack.part}）"
        }
    }

    /** 例: 147MB */
    fun size(bytes: Long): String = "${((bytes + 500_000) / 1_000_000).coerceAtLeast(1)}MB"

    fun failure(reason: RegionFailure): String = when (reason) {
        RegionFailure.NETWORK -> "ダウンロードできませんでした。通信状況を確認してください"
        RegionFailure.STORAGE -> "端末の空き容量が足りません"
        RegionFailure.BROKEN -> "受け取ったデータが壊れていました。もう一度お試しください"
        RegionFailure.UNAVAILABLE -> "いまはダウンロードできません。時間をおいてお試しください"
    }

    private const val MAX_NAMES = 4
}
