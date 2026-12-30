package com.harugon.trode.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HideImage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.components.AsyncPhoto
import java.time.Instant
import java.time.format.DateTimeFormatter

private val photoTime by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy_h_mm), textLocale()) }

/**
 * 写真を全画面で見る（左右にめくる・指を広げるかダブルタップで拡大・タップで文字とボタンを隠す）
 *
 * 写真だけが目に入るよう、アプリの明るさに関係なく黒地にする。
 *
 * @param photos めくって見られる写真（同じ滞在・移動、または同じ場所のもの）
 * @param start 初めに出す写真
 * @param title どこの写真か（場所の名前・移動手段。分からなければ null）
 * @param onRemove 記録から外す（外せない画面では null。ボタンを出さない）
 */
@Composable
fun PhotoViewerDialog(
    photos: List<LinkedPhoto>,
    start: LinkedPhoto,
    title: String?,
    onDismiss: () -> Unit,
    onRemove: ((LinkedPhoto) -> Unit)?
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        SideEffect {
            // 黒地なので、時刻や電池の印はいつも白くする
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).run {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
        }
        PhotoViewer(photos, start, title, onDismiss, onRemove)
    }
}

@Composable
internal fun PhotoViewer(photos: List<LinkedPhoto>, start: LinkedPhoto, title: String?, onDismiss: () -> Unit, onRemove: ((LinkedPhoto) -> Unit)?) {
    // 開いている間に写真が増減しても、見ている写真が入れ替わらないようにする
    val shown = remember { photos.ifEmpty { listOf(start) } }
    val pager = rememberPagerState(initialPage = shown.indexOfFirst { it.uri == start.uri }.coerceAtLeast(0)) { shown.size }
    val photo = shown[pager.currentPage]
    var controls by remember { mutableStateOf(true) }
    var zoomed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val zone = LocalAppClock.current.zone()

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // 拡大している間は、指の動きを写真の移動に使い、めくらない
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), pageSpacing = 16.dp, userScrollEnabled = !zoomed, key = { shown[it].uri }) { page ->
            ZoomablePhoto(
                uri = shown[page].uri,
                description = if (shown.size > 1) txt(R.string.photo_of, shown.size, page + 1) else txt(R.string.photos),
                current = page == pager.currentPage,
                onTap = { controls = !controls },
                onZoom = { zoomed = it }
            )
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.TopCenter)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(SCRIM, Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss, colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White)) {
                    Icon(Icons.Default.Close, contentDescription = txt(R.string.close))
                }
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    if (title != null) Text(title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(photoTime.format(Instant.ofEpochMilli(photo.takenAt).atZone(zone)), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                }
                if (shown.size > 1) Text("${pager.currentPage + 1} / ${shown.size}", style = MaterialTheme.typography.labelLarge, color = Color.White)
            }
        }
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, SCRIM)))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(start = 16.dp, end = 16.dp, top = 32.dp, bottom = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ViewerAction(Icons.AutoMirrored.Filled.OpenInNew, txt(R.string.open_in_photo_app)) {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(photo.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                        } catch (_: ActivityNotFoundException) {
                        }
                    }
                    if (onRemove != null) ViewerAction(Icons.Default.HideImage, txt(R.string.remove_from_records)) { onRemove(photo) }
                }
                if (onRemove != null) Text(txt(R.string.the_photo_itself_isnt_deleted), style = MaterialTheme.typography.labelSmall, color = Color.White)
            }
        }
    }
}

/** 写真の上の文字が、明るい写真でも読めるようにする暗幕 */
private val SCRIM = Color.Black.copy(alpha = 0.7f)

@Composable
private fun ViewerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(20.dp))
        Text(label)
    }
}

/** 拡大の上限と、ダブルタップで拡大する倍率 */
private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f

/** 大きく見る写真の辺の長さ（拡大しても粗く見えない大きさ）と、読み込む間に出す小さな写真（一覧と同じもの） */
private const val FULL_PX = 2048
private const val PREVIEW_PX = 256

/** 拡大と移動のできる写真（[current] でなくなったら、元の大きさに戻す） */
@Composable
private fun ZoomablePhoto(uri: String, description: String, current: Boolean, onTap: () -> Unit, onZoom: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    /** [at] の下にある所が、拡大しても同じ所に残るようにする（[at] が決まらなければ真ん中） */
    fun zoomTo(next: Float, at: Offset = Offset.Unspecified, pan: Offset = Offset.Zero) {
        val before = scale
        scale = next.coerceIn(1f, MAX_ZOOM)
        val from = if (at.isSpecified) at - Offset(size.width / 2f, size.height / 2f) else Offset.Zero
        offset = zoomOffset(from - (from - offset) * (scale / before) + pan, scale, size)
        onZoom(scale > 1f)
    }
    LaunchedEffect(current) {
        if (!current) {
            scale = 1f
            offset = Offset.Zero
        }
    }

    val transform = rememberTransformableState { centroid, zoom, pan, _ -> zoomTo(scale * zoom, centroid, pan) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds()
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { at ->
                        zoomTo(if (scale > 1f) 1f else DOUBLE_TAP_ZOOM, at)
                    }
                )
            }
            .transformable(transform, canPan = { scale > 1f })
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
    ) {
        AsyncPhoto(
            uri, sizePx = FULL_PX, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), contentDescription = description,
            placeholder = {
                AsyncPhoto(uri, sizePx = PREVIEW_PX, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize(), placeholder = {})
            }
        )
    }
}

/** 拡大した写真の端より内側へ動かさない（[scale] が1なら動かさない） */
internal fun zoomOffset(offset: Offset, scale: Float, size: IntSize): Offset {
    val x = size.width * (scale - 1f) / 2f
    val y = size.height * (scale - 1f) / 2f
    return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
}
