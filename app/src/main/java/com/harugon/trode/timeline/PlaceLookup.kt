package com.harugon.trode.timeline

/** 名前の分からない場所の、施設名の調べ具合（まだ調べていないのか、調べたが決められないのか、自動では調べないのか） */
sealed interface PlaceLookup {
    /** まだ調べていない。離れたら調べる */
    data object AfterLeaving : PlaceLookup

    /** まだ調べていない。[until] を過ぎたら調べる */
    data class Waiting(val until: Long) : PlaceLookup

    /** まだ調べていない。次の計算で調べる */
    data object Soon : PlaceLookup

    /** まだ調べていない。用意してある施設データを端末に入れれば調べる */
    data object NeedsRegionData : PlaceLookup

    /** 調べたが、近くの [names]（近い順）のどれか決められない */
    data class Undecided(val names: List<String>) : PlaceLookup

    /** 調べたが、近くに施設がない */
    data object NotFound : PlaceLookup

    /** 自動では調べない: その国の施設データを用意していない */
    data object NoCountryData : PlaceLookup

    /** 自動では調べない: 夜に過ごした場所で、自宅かもしれない */
    data object MaybeHome : PlaceLookup

    /** 自動では調べない: 取り込んだだけの場所 */
    data object Imported : PlaceLookup

    /** 自動では調べない: この場所では自動の施設名を使わないことにしている */
    data object Dismissed : PlaceLookup

    /** 自動では調べない: 自動取得がオフ */
    data object Off : PlaceLookup
}
