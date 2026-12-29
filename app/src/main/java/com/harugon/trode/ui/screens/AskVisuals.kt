package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.ui.AskPin
import com.harugon.trode.ui.components.AsyncPhoto
import com.harugon.trode.ui.components.MiniMapView
import com.harugon.trode.ui.theme.LocalActivityColors

// 「履歴に聞く」の答えに添える、地図・写真・順位の棒

/** 答えの場所の地図（JVM のテストでは地図を描けないので、差し替えられるようにする） */
internal typealias AskMap = @Composable (pins: List<AskPin>, onOpenPlace: (Long) -> Unit, modifier: Modifier) -> Unit

internal val AskPlacesMap: AskMap = { pins, onOpenPlace, modifier -> AskPlacesMapView(pins, onOpenPlace, modifier) }

/** 引いた地図でも名前と番号を出す場所の数（これより多いと重なって読めないので、寄るまでは点で示す） */
private const val MAX_DETAILED_PINS = 10

@Composable
private fun AskPlacesMapView(pins: List<AskPin>, onOpenPlace: (Long) -> Unit, modifier: Modifier) {
    val colors = LocalActivityColors.current
    val markers = remember(pins, colors) {
        pins.map { placeMarker(it.place, colors, id = it.place.placeId.toString(), label = it.place.displayName).copy(order = it.order) }
    }
    // 町全体が入る縮尺でも、どこなのかと順位が分かるように（条件を直して数が変わったら、地図を作り直す）
    val inDetail = pins.size <= MAX_DETAILED_PINS
    key(inDetail) {
        MiniMapView(
            locations = emptyList(),
            modifier = modifier.semantics { contentDescription = "答えの場所の地図（${pins.size}か所）" },
            showByDefault = true,
            showLoadButton = false,
            markers = markers,
            showLabels = true,
            markersInDetail = inDetail,
            onMarkerClick = { id -> id.toLongOrNull()?.let(onOpenPlace) },
            fitKey = pins.map { it.place.placeId }.toSet()
        )
    }

}

/** 一覧の行の頭に、種類のアイコンの代わりに出す、そのとき撮った写真 */
@Composable
internal fun HitPhoto(photo: LinkedPhoto, onClick: () -> Unit) {
    AsyncPhoto(
        photo.uri, sizePx = 192,
        modifier = Modifier.size(56.dp).clip(MaterialTheme.shapes.small).clickable(onClickLabel = "写真を大きく見る", role = Role.Button, onClick = onClick),
        contentDescription = "このときの写真"
    )
}

/** 順位の番号（地図の印の番号と同じ） */
@Composable
internal fun RankNumber(number: Int, color: Color, contentColor: Color) {
    Box(Modifier.size(32.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        Text("$number", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = contentColor)
    }
}

/** 1位と比べた長さの棒（数字は行に書いてあるので、読み上げない） */
@Composable
internal fun RankBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest).clearAndSetSemantics {}) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}
