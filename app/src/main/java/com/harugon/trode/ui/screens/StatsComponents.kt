package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.PlaceLook
import com.harugon.trode.ui.theme.iconOn

// 統計画面（日・週・月・年）・1日のサマリー・場所の詳細で共通の部品: カード・見出し・内訳の帯・順位つきの場所の行・空の状態

/**
 * 統計の項目をまとめるカード（UI の基準どおり、背景より一段濃い surfaceContainerLow）
 */
@Composable
internal fun StatsCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        // Expressive: 普通のカードより一段丸い角
        shape = MaterialTheme.shapes.largeIncreased,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        content = content
    )
}

/**
 * いちばん大事な合計を目立たせるカード（primaryContainer。統計の合計・場所の詳細のまとめ）
 *
 * 中の文字とアイコンは onPrimaryContainer になる（contentColor）。1画面に1枚だけ使う。
 */
@Composable
internal fun StatsHeroCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        // Expressive: いちばん目立たせるカードは、ほかのカードよりさらに丸くする
        shape = MaterialTheme.shapes.extraLargeIncreased,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        content = content
    )
}

/** 合計のカードの小さな見出し（アイコンと名前） */
@Composable
internal fun StatLabel(icon: ImageVector, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, style = MaterialTheme.typography.labelLarge)
    }
}

/** 合計のカードの値（見出しと値を1つの項目として読む。[spokenLabel] は、見出しを短くしたときの読み上げの言葉） */
@Composable
internal fun StatItem(
    value: String,
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    spokenLabel: String = label
) {
    Column(modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$spokenLabel $value" }) {
        StatLabel(icon = icon, label = label)
        Spacer(modifier = Modifier.height(2.dp))
        Text(text = value, style = MaterialTheme.typography.titleLarge, maxLines = 1)
    }
}

/** 統計の区切りの見出し（読み上げでは見出しとして扱い、見出しの間を移れるようにする） */
@Composable
internal fun StatsSectionHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null) {
    Column(
        modifier = modifier
            .padding(top = 8.dp)
            .semantics(mergeDescendants = true) { heading() }
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        subtitle?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * 内訳の帯の1区切り
 *
 * @property weight 大きさ（時間・距離など。合計に対する割合で幅を決める）
 */
@Immutable
internal data class ShareSegment(val color: Color, val weight: Float)

/**
 * 内訳の帯（滞在・移動手段などの割合を、色の区切りで1本に並べる）
 *
 * 色だけでは伝わらないので、帯は飾りとして読み上げず、同じ内訳を文字の行や凡例でも出す。
 * ごく小さい区切りも細い線として見えるよう、幅の割合に下限を付ける。
 */
@Composable
internal fun ActivityShareBar(segments: List<ShareSegment>, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val shown = segments.filter { it.weight > 0f }
    val total = shown.sumOf { it.weight.toDouble() }.toFloat()
    if (total <= 0f) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            // 帯の形そのものが意味を持つ細い部品なので、角は段階ではなく丸くする（UI の基準の例外）
            .clip(CircleShape)
            .clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        shown.forEach { segment ->
            Box(
                modifier = Modifier
                    .weight((segment.weight / total).coerceAtLeast(MIN_SHARE))
                    .fillMaxHeight()
                    .background(segment.color)
            )
        }
    }
}

/** 内訳の帯で、1つの区切りに最低限取る幅の割合 */
private const val MIN_SHARE = 0.015f

/**
 * 順位つきの場所の行（訪問した場所・よく行く場所・期間によく滞在した場所で共通）
 *
 * 1位は塗りつぶした印にして目立たせ、名前の下に1位との比べた長さを細い棒で出す。
 * 場所が決まっていない滞在の行（[onClick] が null）は、タップできないので「>」を出さない。
 *
 * @param share 1位を1としたときの長さ（0〜1）
 * @param supporting 名前の下の補足（訪問回数など）
 * @param trailing 右端の値（滞在時間など）
 * @param look 場所の見た目の種類（順位の印と棒の色）
 */
@Composable
internal fun StatsPlaceRow(
    rank: Int,
    name: String,
    share: Float,
    trailing: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    look: PlaceLook = PlaceLook.PLACE
) {
    val visit = placeStyle(look)
    val first = rank == 1
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clickable(onClickLabel = txt(R.string.open_place_details), role = Role.Button, onClick = onClick)
                else Modifier
            )
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(txt(R.string.rank_number, rank), name, supporting, trailing).joinToString(txt(R.string.list_separator))
            },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 順位の印
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(if (first) visit.solid else visit.containerColor()),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = rank.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = if (first) iconOn(visit.solid) else visit.contentColor(),
                textAlign = TextAlign.Center
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (first) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            supporting?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            ShareMeter(share = share, color = visit.color, track = visit.containerColor())
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = trailing,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        if (onClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** 1位と比べた長さの細い棒（帯と同じく飾りなので読み上げない） */
@Composable
internal fun ShareMeter(share: Float, color: Color, track: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(track)
            .clearAndSetSemantics { }
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(share.coerceIn(0.02f, 1f))
                .fillMaxHeight()
                .clip(CircleShape)
                .background(color)
        )
    }
}

/** 統計のカードの中の空の状態（アイコンと、何が貯まると出るかの説明） */
@Composable
internal fun StatsEmpty(icon: ImageVector, text: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(32.dp)
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}
