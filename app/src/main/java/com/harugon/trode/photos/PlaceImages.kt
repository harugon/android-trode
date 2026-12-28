package com.harugon.trode.photos

import android.util.Log
import com.harugon.trode.BuildConfig
import com.harugon.trode.analytics.NetworkTimer
import com.harugon.trode.data.local.PlaceDao
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.time.AppClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wikimedia Commons の画像（作者・ライセンスつき）
 */
data class CommonsImage(val url: String, val attribution: String)

/**
 * 場所の画像を引くための Wikidata の ID（PlaceEntity.poiWikidata に入れる形）
 *
 * 施設そのものの ID（例: Q801124）か、チェーン店のブランドの ID（例: brand:Q1204169）。
 * 施設からは写真（P18）を、ブランドからはロゴ（P154）だけを引く（ブランドの写真は本社のビルなど、その店ではないことが多い）。
 */
data class WikidataRef(val id: String, val isBrand: Boolean) {
    /** 保存する形 */
    val encoded: String get() = if (isBrand) BRAND_PREFIX + id else id

    /** 引く画像の項目（写真: P18、ロゴ: P154） */
    val imageProperty: String get() = if (isBrand) "P154" else "P18"

    companion object {
        private const val BRAND_PREFIX = "brand:"
        private val ID = Regex("Q[1-9][0-9]*")

        fun brand(id: String) = WikidataRef(id, isBrand = true)

        /** 保存した形から読む（形が違えば null） */
        fun parse(encoded: String?): WikidataRef? {
            val value = encoded?.trim() ?: return null
            val isBrand = value.startsWith(BRAND_PREFIX)
            val id = value.removePrefix(BRAND_PREFIX)
            return if (ID.matches(id)) WikidataRef(id, isBrand) else null
        }
    }
}

/**
 * 場所の画像（Wikimedia Commons の写真か、チェーン店のロゴ）
 *
 * @property attribution 出典（作者・ライセンス）。大きく見せるときは必ず一緒に出す
 * @property isLogo ロゴか（切り抜くと読めないので、白地に全体を収めて出す）
 */
data class PlaceImage(val url: String, val attribution: String?, val isLogo: Boolean)

/**
 * 場所の画像を出す・探す場所か（自宅・職場は、どの画面でも専用のアイコンで見分けるので、画像を出さず、探しもしない）
 *
 * 画像を見つけたあとで自宅・職場にした場所にも、画像は残っている。画面では必ず [image] を使い、`imageUrl` をじかに使わない。
 */
private val PlaceEntity.usesImage: Boolean
    get() = effectiveCategory != PlaceEntity.CATEGORY_HOME && effectiveCategory != PlaceEntity.CATEGORY_WORK

/** 画面に出す場所の画像（なければ null） */
val PlaceEntity.image: PlaceImage?
    get() = imageUrl?.takeIf { usesImage }?.let { PlaceImage(it, imageAttribution, isLogo = WikidataRef.parse(poiWikidata)?.isBrand == true) }

/** Wikipedia の記事（[imageFile] は記事の代表画像のファイル名。なければ null） */
data class WikipediaPage(val imageFile: String?)

/**
 * Wikidata・Wikimedia Commons の応答の解析（android.* に依存しない。JVMユニットテストで検証できる）
 */
object WikimediaImages {

    /** Wikidata のエンティティから、画像（[property]。写真は P18、ロゴは P154）のファイル名 */
    fun imageFileName(entityJson: String, id: String, property: String = "P18"): String? = runCatching {
        JSONObject(entityJson).getJSONObject("entities").getJSONObject(id)
            .getJSONObject("claims").getJSONArray(property).getJSONObject(0)
            .getJSONObject("mainsnak").getJSONObject("datavalue").getString("value")
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Commons の画像の情報から、縮小画像の URL と出典 */
    fun image(imageInfoJson: String): CommonsImage? = runCatching {
        val pages = JSONObject(imageInfoJson).getJSONObject("query").getJSONObject("pages")
        val page = pages.getJSONObject(pages.keys().next())
        val info = page.getJSONArray("imageinfo").getJSONObject(0)
        val url = info.optString("thumburl").ifBlank { info.getString("url") }
        val meta = info.optJSONObject("extmetadata")
        val artist = meta?.optJSONObject("Artist")?.optString("value")?.let(::stripHtml)?.takeIf { it.isNotBlank() }
        val license = meta?.optJSONObject("LicenseShortName")?.optString("value")?.takeIf { it.isNotBlank() }
        CommonsImage(url, listOfNotNull(artist, license, "Wikimedia Commons").joinToString(" / "))
    }.getOrNull()

    /**
     * Wikipedia の記事の情報（prop=pageimages|pageprops、formatversion=2）から、記事の代表画像のファイル名
     *
     * 記事がない・曖昧さ回避のページなら null。記事に画像がなければ、ファイル名が null の [WikipediaPage]。
     */
    fun wikipediaPage(queryJson: String): WikipediaPage? = runCatching {
        val page = JSONObject(queryJson).getJSONObject("query").getJSONArray("pages").getJSONObject(0)
        if (page.optBoolean("missing") || page.optBoolean("invalid")) return null
        if (page.optJSONObject("pageprops")?.has("disambiguation") == true) return null
        WikipediaPage(page.optString("pageimage").takeIf { it.isNotBlank() })
    }.getOrNull()

    private fun stripHtml(html: String): String =
        html.replace(Regex("<[^>]*>"), "").replace("&amp;", "&").replace("&quot;", "\"").replace(Regex("\\s+"), " ").trim()
}

/** 画像をまだ見つけていない、画像を探せる場所か */
val PlaceEntity.wantsImage: Boolean
    get() = poiWikidata != null && imageUrl == null && usesImage

/**
 * 場所の画像を Wikimedia Commons から探す（OpenStreetMap で Wikidata の ID が付いた有名な施設の写真と、
 * ブランドの ID が付いたチェーン店のロゴ）
 *
 * 送るのは Wikidata の ID と画像のファイル名だけで、位置は送らない。画面（タイムライン・場所タブ・場所の詳細）に出したときに
 * 1回だけ探し、見つからなければ30日は探し直さない。自分で撮った写真があれば、そちらを優先して表示する（画面側）。
 * 自宅・職場にした場所の施設は探さない（どこに住み、働いているかを表すため）。
 */
@Singleton
class PlaceImageFetcher @Inject constructor(
    private val placeDao: PlaceDao,
    private val clock: AppClock
) {
    companion object {
        private const val TAG = "PlaceImageFetcher"
        private const val RETRY_MS = 30L * 24 * 60 * 60 * 1000

        /** Wikimedia の利用規約で求められる、アプリが分かる User-Agent */
        val USER_AGENT: String get() = WikimediaHttp.USER_AGENT
    }

    private val mutex = Mutex()

    suspend fun ensureImage(place: PlaceEntity, now: Long = clock.millis()) {
        val ref = WikidataRef.parse(place.poiWikidata) ?: return
        if (!place.wantsImage) return
        val attempted = place.imageAttemptedAt
        if (attempted != null && now - attempted < RETRY_MS) return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                try {
                    val entity = WikimediaHttp.get("https://www.wikidata.org/wiki/Special:EntityData/${ref.id}.json")
                    ensureActive()
                    val file = WikimediaImages.imageFileName(entity, ref.id, ref.imageProperty)
                    val image = file?.let { WikimediaHttp.commonsImage(it) }
                    ensureActive()
                    placeDao.updateImage(place.placeId, image?.url, image?.attribution, now)
                    Log.d(TAG, "場所の画像: placeId=${place.placeId} ${if (image != null) "あり" else "なし"}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "場所の画像を探せませんでした: ${e.message}")
                }
            }
        }
    }
}

/**
 * Wikimedia（Wikidata・Commons・Wikipedia）への問い合わせ
 */
internal object WikimediaHttp {
    private const val TIMEOUT_MS = 10_000
    private const val THUMB_WIDTH = 800

    /** Wikimedia の利用規約で求められる、アプリが分かる User-Agent */
    val USER_AGENT = "Trode/${BuildConfig.VERSION_NAME} (https://github.com/harugon/android-trode)"

    /** Commons のファイル名から、縮小画像と出典（Commons にない画像なら null。各版の Wikipedia だけにある画像は使わない） */
    fun commonsImage(fileName: String, get: (String) -> String = ::get): CommonsImage? {
        val title = URLEncoder.encode("File:$fileName", "UTF-8")
        return get(
            "https://commons.wikimedia.org/w/api.php?action=query&format=json&prop=imageinfo" +
                    "&iiprop=url%7Cextmetadata&iiurlwidth=$THUMB_WIDTH&titles=$title"
        ).let(WikimediaImages::image)
    }

    fun get(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        val timing = NetworkTimer.start(url)
        return try {
            if (conn.responseCode.also(timing::responseCode) != 200) throw IOException("Wikimedia HTTP ${conn.responseCode}")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            if (JSONObject(body).has("error")) throw IOException("Wikimedia API error")
            body
        } finally {
            timing.stop()
            conn.disconnect()
        }
    }
}
