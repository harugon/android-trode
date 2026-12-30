package com.harugon.trode.map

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
    val label: String,
    val description: String,
    val styleUriBase: String,
    val maxZoom: Double,
    val requiresAttribution: Boolean,
    val requiresMapboxLogo: Boolean,
    val requiresToken: Boolean,
    private val previewTileTemplate: String?
) {
    GSI(
        key = "gsi",
        label = "国土地理院",
        description = "キー不要。日本の地名・建物に強い",
        styleUriBase = "$GSI_STYLES/std.json",
        maxZoom = 17.0,
        requiresAttribution = false,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = "https://cyberjapandata.gsi.go.jp/xyz/std/{z}/{x}/{y}.png"
    ),
    GSI_PALE(
        key = "gsi_pale",
        label = "国土地理院 淡色",
        description = "キー不要。色を抑えた地図で、経路や移動の線が目立つ",
        styleUriBase = "$GSI_STYLES/pale.json",
        maxZoom = 17.0,
        requiresAttribution = false,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = "https://cyberjapandata.gsi.go.jp/xyz/pale/{z}/{x}/{y}.png"
    ),
    GSI_PHOTO(
        key = "gsi_photo",
        label = "国土地理院 写真",
        description = "キー不要。航空写真に地名を重ねる。建物や公園のどこにいたかを見返せる",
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
        label = "OpenFreeMap Liberty",
        description = "キー不要。GPS Debugger と同じ地図",
        styleUriBase = "https://tiles.openfreemap.org/styles/liberty",
        maxZoom = 20.0,
        requiresAttribution = true,
        requiresMapboxLogo = false,
        requiresToken = false,
        previewTileTemplate = null
    ),
    MAPBOX_LIGHT(
        key = "mapbox_light",
        label = "Mapbox Light",
        description = "白を基調にした控えめな地図。経路が目立つ",
        styleUriBase = "$MAPBOX_STYLES/light-v11",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/light-v11/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_OUTDOORS(
        key = "mapbox_outdoors",
        label = "Mapbox Outdoors",
        description = "地形・等高線・登山道が入った地図",
        styleUriBase = "$MAPBOX_STYLES/outdoors-v12",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/outdoors-v12/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_DARK(
        key = "mapbox_dark",
        label = "Mapbox Dark",
        description = "暗い背景の地図。夜や暗いテーマ向け",
        styleUriBase = "$MAPBOX_STYLES/dark-v11",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/dark-v11/$MAPBOX_TILE_PATH"
    ),
    MAPBOX_STREETS(
        key = "mapbox_streets",
        label = "Mapbox Streets",
        description = "道路・店・駅を細かく描いた標準的な地図",
        styleUriBase = "$MAPBOX_STYLES/streets-v12",
        maxZoom = MAPBOX_MAX_ZOOM,
        requiresAttribution = true,
        requiresMapboxLogo = true,
        requiresToken = true,
        previewTileTemplate = "$MAPBOX_STYLES/streets-v12/$MAPBOX_TILE_PATH"
    );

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
            else -> "国土地理院"
        }

    /** 使うための条件（キーの要否と料金） */
    val usageNote: String
        get() = if (requiresToken) "Mapbox のアクセストークンが必要。無料枠を超えると、トークンの持ち主のアカウントに課金されます"
        else "キー不要・無料"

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

private const val GSI_STYLES = "https://gsi-cyberjapan.github.io/gsivectortile-mapbox-gl-js"

/** 国土地理院のタイルの出典（国土地理院が示す表示の例に合わせる） */
internal const val GSI_CREDIT = "出典: 地理院タイル"

/** 地理院タイルの一覧（出典の説明と利用の条件） */
internal const val GSI_CREDIT_URL = "https://maps.gsi.go.jp/development/ichiran.html"

/** 国土地理院の陰影起伏図（z2〜16。地図の一番下に半透明で敷く） */
internal const val GSI_HILLSHADE_TILES = "https://cyberjapandata.gsi.go.jp/xyz/hillshademap/{z}/{x}/{y}.png"

/** 国土地理院の全国最新写真（シームレス）。地図の写真と見本の両方に使う */
internal const val GSI_PHOTO_TILES = "https://cyberjapandata.gsi.go.jp/xyz/seamlessphoto/{z}/{x}/{y}.jpg"

private const val MAPBOX_STYLES = "https://api.mapbox.com/styles/v1/mapbox"

/** Static Tiles API（512px の @2x で見本を取る） */
private const val MAPBOX_TILE_PATH = "tiles/256/{z}/{x}/{y}@2x"

/**
 * Mapbox のスタイルで拡大できる上限
 *
 * ベクタータイルは z16 までで、それより先は拡大して描く。建物の形が分かる 20 で十分なのでそこで止める。
 */
private const val MAPBOX_MAX_ZOOM = 20.0
