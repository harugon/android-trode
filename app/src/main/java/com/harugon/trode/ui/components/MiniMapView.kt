package com.harugon.trode.ui.components

import com.harugon.trode.timeline.GeoMath
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.harugon.trode.R
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.i18n.txt
import com.harugon.trode.map.MapSettings
import com.harugon.trode.map.MapStyle
import com.harugon.trode.map.OutsideJapan
import androidx.core.view.doOnLayout
import com.harugon.trode.ui.replay.ReplayBounds
import com.harugon.trode.ui.replay.ReplayCameraPolicy
import com.harugon.trode.ui.replay.ReplayViewport
import com.harugon.trode.ui.replay.ReplayInsets
import com.harugon.trode.ui.replay.ReplayCinemaPlacesFrame
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
import com.harugon.trode.ui.track.TrackShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.PropertyValue
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

/**
 * 色付きの経路（移動手段ごとに、色と跡の形を変える用途）
 *
 * @property isInferred 位置が取れず前後を直線で結んだ推定の区間（点の並びで描き、実際に測った経路と区別する）
 * @property track 寄った地図で描く跡の形
 */
data class MapRoute(
    val points: List<LatLng>,
    val colorHex: String,
    val isInferred: Boolean = false,
    val track: TrackShape = TrackShape.VEHICLE
)

/**
 * 地点マーカー（滞在地点など）
 *
 * @property id タップしたときに知らせる識別子（null ならタップに反応しない）
 * @property label 地図が広いときに添える名前（例: 場所の表示名）
 * @property kind 形とアイコンの種類（自宅・職場・そのほか）
 * @property order その日に訪れた順番（1から。地図が広いときに番号の印を添える。なければ出さない）
 */
data class MapMarker(
    val position: LatLng,
    val colorHex: String,
    val id: String? = null,
    val label: String? = null,
    val kind: MapMarkerKind = MapMarkerKind.PLACE,
    val order: Int? = null
)

/**
 * 地図に重ねる円（「ここにいつ来た」で調べる範囲・直している滞在の位置）。中心に丸い印を付け、地図は経路ではなくこの円（とマーカー）に寄せる
 */
data class MapArea(val center: LatLng, val radiusMeters: Double, val colorHex: String)

/**
 * 地図をこの範囲に寄せる指示（同じ範囲でも、新しく作れば寄せ直す）
 */
class MapFocus(val points: List<LatLng>)

/**
 * 地図に重ねる今の地点の印（移動のグラフで選んだ時刻にいた地点など）
 *
 * @property colorHex 印の色（経路と同じ色にする）
 * @property icon 移動手段のアイコン（移動中だけ。null なら丸い点）
 * @property bearing アイコンを回して向ける方角（度。北が 0 で時計回り。飛行機だけ。null なら回さない）
 * @property heading 進んでいる方角（度。アイコンのある印とリプレイの印だけ。横向きの絵は、画面の左へ進むとき左右を反転する。
 *   ナビの矢印はこの向きに回す）
 */
data class MapCursor(
    val position: LatLng,
    val colorHex: String,
    val icon: MapCursorIcon? = null,
    val bearing: Double? = null,
    val heading: Double? = null
)

/**
 * MapLibreを使用したミニマップ（遅延読み込み対応）
 * タップすると地図を読み込み、移動ルートを表示
 * ズーム・パン操作対応
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun MiniMapView(
    locations: List<LocationEntity>,
    modifier: Modifier = Modifier,
    showByDefault: Boolean = false, // デフォルトでは非表示
    showLoadButton: Boolean = true, // ロードボタンを表示するか
    enableInteraction: Boolean = true, // タッチ操作を有効にするか
    defaultLatitude: Double? = null, // デフォルトの緯度（locationsが空の場合に使用）
    defaultLongitude: Double? = null, // デフォルトの経度（locationsが空の場合に使用）
    routes: List<MapRoute> = emptyList(), // 指定時は locations の代わりに色分け経路を描画
    markers: List<MapMarker> = emptyList(), // 滞在地点などのマーカー
    onFullscreenClick: (() -> Unit)? = null, // 全画面ボタンのクリックコールバック
    isFullscreen: Boolean = false, // 全画面表示中か（ボタンを「全画面を閉じる」にする）
    // 地図の上端にかぶるもの（ステータスバー）の高さ。経路をこの下に収める
    topInset: Dp = 0.dp,
    // 地図の下端が隠れる高さ（タイムラインとグラデーション）。ロゴ・出典・全画面ボタンをこの上に置き、経路も収める
    bottomInset: Dp = 0.dp,
    showLabels: Boolean = false, // マーカーに名前を添えるか
    markersInDetail: Boolean = false, // 引いた地図でも、マーカーを点にせず種類のアイコン・名前・番号を出すか（数が少ないとき。途中では変えない）
    onMarkerClick: ((id: String) -> Unit)? = null, // マーカーをタップしたとき（MapMarker.id を渡す）
    onLongPress: ((LatLng) -> Unit)? = null, // 地図を長押ししたとき（押した地点を渡す）
    area: MapArea? = null, // 経路の下に重ねる円（変わったら、円が収まるように寄せ直す）
    focus: MapFocus? = null, // 変わったら、その範囲に地図を寄せる
    visible: Boolean = true, // false なら描画を止める（地図を作り直さずに隠すとき）
    // 変わったら（表示する日を変えたときなど）、全体が収まるように寄せ直し、ふたたび全体に追従する
    fitKey: Any? = null,
    // ほかの座標の代わりに描く、線のまとまり（移動の線・乗った鉄道）
    overlay: LineOverlay? = null,
    // 色分け経路に重ねる印（なければ null）。なぞるたびに変わるので、地図の中だけで読む（呼び出し元を組み立て直さない）
    cursor: () -> MapCursor? = { null },
    // 1日のリプレイの再生専用画面（再生している間はカメラをリプレイに任せ、ふだんの寄せ方と「全体」を止める）
    replay: ReplayMapSource? = null,
    // タイムラインでは、地図の広さを境界のつまみで変える。地図には経路の全体表示だけを右下に置く
    timelineActions: Boolean = false
) {
    // locationsが空でもデフォルト位置があれば表示
    val hasDefaultLocation = defaultLatitude != null && defaultLongitude != null
    val hasSegments = routes.isNotEmpty() || markers.isNotEmpty() || area != null
    if (locations.isEmpty() && !hasDefaultLocation && !hasSegments && overlay == null) return

    var isMapLoaded by remember { mutableStateOf(showByDefault || !showLoadButton) }

    // 全体に追従するか（経路が増えたら全体が収まるよう寄せ直す）。ユーザーが地図を動かしたら追従をやめ、
    // 記録が増えても見ている範囲を保つ。「全体表示」で追従に戻す
    var followAll by remember(fitKey) { mutableStateOf(true) }
    var fitRequest by remember { mutableIntStateOf(0) }

    if (!isMapLoaded && locations.isNotEmpty()) {
        // プレースホルダー（タップで読み込み）
        MapPlaceholder(
            locationCount = locations.size,
            onClick = { isMapLoaded = true },
            modifier = modifier
        )
    } else {
        // 日本だけの地図を選んでいても、描くものに日本の外が含まれるときは、世界の地図にする
        val chosen = LocalMapSettings.current
        val outsideJapan = rememberOutsideJapan(chosen.japanOnly, locations, defaultLatitude, defaultLongitude, routes, markers, area, overlay)
        val mapSettings = chosen.copy(outsideJapan = outsideJapan == true)
        // 実際のマップ（全画面ボタン付き）
        Box(modifier = modifier) {
            ActualMapView(
                mapSettings = mapSettings,
                // 調べ終わるまで待ち、替えるときに2度読み込まない
                styleDecided = outsideJapan != null,
                locations = locations,
                modifier = Modifier.matchParentSize(),
                enableInteraction = enableInteraction,
                defaultLatitude = defaultLatitude,
                defaultLongitude = defaultLongitude,
                routes = routes,
                markers = markers,
                topInset = topInset,
                bottomInset = bottomInset,
                showLabels = showLabels,
                markersInDetail = markersInDetail,
                onMarkerClick = onMarkerClick,
                onLongPress = onLongPress,
                area = area,
                focus = focus,
                visible = visible,
                followAll = followAll,
                fitRequest = fitRequest,
                onCameraMovedByUser = { followAll = false },
                cursor = cursor,
                overlay = overlay,
                replay = replay
            )

            // Mapbox のスタイルではロゴを左下に出す（地図の下端が隠れる分は上げる）
            MapboxLogo(mapSettings.effective, bottomInset)
            // 国土地理院の出典は、文字が大きいときや狭い地図でも操作に隠れないようにする
            var creditHeightPx by remember(mapSettings) { mutableIntStateOf(0) }
            MapSourceCredit(mapSettings, bottomInset, onHeightChanged = { creditHeightPx = it })
            val creditHeight = with(LocalDensity.current) { creditHeightPx.toDp() }

            // 動かした地図を全体表示に戻す（地図の高さを変える操作とは別）
            val canFit = enableInteraction && !followAll && replay?.isActive() != true
            val fitAll: () -> Unit = {
                followAll = true
                fitRequest++
            }

            // タイムライン以外の地図では今まで通り右上に置く
            AnimatedVisibility(
                visible = !timelineActions && canFit,
                enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
                exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = topInset)
                    .padding(8.dp)
            ) {
                FilledTonalButton(
                    onClick = fitAll,
                    shapes = ButtonDefaults.shapes(),
                    colors = mapControlButtonColors(),
                    elevation = mapControlButtonElevation(),
                    contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight, hasStartIcon = true),
                    modifier = Modifier
                        .heightIn(min = MAP_CONTROL_HEIGHT)
                        .semantics { contentDescription = txt(R.string.show_all) }
                ) {
                    Icon(imageVector = Icons.Default.ZoomOutMap, contentDescription = null, modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize))
                    Spacer(modifier = Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
                    Text(text = txt(R.string.all_2), style = MaterialTheme.typography.labelLarge)
                }
            }

            if (timelineActions) {
                // 全体に収まっているときは出さない
                if (canFit) {
                    MapFitButton(
                        onClick = fitAll,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = bottomInset + creditHeight)
                            .padding(8.dp)
                    )
                }
            } else if (onFullscreenClick != null) {
                // 境界のつまみがないほかの地図には、従来の全画面ボタンを残す
                SmallFloatingActionButton(
                    onClick = onFullscreenClick,
                    shape = CircleShape,
                    containerColor = mapControlContainerColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    elevation = mapControlFabElevation(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = bottomInset)
                        .padding(8.dp)
                        .size(MAP_CONTROL_HEIGHT)
                ) {
                    Icon(
                        imageVector = if (isFullscreen) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull,
                        contentDescription = if (isFullscreen) txt(R.string.exit_full_screen) else txt(R.string.full_screen),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}

/**
 * 地図に描くものに、日本の外が含まれるか（[OutsideJapan]。調べ終わるまでは null）
 *
 * 描くものが変わったら調べ直し、その間は前の答えを使う（記録が増えるたびに地図が替わらないように）。
 *
 * @param japanOnly 日本だけの地図で表示するときだけ調べる
 */
@Composable
private fun rememberOutsideJapan(
    japanOnly: Boolean,
    locations: List<LocationEntity>,
    defaultLatitude: Double?,
    defaultLongitude: Double?,
    routes: List<MapRoute>,
    markers: List<MapMarker>,
    area: MapArea?,
    overlay: LineOverlay?
): Boolean? {
    var included by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(japanOnly, locations, defaultLatitude, defaultLongitude, routes, markers, area, overlay) {
        if (!japanOnly) return@LaunchedEffect
        included = withContext(Dispatchers.Default) {
            OutsideJapan.includedIn(drawnPoints(locations, defaultLatitude, defaultLongitude, routes, markers, area, overlay))
        }
    }
    return if (japanOnly) included else false
}

/** 地図に描く点（緯度と経度）。何を描くかの決まりは、地図を寄せる範囲（ActualMapView の latLngPoints）と同じ */
internal fun drawnPoints(
    locations: List<LocationEntity>,
    defaultLatitude: Double?,
    defaultLongitude: Double?,
    routes: List<MapRoute>,
    markers: List<MapMarker>,
    area: MapArea?,
    overlay: LineOverlay?
): Sequence<Pair<Double, Double>> = when {
    overlay != null -> overlay.features.features().orEmpty().asSequence()
        .flatMap { (it.geometry() as? LineString)?.coordinates().orEmpty() }.map { it.latitude() to it.longitude() }
    routes.isNotEmpty() || markers.isNotEmpty() || area != null ->
        (routes.asSequence().flatMap { it.points } + markers.asSequence().map { it.position } + listOfNotNull(area?.center))
            .map { it.latitude to it.longitude }
    locations.isNotEmpty() -> locations.asSequence().map { it.latitude to it.longitude }
    defaultLatitude != null && defaultLongitude != null -> sequenceOf(defaultLatitude to defaultLongitude)
    else -> emptySequence()
}

/** 地図の上に浮かぶボタンの面の高さ（タップ領域は別に確保する） */
internal val MAP_CONTROL_HEIGHT = 40.dp

/**
 * 地図の上に浮かぶボタンの面の色。
 * 透けると地図の線や文字が下に見えてにごるので、透かさない面に影をつけて浮かせる
 * （明るい画面では白、暗い画面では地図より一段明るい面）
 */
@Composable
internal fun mapControlContainerColor() = with(MaterialTheme.colorScheme) {
    if (background.luminance() < 0.5f) surfaceContainerHighest else surfaceContainerLowest
}

/** 地図の上に浮かぶ文字付きボタンの色 */
@Composable
internal fun mapControlButtonColors() = ButtonDefaults.filledTonalButtonColors(
    containerColor = mapControlContainerColor(),
    contentColor = MaterialTheme.colorScheme.onSurface
)

/** 地図の上に浮かぶ文字付きボタンの影（押すと少し沈む） */
@Composable
internal fun mapControlButtonElevation() = ButtonDefaults.filledTonalButtonElevation(
    defaultElevation = 3.dp,
    pressedElevation = 1.dp
)

/** 地図の上に浮かぶ丸いボタンの影（文字付きボタンとそろえる） */
@Composable
internal fun mapControlFabElevation() = FloatingActionButtonDefaults.elevation(
    defaultElevation = 3.dp,
    pressedElevation = 1.dp,
    focusedElevation = 3.dp,
    hoveredElevation = 4.dp
)

/**
 * マップのプレースホルダー
 */
@Composable
private fun MapPlaceholder(
    locationCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = txt(R.string.tap_to_show_the_map_points, locationCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 実際のマップ表示（MapLibre使用）
 */
@Composable
private fun ActualMapView(
    mapSettings: MapSettings,
    styleDecided: Boolean,
    locations: List<LocationEntity>,
    modifier: Modifier = Modifier,
    enableInteraction: Boolean = true,
    defaultLatitude: Double? = null,
    defaultLongitude: Double? = null,
    routes: List<MapRoute> = emptyList(),
    markers: List<MapMarker> = emptyList(),
    topInset: Dp = 0.dp,
    bottomInset: Dp = 0.dp,
    showLabels: Boolean = false,
    markersInDetail: Boolean = false,
    onMarkerClick: ((String) -> Unit)? = null,
    onLongPress: ((LatLng) -> Unit)? = null,
    area: MapArea? = null,
    focus: MapFocus? = null,
    visible: Boolean = true,
    followAll: Boolean = true,
    fitRequest: Int = 0,
    onCameraMovedByUser: () -> Unit = {},
    overlay: LineOverlay? = null,
    cursor: () -> MapCursor? = { null },
    replay: ReplayMapSource? = null
) {
    val segmentMode = routes.isNotEmpty() || markers.isNotEmpty() || area != null

    // LatLngリストを作成（locationsが空ならデフォルト位置を使用）
    val latLngPoints = remember(locations, defaultLatitude, defaultLongitude, routes, markers, overlay, area) {
        if (overlay != null) overlay.bounds else if (area != null) area.outline() + markers.map { it.position } else if (segmentMode) {
            routes.flatMap { it.points } + markers.map { it.position }
        } else if (locations.isNotEmpty()) {
            locations.map { LatLng(it.latitude, it.longitude) }
        } else if (defaultLatitude != null && defaultLongitude != null) {
            listOf(LatLng(defaultLatitude, defaultLongitude))
        } else {
            emptyList()
        }
    }

    // 現在地モード（locationsが空でデフォルト位置を使用）
    val isCurrentLocationMode = !segmentMode && locations.isEmpty() && defaultLatitude != null && defaultLongitude != null

    val mapHandle = rememberMapViewWithLifecycle()
    val mapView = mapHandle.view
    val context = LocalContext.current

    val density = LocalDensity.current
    val brandingBottomPx = with(density) { bottomInset.roundToPx() }
    // 経路やマーカーを、ステータスバーの裏と下端の隠れる部分を避けて収める余白
    val cameraPadding = with(density) {
        val edge = CAMERA_PADDING_DP.dp.roundToPx()
        intArrayOf(edge, edge + topInset.roundToPx(), edge, edge + bottomInset.roundToPx())
    }
    val currentShowLabels by rememberUpdatedState(showLabels)
    val currentOnMarkerClick by rememberUpdatedState(onMarkerClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    val currentArea by rememberUpdatedState(area)
    val currentOnCameraMovedByUser by rememberUpdatedState(onCameraMovedByUser)
    // スタイルを読み込んでいる間に経路やマーカーが変わっても、読み込めたときの最新のもので描く
    val currentRoutes by rememberUpdatedState(routes)
    val currentMarkers by rememberUpdatedState(markers)
    val currentPoints by rememberUpdatedState(latLngPoints)
    val currentFollowAll by rememberUpdatedState(followAll)
    val currentCameraPadding by rememberUpdatedState(cameraPadding)
    val currentCursor by rememberUpdatedState(cursor)
    val currentOverlay by rememberUpdatedState(overlay)
    val currentReplay by rememberUpdatedState(replay)
    val currentBrandingBottomPx by rememberUpdatedState(brandingBottomPx)
    val currentMapSettings by rememberUpdatedState(mapSettings)
    // リプレイで全体を収める範囲（経路とマーカーの全部）
    val replayBounds = remember(latLngPoints) {
        ReplayBounds.of(latLngPoints.map { it.latitude }, latLngPoints.map { it.longitude })
    }
    val currentReplayBounds by rememberUpdatedState(replayBounds)
    // リプレイ中に地図の上へ重ねる印（フレームごとに書き換える。描くときだけ読む）
    var replayCursor by remember { mutableStateOf<ReplayCursorFrame?>(null) }
    fun replaying(): Boolean = currentReplay?.isActive() == true
    // 指の操作（リプレイの追尾をやめる・自動の縮尺を止める。操作している間はカメラを書かない）
    val gestures = remember(mapView) { ReplayGestures { currentReplay } }
    val mode = when {
        overlay != null -> MapContentMode.OVERLAY
        segmentMode -> MapContentMode.SEGMENTS
        isCurrentLocationMode -> MapContentMode.CURRENT_LOCATION
        else -> MapContentMode.ROUTE
    }

    // 地図の取得が遅れても、破棄後や別のスタイルに切り替えた後には触れない。
    fun withCurrentMap(action: (MapLibreMap) -> Unit) {
        if (mapHandle.disposed) return
        val generation = mapHandle.generation
        mapView.getMapAsync { map ->
            if (!mapHandle.disposed && generation == mapHandle.generation) {
                try { action(map) } catch (e: RuntimeException) {
                    android.util.Log.w("MiniMapView", "地図を更新できませんでした", e)
                }
            }
        }
    }

    // スタイルは、設定で変えたとき・描くものの種類が変わったときだけ読み直す（座標が変わるたびには読み直さない。
    // 読み直すとタイルとレイヤーを作り直すうえ、見ている範囲を全体表示に戻してしまう）。
    // ロゴと出典の位置（下端の隠れる高さ）が変わっただけでは読み直さない（下の効果で位置だけ変える）
    LaunchedEffect(mapHandle, mode, enableInteraction, mapSettings, styleDecided) {
        if (mapHandle.disposed || !styleDecided) return@LaunchedEffect
        val generation = ++mapHandle.generation
        mapView.getMapAsync { mapLibreMap ->
            if (mapHandle.disposed || generation != mapHandle.generation) return@getMapAsync
            try {
                mapLibreMap.applyMapSettings(context, mapSettings, showMapLibreLogo = true, brandingBottomPx = currentBrandingBottomPx) { style ->
                    if (mapHandle.disposed || generation != mapHandle.generation) return@applyMapSettings
                    try {
                        addBackgroundLayer(style)
                        // ジェスチャー設定（ロゴと出典の表示はスタイルに合わせて applyMapSettings が設定する）
                        mapLibreMap.uiSettings.apply {
                            isZoomGesturesEnabled = enableInteraction
                            isScrollGesturesEnabled = enableInteraction
                            isRotateGesturesEnabled = enableInteraction
                            isTiltGesturesEnabled = false
                            isCompassEnabled = false
                        }

                        when (mode) {
                            MapContentMode.OVERLAY -> currentOverlay?.addTo(style, mapSettings.isDark)
                            // 色分け経路 + 滞在マーカー
                            MapContentMode.SEGMENTS -> {
                                MapMarkerImages.ensure(style, currentMarkers, context.resources.displayMetrics.density)
                                addAreaToMap(style, currentArea)
                                addColoredRoutesToMap(style, currentRoutes, mapSettings.isDark)
                                addAreaCenterToMap(style)
                                addPlaceMarkersToMap(style, currentMarkers, mapSettings, currentShowLabels, markersInDetail)
                                addCursorToMap(style, currentCursor(), context.resources.displayMetrics.density)
                            }
                            // 現在地モード：現在地の点を表示
                            MapContentMode.CURRENT_LOCATION -> addCurrentLocationMarker(style, currentPoints.firstOrNull())
                            // ルートとマーカーを追加
                            MapContentMode.ROUTE -> {
                                addRouteToMap(style, currentPoints)
                                addMarkersToMap(style, currentPoints)
                            }
                        }

                        // 初めて読み込んだとき・全体に追従しているときだけ寄せる（スタイルを変えても、見ている範囲は保つ）。
                        // リプレイ中はカメラをリプレイに任せる
                        if (currentFollowAll && !replaying()) setupCamera(mapLibreMap, currentPoints, mapSettings.effective.maxZoom, currentCameraPadding, mode == MapContentMode.OVERLAY, mapView.width, mapView.height, density.density)
                    } catch (e: RuntimeException) { android.util.Log.w("MiniMapView", "地図を描けませんでした", e) }
                }
            } catch (e: RuntimeException) { android.util.Log.w("MiniMapView", "地図を読み込めませんでした", e) }
        }
    }

    // ロゴと出典の位置だけを変える（リプレイの操作カードを測り直したときなど。スタイルは読み直さない）
    LaunchedEffect(mapHandle, mapSettings, brandingBottomPx) {
        withCurrentMap mapCallback@ { map ->
            if (mapHandle.disposed) return@mapCallback
            map.applyMapBrandingInsets(context, mapSettings, showMapLibreLogo = true, brandingBottomPx = brandingBottomPx)
        }
    }

    // 経路・マーカー・座標が変わったときは、スタイルはそのままで描くものだけを入れ替える。
    // 全体に追従している間は全体が収まるよう寄せ直し、ユーザーが動かしたあとは見ている範囲を保つ
    var lastFitRequest by remember { mutableIntStateOf(fitRequest) }
    LaunchedEffect(mapHandle, routes, markers, latLngPoints, followAll, fitRequest, overlay) {
        withCurrentMap mapCallback@ { map ->
            if (mapHandle.disposed) return@mapCallback
            val style = map.style?.takeIf { it.isFullyLoaded } ?: return@mapCallback
            when (mode) {
                MapContentMode.OVERLAY -> overlay?.update(style)
                MapContentMode.SEGMENTS -> {
                    style.getSourceAs<GeoJsonSource>(AREA_SOURCE)?.setGeoJson(areaFeatures(area))
                    style.getSourceAs<GeoJsonSource>(SEGMENT_ROUTES_SOURCE)?.setGeoJson(routeFeatures(routes))
                    // 新しい色や種類のマーカーが増えたら、その画像を先に登録する（ないとマーカーが描かれない）
                    MapMarkerImages.ensure(style, markers, context.resources.displayMetrics.density)
                    style.getSourceAs<GeoJsonSource>(PLACE_MARKERS_SOURCE)?.setGeoJson(markerFeatures(markers))
                }
                MapContentMode.CURRENT_LOCATION ->
                    style.getSourceAs<GeoJsonSource>(CURRENT_LOCATION_SOURCE)?.setGeoJson(currentLocationFeatures(latLngPoints.firstOrNull()))
                MapContentMode.ROUTE -> {
                    style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)?.setGeoJson(routeLineFeatures(latLngPoints))
                    style.getSourceAs<GeoJsonSource>(ROUTE_MARKERS_SOURCE)?.setGeoJson(routeEndFeatures(latLngPoints))
                }
            }
            // リプレイ中はカメラをリプレイに任せる（終えたら、リプレイの側で元に戻す）
            if (!followAll || replaying()) return@mapCallback
            if (fitRequest != lastFitRequest) {
                // 「全体表示」を押した: 動かして戻す
                lastFitRequest = fitRequest
                if (latLngPoints.isNotEmpty()) focusCamera(map, latLngPoints, mapSettings.effective.maxZoom, cameraPadding, mapView.width, mapView.height, density.density)
            } else {
                setupCamera(map, latLngPoints, mapSettings.effective.maxZoom, cameraPadding, mode == MapContentMode.OVERLAY, mapView.width, mapView.height, density.density)
            }
        }
    }

    // 印は、選んだ地点が変わるたびに描き直す（なぞっている間も、スタイルとほかの経路はそのまま）。
    // 見えている範囲（上下の隠れる部分を除く）の外に出たら、縮尺はそのままで印が見えるところまで地図を動かす。
    // 動かしたあとは、動かした範囲を保つ（「全体」で戻す。記録が増えても印から離れない）
    LaunchedEffect(mapView, mode, mapSettings) {
        if (mode != MapContentMode.SEGMENTS) return@LaunchedEffect
        // 印へ地図を動かしている間は動かし直さず、動かし終えたら最新の印が見えているかを確かめ直す（CursorFollow）
        val follow = CursorFollow<LatLng>()
        val generation = mapHandle.generation
        fun pan(map: MapLibreMap, target: LatLng?) {
            if (target == null) return
            val onScreen = { p: LatLng -> isOnScreen(map, mapView, p, currentCameraPadding) }
            currentOnCameraMovedByUser()
            try {
                map.animateCamera(CameraUpdateFactory.newLatLng(target), CURSOR_PAN_MS, object : MapLibreMap.CancelableCallback {
                    override fun onFinish() { if (!mapHandle.disposed && generation == mapHandle.generation) pan(map, follow.onPanEnded(onScreen)) }
                    // 取り消されたとき（ユーザーが地図を動かした・別の寄せ方をした）は、続けて動かさない
                    override fun onCancel() { follow.onPanEnded { true } }
                })
            } catch (e: Exception) {
                // 地図の大きさが決まる前などは動かさない
                follow.onPanEnded { true }
            }
        }
        // リプレイ中は、印もカメラもリプレイのフレームの処理で動かす（ここでは見ない。終えたら今の印を描き直す）
        snapshotFlow { replaying() }.collectLatest { replayingNow ->
            if (replayingNow) return@collectLatest
            snapshotFlow { currentCursor() }.collect { mapCursor ->
                withCurrentMap mapCallback@ { map ->
                    if (mapHandle.disposed) return@mapCallback
                    val style = map.style?.takeIf { it.isFullyLoaded } ?: return@mapCallback
                    drawCursor(style, mapCursor, context.resources.displayMetrics.density)
                    pan(map, follow.onCursor(mapCursor?.position) { p -> isOnScreen(map, mapView, p, currentCameraPadding) })
                }
            }
        }
    }

    // 1日のリプレイ: フレームごとに印を描き、カメラを当てる（印とカメラを同じフレームで動かし、ずれて揺れないようにする）。
    // 指で操作している間はカメラを書かない。やめたら、始める前のカメラに戻す（全体に追従していたら全体に寄せ直す）
    LaunchedEffect(mapHandle, mode, replay != null) {
        if (mode != MapContentMode.SEGMENTS || replay == null) return@LaunchedEffect
        snapshotFlow { replaying() }.collectLatest { replayingNow ->
            if (!replayingNow) return@collectLatest
            val map = awaitMap(mapHandle) ?: return@collectLatest
            val controller = ReplayCameraController()
            val facing = CursorFacing()
            var lastFrameMs: Long? = null
            var cursorClearedOn: Style? = null
            var routesDrawn: ReplayRouteProgress? = null
            var routesStyle: Style? = null
            var routesDrawnAs: ReplayRouteLook? = null
            var placesStyle: Style? = null
            var placesShown = false
            var placesDrawn: ReplayCinemaPlacesFrame? = null
            var buildingsStyle: Style? = null
            var buildingsAppearance: ReplayBuildings.Appearance? = null
            var buildingsSession: ReplayBuildings.Session? = null
            var navThemeStyle: Style? = null
            var navThemeActive = false
            var navThemeHandle: NavigationMapTheme.Handle? = null
            try {
                map.setMinZoomPreference(ReplayCameraPolicy.OVERVIEW_MIN_ZOOM)
                while (true) {
                    withFrameMillis { now ->
                        if (mapHandle.disposed) return@withFrameMillis
                        val style = map.style?.takeIf { it.isFullyLoaded } ?: return@withFrameMillis
                        try {
                            // 印は地図の上に重ねて描くので、地図のレイヤーの印は消しておく（スタイルを読み直したら、また消す）
                            if (style !== cursorClearedOn) {
                                drawCursor(style, null, context.resources.displayMetrics.density)
                                cursorClearedOn = style
                            }
                            // 経路を描き方に合わせて重ねる（スタイルを読み直した・描き方を変えたら、合わせ直して書き直す）。
                            // 時刻が同じなら同じ経路が返るので、一時停止中や終わった後は書き直さない
                            val cameraInput = currentReplay?.cameraInput()
                            val navActive = cameraInput != null && !cameraInput.ended && cameraInput.viewMode == ReplayViewMode.NAVIGATION
                            currentReplay?.let { source ->
                                val progress = source.routeProgress() ?: return@let
                                val look = ReplayRouteLook.of(source.routeStyle(), cinematic = source.cinemaPlaces() != null, navigation = navActive)
                                if (style !== routesStyle || look != routesDrawnAs) {
                                    applyReplayRouteStyle(style, currentMapSettings.isDark, look)
                                    routesStyle = style
                                    routesDrawnAs = look
                                    routesDrawn = null
                                }
                                if (progress !== routesDrawn) {
                                    drawReplayRoutes(style, progress, look, routesDrawn)
                                    routesDrawn = progress
                                }
                            }
                            // シネマでは、ふだんの滞在の印を隠し、訪れた場所の小さな点と今いる場所の名前だけを出す
                            val places = currentReplay?.cinemaPlaces()
                            val cinemaPlacesOn = places != null
                            if (style !== placesStyle || cinemaPlacesOn != placesShown) {
                                if (cinemaPlacesOn) {
                                    showCinemaPlaces(style, currentMapSettings)
                                } else {
                                    hideCinemaPlaces(style, currentShowLabels)
                                }
                                placesStyle = style
                                placesShown = cinemaPlacesOn
                                placesDrawn = null
                            }
                            if (places != null && places !== placesDrawn) {
                                style.getSourceAs<GeoJsonSource>(CINEMA_PLACES_SOURCE)?.setGeoJson(cinemaPlaceFeatures(places))
                                placesDrawn = places
                            }
                            // ナビ中だけカーナビ専用の地図配色を適用する（2D・全体・シネマ・航空写真では元の配色を保つ）
                            if (style !== navThemeStyle || navActive != navThemeActive) {
                                if (style === navThemeStyle) navThemeHandle?.restore(style)
                                navThemeHandle = if (navActive) {
                                    NavigationMapTheme.apply(
                                        style = style,
                                        isDarkMap = currentMapSettings.isDark,
                                        skipForPhoto = currentMapSettings.effective == MapStyle.GSI_PHOTO
                                    )
                                } else {
                                    null
                                }
                                navThemeStyle = style
                                navThemeActive = navActive
                            }
                            // ナビ・シネマで見ている間だけ建物を立ち上げる（全体・2D・最後の全体表示では平らに戻す）
                            val wantedBuildings = when {
                                cameraInput == null || cameraInput.ended || !cameraInput.viewMode.showsBuildings -> null
                                cameraInput.viewMode == ReplayViewMode.NAVIGATION -> ReplayBuildings.Appearance.NAVIGATION
                                else -> ReplayBuildings.Appearance.CINEMATIC
                            }
                            if (style !== buildingsStyle || wantedBuildings != buildingsAppearance) {
                                if (style === buildingsStyle) ReplayBuildings.hide(style, buildingsSession)
                                buildingsSession = wantedBuildings?.let { appearance ->
                                    ReplayBuildings.show(
                                        style = style,
                                        isDarkMap = currentMapSettings.isDark,
                                        below = "$ROUTE_LAYER_PREFIX-casing",
                                        appearance = appearance
                                    )
                                }
                                buildingsStyle = style
                                buildingsAppearance = wantedBuildings
                            }
                            run camera@{
                                if (gestures.inProgress) return@camera
                                val source = currentReplay ?: return@camera
                                val input = source.cameraInput() ?: return@camera
                                controller.save(map, currentFollowAll)
                                controller.apply(
                                    map = map,
                                    input = input,
                                    nowMs = now,
                                    widthPx = mapView.width,
                                    heightPx = mapView.height,
                                    density = density.density,
                                    insets = source.insets(),
                                    bounds = currentReplayBounds,
                                    maxZoom = currentMapSettings.effective.maxZoom
                                )
                            }
                            // 印の画面の位置は、カメラを動かした後で求める（このフレームのカメラに合わせる）
                            val elapsed = now - (lastFrameMs ?: now)
                            lastFrameMs = now
                            replayCursor = currentCursor()?.let { mapCursor ->
                                val point = map.projection.toScreenLocation(mapCursor.position)
                                val heading = screenHeading(mapCursor.heading, map.cameraPosition.bearing)
                                val facingNow = mapCursor.icon?.facing
                                val cursorStyle = cameraInput?.let { replayCursorStyle(it.viewMode, it.ended) } ?: ReplayCursorStyle.STANDARD
                                ReplayCursorFrame(
                                    x = point.x,
                                    y = point.y,
                                    cursor = mapCursor,
                                    rotation = when {
                                        cursorStyle == ReplayCursorStyle.NAVIGATION_ARROW -> {
                                            // 傾けた地図では前後が縮むので、少し先の地点も画面に写して、見えている経路の向きに合わせる
                                            val ahead = mapCursor.heading?.let {
                                                val meters = NAV_ARROW_AHEAD_DP *
                                                    ReplayCameraPolicy.metersPerDp(mapCursor.position.latitude, map.cameraPosition.zoom)
                                                map.projection.toScreenLocation(pointAhead(mapCursor.position, it, meters))
                                            }
                                            navigationArrowRotation(ahead?.let { projectedHeading(it.x - point.x, it.y - point.y) })
                                        }
                                        facingNow == MapCursorIcon.Facing.UP -> (heading ?: 0.0).toFloat()
                                        else -> 0f
                                    },
                                    flip = if (cursorStyle == ReplayCursorStyle.STANDARD && facingNow == MapCursorIcon.Facing.RIGHT) {
                                        facing.update(heading, elapsed)
                                    } else {
                                        1f
                                    },
                                    style = cursorStyle
                                )
                            }
                        } catch (e: RuntimeException) {
                            android.util.Log.w("MiniMapView", "リプレイのカメラを動かせませんでした", e)
                        }
                    }
                }
            } finally {
                // 重ねた印を消す（地図のレイヤーの印は、リプレイを終えたら描き直す）
                replayCursor = null
                // 経路の濃さを戻す（スタイルを読み直していたら、もう重ねたレイヤーはない）
                if (!mapHandle.disposed) {
                    try {
                        map.style?.takeIf { it.isFullyLoaded }?.let {
                            removeReplayRouteLayers(it)
                            hideCinemaPlaces(it, currentShowLabels)
                            // 退避した値は、読んだスタイルにだけ戻す（読み直した直後の新しいスタイルを、前の値で塗らない）
                            ReplayBuildings.hide(it, if (it === buildingsStyle) buildingsSession else null)
                            if (it === navThemeStyle) navThemeHandle?.restore(it)
                        }
                    } catch (e: RuntimeException) {
                        android.util.Log.w("MiniMapView", "リプレイの経路を戻せませんでした", e)
                    }
                }
                // 地図の大きさが再生前に戻ってから（全画面から分割に戻るのを待って）寄せ直す
                val followAllNow = currentFollowAll
                mapView.post {
                    mapView.doOnLayout {
                        if (mapHandle.disposed) return@doOnLayout
                        try {
                            map.setMinZoomPreference(minZoomFor(currentPoints, false))
                            controller.restore(map, followAllNow) { m ->
                                setupCamera(m, currentPoints, currentMapSettings.effective.maxZoom, currentCameraPadding, false, mapView.width, mapView.height, density.density)
                            }
                        } catch (e: RuntimeException) {
                            android.util.Log.w("MiniMapView", "リプレイの前のカメラに戻せませんでした", e)
                        }
                    }
                }
            }
        }
    }

    // ラベルは地図の広さで出し分ける（スタイルを読み直さずに、表示だけ切り替える）
    LaunchedEffect(mapHandle, showLabels) {
        withCurrentMap mapCallback@ { map ->
            if (mapHandle.disposed) return@mapCallback
            val visibility = PropertyFactory.visibility(if (showLabels) Property.VISIBLE else Property.NONE)
            // シネマで再生している間は、ふだんの印を隠したままにする（やめたときに、この表示に戻す）
            if (currentReplay?.takeIf { it.isActive() }?.cinemaPlaces() != null) return@mapCallback
            map.style?.let { style ->
                // 名前と訪れた順番の印は、地図が広いときだけ出す（小さな地図では重なって読めない）
                listOf(PLACE_LABELS_LAYER, PLACE_ORDER_BADGE_LAYER, PLACE_ORDER_TEXT_LAYER).forEach { id ->
                    style.getLayer(id)?.setProperties(visibility)
                }
            }
        }
    }

    // 指定した範囲に寄せる（タイムラインの移動から地図を全画面にしたときなど）。寄せた範囲を保つため、全体への追従はやめる
    LaunchedEffect(mapHandle, focus) {
        val points = focus?.points?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        currentOnCameraMovedByUser()
        withCurrentMap mapCallback@ { map -> if (!mapHandle.disposed) focusCamera(map, points, mapSettings.effective.maxZoom, cameraPadding, mapView.width, mapView.height, density.density) }
    }

    // ユーザーが地図を動かしたら、全体への追従をやめる（記録が増えても見ている範囲を保つ）
    DisposableEffect(mapView) {
        var registered: MapLibreMap? = null
        var active = true
        val listener = MapLibreMap.OnCameraMoveStartedListener { reason ->
            if (!mapHandle.disposed && active && reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                // リプレイ中は、全体への追従はそのままにして（終えたら戻す先を変えない）、リプレイの追尾に知らせる
                if (!gestures.onGestureCameraMove { mapView.post(it) }) currentOnCameraMovedByUser()
            }
        }
        mapView.getMapAsync { map ->
            if (mapHandle.disposed) return@getMapAsync
            if (!active) return@getMapAsync
            registered = map
            map.addOnCameraMoveStartedListener(listener)
            map.addOnMoveListener(gestures.move)
            map.addOnRotateListener(gestures.rotate)
            map.addOnScaleListener(gestures.scale)
        }
        val cleanup = {
            active = false
            registered?.let { map ->
                map.removeOnCameraMoveStartedListener(listener)
                map.removeOnMoveListener(gestures.move)
                map.removeOnRotateListener(gestures.rotate)
                map.removeOnScaleListener(gestures.scale)
            }
            registered = null
            Unit
        }
        mapHandle.cleanup.add(cleanup)
        onDispose { cleanup(); mapHandle.cleanup.remove(cleanup) }
    }

    // マーカーのタップ（タップした場所の近くにあるマーカーを拾う）と、地図の長押し
    DisposableEffect(mapView) {
        var registered: MapLibreMap? = null
        var active = true
        val listener = MapLibreMap.OnMapClickListener { latLng ->
            if (mapHandle.disposed || !active) return@OnMapClickListener false
            val callback = currentOnMarkerClick ?: return@OnMapClickListener false
            val map = registered ?: return@OnMapClickListener false
            val point = map.projection.toScreenLocation(latLng)
            val r = MARKER_TAP_RADIUS_DP * context.resources.displayMetrics.density
            val id = map.queryRenderedFeatures(
                android.graphics.RectF(point.x - r, point.y - r, point.x + r, point.y + r), PLACE_MARKERS_LAYER, PLACE_DOTS_LAYER
            ).firstNotNullOfOrNull { it.getStringProperty(MARKER_ID) }
            if (id != null) callback(id)
            id != null
        }
        val longPress = MapLibreMap.OnMapLongClickListener { latLng ->
            val callback = currentOnLongPress
            if (mapHandle.disposed || !active || callback == null) return@OnMapLongClickListener false
            // 地図の長押しは押した手ごたえがないので、受け付けたことを振動で知らせる
            mapView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            callback(latLng)
            true
        }
        mapView.getMapAsync { map ->
            if (mapHandle.disposed) return@getMapAsync
            if (!active) return@getMapAsync
            registered = map
            map.addOnMapClickListener(listener)
            map.addOnMapLongClickListener(longPress)
        }
        val cleanup = {
            active = false
            registered?.let { map ->
                map.removeOnMapClickListener(listener)
                map.removeOnMapLongClickListener(longPress)
            }
            registered = null
            Unit
        }
        mapHandle.cleanup.add(cleanup)
        onDispose { cleanup(); mapHandle.cleanup.remove(cleanup) }
    }

    Box(modifier = modifier.clip(MaterialTheme.shapes.small)) {
        AndroidView(
            modifier = Modifier.matchParentSize(),
            factory = { mapView },
            // 隠している間は描画を止める（描画面を手放す。作り直さないので、戻すときは表示していた位置のまま）
            update = { if (!mapHandle.disposed) it.visibility = if (visible) android.view.View.VISIBLE else android.view.View.INVISIBLE }
        )
        // リプレイ中の今の地点の印（地図と同じフレームで動かすため、地図の上に重ねて描く）
        if (visible) ReplayCursorOverlay(frame = { replayCursor }, modifier = Modifier.matchParentSize())
    }
}

/** 地図に描くものの種類（変わったらスタイルを読み直してレイヤーを作り直す） */
private enum class MapContentMode { OVERLAY, SEGMENTS, CURRENT_LOCATION, ROUTE }

private const val CURRENT_LOCATION_SOURCE = "current-location-source"
private const val ROUTE_SOURCE = "route-source"
private const val ROUTE_MARKERS_SOURCE = "markers-source"
private const val SEGMENT_ROUTES_SOURCE = "segment-routes-source"
private const val ROUTE_INFERRED_PROPERTY = "inferred"

/** 経路の跡の形（[TrackShape] の名前）を入れるプロパティ */
private const val ROUTE_TRACK_PROPERTY = "track"
private const val PLACE_MARKERS_SOURCE = "place-markers-source"
private const val PLACE_MARKERS_LAYER = "place-markers-layer"
private const val PLACE_LABELS_LAYER = "place-labels-layer"
private const val PLACE_DOTS_LAYER = "place-dots-layer"

/** この縮尺から、滞在の場所を点ではなくアイコンの丸にして、名前と訪れた順番を出す */
private const val MARKER_DETAIL_ZOOM = 15f
private const val MARKER_ID = "id"
private const val MARKER_LABEL = "label"
private const val MARKER_ICON = "icon"
private const val MARKER_ORDER = "order"
private const val PLACE_ORDER_BADGE_LAYER = "place-order-badge-layer"
private const val PLACE_ORDER_TEXT_LAYER = "place-order-text-layer"
private const val CURSOR_SOURCE = "cursor-source"

/** 印が見えている範囲の外に出たときに、地図を動かす時間 */
private const val CURSOR_PAN_MS = 300

/** 経路やマーカーを地図の端から離す余白 */
private const val CAMERA_PADDING_DP = 32

/** 引いた地図で描く経路の線の太さ（縮尺 14 での px。寄ると太くする [routeWidth]） */
private const val ROUTE_LINE_WIDTH = 5f

/** 推定の区間の点の大きさ（px）と、点の間（点の大きさに対する比） */
private const val INFERRED_DOT_WIDTH = 3.4f
private const val INFERRED_DOT_SPACING = 2.4f

/**
 * 経路を跡の形（[TrackShape]）で描き始める縮尺
 *
 * これより引くと刻みが細かすぎてつぶれるので、移動手段の色の1本の線で描く。
 */
private const val ROUTE_TRACK_MIN_ZOOM = 13f

/** 3D ナビの経路（道しるべのテープのピンク。街並みの上でいちばん目立つ、太い1本の線） */
internal const val NAV_ROUTE_LINE_WIDTH = 8f
internal const val NAV_ROUTE_CASING_WIDTH = 12f
internal const val NAV_ROUTE_GLOW_WIDTH = 18f
internal const val NAV_ROUTE_GLOW_BLUR = 9f
internal const val NAV_ROUTE_COLOR_LIGHT = "#FF5E94"
internal const val NAV_ROUTE_CASING_LIGHT = "#8F1040"
internal const val NAV_ROUTE_COLOR_DARK = "#FF6F9F"
internal const val NAV_ROUTE_CASING_DARK = "#4F1229"

/** 経路の縁取り（明るい地図では白、暗い地図では地図に近い暗い色） */
private const val ROUTE_CASING_LIGHT = "#FFFFFF"
private const val ROUTE_CASING_DARK = "#161113"

/** 現在地の点の色（テープのピンク） */
private const val CURRENT_LOCATION_COLOR = "#FF5E94"

/** 移動手段を分けずに描く経路の色 */
private const val PLAIN_ROUTE_COLOR = "#DB2263"

/** 訪れた順番の印を、マーカーの中心からずらす量（px。右上） */
private const val ORDER_BADGE_OFFSET = 8f

/** マーカーのタップを受ける半径（指で押しやすいよう、描いた形より広くする） */
private const val MARKER_TAP_RADIUS_DP = 16f

/**
 * 現在地マーカーを追加（ピンクの点）
 */
private fun addCurrentLocationMarker(style: Style, location: LatLng?) {
    // 位置がなくてもソースは作る（現在地が届いたら入れ替える）
    style.addSource(GeoJsonSource(CURRENT_LOCATION_SOURCE, currentLocationFeatures(location)))

    // 外側のリング（淡い色）
    val outerRing = CircleLayer("current-location-outer", CURRENT_LOCATION_SOURCE).apply {
        setProperties(
            PropertyFactory.circleRadius(16f),
            PropertyFactory.circleColor(Color.parseColor(CURRENT_LOCATION_COLOR)),
            PropertyFactory.circleOpacity(0.2f)
        )
    }
    style.addLayer(outerRing)

    // 内側のドット
    val innerDot = CircleLayer("current-location-inner", CURRENT_LOCATION_SOURCE).apply {
        setProperties(
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleColor(Color.parseColor(CURRENT_LOCATION_COLOR)),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f)
        )
    }
    style.addLayer(innerDot)
}

/** 現在地の GeoJSON（位置がなければ空） */
private fun currentLocationFeatures(location: LatLng?): FeatureCollection = FeatureCollection.fromFeatures(
    listOfNotNull(location?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) })
)

/** 経路の線の GeoJSON（2点以上あるときだけ） */
private fun routeLineFeatures(points: List<LatLng>): FeatureCollection = FeatureCollection.fromFeatures(
    GeoMath.splitAtDateline(points.map { it.latitude to it.longitude }).map { part ->
        Feature.fromGeometry(LineString.fromLngLats(part.map { (lat, lon) -> Point.fromLngLat(lon, lat) }))
    }
)

/** 経路の開始・終了地点の GeoJSON（終了は2点以上あるときだけ） */
private fun routeEndFeatures(points: List<LatLng>): FeatureCollection {
    val features = mutableListOf<Feature>()
    points.firstOrNull()?.let {
        features += Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)).apply { addStringProperty("type", "start") }
    }
    if (points.size >= 2) {
        val end = points.last()
        features += Feature.fromGeometry(Point.fromLngLat(end.longitude, end.latitude)).apply { addStringProperty("type", "end") }
    }
    return FeatureCollection.fromFeatures(features)
}

/**
 * ルートをマップに追加
 */
private fun addRouteToMap(style: Style, points: List<LatLng>) {
    // 2点に満たなくてもソースは作る（後から点が増えたときに入れ替えられるように）
    style.addSource(GeoJsonSource(ROUTE_SOURCE, routeLineFeatures(points)))

    // ラインレイヤーを追加
    val lineLayer = LineLayer("route-layer", ROUTE_SOURCE).apply {
        setProperties(
            PropertyFactory.lineColor(Color.parseColor(PLAIN_ROUTE_COLOR)),
            PropertyFactory.lineWidth(4f),
            // Change PropertyFactory to Property for the constants below:
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
        )
    }
    style.addLayer(lineLayer)
}

/**
 * 移動手段ごとに、色と跡の形を変えた経路を追加
 *
 * 1つの GeoJSON ソースにまとめ、各フィーチャーの color プロパティで線の色を、track プロパティで形を切り替える。
 * 測った経路は、縁取りの上に、引いた地図では1本の線を、寄った地図では跡の形（[TrackShape]）を描く。
 * 推定の区間（inferred プロパティ）は縁取りのない点の並びにする。
 */
private fun addColoredRoutesToMap(style: Style, routes: List<MapRoute>, isDarkMap: Boolean) {
    // 経路がなくてもソースとレイヤーは作る（後から経路が増えたときに入れ替えられるように）
    style.addSource(GeoJsonSource(SEGMENT_ROUTES_SOURCE, routeFeatures(routes)))
    addRouteLineLayers(style, SEGMENT_ROUTES_SOURCE, ROUTE_LAYER_PREFIX, isDarkMap, glow = false, above = null)
}

private const val AREA_SOURCE = "area-source"

/** 円の輪郭（円周を [AREA_OUTLINE_POINTS] 等分した点。最後の点は最初の点と同じ） */
private fun MapArea.outline(): List<LatLng> = (0..AREA_OUTLINE_POINTS).map { i ->
    val angle = 2 * Math.PI * (i % AREA_OUTLINE_POINTS) / AREA_OUTLINE_POINTS
    val latitudeDegrees = Math.toDegrees(radiusMeters / EARTH_RADIUS_METERS)
    val longitudeDegrees = latitudeDegrees / kotlin.math.cos(Math.toRadians(center.latitude)).coerceAtLeast(0.01)
    LatLng(center.latitude + latitudeDegrees * kotlin.math.sin(angle), center.longitude + longitudeDegrees * kotlin.math.cos(angle))
}

private const val AREA_OUTLINE_POINTS = 72
private const val EARTH_RADIUS_METERS = 6_371_000.0

/** 円の面と、その中心の点（円がなければ空） */
private fun areaFeatures(area: MapArea?): FeatureCollection {
    if (area == null) return FeatureCollection.fromFeatures(emptyList())
    val ring = area.outline().map { Point.fromLngLat(it.longitude, it.latitude) }
    val features = listOf(
        Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))),
        Feature.fromGeometry(Point.fromLngLat(area.center.longitude, area.center.latitude))
    )
    features.forEach { it.addStringProperty("color", area.colorHex) }
    return FeatureCollection.fromFeatures(features)
}

/** 円の面と縁を描く（経路の下に置き、円の中の経路が沈まないようにする。円がなくてもソースとレイヤーは作る） */
private fun addAreaToMap(style: Style, area: MapArea?) {
    style.addSource(GeoJsonSource(AREA_SOURCE, areaFeatures(area)))
    val color = Expression.toColor(Expression.get("color"))
    val isPolygon = Expression.eq(Expression.geometryType(), Expression.literal("Polygon"))
    style.addLayer(
        FillLayer("area-fill", AREA_SOURCE).apply {
            setFilter(isPolygon)
            setProperties(PropertyFactory.fillColor(color), PropertyFactory.fillOpacity(0.16f))
        }
    )
    style.addLayer(
        LineLayer("area-line", AREA_SOURCE).apply {
            setFilter(isPolygon)
            setProperties(PropertyFactory.lineColor(color), PropertyFactory.lineWidth(2f))
        }
    )
}

/** 円の中心の丸い印（経路の上に置く） */
private fun addAreaCenterToMap(style: Style) {
    style.addLayer(
        CircleLayer("area-center", AREA_SOURCE).apply {
            setFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point")))
            setProperties(
                PropertyFactory.circleRadius(7f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(3f)
            )
        }
    )
}

/** 経路の線のレイヤーの名前の前につける文字（ふだんの経路） */
private const val ROUTE_LAYER_PREFIX = "segment-routes"

/** リプレイで重ねる経路のソースとレイヤーの前につける文字（今の移動の分・それより前か後の移動） */
private const val REPLAY_CURRENT_PREFIX = "replay-ahead-current"
private const val REPLAY_LATER_PREFIX = "replay-ahead-later"

/**
 * 跡の形を描く1枚のレイヤー（地図の線は途中で形を変えられないので、線・刻みごとに1枚ずつ重ねる）
 *
 * @property offset 経路の中心からのずれ（進む向きの右が正。単位は [TrackShape] と同じ）
 * @property dash 破線の模様（線の太さに対する比。線・すき間の順。null なら切れ目のない線）
 */
internal data class TrackLayer(val suffix: String, val shape: TrackShape, val width: Float, val offset: Float, val dash: List<Float>?)

/**
 * 跡の形を、地図の線のレイヤーに直したもの
 *
 * 左右に分かれた刻みは、左右それぞれの破線にし、右を刻み1つ分ずらす。
 */
internal val TRACK_LAYERS: List<TrackLayer> = TrackShape.entries.filter { it != TrackShape.GAP }.flatMap { shape ->
    val name = "track-${shape.name.lowercase()}"
    val lines = shape.lines.mapIndexed { i, line -> TrackLayer("$name-line$i", shape, line.width, line.offset, null) }
    val stamp = shape.stamp ?: return@flatMap lines
    fun dash(vararg lengths: Float) = lengths.map { it / stamp.width }
    if (stamp.offset == 0f) {
        lines + TrackLayer("$name-stamp", shape, stamp.width, 0f, dash(stamp.length, stamp.pitch - stamp.length))
    } else {
        val period = stamp.pitch * 2
        // 右の刻みは、模様の終わりをまたぐ分（あれば）を頭に回す
        val wrapped = (stamp.pitch + stamp.length - period).coerceAtLeast(0f)
        val tail = (period - stamp.pitch - stamp.length).coerceAtLeast(0f)
        lines +
            TrackLayer("$name-left", shape, stamp.width, -stamp.offset, dash(stamp.length, period - stamp.length)) +
            TrackLayer("$name-right", shape, stamp.width, stamp.offset, dash(wrapped, stamp.pitch - wrapped, stamp.length - wrapped, tail))
    }
}

/** 経路のいちばん上のレイヤー（リプレイで重ねる経路は、この上に足す） */
private const val ROUTE_TOP_SUFFIX = "inferred-layer"

/** 光を除く、経路の線のレイヤーの名前の後ろにつける文字 */
private val ROUTE_LINE_SUFFIXES = listOf("casing", "layer") + TRACK_LAYERS.map { it.suffix } + ROUTE_TOP_SUFFIX

/**
 * 経路の線のレイヤー（ぼかした光・縁取り・線・跡の形・推定の区間の点）を足す
 *
 * レイヤーの名前は、[prefix] に役割をつなげたもの（[ROUTE_LAYER_PREFIX] なら "segment-routes-casing" など）。
 *
 * @param glow ぼかした光のレイヤーも足すか（3D ナビの経路だけが使う）
 * @param above このレイヤーのすぐ上に足す（なければいちばん上に足す）
 */
private fun addRouteLineLayers(style: Style, sourceId: String, prefix: String, isDarkMap: Boolean, glow: Boolean, above: String?) {
    val inferred = Expression.eq(Expression.get(ROUTE_INFERRED_PROPERTY), Expression.literal(true))
    val routeColor = Expression.toColor(Expression.get("color"))
    var anchor = above?.takeIf { style.getLayer(it) != null }
    fun add(layer: LineLayer) {
        val under = anchor
        if (under == null) {
            style.addLayer(layer)
        } else {
            style.addLayerAbove(layer, under)
            anchor = layer.id
        }
    }
    if (glow) {
        add(
            LineLayer("$prefix-glow", sourceId).apply {
                setFilter(Expression.not(inferred))
                setProperties(
                    PropertyFactory.lineColor(routeColor),
                    PropertyFactory.lineWidth(routeWidth(NAV_ROUTE_GLOW_WIDTH)),
                    PropertyFactory.lineBlur(NAV_ROUTE_GLOW_BLUR),
                    PropertyFactory.lineOpacity(0f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
            }
        )
    }
    add(
        LineLayer("$prefix-casing", sourceId).apply {
            setFilter(Expression.not(inferred))
            setProperties(
                PropertyFactory.lineColor(routeCasingColor(isDarkMap)),
                PropertyFactory.lineWidth(routeCasingWidth()),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        }
    )
    add(
        LineLayer("$prefix-layer", sourceId).apply {
            setFilter(Expression.not(inferred))
            setMaxZoom(ROUTE_TRACK_MIN_ZOOM)
            setProperties(
                PropertyFactory.lineColor(routeColor),
                PropertyFactory.lineWidth(routeWidth(ROUTE_LINE_WIDTH)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        }
    )
    TRACK_LAYERS.forEach { track ->
        val isShape = Expression.eq(Expression.get(ROUTE_TRACK_PROPERTY), Expression.literal(track.shape.name))
        add(
            LineLayer("$prefix-${track.suffix}", sourceId).apply {
                setFilter(Expression.all(Expression.not(inferred), isShape))
                setMinZoom(ROUTE_TRACK_MIN_ZOOM)
                setProperties(
                    PropertyFactory.lineColor(routeColor),
                    PropertyFactory.lineWidth(routeWidth(track.width)),
                    PropertyFactory.lineOffset(routeWidth(track.offset)),
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
                )
                track.dash?.let { setProperties(PropertyFactory.lineDasharray(it.toTypedArray())) }
            }
        )
    }
    add(
        LineLayer("$prefix-$ROUTE_TOP_SUFFIX", sourceId).apply {
            setFilter(inferred)
            setProperties(
                PropertyFactory.lineColor(routeColor),
                PropertyFactory.lineWidth(routeWidth(INFERRED_DOT_WIDTH)),
                // 長さのない線の丸い端だけを並べて、点にする
                PropertyFactory.lineDasharray(arrayOf(0f, INFERRED_DOT_SPACING)),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)
            )
        }
    )
}

private fun routeCasingColor(isDarkMap: Boolean): Int = Color.parseColor(if (isDarkMap) ROUTE_CASING_DARK else ROUTE_CASING_LIGHT)

/**
 * 経路の線の太さ（縮尺 14 で [width]。寄るほど太く、引くほど細くする）
 *
 * リプレイのナビで寄って傾けると、決まった太さの線は道路より細く見えて埋もれるので、道路の幅に合わせて太くする。
 */
private fun routeWidth(width: Float): Expression = Expression.interpolate(
    Expression.exponential(1.5f), Expression.zoom(),
    Expression.stop(10, width * 0.6f),
    Expression.stop(14, width),
    Expression.stop(17, width * 1.5f),
    Expression.stop(19, width * 2f)
)

/** 経路の縁取りの太さ（引いた地図では1本の線、寄った地図では跡の形が収まる太さ） */
private fun routeCasingWidth(): Expression = Expression.interpolate(
    Expression.linear(), Expression.zoom(),
    Expression.stop(10, ROUTE_LINE_WIDTH),
    Expression.stop(ROUTE_TRACK_MIN_ZOOM, TrackShape.CASING_WIDTH * 0.85f),
    Expression.stop(14, TrackShape.CASING_WIDTH),
    Expression.stop(17, TrackShape.CASING_WIDTH * 1.5f),
    Expression.stop(19, TrackShape.CASING_WIDTH * 2f)
)

/** リプレイの「先を明るく」で、通った経路（ふだんの経路のレイヤー）を描く濃さ */
private const val REPLAY_PASSED_OPACITY = 0.3f

/** シネマで、これから進む経路（ふだんの経路のレイヤー）を描く濃さ（行き先は分かるが、目は通った線に向く） */
private const val REPLAY_AHEAD_DIM_OPACITY = 0.22f

/**
 * リプレイの間、ふだんの経路の濃さを描き方に合わせ、上に重ねる経路のレイヤーを足す（まだなければ。スタイルを読み直したときも足し直す）
 *
 * 線の途中から色を変えられないので、ふだんの経路の濃さを変えて、その上に一部だけを重ねる。
 * - 先を明るく: ふだんの経路を薄くし、これから進む部分をふだんの濃さで重ねる
 * - 描いていく: ふだんの経路を隠し、通った部分だけを重ねる
 * - 3D ナビ: 重ねる経路を、跡の形ではなく太い1本の線にする
 */
private fun applyReplayRouteStyle(style: Style, isDarkMap: Boolean, look: ReplayRouteLook) {
    if (style.getSource(REPLAY_CURRENT_PREFIX) == null) {
        var under = ROUTE_LAYER_PREFIX
        listOf(REPLAY_LATER_PREFIX, REPLAY_CURRENT_PREFIX).forEach { prefix ->
            style.addSource(GeoJsonSource(prefix, routeFeatures(emptyList())))
            addRouteLineLayers(style, prefix, prefix, isDarkMap, glow = true, above = "$under-$ROUTE_TOP_SUFFIX")
            under = prefix
        }
    }
    val nav = look.isNavigation
    val lineColorExpr = if (nav) {
        Expression.color(Color.parseColor(if (isDarkMap) NAV_ROUTE_COLOR_DARK else NAV_ROUTE_COLOR_LIGHT))
    } else {
        Expression.toColor(Expression.get("color"))
    }
    val casingColor = when {
        nav && isDarkMap -> Color.parseColor(NAV_ROUTE_CASING_DARK)
        nav -> Color.parseColor(NAV_ROUTE_CASING_LIGHT)
        else -> routeCasingColor(isDarkMap)
    }
    listOf(REPLAY_LATER_PREFIX, REPLAY_CURRENT_PREFIX).forEach { prefix ->
        style.getLayer("$prefix-glow")?.setProperties(
            PropertyFactory.lineColor(lineColorExpr),
            PropertyFactory.lineOpacity(if (!nav) 0f else if (isDarkMap) 0.55f else 0.35f)
        )
        style.getLayer("$prefix-casing")?.setProperties(
            PropertyFactory.lineColor(casingColor),
            PropertyFactory.lineWidth(if (nav) routeWidth(NAV_ROUTE_CASING_WIDTH) else routeCasingWidth())
        )
        style.getLayer("$prefix-layer")?.apply {
            // ナビでは、寄っても1本の線のまま描く
            setMaxZoom(if (nav) MAX_LAYER_ZOOM else ROUTE_TRACK_MIN_ZOOM)
            setProperties(
                PropertyFactory.lineColor(lineColorExpr),
                PropertyFactory.lineWidth(routeWidth(if (nav) NAV_ROUTE_LINE_WIDTH else ROUTE_LINE_WIDTH))
            )
        }
        TRACK_LAYERS.forEach { style.getLayer("$prefix-${it.suffix}")?.setProperties(PropertyFactory.lineOpacity(if (nav) 0f else 1f)) }
        style.getLayer("$prefix-$ROUTE_TOP_SUFFIX")?.setProperties(PropertyFactory.lineColor(lineColorExpr))
    }
    val baseOpacity = when (look) {
        ReplayRouteLook.AHEAD -> REPLAY_PASSED_OPACITY
        // ナビの経路は点の間を曲線でつないだもの（ReplaySmoothPath）なので、もとの折れ線を下に出すと二重に見える
        ReplayRouteLook.TRAIL, ReplayRouteLook.NAV_AHEAD, ReplayRouteLook.NAV_TRAIL -> 0f
        ReplayRouteLook.PASSED -> REPLAY_AHEAD_DIM_OPACITY
    }
    setRouteOpacity(style, baseOpacity)
}

/** ふだんの経路の濃さを変える */
private fun setRouteOpacity(style: Style, opacity: Float) =
    ROUTE_LINE_SUFFIXES.forEach { style.getLayer("$ROUTE_LAYER_PREFIX-$it")?.setProperties(PropertyFactory.lineOpacity(opacity)) }

/** レイヤーを出す縮尺の上限（MapLibre の最大） */
private const val MAX_LAYER_ZOOM = 25.5f

/**
 * リプレイで経路をどう見せるか（地図の中で決める。設定の描き方 [ReplayRouteStyle] とシネマ・ナビかどうかから）
 *
 * - [AHEAD]: ふだんの経路を薄くし、これから進む部分を明るく重ねる
 * - [TRAIL]: 通った部分だけを描いていく
 * - [PASSED]: シネマ。1日の経路をうっすら出し、通った部分を明るく重ねる（線が伸びていくのを見せる）
 * - [NAV_AHEAD]: ナビの「先を明るく」。太い1本の線でこれから進む部分を強調する
 * - [NAV_TRAIL]: ナビの「描いていく」。太い1本の線で通った部分を描いていく
 */
internal enum class ReplayRouteLook {
    AHEAD, TRAIL, PASSED, NAV_AHEAD, NAV_TRAIL;

    /** 通った経路を重ねるか（違えば、これから進む経路を重ねる） */
    val drawsPassed: Boolean get() = this == TRAIL || this == NAV_TRAIL || this == PASSED

    /** カーナビ風の太い1本の線で描くか */
    val isNavigation: Boolean get() = this == NAV_AHEAD || this == NAV_TRAIL

    companion object {
        /** シネマは描き方の設定によらず、1日の経路をうっすら出したまま通った部分を重ねる（これから進む経路も消さない） */
        fun of(style: ReplayRouteStyle, cinematic: Boolean, navigation: Boolean = false): ReplayRouteLook = when {
            cinematic -> PASSED
            navigation && style == ReplayRouteStyle.TRAIL -> NAV_TRAIL
            navigation -> NAV_AHEAD
            style == ReplayRouteStyle.TRAIL -> TRAIL
            else -> AHEAD
        }
    }
}

/** リプレイをやめたら、重ねた経路のレイヤーを外し、ふだんの経路の濃さに戻す */
private fun removeReplayRouteLayers(style: Style) {
    listOf(REPLAY_LATER_PREFIX, REPLAY_CURRENT_PREFIX).forEach { prefix ->
        (listOf("glow") + ROUTE_LINE_SUFFIXES).forEach { suffix -> style.getLayer("$prefix-$suffix")?.let(style::removeLayer) }
        style.getSource(prefix)?.let(style::removeSource)
    }
    setRouteOpacity(style, 1f)
}

/**
 * 重ねる経路を書く（今の移動より前・後の移動は、変わったときだけ書き直す）
 *
 * @param drawn 前に書いた経路（null なら全部書く）。経路の組（[ReplayRouteProgress.generation]）か
 *   [ReplayRouteProgress.key] が違えば、前・後の移動の経路も書き直す
 */
private fun drawReplayRoutes(style: Style, progress: ReplayRouteProgress, look: ReplayRouteLook, drawn: ReplayRouteProgress?) {
    val trail = look.drawsPassed
    if (drawn == null || drawn.generation != progress.generation || drawn.key != progress.key) {
        style.getSourceAs<GeoJsonSource>(REPLAY_LATER_PREFIX)
            ?.setGeoJson(routeFeatures(if (trail) progress.passedEarlier else progress.aheadLater))
    }
    style.getSourceAs<GeoJsonSource>(REPLAY_CURRENT_PREFIX)
        ?.setGeoJson(routeFeatures(if (trail) progress.passedCurrent else progress.aheadCurrent))
}

/** 色分けした経路の GeoJSON（2点以上ある経路だけ） */
private fun routeFeatures(routes: List<MapRoute>): FeatureCollection = FeatureCollection.fromFeatures(
    routes.flatMap { route ->
        GeoMath.splitAtDateline(route.points.map { it.latitude to it.longitude }).map { part ->
            Feature.fromGeometry(
                LineString.fromLngLats(part.map { (lat, lon) -> Point.fromLngLat(lon, lat) })
            ).apply {
                addStringProperty("color", route.colorHex)
                addBooleanProperty(ROUTE_INFERRED_PROPERTY, route.isInferred)
                addStringProperty(ROUTE_TRACK_PROPERTY, route.track.name)
            }
        }
    }
)

/** 滞在地点マーカーの GeoJSON（色・タップで知らせる id・ラベル） */
private fun markerFeatures(markers: List<MapMarker>): FeatureCollection = FeatureCollection.fromFeatures(
    markers.map { marker ->
        Feature.fromGeometry(Point.fromLngLat(marker.position.longitude, marker.position.latitude))
            .apply {
                addStringProperty("color", marker.colorHex)
                addStringProperty(MARKER_ICON, MapMarkerImages.imageName(marker.kind, marker.colorHex))
                marker.id?.let { addStringProperty(MARKER_ID, it) }
                marker.label?.let { addStringProperty(MARKER_LABEL, it) }
                marker.order?.let { addNumberProperty(MARKER_ORDER, it) }
            }
    }
)

/** 地図に重ねる文字（使えるフォントがない地図では空。[MapSettings.labelFonts]） */
private fun labelText(text: Expression, fonts: List<String>): Array<PropertyValue<*>> =
    if (fonts.isEmpty()) arrayOf(PropertyFactory.textField(""))
    else arrayOf(PropertyFactory.textField(text), PropertyFactory.textFont(fonts.toTypedArray()))

/**
 * 滞在地点マーカーと、その名前のラベルを追加
 *
 * ラベルは重なると間引く（同じ場所に何度も滞在したときも1つだけ出る）。
 */
private fun addPlaceMarkersToMap(style: Style, markers: List<MapMarker>, settings: MapSettings, showLabels: Boolean, inDetail: Boolean) {
    val detailZoom = if (inDetail) 0f else MARKER_DETAIL_ZOOM
    // マーカーがなくてもソースとレイヤーは作る（後から名前やマーカーが変わったときに入れ替えられるように）
    style.addSource(GeoJsonSource(PLACE_MARKERS_SOURCE, markerFeatures(markers)))
    style.addLayer(
        SymbolLayer(PLACE_LABELS_LAYER, PLACE_MARKERS_SOURCE).apply {
            // 名前は寄ったときだけ（[inDetail] なら引いていても出す）
            setMinZoom(detailZoom)
            setProperties(
                *labelText(Expression.get(MARKER_LABEL), settings.labelFonts),
                PropertyFactory.textSize(12f),
                PropertyFactory.textMaxWidth(8f),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
                // マーカーの丸（直径 20dp）の下に置く
                PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
                PropertyFactory.textColor(if (settings.isDark) Color.WHITE else Color.parseColor("#1F2937")),
                PropertyFactory.textHaloColor(if (settings.isDark) Color.parseColor("#111827") else Color.WHITE),
                PropertyFactory.textHaloWidth(1.5f),
                PropertyFactory.visibility(if (showLabels) Property.VISIBLE else Property.NONE)
            )
        }
    )
    // 引いた地図では、滞在の場所は小さな点だけ（地図を騒がしくしない）
    style.addLayerBelow(
        CircleLayer(PLACE_DOTS_LAYER, PLACE_MARKERS_SOURCE).apply {
            setMaxZoom(detailZoom)
            setProperties(
                PropertyFactory.circleRadius(4.5f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(1.5f)
            )
        },
        PLACE_LABELS_LAYER
    )
    // 寄った地図では、種類のアイコンを入れた丸（MapMarkerImages）。重なっても間引かない（滞在の場所はすべて見せる）
    style.addLayer(
        SymbolLayer(PLACE_MARKERS_LAYER, PLACE_MARKERS_SOURCE).apply {
            setMinZoom(detailZoom)
            setProperties(
                PropertyFactory.iconImage(Expression.get(MARKER_ICON)),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        }
    )
    // 訪れた順番の小さな丸と番号（マーカーの右上。順番のあるマーカーだけ）
    val hasOrder = Expression.has(MARKER_ORDER)
    val badgeOffset = arrayOf(ORDER_BADGE_OFFSET, -ORDER_BADGE_OFFSET)
    style.addLayer(
        CircleLayer(PLACE_ORDER_BADGE_LAYER, PLACE_MARKERS_SOURCE).apply {
            // 番号を書けない地図では、空の丸も出さない
            setFilter(if (settings.labelFonts.isEmpty()) Expression.literal(false) else hasOrder)
            setMinZoom(detailZoom)
            setProperties(
                PropertyFactory.circleRadius(7.5f),
                PropertyFactory.circleColor(if (settings.isDark) Color.parseColor("#F3F4F6") else Color.parseColor("#1F2937")),
                PropertyFactory.circleStrokeColor(if (settings.isDark) Color.parseColor("#111827") else Color.WHITE),
                PropertyFactory.circleStrokeWidth(1.5f),
                PropertyFactory.circleTranslate(badgeOffset),
                PropertyFactory.visibility(if (showLabels) Property.VISIBLE else Property.NONE)
            )
        }
    )
    style.addLayer(
        SymbolLayer(PLACE_ORDER_TEXT_LAYER, PLACE_MARKERS_SOURCE).apply {
            setFilter(hasOrder)
            setMinZoom(detailZoom)
            setProperties(
                *labelText(Expression.toString(Expression.get(MARKER_ORDER)), settings.labelFonts),
                PropertyFactory.textSize(10f),
                PropertyFactory.textColor(if (settings.isDark) Color.parseColor("#111827") else Color.WHITE),
                PropertyFactory.textTranslate(badgeOffset),
                PropertyFactory.textAllowOverlap(true),
                PropertyFactory.textIgnorePlacement(true),
                PropertyFactory.visibility(if (showLabels) Property.VISIBLE else Property.NONE)
            )
        }
    )
}

/** ふだんの滞在の印のレイヤー（シネマの間は隠す） */
private val PLACE_MARKER_LAYERS = listOf(PLACE_DOTS_LAYER, PLACE_MARKERS_LAYER)
private val PLACE_INFO_LAYERS = listOf(PLACE_LABELS_LAYER, PLACE_ORDER_BADGE_LAYER, PLACE_ORDER_TEXT_LAYER)

private const val CINEMA_PLACES_SOURCE = "replay-cinema-places"
private const val CINEMA_PLACE_DOTS_LAYER = "replay-cinema-place-dots"
private const val CINEMA_PLACE_LABEL_LAYER = "replay-cinema-place-label"
private const val CINEMA_PLACE_CURRENT = "current"

/**
 * シネマの滞在地点を出す（まだなければソースとレイヤーを足す）。ふだんの滞在の印は隠す
 *
 * 訪れた場所は小さな白い縁の点。今いる場所は点を出さず（今の印が兼ねる）、名前を印の下に添える。
 */
private fun showCinemaPlaces(style: Style, settings: MapSettings) {
    (PLACE_MARKER_LAYERS + PLACE_INFO_LAYERS).forEach { id -> style.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.NONE)) }
    if (style.getSource(CINEMA_PLACES_SOURCE) != null) return
    style.addSource(GeoJsonSource(CINEMA_PLACES_SOURCE, FeatureCollection.fromFeatures(emptyList())))
    val current = Expression.eq(Expression.get(CINEMA_PLACE_CURRENT), Expression.literal(true))
    // 経路の線より上、ふだんの印と同じ高さに置く（経路の上で点が隠れない）
    val dots = CircleLayer(CINEMA_PLACE_DOTS_LAYER, CINEMA_PLACES_SOURCE).apply {
        setFilter(Expression.not(current))
        setProperties(
            PropertyFactory.circleRadius(3.5f),
            PropertyFactory.circleColor(if (settings.isDark) Color.parseColor("#E5E7EB") else Color.parseColor("#374151")),
            PropertyFactory.circleOpacity(0.9f),
            PropertyFactory.circleStrokeColor(if (settings.isDark) Color.parseColor("#111827") else Color.WHITE),
            PropertyFactory.circleStrokeWidth(1.5f)
        )
    }
    val label = SymbolLayer(CINEMA_PLACE_LABEL_LAYER, CINEMA_PLACES_SOURCE).apply {
        setFilter(current)
        setProperties(
            *labelText(Expression.get(MARKER_LABEL), settings.labelFonts),
            PropertyFactory.textSize(14f),
            PropertyFactory.textMaxWidth(10f),
            PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP),
            // 今の印（光の輪の半径 16dp）の下に置く
            PropertyFactory.textOffset(arrayOf(0f, 1.6f)),
            PropertyFactory.textColor(if (settings.isDark) Color.WHITE else Color.parseColor("#111827")),
            PropertyFactory.textHaloColor(if (settings.isDark) Color.parseColor("#111827") else Color.WHITE),
            PropertyFactory.textHaloWidth(2f),
            // 今いる場所の名前は、地図の文字と重なっても必ず出す
            PropertyFactory.textAllowOverlap(true),
            PropertyFactory.textIgnorePlacement(true)
        )
    }
    if (style.getLayer(PLACE_DOTS_LAYER) != null) style.addLayerBelow(dots, PLACE_DOTS_LAYER) else style.addLayer(dots)
    style.addLayer(label)
}

/** シネマの滞在地点を外し、ふだんの滞在の印を戻す（名前と番号は [showLabels] のときだけ） */
private fun hideCinemaPlaces(style: Style, showLabels: Boolean) {
    listOf(CINEMA_PLACE_LABEL_LAYER, CINEMA_PLACE_DOTS_LAYER).forEach { id -> style.getLayer(id)?.let(style::removeLayer) }
    style.getSource(CINEMA_PLACES_SOURCE)?.let(style::removeSource)
    PLACE_MARKER_LAYERS.forEach { id -> style.getLayer(id)?.setProperties(PropertyFactory.visibility(Property.VISIBLE)) }
    val info = PropertyFactory.visibility(if (showLabels) Property.VISIBLE else Property.NONE)
    PLACE_INFO_LAYERS.forEach { id -> style.getLayer(id)?.setProperties(info) }
}

/** シネマの滞在地点の GeoJSON（訪れた場所の点と、今いる場所の名前） */
private fun cinemaPlaceFeatures(frame: ReplayCinemaPlacesFrame): FeatureCollection = FeatureCollection.fromFeatures(
    frame.visited.map { dot ->
        Feature.fromGeometry(Point.fromLngLat(dot.longitude, dot.latitude)).apply { addBooleanProperty(CINEMA_PLACE_CURRENT, false) }
    } + listOfNotNull(frame.current?.let { place ->
        Feature.fromGeometry(Point.fromLngLat(place.longitude, place.latitude)).apply {
            addBooleanProperty(CINEMA_PLACE_CURRENT, true)
            addStringProperty(MARKER_LABEL, place.name)
        }
    })
)

/** 印の GeoJSON（なければ空）。移動手段のアイコンがあれば、その画像の名前も持たせる */
private fun cursorFeatures(cursor: MapCursor?): FeatureCollection = FeatureCollection.fromFeatures(
    listOfNotNull(
        cursor?.let {
            Feature.fromGeometry(Point.fromLngLat(it.position.longitude, it.position.latitude))
                .apply {
                    addStringProperty("color", it.colorHex)
                    it.icon?.let { icon -> addStringProperty(CURSOR_ICON, MapMarkerImages.cursorImageName(icon, it.colorHex)) }
                    it.bearing?.let { bearing -> addNumberProperty(CURSOR_BEARING, bearing) }
                }
        }
    )
)

/** 印を地図に書く（移動手段のアイコンの画像は、使う前にスタイルへ登録する） */
private fun drawCursor(style: Style, cursor: MapCursor?, density: Float) {
    MapMarkerImages.ensureCursor(style, cursor, density)
    style.getSourceAs<GeoJsonSource>(CURSOR_SOURCE)?.setGeoJson(cursorFeatures(cursor))
}

/** 印の移動手段のアイコンの画像の名前（GeoJSON のプロパティ） */
private const val CURSOR_ICON = "icon"

/** 印のアイコンを向ける方角（GeoJSON のプロパティ） */
private const val CURSOR_BEARING = "bearing"

/**
 * 選んだ地点の印を、経路と滞在のマーカーの上に追加（淡い輪と、白い縁取りの点。移動中は移動手段のアイコンの丸）
 *
 * 滞在のマーカーより大きく描いて区別する。タップは拾わない（滞在のマーカーのタップは、マーカーのレイヤーだけを見る）。
 */
private fun addCursorToMap(style: Style, cursor: MapCursor?, density: Float) {
    MapMarkerImages.ensureCursor(style, cursor, density)
    val hasIcon = Expression.has(CURSOR_ICON)
    // 選んでいなくてもソースとレイヤーは作る（選んだら入れ替える）
    style.addSource(GeoJsonSource(CURSOR_SOURCE, cursorFeatures(cursor)))
    style.addLayer(
        CircleLayer("cursor-halo-layer", CURSOR_SOURCE).apply {
            setProperties(
                // アイコンの丸は点より大きいので、輪も広げる
                PropertyFactory.circleRadius(Expression.switchCase(hasIcon, Expression.literal(24f), Expression.literal(16f))),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleOpacity(0.25f)
            )
        }
    )
    style.addLayer(
        CircleLayer("cursor-layer", CURSOR_SOURCE).apply {
            setFilter(Expression.not(hasIcon))
            setProperties(
                PropertyFactory.circleRadius(8f),
                PropertyFactory.circleColor(Expression.toColor(Expression.get("color"))),
                PropertyFactory.circleStrokeColor(Color.WHITE),
                PropertyFactory.circleStrokeWidth(3f)
            )
        }
    )
    // 人や車のアイコンは画面に対してまっすぐ立てる（ナビで地図を回しても傾かない）
    val hasBearing = Expression.has(CURSOR_BEARING)
    style.addLayer(
        SymbolLayer("cursor-icon-layer", CURSOR_SOURCE).apply {
            setFilter(Expression.all(hasIcon, Expression.not(hasBearing)))
            setProperties(
                PropertyFactory.iconImage(Expression.get(CURSOR_ICON)),
                // ほかの記号に隠されず、ほかの記号も隠さない（地名を消さない）
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        }
    )
    // 飛行機は進む方角へ機首を向ける（地図の方角に合わせて回すので、地図を回しても進む向きを指す）
    style.addLayer(
        SymbolLayer("cursor-heading-icon-layer", CURSOR_SOURCE).apply {
            setFilter(Expression.all(hasIcon, hasBearing))
            setProperties(
                PropertyFactory.iconImage(Expression.get(CURSOR_ICON)),
                PropertyFactory.iconRotate(Expression.toNumber(Expression.get(CURSOR_BEARING))),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                // 傾けた地図でも、立てたまま見せる（寝かせると、ナビで細く潰れて見える）
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true)
            )
        }
    )
}

/**
 * 地点が、地図の見えている範囲（[padding] の内側。ステータスバーの裏と下端の隠れる部分を除く）にあるか
 *
 * 地図の大きさが決まる前は、あるものとみなす（動かさない）。
 */
private fun isOnScreen(map: MapLibreMap, view: android.view.View, position: LatLng, padding: IntArray): Boolean {
    if (view.width == 0 || view.height == 0) return true
    val point = map.projection.toScreenLocation(position)
    return point.x >= padding[0] && point.y >= padding[1] &&
        point.x <= view.width - padding[2] && point.y <= view.height - padding[3]
}

/**
 * 開始・終了マーカーをマップに追加
 */
private fun addMarkersToMap(style: Style, points: List<LatLng>) {
    // 点がなくてもソースとレイヤーは作る（後から点が増えたときに入れ替えられるように）
    style.addSource(GeoJsonSource(ROUTE_MARKERS_SOURCE, routeEndFeatures(points)))

    // 開始マーカーレイヤー（緑）
    val startMarkerLayer = CircleLayer("start-marker-layer", ROUTE_MARKERS_SOURCE).apply {
        setFilter(Expression.eq(Expression.get("type"), "start"))
        setProperties(
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleColor(Color.parseColor("#34A853")),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f)
        )
    }
    style.addLayer(startMarkerLayer)

    // 終了マーカーレイヤー（赤。終了の点がなければ何も描かない）
    val endMarkerLayer = CircleLayer("end-marker-layer", ROUTE_MARKERS_SOURCE).apply {
        setFilter(Expression.eq(Expression.get("type"), "end"))
        setProperties(
            PropertyFactory.circleRadius(8f),
            PropertyFactory.circleColor(Color.parseColor("#EA4335")),
            PropertyFactory.circleStrokeColor(Color.WHITE),
            PropertyFactory.circleStrokeWidth(2f)
        )
    }
    style.addLayer(endMarkerLayer)
}

/**
 * カメラを設定
 *
 * @param maxZoom スタイルで拡大できる上限（MapStyle.maxZoom）
 * @param wide 何年分もの線をまとめて出すので、全国や海外まで引けるようにする
 */
private fun setupCamera(map: MapLibreMap, points: List<LatLng>, maxZoom: Double, padding: IntArray, wide: Boolean, width: Int, height: Int, density: Float) {
    val valid = points.filter { it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }
    if (valid.isEmpty() || !maxZoom.isFinite() || width <= 0 || height <= 0 || padding.size < 4) return
    try {
        map.setMaxZoomPreference(maxZoom)
        map.setMinZoomPreference(minZoomFor(valid, wide))
        val distinct = valid.distinct()
        val fit = distinct.size > 1 && distinct.minOf { it.latitude } < distinct.maxOf { it.latitude } &&
            distinct.minOf { it.longitude } < distinct.maxOf { it.longitude } &&
            padding.all { it >= 0 } && padding[0].toLong() + padding[2] < width && padding[1].toLong() + padding[3] < height
        val wrapped = datelineCamera(valid, maxZoom, padding, width, height, density)
        if (wrapped != null) {
            map.moveCamera(wrapped)
        } else if (fit) {
            val builder = LatLngBounds.Builder()
            distinct.forEach { builder.include(it) }
            map.moveCamera(CameraUpdateFactory.newLatLngBounds(builder.build(), padding[0], padding[1], padding[2], padding[3]))
        } else {
            map.cameraPosition = CameraPosition.Builder().target(LatLng(valid.map { it.latitude }.average(), GeoMath.meanLongitude(valid.map { it.longitude })))
                .zoom(14.0.coerceAtMost(maxZoom)).build()
        }
    } catch (e: RuntimeException) {
        android.util.Log.w("MiniMapView", "地図の範囲を設定できませんでした", e)
    }
}

/**
 * 移動があったかどうかを判定するヘルパー関数
 */
fun hasSignificantMovement(locations: List<LocationEntity>, thresholdMeters: Double = 50.0): Boolean {
    if (locations.size < 2) return false

    val first = locations.first()
    val last = locations.last()

    val distance = calculateDistanceBetween(
        first.latitude, first.longitude,
        last.latitude, last.longitude
    )

    return distance > thresholdMeters
}

/**
 * 2点間の距離を計算（メートル）
 */
private fun calculateDistanceBetween(
    lat1: Double, lon1: Double,
    lat2: Double, lon2: Double
): Double {
    val r = 6371000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
            Math.sin(dLon / 2) * Math.sin(dLon / 2)
    val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    return r * c
}


/**
 * 背景レイヤーを強制的に追加する関数
 * 地理院タイルなどの透過対策
 */
private fun addBackgroundLayer(style: Style) {
    // 既に背景レイヤーがあるか確認
    if (style.getLayer("background") != null) return

    // 背景レイヤーを作成 (ID: "background-layer")
    val backgroundLayer = org.maplibre.android.style.layers.BackgroundLayer("background-layer")
    backgroundLayer.setProperties(
        PropertyFactory.backgroundColor(Color.WHITE) // ここで真っ白に指定
    )

    // 最背面（インデックス0）に追加
    style.addLayerAt(backgroundLayer, 0)
}

/**
 * 指定した地点が収まるよう、地図を動かして寄せる
 */
private fun focusCamera(map: MapLibreMap, points: List<LatLng>, maxZoom: Double, padding: IntArray, width: Int, height: Int, density: Float) {
    val valid = points.filter { it.latitude.isFinite() && it.longitude.isFinite() && it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }.distinct()
    if (valid.isEmpty() || !maxZoom.isFinite() || width <= 0 || height <= 0 || padding.size < 4) return
    try {
        val fit = valid.size > 1 && valid.minOf { it.latitude } < valid.maxOf { it.latitude } &&
            valid.minOf { it.longitude } < valid.maxOf { it.longitude } && padding.all { it >= 0 } &&
            padding[0].toLong() + padding[2] < width && padding[1].toLong() + padding[3] < height
        val update = datelineCamera(valid, maxZoom, padding, width, height, density) ?: if (fit) {
            val bounds = LatLngBounds.Builder().apply { valid.forEach { include(it) } }.build()
            CameraUpdateFactory.newLatLngBounds(bounds, padding[0], padding[1], padding[2], padding[3])
        } else {
            val center = LatLng(valid.map { it.latitude }.average(), GeoMath.meanLongitude(valid.map { it.longitude }))
            CameraUpdateFactory.newLatLngZoom(center, 15.0.coerceAtMost(maxZoom))
        }
        map.animateCamera(update, FOCUS_DURATION_MS)
    } catch (e: RuntimeException) {
        android.util.Log.w("MiniMapView", "地図の範囲に寄せられませんでした", e)
    }
}

/** 日付変更線だけは通常の min/max の地図範囲に任せず、リプレイと同じ経度の円弧で収める。 */
private fun datelineCamera(points: List<LatLng>, maxZoom: Double, padding: IntArray, width: Int, height: Int, density: Float): org.maplibre.android.camera.CameraUpdate? {
    val bounds = ReplayBounds.of(points.map { it.latitude }, points.map { it.longitude }) ?: return null
    val rawSpan = points.maxOf { it.longitude } - points.minOf { it.longitude }
    if (rawSpan <= 180.0 || bounds.east - bounds.west >= rawSpan || density <= 0f) return null
    val insets = ReplayInsets(
        top = padding[1].toDouble() / density, bottom = padding[3].toDouble() / density,
        start = padding[0].toDouble() / density, end = padding[2].toDouble() / density
    )
    val pose = ReplayCameraPolicy.overviewPose(bounds, ReplayViewport(width.toDouble() / density, height.toDouble() / density, insets), maxZoom)
        ?: return null
    return CameraUpdateFactory.newLatLngZoom(LatLng(pose.latitude, pose.longitude), pose.zoom)
}

private const val FOCUS_DURATION_MS = 400

/** 全体に寄せるときの縮尺の下限（遠くへ飛んだ日だけは、両方の空港が入るところまで引けるようにする） */
internal fun minZoomFor(points: List<LatLng>, wide: Boolean): Double {
    val first = points.firstOrNull() ?: return MIN_FIT_ZOOM
    val far = points.any { it.latitude.isFinite() && it.longitude.isFinite() && GeoMath.distance(first.latitude, first.longitude, it.latitude, it.longitude) > FAR_M }
    return if (wide || far) 0.0 else MIN_FIT_ZOOM
}

private const val MIN_FIT_ZOOM = 5.0

/** 縮尺 [MIN_FIT_ZOOM] では、小さな地図に収まらないことがある広がり */
private const val FAR_M = 500_000.0

/** 地図を取得する（破棄していたら null） */
private suspend fun awaitMap(handle: MapViewHandle): MapLibreMap? {
    if (handle.disposed) return null
    return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        handle.view.getMapAsync { map -> if (cont.isActive) cont.resume(map.takeUnless { handle.disposed }) }
    }
}
