package com.harugon.trode.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.view.Gravity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Map
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maplibre.android.MapLibre
import org.maplibre.android.WellKnownTileServer
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 地図の見た目の設定（MainActivity が設定から配り、メインの地図・移動のカードの地図が同じものを使う）
 *
 * 値が変わると、地図を表示している画面の LaunchedEffect が走り直してスタイルを適用し直す。
 */
val LocalMapSettings = compositionLocalOf { MapSettings() }

/** Mapbox のロゴの大きさと、地図の端からの余白（i ボタンをロゴの右に並べるのに使う） */
private const val MAPBOX_LOGO_HEIGHT_DP = 20f
private const val MAPBOX_LOGO_ASPECT = 88f / 23f
private const val MAPBOX_LOGO_MARGIN_DP = 8f

/** MapLibre のロゴの幅（i ボタンをロゴの右に並べるのに使う。MapLibre の既定の並べ方と同じ幅） */
private const val MAPLIBRE_LOGO_WIDTH_DP = 88f

/**
 * ロゴと出典（i ボタン）の出し方と位置を決める（スタイルは読み直さない）
 *
 * 地図の下端の隠れる高さが変わるたびに呼ぶ（リプレイの操作カードを測り直したときなど）。
 * スタイルを読み直すとタイルとレイヤーを作り直すので、余白だけを変えるときは [applyMapSettings] を呼ばない。
 *
 * @param brandingBottomPx 地図の下端から空ける高さ（px）
 */
fun MapLibreMap.applyMapBrandingInsets(
    context: Context,
    settings: MapSettings,
    showMapLibreLogo: Boolean,
    brandingBottomPx: Int?
) {
    val style = settings.effective
    uiSettings.isLogoEnabled = showMapLibreLogo && !style.requiresMapboxLogo
    uiSettings.isAttributionEnabled = style.requiresAttribution
    val density = context.resources.displayMetrics.density
    val margin = (MAPBOX_LOGO_MARGIN_DP * density).toInt()
    val bottom = (brandingBottomPx ?: 0) + margin
    uiSettings.logoGravity = Gravity.BOTTOM or Gravity.START
    uiSettings.attributionGravity = Gravity.BOTTOM or Gravity.START
    uiSettings.setLogoMargins(margin, 0, 0, bottom)
    // i ボタンはロゴの右に並べる（Mapbox のロゴは MapboxLogo が地図の上に重ねて描く）
    val logoWidthDp = if (style.requiresMapboxLogo) MAPBOX_LOGO_HEIGHT_DP * MAPBOX_LOGO_ASPECT else MAPLIBRE_LOGO_WIDTH_DP
    val left = margin + (logoWidthDp * density).toInt() + margin / 2
    uiSettings.setAttributionMargins(left, 0, 0, bottom)
}

/**
 * 設定のスタイルを地図に適用し、読み込めたら [onStyleLoaded] で経路やマーカーを描く
 *
 * - Mapbox のスタイルでは、スタイルの中の mapbox://（タイル・スプライト・フォント）を MapLibre の
 *   Mapbox 用タイルサーバー設定とトークンで解決する。国土地理院のスタイルは https だけなので影響しない
 * - スタイルごとの拡大の上限を設定し、出典が必要なスタイルでは i ボタン（出典の一覧）を出す
 * - Mapbox のロゴ（MapboxLogo）を出すスタイルでは MapLibre のロゴを隠し、i ボタンをロゴの右に並べる
 *
 * @param showMapLibreLogo 国土地理院などで MapLibre のロゴを出すか
 * @param brandingBottomPx ロゴと出典を左下に置くときに、地図の下端から空ける高さ（px。下端がタイムラインや
 *   グラデーションに隠れる画面用）。null なら地図の下端のすぐ上に置く
 */
fun MapLibreMap.applyMapSettings(
    context: Context,
    settings: MapSettings,
    showMapLibreLogo: Boolean,
    brandingBottomPx: Int? = null,
    onStyleLoaded: (Style) -> Unit
) {
    val style = settings.effective
    val uri = settings.custom?.styleUri(context, settings.mapboxToken) ?: style.styleUri(settings.mapboxToken) ?: settings.default.styleUriBase
    if (style.requiresToken) {
        MapLibre.getInstance(context, settings.mapboxToken, WellKnownTileServer.Mapbox)
    }
    setMaxZoomPreference(style.maxZoom)
    applyMapBrandingInsets(context, settings, showMapLibreLogo, brandingBottomPx)
    val configuration = context.resources.configuration
    val fields = settings.language.nameFields(style, configuration.locales[0])
    setStyle(Style.Builder().fromUri(uri)) { loaded ->
        if (style == MapStyle.GSI_PHOTO) loaded.useGsiPhoto()
        if (style.hidesMapSymbols) loaded.hideMapSymbols()
        if (style.hasHillshade) loaded.addGsiHillshade()
        // カスタム地図の地名は元のまま（地名のデータの形が分かる Mapbox Studio の地図だけは、表示言語に合わせる）
        if (settings.custom == null || settings.custom.studio != null) loaded.applyLabelLanguage(fields)
        // 端末で文字を大きくしているときは、地図の地名も大きくする（設定の選択肢は増やさない）
        loaded.scaleLabels(configuration.fontScale)
        onStyleLoaded(loaded)
    }
}

/**
 * Mapbox のロゴ（Mapbox のスタイルを表示しているときだけ、地図の左下に出す）
 *
 * Mapbox の帰属表示のルールで、Mapbox の地図にはロゴを出す必要がある（色や形は変えない）。
 * 地図が見えている間は隠さない。
 * 画像は Mapbox GL JS v1.13.3（BSD-3-Clause）の mapboxgl-ctrl-logo.svg をそのまま書き出したもの。
 * 地図の上に重ねるよう、地図と同じ Box の中で呼ぶ。
 *
 * @param bottomInset 地図の下端から空ける高さ（下端がタイムラインやグラデーションに隠れる画面用）
 */
@Composable
fun BoxScope.MapboxLogo(style: MapStyle, bottomInset: Dp = 0.dp) {
    if (!style.requiresMapboxLogo) return
    Image(
        painter = painterResource(R.drawable.mapbox_logo),
        contentDescription = "Mapbox",
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(bottom = bottomInset)
            .padding(MAPBOX_LOGO_MARGIN_DP.dp)
            .height(MAPBOX_LOGO_HEIGHT_DP.dp)
            .aspectRatio(MAPBOX_LOGO_ASPECT)
    )
}

/**
 * 地図の出典の文字（[MapStyle.sourceCredit] があるスタイルとカスタム地図だけ、地図の左下・ロゴの右に出す）
 *
 * 国土地理院のタイルは出典の明示が利用の条件なので、タップしなくても読めるよう文字で常に出す。
 * タップすると出典の説明のページ（[MapStyle.sourceCreditUrl]）を開く。
 * 日本の外が含まれるので世界の地図に替えたときは、同じ所にその理由を出す（出典は i ボタンで見られる）。
 * 地図の上に重ねるよう、地図と同じ Box の中で呼ぶ。
 *
 * @param bottomInset 地図の下端から空ける高さ（下端がタイムラインやグラデーションに隠れる画面用）
 */
@Composable
fun BoxScope.MapSourceCredit(
    settings: MapSettings,
    bottomInset: Dp = 0.dp,
    onHeightChanged: (Int) -> Unit = {}
) {
    val style = settings.effective
    val credit = settings.custom?.credit
        ?: if (settings.worldInstead) txt(R.string.world_map_because_outside_japan) else style.sourceCredit ?: return
    val url = style.sourceCreditUrl
    val uriHandler = LocalUriHandler.current
    // ロゴ（左下）の右に並べる。i ボタンが出ている地図では、その右に置く
    val start = (if (style.requiresAttribution) 148f else MAPBOX_LOGO_MARGIN_DP + MAPLIBRE_LOGO_WIDTH_DP + MAPBOX_LOGO_MARGIN_DP / 2).dp
    Text(
        text = credit,
        style = MaterialTheme.typography.labelSmall,
        color = Color(0xFF333333),
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(bottom = bottomInset)
            .onSizeChanged { onHeightChanged(it.height) }
            .padding(start = start, bottom = MAPBOX_LOGO_MARGIN_DP.dp)
            .background(Color.White.copy(alpha = 0.75f), RoundedCornerShape(4.dp))
            .then(if (url != null) Modifier.clickable { uriHandler.openUri(url) } else Modifier)
            .padding(horizontal = 4.dp, vertical = 1.dp)
            .semantics { contentDescription = credit }
    )
}

/** 見本のタイル（同じ URL を何度も取りに行かない。選択画面では見本のある7つのスタイルを2枚ずつ出す） */
private val previewTileCache = LruCache<String, Bitmap>(20)

/**
 * スタイルの見本（東京駅のあたりの1枚のタイル）
 *
 * 読み込めないときは、理由が分かるアイコンを出す（トークンが未設定なら鍵、見本がないスタイル・
 * 読み込めなかったときは地図）。
 *
 * @param offsetX 東へ何枚ずらすか（横に並べて横長の見本にする）
 */
@Composable
fun MapStylePreview(style: MapStyle, mapboxToken: String?, modifier: Modifier = Modifier, offsetX: Int = 0) {
    val url = style.previewTileUrl(mapboxToken, offsetX)
    var bitmap by remember(url) { mutableStateOf(url?.let { previewTileCache.get(it) }) }

    LaunchedEffect(url) {
        if (url == null || bitmap != null) return@LaunchedEffect
        bitmap = loadTile(url)?.also { previewTileCache.put(url, it) }
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        } else {
            val lockedByToken = style.hasPreview && url == null
            Icon(
                imageVector = if (lockedByToken) Icons.Default.Lock else Icons.Default.Map,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            )
        }
    }
}

private suspend fun loadTile(url: String): Bitmap? = withContext(Dispatchers.IO) {
    var connection: HttpURLConnection? = null
    try {
        connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "Trode/1.0 (Android; +https://github.com/harugon/android-trode)")
        }
        if (connection.responseCode != HttpURLConnection.HTTP_OK) return@withContext null
        connection.inputStream.use { BitmapFactory.decodeStream(it) }
    } catch (e: IOException) {
        null
    } finally {
        connection?.disconnect()
    }
}
