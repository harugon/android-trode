package com.harugon.trode.region

import android.content.Context
import android.telephony.TelephonyManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ユーザーのふだんの国（ISO 3166-1 の2文字の符号。例: JP）
 *
 * SIM の国 → 端末の地域の設定 → つながっている携帯網の国 の順に見る（旅行中でも、ふだんの国が分かるように）。
 * 位置も権限も使わず、外へも送らない。地図の初期値と、どの施設データを勧めるかを決めるのにだけ使う。
 */
@Singleton
class HomeCountry @Inject constructor(@ApplicationContext private val context: Context) {

    /** 分からなければ null */
    fun code(): String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        return pick(
            sim = telephony?.simCountryIso,
            locale = context.resources.configuration.locales[0]?.country,
            network = telephony?.networkCountryIso
        )
    }

    companion object {
        internal fun pick(sim: String?, locale: String?, network: String?): String? =
            sequenceOf(sim, locale, network).map { it.orEmpty().uppercase() }.firstOrNull { CODE.matches(it) }

        private val CODE = Regex("[A-Z]{2}")
    }
}
