package com.harugon.trode.map

import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Mapbox の Styles API（mapbox://styles/ と同じものを https で読む） */
internal const val MAPBOX_STYLES_API = "https://api.mapbox.com/styles/v1"

/** 地図を登録できなかった理由（画面にそのまま出す） */
internal class MapImportException(val reason: String) : Exception()

/**
 * Mapbox Studio で作ったスタイル
 *
 * スタイルの URL から「ユーザー名/スタイルID」だけを取り出して登録し、表示のたびに、設定のアクセストークンを付けて
 * Mapbox から読む（Studio で公開し直すと、地図にも反映される）。スタイルの中の mapbox:// は、
 * 組み込みの Mapbox の地図と同じく MapLibre が読み替える（MapAppearance）。
 *
 * URL の形・下書き・公開の範囲: https://docs.mapbox.com/studio-manual/overview/publish-your-style/
 * エラーの意味: https://docs.mapbox.com/api/maps/styles/
 */
internal object MapboxStudio {

    const val HOST = "api.mapbox.com"
    const val CREDIT = "© Mapbox © OpenStreetMap"

    private const val LIMIT = 8 * 1024 * 1024
    private const val TIMEOUT_MS = 15_000

    /**
     * スタイルの URL が指すもの
     *
     * @property path ユーザー名/スタイルID
     * @property draft 公開する前の下書きか
     */
    data class Link(val path: String, val draft: Boolean)

    /** Mapbox からの返事 */
    class Response(val code: Int, val body: String = "")

    private const val PATH = "([A-Za-z0-9_-]+/[A-Za-z0-9_-]+)(/draft)?"

    /** スタイル URL・共有用の URL（Styles API）・Studio の編集画面 */
    private val forms = listOf(
        Regex("mapbox://styles/$PATH/?"),
        Regex("https://api\\.mapbox\\.com/styles/v1/$PATH(?:\\.html|/.*)?"),
        Regex("https://(?:studio|console)\\.mapbox\\.com/(?:studio/)?styles/$PATH(?:/.*)?")
    )

    /** Mapbox のスタイルの URL でなければ null（URL に付いているトークンは読まない） */
    fun parse(text: String): Link? {
        val address = text.trim().substringBefore('?').substringBefore('#')
        val match = forms.firstNotNullOfOrNull { it.matchEntire(address) } ?: return null
        return Link(match.groupValues[1], draft = match.groupValues[2].isNotEmpty())
    }

    fun styleUri(path: String, token: String): String =
        "$MAPBOX_STYLES_API/$path?access_token=${URLEncoder.encode(token.trim(), Charsets.UTF_8.name())}"

    /**
     * 実際にスタイルを読んで、表示できるものだけを登録できる形にする
     *
     * 旅のムービーには使わない（Mapbox の規約は、動画への利用をアプリの宣伝などに限っている）。
     *
     * @throws MapImportException 登録できない（理由は画面に出す）
     */
    suspend fun prepare(name: String, url: String, token: String?, fetch: suspend (String) -> Response = ::download): CustomMap {
        val link = parse(url) ?: fail(R.string.studio_not_a_style_url)
        if (link.draft) fail(R.string.studio_draft)
        if (token.isNullOrBlank()) fail(R.string.studio_needs_token)
        val response = try {
            fetch(styleUri(link.path, token))
        } catch (_: IOException) {
            fail(R.string.studio_unreachable)
        }
        when (response.code) {
            HttpURLConnection.HTTP_OK -> Unit
            HttpURLConnection.HTTP_UNAUTHORIZED -> fail(R.string.the_token_isnt_valid_check_it_on_your)
            HttpURLConnection.HTTP_FORBIDDEN, HttpURLConnection.HTTP_NOT_FOUND -> fail(R.string.studio_not_found)
            else -> fail(R.string.studio_unreachable)
        }
        val style = runCatching { JSONObject(response.body) }.getOrNull() ?: fail(R.string.studio_unsupported)
        if (usesStandard(style)) fail(R.string.studio_standard)
        return runCatching {
            CustomMap(
                id = UUID.randomUUID().toString(),
                name = name.trim().take(48).ifEmpty { style.optString("name").trim().take(48) }.ifEmpty { "Mapbox Studio" },
                credit = CREDIT,
                hosts = (MapImporter.hosts(style, mapbox = true) + HOST).distinct(),
                allowMovie = false,
                dark = MapImporter.isDark(style),
                labelFonts = MapImporter.labelFonts(style),
                studio = link.path
            )
        }.getOrElse { fail(R.string.studio_unsupported) }
    }

    /** Mapbox Standard のように、ほかのスタイルを読み込む・設定の値で変わるスタイルか（MapLibre は表示できない） */
    private fun usesStandard(style: JSONObject): Boolean =
        (style.optJSONArray("imports")?.length() ?: 0) > 0 || (style.optJSONObject("schema")?.length() ?: 0) > 0

    private fun fail(reason: Int): Nothing = throw MapImportException(txt(reason))

    private suspend fun download(url: String): Response = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) return@withContext Response(code)
            val bytes = connection.inputStream.use { it.readNBytes(LIMIT + 1) }
            // 大きすぎるものは、途中で切れた JSON として断る
            Response(code, bytes.decodeToString(endIndex = minOf(bytes.size, LIMIT)))
        } finally {
            connection.disconnect()
        }
    }
}
