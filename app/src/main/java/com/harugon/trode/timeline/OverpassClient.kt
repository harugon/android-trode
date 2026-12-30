package com.harugon.trode.timeline

import android.util.Log
import com.harugon.trode.R
import com.harugon.trode.analytics.NetworkTimer
import com.harugon.trode.analytics.RemoteFlags
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Overpass API への問い合わせの結果 */
sealed interface OverpassResult {
    data class Success(val body: String) : OverpassResult

    /** どのサーバーも混雑している・一時的に使えない（429 / 502 / 503 / 504・通信の失敗。または休んでいる間で、送らなかった） */
    data object Busy : OverpassResult

    /** 通信に失敗した・エラーが返った */
    data object Failed : OverpassResult
}

/**
 * Overpass API の公開サーバー
 *
 * @property operator 運営する団体（プライバシーの説明に出す名前）
 */
data class OverpassEndpoint(val url: String, val operator: String)

/** サーバーから返った結果（[OverpassClient] の中で、どのサーバーへ送り直すかを決める） */
internal sealed interface OverpassResponse {
    data class Ok(val body: String) : OverpassResponse

    /** 一時的に使えない（429 / 502 / 503 / 504・通信の失敗）。ほかのサーバーへ送り直す */
    data class Unavailable(val reason: String) : OverpassResponse

    /** 問い合わせ自体が受け付けられない（400 など）・応答が大きすぎる。ほかのサーバーでも同じなので送り直さない */
    data class Rejected(val reason: String) : OverpassResponse
}

/**
 * OpenStreetMap の Overpass API への窓口（施設名の検索と、移動の経路の照合で共有する）
 *
 * 公開サーバーは IP アドレスごとに同時に使える枠があるので、アプリ全体で次のようにする:
 * - 問い合わせは1本ずつ順番に送り、前の問い合わせから間隔を空ける
 * - 本家（[ENDPOINTS] の先頭）が一時的に使えない（混雑・502 など）ときは、予備のサーバーへ順に送り直す。
 *   使えなかったサーバーには、しばらく送らない（[BUSY_COOLDOWN_MS]）。どのサーバーも使えなければ休む
 * - アプリを識別できる User-Agent を付ける
 *
 * 本家だけでは、混雑による 502 が続いて照合できないことがある。
 * 予備も同じ Overpass API で、同じ OpenStreetMap のデータを返す。送り先が増えることは、プライバシーの説明に書く。
 *
 * 1日の回数の上限や、通信失敗のときの休みは、使う側（PlacePoiNamer・TripRouteNamer）がそれぞれ持つ。
 */
@Singleton
class OverpassClient internal constructor(
    private val clock: AppClock,
    private val endpoints: List<OverpassEndpoint>,
    private val flags: RemoteFlags = RemoteFlags(),
    private val transport: suspend (endpoint: OverpassEndpoint, postBody: String) -> OverpassResponse
) {
    @Inject constructor(clock: AppClock, flags: RemoteFlags = RemoteFlags()) : this(clock, ENDPOINTS, flags, ::httpPost)

    companion object {
        private const val TAG = "OverpassClient"

        /**
         * 送る順のサーバー（先頭が本家。OpenStreetMap の wiki に載っている、運営の別々な公開サーバー）
         *
         * overpass.kumi.systems は Private.coffee の旧名で、同じサービスなので入れない。
         * overpass.osm.jp は日本の公開サーバー（試験公開で、予告なく止まることがある）。
         */
        val ENDPOINTS by localized {
            listOf(
                OverpassEndpoint("https://overpass-api.de/api/interpreter", txt(R.string.fossgis_germany)),
                OverpassEndpoint("https://overpass.private.coffee/api/interpreter", txt(R.string.private_coffee_austria)),
                OverpassEndpoint("https://overpass.osm.jp/api/interpreter", txt(R.string.osmf_japan_japan))
            )
        }

        const val USER_AGENT = "Trode/1.0 (Android; +https://github.com/harugon/android-trode)"
        private const val CONNECT_TIMEOUT_MS = 10_000
        /**
         * 応答を待つ時間
         *
         * 問い合わせの制限時間（[TripRoutes] は25秒）より長くする。混んだサーバーは、処理を始める前に順番待ちをさせるので、
         * 制限時間と同じくらいで切ると、結果が届く前にこちらがあきらめてしまう。
         */
        private const val READ_TIMEOUT_MS = 90_000

        /** 連続した問い合わせの最小間隔 */
        const val MIN_INTERVAL_MS = 2_000L

        /** 一時的に使えなかったサーバーに、送らずに休む時間 */
        const val BUSY_COOLDOWN_MS = 10 * 60 * 1000L

        /**
         * 受け取る応答の大きさの上限（バイト）。これより大きければ失敗として扱う
         *
         * クエリの maxsize はサーバー側のメモリの上限で、応答の大きさの上限ではない。端末のメモリを守るため、受け取る側でも制限する。
         */
        const val MAX_RESPONSE_BYTES = 8 * 1024 * 1024

        private suspend fun httpPost(endpoint: OverpassEndpoint, postBody: String): OverpassResponse =
            withContext(Dispatchers.IO) { send(endpoint, postBody) }

        private fun send(endpoint: OverpassEndpoint, postBody: String): OverpassResponse {
            var connection: HttpURLConnection? = null
            val timing = NetworkTimer.start(endpoint.url, "POST")
            try {
                connection = (URL(endpoint.url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = true
                    setRequestProperty("User-Agent", USER_AGENT)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
                connection.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
                return when (val code = connection.responseCode.also(timing::responseCode)) {
                    HttpURLConnection.HTTP_OK -> readLimited(connection)?.let(::classifyBody)
                        ?: OverpassResponse.Rejected(txt(R.string.the_response_was_too_large))
                    429, 502, 503, 504 -> OverpassResponse.Unavailable("HTTP $code")
                    else -> OverpassResponse.Rejected("HTTP $code")
                }
            } catch (e: IOException) {
                return OverpassResponse.Unavailable(txt(R.string.couldnt_connect, e.message))
            } finally {
                timing.stop()
                connection?.disconnect()
            }
        }

        /** 時間切れ・メモリ不足を告げる remark（応答の先頭近くに出る） */
        private val SERVER_TROUBLE = Regex(""""remark"\s*:\s*"[^"]*runtime (error|remark)[^"]*(timed out|out of memory|Dispatcher)""")

        /**
         * 200 の応答のうち、サーバーの混み具合による時間切れ・メモリ不足（remark）は、一時的に使えないとみなす
         *
         * Overpass は時間切れでも 200 で応答し、結果を空や途中までにする。予備のサーバーでは通ることがあるので、送り直す。
         */
        internal fun classifyBody(body: String): OverpassResponse =
            if (SERVER_TROUBLE.containsMatchIn(body.takeLast(2_000))) {
                OverpassResponse.Unavailable(txt(R.string.timed_out_or_ran_out_of_memory))
            } else {
                OverpassResponse.Ok(body)
            }

        /** 応答を読む（[MAX_RESPONSE_BYTES] を超えたら null） */
        private fun readLimited(connection: HttpURLConnection): String? {
            if (connection.contentLengthLong > MAX_RESPONSE_BYTES) return null
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_RESPONSE_BYTES) return null
                }
            }
            return out.toString(Charsets.UTF_8.name())
        }
    }

    private val mutex = Mutex()

    @Volatile private var lastRequestAt = 0L

    /** サーバーごとの、送らずに休む終わりの時刻 */
    private val restingUntil = LongArray(endpoints.size)

    /** どのサーバーも休んでいる間か、問い合わせを止めているか（[RemoteFlags]）。送っても [OverpassResult.Busy] になる */
    fun isBusy(): Boolean {
        if (!flags.overpassEnabled) return true
        val now = clock.millis()
        return restingUntil.all { now < it }
    }

    /**
     * [query]（Overpass QL）を送る
     *
     * ほかの問い合わせが終わるまで待ち、前の問い合わせから [MIN_INTERVAL_MS] 空けて送る。
     * 混雑で休んでいる間は送らずに [OverpassResult.Busy] を返す。
     */
    suspend fun post(query: String): OverpassResult = post(query) { true }!!

    /**
     * [query] を送る。各サーバーへ送る直前（予備へ送り直すときも）に [stillWanted] を確かめ、false なら送らずに null を返す
     *
     * 順番を待っている間に、ユーザーが設定をオフにしたり記録を削除したりしたときに、位置を送らないため。
     */
    suspend fun post(query: String, stillWanted: suspend () -> Boolean): OverpassResult? = mutex.withLock {
        if (isBusy()) return@withLock OverpassResult.Busy
        val wait = lastRequestAt + MIN_INTERVAL_MS - clock.millis()
        if (wait > 0) delay(wait)
        val postBody = "data=" + URLEncoder.encode(query, Charsets.UTF_8.name())
        for ((index, endpoint) in endpoints.withIndex()) {
            if (clock.millis() < restingUntil[index]) continue
            // 前のサーバーの応答を待つ間に、設定がオフになったり記録が消されたりしていたら、予備へも送らない
            if (!stillWanted()) return@withLock null
            val response = transport(endpoint, postBody)
            lastRequestAt = clock.millis()
            when (response) {
                is OverpassResponse.Ok -> return@withLock OverpassResult.Success(response.body)
                is OverpassResponse.Rejected -> {
                    Log.w(TAG, "Overpass API（${endpoint.url}）が受け付けませんでした: ${response.reason}")
                    return@withLock OverpassResult.Failed
                }
                is OverpassResponse.Unavailable -> {
                    Log.w(TAG, "Overpass API（${endpoint.url}）が使えないため、しばらく休みます: ${response.reason}")
                    restingUntil[index] = lastRequestAt + BUSY_COOLDOWN_MS
                }
            }
        }
        OverpassResult.Busy
    }
}
