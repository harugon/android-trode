package com.harugon.trode.map

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

enum class MapInput { STUDIO, STYLE, XYZ, VECTOR, PMTILES }

@Serializable
data class CustomMap(
    val id: String,
    val name: String,
    val credit: String,
    val hosts: List<String>,
    val allowMovie: Boolean,
    /** 背景が暗いか（重ねる線と文字の色を決める。画像の地図は分からないので明るいとみなす） */
    val dark: Boolean = false,
    /** スタイルの配信元にあると分かるフォント（空なら、地図の上に場所の名前を重ねない） */
    val labelFonts: List<String> = emptyList(),
    /** Mapbox Studio のスタイル（「ユーザー名/スタイルID」。表示のたびに Mapbox から読むので、端末には写しを置かない） */
    val studio: String? = null
) {
    /** 地図に読み込む URI（Mapbox Studio の地図は [token] を付ける。トークンは保存しない） */
    fun styleUri(context: Context, token: String? = null): String =
        if (studio != null) MapboxStudio.styleUri(studio, token.orEmpty()) else Uri.fromFile(file(context, "json")).toString()

    /** 表示に要るものが端末にあるか */
    internal fun isStored(context: Context): Boolean = studio != null || file(context, "json").isFile

    internal fun file(context: Context, extension: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(context.noBackupFilesDir, "map-$id.$extension")
    }
    internal fun discard(context: Context) {
        file(context, "json").delete()
        file(context, "pmtiles").delete()
    }
}

internal object MapImporter {
    private const val LIMIT = 2 * 1024 * 1024

    private fun https(value: String): URI {
        val uri = URI(value.replace(Regex("\\{[a-zA-Z0-9_-]+}"), "0"))
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null)
        return uri
    }

    private fun download(url: String): String {
        val connection = https(url).toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            require(connection.responseCode == 200)
            return connection.inputStream.use { input ->
                val bytes = input.readNBytes(LIMIT + 1)
                require(bytes.size <= LIMIT)
                bytes.decodeToString()
            }
        } finally {
            connection.disconnect()
        }
    }

    // A style is imported once. Reject file paths and app-specific URL schemes in its dependencies.
    // mapbox:// is resolved by MapLibre with the user's token, so it is accepted only for Mapbox Studio styles.
    internal fun hosts(style: JSONObject, mapbox: Boolean = false): List<String> {
        require(style.getInt("version") == 8 && style.getJSONArray("layers").length() > 0)
        val hosts = sortedSetOf<String>()
        fun add(url: String) {
            if (mapbox && url.startsWith("mapbox://")) {
                hosts += MapboxStudio.HOST
                return
            }
            val address = https(url.removePrefix("pmtiles://"))
            hosts += address.host
        }
        if (style.has("glyphs")) add(style.getString("glyphs"))
        when (val sprite = style.opt("sprite")) {
            is String -> add(sprite)
            is JSONArray -> for (i in 0 until sprite.length()) add(sprite.getJSONObject(i).getString("url"))
        }
        val sources = style.getJSONObject("sources")
        for (key in sources.keys()) {
            val source = sources.getJSONObject(key)
            require(source.getString("type") in setOf("vector", "raster", "raster-dem", "geojson", "image"))
            if (source.has("url")) add(source.getString("url"))
            if (source.opt("data") is String) add(source.getString("data"))
            source.optJSONArray("tiles")?.let { tiles ->
                for (i in 0 until tiles.length()) add(tiles.getString(i))
            }
        }
        return hosts.toList()
    }

    /**
     * スタイルが自分の地名に使っているフォント。配信元にないフォントを頼むと、MapLibre は文字だけでなく、
     * 同じソースの滞在の印まで描かなくなるので、確かにあるものだけを使う。
     */
    internal fun labelFonts(style: JSONObject): List<String> {
        if (style.optString("glyphs").isEmpty()) return emptyList()
        val layers = style.getJSONArray("layers")
        for (i in 0 until layers.length()) {
            val font = layers.getJSONObject(i).optJSONObject("layout")?.optJSONArray("text-font") ?: continue
            // ["literal", [フォント…]] か [フォント…]。ほかの式は、値が決まらないので使わない
            val names = if (font.opt(0) == "literal") font.optJSONArray(1) ?: continue else font
            val fonts = List(names.length()) { names.opt(it) as? String }
            if (fonts.isNotEmpty() && fonts.none { it == null || it == "get" }) return fonts.filterNotNull()
        }
        return emptyList()
    }

    /** 背景のレイヤーの色が暗いか（縮尺で色が変わるときは、引いたときの色で決める。読めない書き方なら明るいとみなす） */
    internal fun isDark(style: JSONObject): Boolean {
        val layers = style.getJSONArray("layers")
        val background = (0 until layers.length()).map { layers.getJSONObject(it) }.firstOrNull { it.optString("type") == "background" }
        val (red, green, blue) = firstColor(background?.optJSONObject("paint")?.opt("background-color")) ?: return false
        return 0.299 * red + 0.587 * green + 0.114 * blue < 110
    }

    /** 値か式の中で、最初に出てくる色（赤・緑・青。0〜255） */
    private fun firstColor(value: Any?): List<Double>? = when (value) {
        is String -> color(value)
        is JSONArray -> (0 until value.length()).firstNotNullOfOrNull { firstColor(value.opt(it)) }
        else -> null
    }

    private val colorFunction = Regex("""(rgb|hsl)a?\(([^()]+)\)""")

    /** #、rgb()、hsl() で書いた色（Mapbox Studio は hsl() で書き出す） */
    private fun color(text: String): List<Double>? {
        if (text.startsWith("#")) {
            val hex = text.drop(1)
            val parts = when (hex.length) {
                3, 4 -> hex.take(3).map { "$it$it" }
                6, 8 -> hex.take(6).chunked(2)
                else -> return null
            }
            return parts.map { (it.toIntOrNull(16) ?: return null).toDouble() }
        }
        val (kind, values) = colorFunction.matchEntire(text.trim())?.destructured ?: return null
        val (a, b, c) = values.trim().split(Regex("[\\s,/]+")).map { it.removeSuffix("%").toDoubleOrNull() ?: return null }
            .takeIf { it.size in 3..4 } ?: return null
        if (kind == "rgb") return listOf(a, b, c)
        val saturation = b / 100
        val lightness = c / 100
        return listOf(0.0, 8.0, 4.0).map { n ->
            val k = (n + a / 30).mod(12.0)
            255 * (lightness - saturation * minOf(lightness, 1 - lightness) * minOf(k - 3, 9 - k, 1.0).coerceAtLeast(-1.0))
        }
    }

    internal fun tiles(template: String, layer: String?, archive: Boolean): JSONObject {
        val type = if (layer == null) "raster" else "vector"
        val source = JSONObject().put("type", type)
        if (archive) source.put("url", "pmtiles://$template")
        else {
            require(listOf("{z}", "{x}", "{y}").all { it in template })
            https(template)
            source.put("tiles", JSONArray().put(template))
        }
        val layers = JSONArray()
        if (layer == null) {
            source.put("tileSize", 256)
            layers.put(JSONObject().put("id", "base-raster").put("type", "raster").put("source", "base"))
        } else {
            require(layer.isNotBlank())
            for ((geometry, kind) in listOf("Polygon" to "fill", "LineString" to "line", "Point" to "circle")) {
                layers.put(JSONObject().put("id", "base-$kind").put("type", kind)
                    .put("source", "base").put("source-layer", layer)
                    .put("filter", JSONArray().put("==").put("\$type").put(geometry))
                    .put("paint", JSONObject().put("$kind-color", if (kind == "fill") "#b4d6d3" else "#45778d")))
            }
        }
        return JSONObject().put("version", 8).put("sources", JSONObject().put("base", source)).put("layers", layers)
    }

    suspend fun prepare(context: Context, input: MapInput, name: String, credit: String, allowMovie: Boolean,
                        value: String, layer: String, document: Uri?): CustomMap {
        require(name.isNotBlank() && name.length <= 48 && credit.isNotBlank() && credit.length <= 80)
        val map = CustomMap(UUID.randomUUID().toString(), name.trim(), credit.trim(), emptyList(), allowMovie)
        try {
            return withContext(Dispatchers.IO) {
                val data = value.trim()
                val style = when (input) {
                    MapInput.STUDIO -> error("Use MapboxStudio.prepare")
                    MapInput.STYLE -> {
                        require(data.length <= LIMIT)
                        JSONObject(if (data.startsWith("{")) data else download(data))
                    }
                    MapInput.XYZ -> tiles(data, null, false)
                    MapInput.VECTOR -> tiles(data, layer.trim(), false)
                    MapInput.PMTILES -> {
                        val file = map.file(context, "pmtiles")
                        require(document?.scheme == "content")
                        val header = ByteArray(127)
                        context.contentResolver.openInputStream(checkNotNull(document))!!.buffered().use { stream ->
                            java.io.DataInputStream(stream).readFully(header)
                            require(String(header, 0, 7, Charsets.US_ASCII) == "PMTiles" && header[7].toInt() == 3)
                            require(header[99].toInt() in 1..4)
                            if (header[99].toInt() == 1) require(layer.isNotBlank())
                            file.outputStream().use { output ->
                                output.write(header)
                                val buffer = ByteArray(65536)
                                while (true) {
                                    ensureActive()
                                    val n = stream.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                }
                            }
                        }
                        tiles(Uri.fromFile(file).toString(), layer.trim().takeIf { header[99].toInt() == 1 }, true)
                    }
                }
                val domains = if (input == MapInput.PMTILES) emptyList() else hosts(style)
                map.file(context, "json").writeText(style.toString())
                map.copy(hosts = domains, dark = isDark(style), labelFonts = labelFonts(style))
            }
        } catch (e: Exception) {
            map.discard(context)
            throw e
        }
    }
}
