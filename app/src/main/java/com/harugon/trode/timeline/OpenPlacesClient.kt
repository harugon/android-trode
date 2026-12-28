package com.harugon.trode.timeline

import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.analytics.NetworkTimer
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Open Places API の検索結果
 */
sealed interface OpenPlacesResult {
    /** 検索できた（近い順。空なら見つからなかった） */
    data class Found(val places: List<OpenPlace>) : OpenPlacesResult

    /** 検索できなかった */
    data class Error(val error: OpenPlacesError) : OpenPlacesResult
}

/**
 * Open Places API への問い合わせ（施設名を手動で選ぶときの周辺検索だけに使う）
 *
 * - キーは BuildConfig（local.properties の openplaces.api.key）。アプリから直接 HTTPS で問い合わせる
 * - ユーザーの操作をきっかけにだけ問い合わせる。同じ場所・同じカテゴリの結果はしばらく使い回し、
 *   問い合わせは直列にする（検索ボタンの連打で何度も送らない）
 * - カテゴリ一覧（キー不要・課金されない）はプロセスの間は使い回す。取れなければ組み込みの13の大カテゴリを使う
 */
@Singleton
class OpenPlacesClient @Inject constructor(private val clock: AppClock) {

    companion object {
        private const val TAG = "OpenPlacesClient"
        private const val USER_AGENT = "Trode/1.0 (Android; +https://github.com/harugon/android-trode)"
        private const val CONNECT_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 20_000

        /** 同じ検索の結果を使い回す時間 */
        private const val CACHE_MS = 10 * 60 * 1000L
    }

    /** キーが設定されているか（なければ検索の項目を出さない） */
    val isConfigured: Boolean get() = BuildConfig.OPEN_PLACES_API_KEY.isNotBlank()

    private val mutex = Mutex()

    @Volatile
    private var categories: OpenPlacesApi.ParsedCategories? = null

    private data class Cached(val at: Long, val places: List<OpenPlace>)
    private val cache = mutableMapOf<String, Cached>()

    /** 大カテゴリ（日本語の表示名） */
    suspend fun topCategories(): List<OpenPlacesCategory> = loadCategories().top

    /**
     * 中心から100m以内の、[category] の施設を近い順に探す
     */
    suspend fun search(latitude: Double, longitude: Double, category: String): OpenPlacesResult = mutex.withLock {
        if (!isConfigured) return@withLock OpenPlacesResult.Error(OpenPlacesError.AUTH)
        val url = OpenPlacesApi.searchUrl(latitude, longitude, category)
        val now = clock.millis()
        cache[url]?.takeIf { now - it.at < CACHE_MS }?.let { return@withLock OpenPlacesResult.Found(it.places) }

        val labels = loadCategories().labels
        when (val response = fetch(url, authorized = true)) {
            is Response.Ok -> try {
                val places = OpenPlacesApi.parsePlaces(response.body, labels = labels)
                cache[url] = Cached(now, places)
                OpenPlacesResult.Found(places)
            } catch (e: JSONException) {
                Log.w(TAG, "検索結果を解析できませんでした: ${e.message}")
                OpenPlacesResult.Error(OpenPlacesError.NETWORK)
            }
            is Response.Failed -> OpenPlacesResult.Error(OpenPlacesApi.errorOf(response.code, response.body))
        }
    }

    private suspend fun loadCategories(): OpenPlacesApi.ParsedCategories {
        categories?.let { return it }
        val parsed = when (val response = fetch(OpenPlacesApi.categoriesUrl(), authorized = false)) {
            is Response.Ok -> runCatching { OpenPlacesApi.parseCategories(response.body) }.getOrNull()
            is Response.Failed -> null
        }
        // 取れなかったときは組み込みの一覧で選べるようにし、次の機会に取り直す
        return parsed?.also { categories = it } ?: OpenPlacesApi.ParsedCategories(OpenPlacesApi.TOP_CATEGORIES, emptyMap())
    }

    private sealed interface Response {
        data class Ok(val body: String) : Response
        /** [code] は HTTP の状態（通信できなかったときは 0） */
        data class Failed(val code: Int, val body: String?) : Response
    }

    private suspend fun fetch(url: String, authorized: Boolean): Response = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        val timing = NetworkTimer.start(url)
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
                if (authorized) setRequestProperty("Authorization", "Bearer ${BuildConfig.OPEN_PLACES_API_KEY}")
            }
            val code = connection.responseCode.also(timing::responseCode)
            if (code == HttpURLConnection.HTTP_OK) {
                Response.Ok(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            } else {
                val body = connection.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                Log.w(TAG, "Open Places API がエラーを返しました: HTTP $code")
                Response.Failed(code, body)
            }
        } catch (e: IOException) {
            Log.w(TAG, "Open Places API への接続に失敗: ${e.message}")
            Response.Failed(0, null)
        } finally {
            timing.stop()
            connection?.disconnect()
        }
    }
}
