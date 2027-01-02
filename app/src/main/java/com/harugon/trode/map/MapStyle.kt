package com.harugon.trode.map

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import java.net.URLEncoder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * 地図の背景スタイル（設定で選べる選択肢。URI の自由入力はしない）
 *
 * android.* に依存しないため、URI の組み立てとフォールバックを JVM ユニットテストで検証できる。
 * 地図への適用は ui/components/MapAppearance.kt が担当する。
 *
 * Mapbox のスタイルは mapbox:// ではなく https://api.mapbox.com/styles/v1/... で読み、
 * ユーザーが設定したアクセストークンを付ける。スタイルの中の mapbox://（タイル・スプライト・フォント）は
 * MapLibre の Mapbox 用タイルサーバー設定で解決する。
 *
 * @property key 設定に保存する値
 * @property styleUriBase スタイルの URI（トークンを付ける前）
 * @property maxZoom 拡大できる上限（タイルの用意がある範囲）
 * @property requiresAttribution 地図の上に出典（i ボタン）を出す必要があるか
 * @property requiresMapboxLogo 地図の上に Mapbox のロゴを出す必要があるか（Mapbox の帰属表示のルール）
 * @property requiresToken Mapbox のアクセストークンが必要か
 * @property previewTileTemplate 見本のタイルの URL（{z}/{x}/{y} を置き換える。トークンは別に付ける）。
 *   静的な画像のタイルがない（ベクターだけの）スタイルは null にし、選択画面では見本の代わりに説明を出す
 */
enum class MapStyle(
    val key: String,
    @param:StringRes private val labelRes: Int,
    @param:StringRes private val descriptionRes: Int,
    val styleUriBase: String,
    val maxZoom: Double,
    val requiresAttribution: Boolean,
    val requiresMapboxLogo: Boolean,
    val requiresToken: Boolean,
    private val previewTileTemplate: String?
) {
    GSI(
        key = "gsi",
        labelRes = R.string.gsi_japan,
        descriptionRes = R.string.no_key_needed_strong_on_japanese_place,
        styleUriBase = "$GSI_STYLES/std.json",
        maxZoom = 17.0,
        requiresAttribution = false,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = "https://cyberjapandata.gsi.go.jp/xyz/std/{z}/{x}/{y}.png"
    ),
    GSI_PALE(
        key = "gsi_pale",
        labelRes = R.string.gsi_japan_pale,
        descriptionRes = R.string.no_key_needed_a_muted_map_that_makes,
        styleUriBase = "$GSI_STYLES/pale.json",
        maxZoom = 17.0,
        requiresAttribution = false,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = "https://cyberjapandata.gsi.go.jp/xyz/pale/{z}/{x}/{y}.png"
    ),
    GSI_PHOTO(
        key = "gsi_photo",
        labelRes = R.string.gsi_japan_photo,
        descriptionRes = R.string.no_key_needed_aerial_photos_with_place,
        // 写真は地図の読み込み後に一番下へ敷き、標準地図の文字だけを残す（MapAppearance の useGsiPhoto）
        styleUriBase = "$GSI_STYLES/std.json",
        maxZoom = 17.0,
        requiresAttribution = false,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = GSI_PHOTO_TILES
    ),
    OPENFREEMAP_LIBERTY(
        key = "openfreemap_liberty",
        labelRes = R.string.openfreemap_liberty,
        descriptionRes = R.string.no_key_needed_covers_the_whole_world,
        styleUriBase = "https://tiles.openfreemap.org/styles/liberty",
        maxZoom = 20.0,
        requiresAttribution = true,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = null
    ),
    MAPBOX_LIGHT(
        key = "mapbox_light",
        labelRes = R.string.mapbox_light,
        descriptionRes = R.string.a_quiet_mostly_white_map_routes_stand,
        styleUriBase = "$MAPBOX_STYLES/light-v11",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/light-v11/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_OUTDOORS(
        key = "mapbox_outdoors",
        labelRes = R.string.mapbox_outdoors,
        descriptionRes = R.string.a_map_with_terrain_contour_lines_and,
        styleUriBase = "$MAPBOX_STYLES/outdoors-v12",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/outdoors-v12/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_DARK(
        key = "mapbox_dark",
        labelRes = R.string.mapbox_dark,
        descriptionRes = R.string.a_map_with_a_dark_background_for_night,
        styleUriBase = "$MAPBOX_STYLES/dark-v11",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/dark-v11/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_STREETS(
        key = "mapbox_streets",
        labelRes = R.string.mapbox_streets,
        descriptionRes = R.string.a_standard_map_with_detailed_roads_shops,
        styleUriBase = "$MAPBOX_STYLES/streets-v12",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/streets-v12/$MAPBOX_TILE_PATH"
    );

    val label: String get() = txt(labelRes)
    val description: String get() = txt(descriptionRes)

    /**
     * 地図に重ねる場所のラベルのフォント（スタイルの文字の配信元にあるもの。ないフォントの文字は出ない）
     *
     * 国土地理院は Noto Sans CJK、OpenFreeMap は Noto Sans、Mapbox は自社のフォントを配信する。
     */
    val labelFonts: List<String>
        get() = when {
            requiresToken -> listOf("DIN Pro Medium", "Arial Unicode MS Regular")
            this == OPENFREEMAP_LIBERTY -> listOf("Noto Sans Regular")
            else -> listOf("NotoSansCJKjp-Regular")
        }

    /** 国土地理院の地図か（ラベルの言語は切り替えない。出典は国土地理院） */
    val isGsi: Boolean get() = this == GSI || this == GSI_PALE || this == GSI_PHOTO

    /** 地図のある範囲（国土地理院は日本だけ） */
    val coverage: MapCoverage get() = if (isGsi) MapCoverage.JAPAN else MapCoverage.WORLD

    /**
     * 地図の上に文字で出す出典（null なら出さない）
     *
     * 国土地理院のタイル（ベクトルの地図・写真・陰影起伏図）は、利用の条件として出典の明示が要る。
     * MapLibre の i ボタン（[requiresAttribution]）はタップしないと出典が見えないので、国土地理院の地図では
     * i ボタンの代わりに、ロゴの右に出典の文字を常に出す（MapAppearance の MapSourceCredit）。
     */
    val sourceCredit: String? get() = if (isGsi) GSI_CREDIT else null

    /** [sourceCredit] をタップしたときに開くページ（出典の説明） */
    val sourceCreditUrl: String? get() = if (isGsi) GSI_CREDIT_URL else null

    /**
     * 地図記号（学校・神社などのアイコン）を隠すか（淡色と写真。地名の文字は残す）
     *
     * 経路や移動の線を見る地図なので、記号は線と重なって邪魔になる。標準の地図は元のまま。
     */
    val hidesMapSymbols: Boolean get() = this == GSI_PALE || this == GSI_PHOTO

    /**
     * 山や谷の起伏を濃淡で見せる陰影（地理院の陰影起伏図）を下に敷くか（標準と淡色）
     *
     * 写真は写真そのものに起伏が写っているので重ねない。
     */
    val hasHillshade: Boolean get() = this == GSI || this == GSI_PALE

    /** 背景が暗い地図か（ラベルを明るい文字にする） */
    val isDark: Boolean get() = this == MAPBOX_DARK

    /**
     * 地図に読み込む URI（トークンが必要なのに未設定なら null）
     */
    fun styleUri(token: String?): String? {
        if (!requiresToken) return styleUriBase
        val usable = token?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "$styleUriBase?access_token=${URLEncoder.encode(usable, Charsets.UTF_8.name())}"
    }

    /** 見本の画像があるか（ベクターだけのスタイルにはない） */
    val hasPreview: Boolean get() = previewTileTemplate != null

    /** 地図の出典（設定の「アプリについて」と選択画面に出す。地図の上の i ボタンとは別） */
    val credit: String
        get() = when {
            requiresToken -> "© Mapbox © OpenStreetMap"
            this == OPENFREEMAP_LIBERTY -> "© OpenFreeMap © OpenMapTiles © OpenStreetMap"
            else -> txt(R.string.gsi_japan)
        }

    /** 使うための条件（キーの要否と料金） */
    val usageNote: String
        get() = if (requiresToken) txt(R.string.needs_a_mapbox_access_token_use_beyond)
        else txt(R.string.no_key_needed_free)

    /**
     * 選択肢に添える見本のタイル（東京駅のあたり。トークンが必要なのに未設定・見本がないスタイルなら null）
     *
     * 見本にはユーザーの位置を使わない（自宅などの座標を送らないため）。
     *
     * @param offsetX 東へ何枚ずらすか（選択画面では横に2枚並べて、横長の見本にする）
     */
    fun previewTileUrl(token: String?, offsetX: Int = 0): String? {
        val template = previewTileTemplate ?: return null
        val url = template
            .replace("{z}", PREVIEW_ZOOM.toString())
            .replace("{x}", (tileX(PREVIEW_LONGITUDE, PREVIEW_ZOOM) + offsetX).toString())
            .replace("{y}", tileY(PREVIEW_LATITUDE, PREVIEW_ZOOM).toString())
        if (!requiresToken) return url
        val usable = token?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return "$url?access_token=${URLEncoder.encode(usable, Charsets.UTF_8.name())}"
    }

    companion object {
        /** 日本で使う人の初期値 */
        val DEFAULT = GSI

        /** 日本の外で使い始めた人の初期値（国土地理院の地図は日本だけなので） */
        val DEFAULT_WORLD = OPENFREEMAP_LIBERTY

        /** 見本のタイルの位置（東京駅）とズーム */
        const val PREVIEW_LATITUDE = 35.6812
        const val PREVIEW_LONGITUDE = 139.7671
        const val PREVIEW_ZOOM = 15

        fun fromKey(key: String?, default: MapStyle = DEFAULT): MapStyle = entries.firstOrNull { it.key == key } ?: default

        /**
         * 実際に表示するスタイル（トークンが必要なのに未設定なら、初期値の地図に戻す）
         */
        fun effective(selected: MapStyle, token: String?, default: MapStyle = DEFAULT): MapStyle =
            if (selected.styleUri(token) == null) default else selected

        /** 経度からタイルの x（Web メルカトル） */
        fun tileX(longitude: Double, zoom: Int): Int =
            floor((longitude + 180.0) / 360.0 * (1 shl zoom)).toInt()

        /** 緯度からタイルの y（Web メルカトル） */
        fun tileY(latitude: Double, zoom: Int): Int {
            val rad = latitude * PI / 180.0
            return floor((1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * (1 shl zoom)).toInt()
        }
    }
}

/**
 * 地図のある範囲（選択画面の見出し）
 */
enum class MapCoverage(@param:StringRes private val labelRes: Int) {
    WORLD(R.string.maps_for_the_whole_world),
    JAPAN(R.string.maps_for_japan_only);

    val label: String get() = txt(labelRes)

    val styles: List<MapStyle> get() = MapStyle.entries.filter { it.coverage == this }

    companion object {
        /** 選択画面に並べる順（使い始めた国で決まる初期値の地図と、同じ範囲のものを先に出す） */
        fun ordered(default: MapStyle): List<MapCoverage> = entries.sortedByDescending { it == default.coverage }
    }
}

private const val GSI_STYLES = "https://gsi-cyberjapan.github.io/gsivectortile-mapbox-gl-js"

/** 国土地理院のタイルの出典（国土地理院が示す表示の例に合わせる） */
internal val GSI_CREDIT: String get() = txt(R.string.source_gsi_tiles)

/** 地理院タイルの一覧（出典の説明と利用の条件） */
internal const val GSI_CREDIT_URL = "https://maps.gsi.go.jp/development/ichiran.html"

/** 国土地理院の陰影起伏図（z2〜16。地図の一番下に半透明で敷く） */
internal const val GSI_HILLSHADE_TILES = "https://cyberjapandata.gsi.go.jp/xyz/hillshademap/{z}/{x}/{y}.png"

/** 国土地理院の全国最新写真（シームレス）。地図の写真と見本の両方に使う */
internal const val GSI_PHOTO_TILES = "https://cyberjapandata.gsi.go.jp/xyz/seamlessphoto/{z}/{x}/{y}.jpg"

private const val MAPBOX_STYLES = "$MAPBOX_STYLES_API/mapbox"

/** Static Tiles API（512px の @2x で見本を取る） */
private const val MAPBOX_TILE_PATH = "tiles/256/{z}/{x}/{y}@2x"

/**
 * Mapbox のスタイルで拡大できる上限
 *
 * ベクタータイルは z16 までで、それより先は拡大して描く。建物の形が分かる 20 で十分なのでそこで止める。
 */
private const val MAPBOX_MAX_ZOOM = 20.0
