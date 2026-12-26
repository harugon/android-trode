package com.harugon.trode.photos

import android.content.Context
import android.util.Log
import com.harugon.trode.time.AppClock
import com.harugon.trode.timeline.City
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 市区町村の画像の控え（見つからなかったときは [image] が null）
 */
data class CityImageEntry(val image: CommonsImage?, val attemptedAt: Long)

/**
 * 控えの読み書き（android.* に依存しない。JVMユニットテストで検証できる）
 */
object CityImageCache {
    fun encode(entries: Map<String, CityImageEntry>): String = JSONObject().apply {
        entries.forEach { (key, e) ->
            put(key, JSONObject().apply {
                put("attemptedAt", e.attemptedAt)
                e.image?.let {
                    put("url", it.url)
                    put("attribution", it.attribution)
                }
            })
        }
    }.toString()

    fun decode(json: String): Map<String, CityImageEntry> = runCatching {
        val root = JSONObject(json)
        root.keys().asSequence().mapNotNull { key ->
            val o = root.optJSONObject(key) ?: return@mapNotNull null
            val url = o.optString("url").takeIf { it.isNotBlank() }
            val image = url?.let { CommonsImage(it, o.optString("attribution")) }
            key to CityImageEntry(image, o.optLong("attemptedAt"))
        }.toMap()
    }.getOrDefault(emptyMap())

    /** 日本語版 Wikipedia で探す記事の名前（同じ名前の市を見分けるため、都道府県を付けた名前から） */
    fun articleTitles(city: City): List<String> = listOf("${city.name} (${city.prefecture})", city.name)
}

/**
 * 市区町村の画像を探す（日本語版 Wikipedia の記事の代表画像のうち、Wikimedia Commons にあるもの）
 *
 * 送るのは市区町村の名前（例: 岐阜市）と画像のファイル名だけで、座標は送らない。
 * 結果は端末の中（バックアップに入らない場所）に控え、見つからなければ30日は探し直さない。
 */
@Singleton
class CityImageFetcher internal constructor(
    private val context: Context,
    private val clock: AppClock,
    private val get: (String) -> String
) {
    @Inject constructor(@ApplicationContext context: Context, clock: AppClock) :
        this(context, clock, WikimediaHttp::get)

    companion object {
        private const val TAG = "CityImageFetcher"
        private const val RETRY_MS = 30L * 24 * 60 * 60 * 1000
        private const val FILE_NAME = "city_images.json"
    }

    private val fetchMutex = Mutex()
    private val cacheMutex = Mutex()
    @Volatile private var generation = 0L
    private val file: File get() = File(context.noBackupFilesDir, FILE_NAME)
    private val _images = MutableStateFlow<Map<String, CityImageEntry>?>(null)

    /** 市区町村（[City.key]）ごとの画像の控え */
    val images: StateFlow<Map<String, CityImageEntry>?> = _images.asStateFlow()

    /** 通信の完了を待たずに消去し、消去前の問い合わせ結果は書き戻さない。 */
    suspend fun clear() = withContext(Dispatchers.IO) {
        cacheMutex.withLock {
            generation++
            _images.value = emptyMap()
            if (!file.delete() && file.exists()) throw IOException("都市の画像の控えを削除できませんでした")
        }
    }

    /** 控えのない市区町村の画像を、上から順に探す */
    suspend fun ensureImages(cities: List<City>) {
        val started = generation
        withContext(Dispatchers.IO) {
            fetchMutex.withLock {
                cacheMutex.withLock {
                    if (started != generation) return@withContext
                    if (_images.value == null) {
                        _images.value = runCatching { CityImageCache.decode(file.readText()) }.getOrDefault(emptyMap())
                    }
                }
                for (city in cities) {
                    ensureActive()
                    if (started != generation) return@withContext
                    val now = clock.millis()
                    val entry = _images.value?.get(city.key)
                    if (entry != null && (entry.image != null || now - entry.attemptedAt < RETRY_MS)) continue
                    val image = try {
                        find(city, started)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "都市の画像を探せませんでした: ${e.message}")
                        continue
                    }
                    cacheMutex.withLock {
                        ensureActive()
                        if (started != generation) return@withContext
                        val updated = _images.value.orEmpty() + (city.key to CityImageEntry(image, now))
                        _images.value = updated
                        runCatching { file.writeText(CityImageCache.encode(updated)) }
                    }
                }
            }
        }
    }

    private suspend fun find(city: City, started: Long): CommonsImage? {
        for (title in CityImageCache.articleTitles(city)) {
            currentCoroutineContext().ensureActive()
            if (started != generation) return null
            val json = get(
                "https://ja.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&redirects=1" +
                        "&prop=pageimages%7Cpageprops&piprop=name&ppprop=disambiguation" +
                        "&titles=" + URLEncoder.encode(title, "UTF-8")
            )
            // 記事がない・曖昧さ回避なら次の名前で探す。記事があれば、画像がなくても別の同名の市は探さない
            val page = WikimediaImages.wikipediaPage(json) ?: continue
            currentCoroutineContext().ensureActive()
            if (started != generation) return null
            return page.imageFile?.let { WikimediaHttp.commonsImage(it, get) }
        }
        return null
    }
}
