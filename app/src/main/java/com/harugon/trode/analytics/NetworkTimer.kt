package com.harugon.trode.analytics

import java.net.URI

/**
 * 通信の速さと成否の計測（Performance Monitoring）。利用状況の送信に同意したときだけ動く
 *
 * Performance の Gradle プラグインは使わない。すべての通信の URL を自動で集めるので、Webhook の送信先や、
 * URL に入る市区町村の名前まで送ってしまう。ここで決めた公開サービスだけを、ホスト名までにして渡す。
 */
object NetworkTimer {

    /** 計測1回 */
    interface Call {
        fun responseCode(code: Int)
        fun stop()
    }

    private object NoCall : Call {
        override fun responseCode(code: Int) = Unit
        override fun stop() = Unit
    }

    /** 計測してよい公開サービス（ユーザーが決める送り先は入れない） */
    private val HOSTS = setOf(
        "overpass-api.de", "overpass.private.coffee", "overpass.osm.jp",
        "api.openpoiapi.com", "api.openplacesapi.com",
        "ja.wikipedia.org", "en.wikipedia.org", "www.wikidata.org", "commons.wikimedia.org", "upload.wikimedia.org"
    )

    /** 計測する仕組み（同意している間だけ入る）。引数はホスト名までの URL と HTTP メソッド */
    @Volatile
    internal var backend: ((origin: String, method: String) -> Call)? = null

    /** 計測を始める。通信が終わったら必ず [Call.stop] を呼ぶ */
    fun start(url: String, method: String = "GET"): Call {
        val begin = backend ?: return NoCall
        val origin = originOf(url) ?: return NoCall
        return try {
            begin(origin, method)
        } catch (_: Exception) {
            NoCall
        }
    }

    /** 計測してよいサービスなら、ホスト名までの URL */
    internal fun originOf(url: String): String? =
        runCatching { URI(url.substringBefore('?')).host }.getOrNull()?.lowercase()?.takeIf { it in HOSTS }?.let { "https://$it" }
}
