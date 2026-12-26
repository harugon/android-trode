package com.harugon.trode.ui.screens

import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.Role
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.photos.PlaceImage
import com.harugon.trode.photos.image
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.components.AsyncPhoto
import com.harugon.trode.ui.theme.iconOn
import java.time.Instant
import java.time.format.DateTimeFormatter

private val photoTime = DateTimeFormatter.ofPattern("yyyy/M/d H:mm")

/**
 * 区間の写真（最大4枚。多いときは最後に残りの枚数）
 */
@Composable
fun PhotoStrip(photos: List<LinkedPhoto>, onClick: (LinkedPhoto) -> Unit) {
    if (photos.isEmpty()) return
    val shown = photos.take(4)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        shown.forEachIndexed { index, photo ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .aspectRatio(1f)
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(onClickLabel = "写真を大きく見る", role = Role.Button) { onClick(photo) }
            ) {
                AsyncPhoto(photo.uri, sizePx = 256, modifier = Modifier.matchParentSize(), contentDescription = "写真")
                if (index == shown.lastIndex && photos.size > shown.size) {
                    Box(
                        modifier = Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("+${photos.size - shown.size}", color = Color.White, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
        // 枚数が少なくても大きくなりすぎないよう、残りの幅を空ける
        repeat(4 - shown.size) { Box(modifier = Modifier.weight(1f)) }
    }
}

/**
 * 写真を大きく見るダイアログ（写真アプリで開く・この区間から外す）
 */
@Composable
fun PhotoViewerDialog(
    photo: LinkedPhoto,
    onDismiss: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    val zone = LocalAppClock.current.zone()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                photoTime.format(Instant.ofEpochMilli(photo.takenAt).atZone(zone)) +
                        if (photo.attached) "（追加した写真）" else "",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column {
                AsyncPhoto(
                    photo.uri,
                    sizePx = 1080,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).aspectRatio(1f),
                    contentDescription = "写真"
                )
                Text(
                    if (photo.attached) "外すと、この滞在への追加をやめます（写真は消えません）"
                    else "外すと、この写真をタイムラインに出しません（写真は消えません。編集の履歴から戻せます）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                try {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse(photo.uri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                } catch (_: ActivityNotFoundException) {
                }
            }) { Text("写真アプリで開く") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onRemove) { Text("外す", color = MaterialTheme.colorScheme.error) }
                TextButton(onClick = onDismiss) { Text("閉じる") }
            }
        }
    )
}

/**
 * 場所の画像（自分の写真 > Wikimedia Commons の画像）。どちらもなければ何も出さない（地図が見える）
 *
 * チェーン店のロゴ（[isLogo]）は地図を隠さず、左下に白地の小さな札で出す（切り抜くと読めないため）。
 */
@Composable
fun PlaceHeaderImage(
    ownPhoto: LinkedPhoto?,
    commonsUrl: String?,
    commonsAttribution: String?,
    modifier: Modifier = Modifier,
    isLogo: Boolean = false
) {
    val model = ownPhoto?.uri ?: commonsUrl ?: return
    val attribution = commonsAttribution.takeIf { ownPhoto == null }
    Box(modifier = modifier) {
        if (ownPhoto == null && isLogo) {
            Column(modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)) {
                Box(
                    modifier = Modifier
                        .size(width = 96.dp, height = 56.dp)
                        .shadow(2.dp, RoundedCornerShape(10.dp))
                        .background(Color.White, RoundedCornerShape(10.dp))
                        .padding(8.dp)
                ) {
                    AsyncPhoto(
                        model,
                        sizePx = 320,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.matchParentSize(),
                        contentDescription = "チェーン店のロゴ"
                    )
                }
                attribution?.let { ImageAttribution(it, Modifier.padding(top = 4.dp)) }
            }
            return@Box
        }
        AsyncPhoto(model, sizePx = 1080, modifier = Modifier.matchParentSize(), contentDescription = "場所の画像")
        attribution?.let { ImageAttribution(it, Modifier.align(Alignment.BottomStart)) }
    }
}

/** 場所の画像の縦横の比 */
private const val BANNER_RATIO = 16f / 9f

/** 場所の画像を、出典と一緒に幅いっぱいに出す（ロゴは白地に、全体を収める） */
@Composable
internal fun PlaceImageBanner(image: PlaceImage, modifier: Modifier = Modifier) {
    Box(modifier = modifier.fillMaxWidth().aspectRatio(BANNER_RATIO).clip(MaterialTheme.shapes.large)) {
        AsyncPhoto(
            image.url,
            sizePx = 1080,
            contentScale = if (image.isLogo) ContentScale.Fit else ContentScale.Crop,
            modifier = if (image.isLogo) Modifier.matchParentSize().background(Color.White).padding(32.dp) else Modifier.matchParentSize(),
            contentDescription = if (image.isLogo) "チェーン店のロゴ" else "場所の画像"
        )
        image.attribution?.let { ImageAttribution(it, Modifier.align(Alignment.BottomStart)) }
    }
}

/** 画像の出典（作者・ライセンス） */
@Composable
private fun ImageAttribution(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/** 一覧の場所のアイコンの大きさ */
private val PLACE_ICON_SIZE = 40.dp

/**
 * 場所のアイコン（種類の色で塗った丸に、[iconOn] の色の絵。場所の一覧・検索・統計で同じ色と絵）
 *
 * 隣に場所の名前や種類を書くところで使うので、読み上げない。
 */
@Composable
internal fun PlaceIcon(look: PlaceLook, modifier: Modifier = Modifier, size: Dp = PLACE_ICON_SIZE, shape: Shape = CircleShape) {
    val solid = placeStyle(look).solid
    Box(
        modifier = modifier.size(size).clip(shape).background(solid),
        contentAlignment = Alignment.Center
    ) {
        Icon(look.icon, contentDescription = null, tint = iconOn(solid), modifier = Modifier.size(size * 0.55f))
    }
}

/**
 * 一覧の場所の小さな画像（施設の写真 > チェーン店のロゴ > 種類のアイコン）
 *
 * 写真は切り抜き、ロゴは白地に全体を収める（切れると読めないため）。画像のない場所は種類のアイコン。
 */
@Composable
internal fun PlaceThumbnail(place: PlaceEntity, modifier: Modifier = Modifier) {
    val image = place.image
    val look = PlaceLook.of(place)
    if (image == null) PlaceIcon(look, modifier)
    else PlaceImageTile(image, modifier.size(PLACE_ICON_SIZE), CircleShape) { PlaceIcon(look) }
}

/**
 * 場所の画像の小さな1枚（写真は切り抜き、ロゴは白地に全体を収める）
 *
 * 出典を書く場所がないので、タップで開く詳細に、大きな画像と一緒に出す。
 */
@Composable
internal fun PlaceImageTile(image: PlaceImage, modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.medium, placeholder: @Composable () -> Unit) {
    Box(
        modifier = modifier
            .clip(shape)
            // 白地のロゴが明るい背景に溶けないよう、細い枠で囲む
            .then(if (image.isLogo) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        AsyncPhoto(
            image.url, sizePx = 200,
            contentScale = if (image.isLogo) ContentScale.Fit else ContentScale.Crop,
            modifier = if (image.isLogo) Modifier.matchParentSize().padding(1.dp).background(Color.White, shape).padding(5.dp) else Modifier.matchParentSize(),
            placeholder = placeholder
        )
    }
}
