package com.harugon.trode.timeline

import javax.inject.Inject
import javax.inject.Singleton

/**
 * 国の境界（Natural Earth を約500m の誤差で間引いて同梱したもの。作り方は tools/countries）
 *
 * 点がどの国にあるかを端末の中だけで調べる（場所を外へ送らない）。国は ISO 3166-1 の2文字の符号（例: JP）で表す。
 * 境目の描き方は日本の立場の版による。間引いてあるので、国境のすぐ近くでは隣と取り違えることがある。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
class CountryMap internal constructor(internal val borders: MunicipalityMap) {

    /** 国の符号（重なりなし） */
    val codes: List<String> get() = borders.municipalities.map { it.name }

    /** 点のある国。海の上なら [COAST_M] 以内でいちばん近い国（港・橋・小さな島）。どちらもなければ null */
    fun at(latitude: Double, longitude: Double): String? = borders.near(latitude, longitude, COAST_M)?.name

    /**
     * 塗り分けに使う形（市区町村と同じ仕組みで塗れるように、国を1つの単位として並べる）
     *
     * 南極は、面が極まで続いていて地図に描けないので除く。
     *
     * @param name 符号から、画面に出す名前にする
     */
    fun paintable(name: (String) -> String): MunicipalityMap = MunicipalityMap(
        borders.prefectures,
        borders.municipalities.filter { it.name != ANTARCTICA }.map { Municipality(it.code, name(it.name), it.labelX, it.labelY, it.labelRadius, it.areas) },
        borders.lines,
        CELL
    )

    companion object {
        /** 同梱した境界（初めて使うときに読んで、アプリの中で1つだけ持つ） */
        val bundled: CountryMap by lazy(::load)

        private const val ANTARCTICA = "AQ"

        const val JAPAN = "JP"

        /** 地方まで調べる国（施設データを地方のまとまりで分けている国。tools/fsq/regions.json） */
        val WITH_AREAS = setOf("US", "ID", "TL", "TR")

        /** 岸からこの距離までは、その国にいるとみなす（メートル。小さな島は間引いてある） */
        const val COAST_M = 30_000.0

        /** 面を探す区画の大きさ（1度） */
        private const val CELL = MunicipalityMap.SCALE

        /** 国の符号を、境界のファイルの番号にする（tools/countries/simplify.sh と合わせる） */
        fun codeOf(country: String): Int = (country[0] - 'A') * 26 + (country[1] - 'A')

        /** 同梱した境界を読む（圧縮を解いて組み立てるので、メインスレッドでは呼ばない） */
        fun load(): CountryMap = load("/country_borders.bin")

        /** [WITH_AREAS] の国の、地方の境界（国の代わりに地方を並べたもの。[at] は US-CA のような地方の符号を返す。作り方は tools/areas） */
        fun loadAreas(): CountryMap = load("/area_borders.bin")

        private fun load(resource: String): CountryMap =
            CountryMap(checkNotNull(CountryMap::class.java.getResourceAsStream(resource)).use { MunicipalityMap.read(it, CELL) })
    }
}

/**
 * 場所のある国と、国の中のどこか（分けて配る地域データの、どれに入っているかを決める）
 *
 * @property area 地方の符号（例: US-CA。[CountryMap.WITH_AREAS] の国だけ。分からなければ null）
 */
data class CountrySpot(val country: String, val longitude: Double, val area: String? = null)

/** 点のある国を調べる（境界は、初めて使うときに読んで持ち続ける） */
@Singleton
class CountryFinder @Inject constructor() {
    private val loaded get() = CountryMap.bundled
    private val areas by lazy(CountryMap::loadAreas)

    /** 境界を読んでいなければ読むので、メインスレッドでは呼ばない */
    fun at(latitude: Double, longitude: Double): String? = loaded.at(latitude, longitude)

    /** 国と、国の中のどこか（海の上などで国が分からなければ null。メインスレッドでは呼ばない） */
    fun spot(latitude: Double, longitude: Double): CountrySpot? = at(latitude, longitude)?.let { country ->
        val area = if (country in CountryMap.WITH_AREAS) areas.at(latitude, longitude) else null
        // 国境のすぐ近くでは、間引き方の違いで隣の国の地方になることがある
        CountrySpot(country, longitude, area?.takeIf { it.startsWith("$country-") })
    }

    fun map(): CountryMap = loaded
}
