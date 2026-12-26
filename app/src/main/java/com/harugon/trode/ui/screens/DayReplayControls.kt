package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Today
import androidx.compose.material.icons.filled.Replay
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.replay.ReplayStats
import com.harugon.trode.ui.replay.ReplayStatsFrame
import kotlin.math.roundToInt
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 再生している間、フレームごとに時刻を進める
 *
 * 再生の位置は Double で持って足していく（時刻のミリ秒に丸めてから戻すと、速い倍率で少しずつ遅れる）。
 * 外から時刻を変えた（シークした・記録が増えて作り直した・速さを変えた）ときは、その時刻から求め直す。
 * 画面が隠れてフレームが止まっていた間の時間は進めない（戻ったときに飛ばさない）。
 */
@Composable
fun DayReplayTicker(state: DayReplayState, replay: DayReplay?) {
    val current by rememberUpdatedState(replay)
    LaunchedEffect(state, state.playing, replay != null) {
        if (!state.playing || current == null) return@LaunchedEffect
        var lastFrame = withFrameMillis { it }
        var lastReplay = current
        var lastTime = state.time
        var progress = lastReplay?.progressOf(state.time ?: 0L) ?: 0.0
        while (true) {
            val now = withFrameMillis { it }
            // 一時停止・閉じたフレームでは進めない（この効果が取り消されるより先に、フレームの処理が走ることがある）
            if (!state.playing) break
            val dt = (now - lastFrame).coerceIn(0L, MAX_FRAME_STEP_MS)
            lastFrame = now
            val r = current ?: break
            // シークのつまみを動かしている間は進めない（離したら、その位置から続ける）
            if (state.seeking) continue
            if (r !== lastReplay || state.time != lastTime) {
                progress = r.progressOf(state.time ?: r.startTime)
                lastReplay = r
            }
            progress += dt
            if (progress >= r.totalPlayMs) {
                state.time = r.endTime
                state.playing = false
                break
            }
            val t = r.timeAt(progress)
            state.time = t
            lastTime = t
        }
    }
}

/** 1フレームで進める最長の時間（画面が隠れていた・重い処理で止まっていた間を飛ばさない） */
private const val MAX_FRAME_STEP_MS = 100L

/**
 * 1日のリプレイの操作バー（再生・一時停止、時刻と今の区間、速さ、閉じる、シーク）
 *
 * Expressive: 再生ボタンは大きめにし、再生中は丸から角丸の四角へ形を変える（押している間はさらに締まる）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DayReplayControls(
    state: DayReplayState,
    replay: DayReplay,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onSpeedChange: (ReplaySpeed) -> Unit = { state.speed = it }
) {
    val zone = LocalAppClock.current.zone()
    val timeFormat = remember(zone) { SimpleDateFormat("H:mm", Locale.JAPANESE).inZone(zone) }
    val frame = state.frame(replay)
    val progress = frame?.let { (replay.progressOf(it.time) / replay.totalPlayMs).toFloat() } ?: 0f
    val finished = frame != null && !state.playing && frame.time >= replay.endTime
    val stats = remember(replay) { ReplayStats(replay.items) }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(CARD_CORNER)
    ) {
        // 右だけ余白を狭くする（速さのボタンは内側に余白を持つので、見た目の余白は左とそろう）
        Column(modifier = Modifier.padding(start = CARD_PADDING, end = CARD_PADDING_END, top = CARD_PADDING, bottom = CARD_PADDING)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val playSize = IconButtonDefaults.mediumContainerSize()
                // 止まっているときは丸（高さの半分）、再生中は角丸の四角
                val corner by animateDpAsState(
                    targetValue = if (state.playing) PLAYING_CORNER else playSize.height / 2,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "playCorner"
                )
                FilledIconButton(
                    onClick = { state.toggle(replay) },
                    shapes = IconButtonDefaults.shapes(
                        shape = RoundedCornerShape(corner),
                        pressedShape = RoundedCornerShape(PRESSED_CORNER)
                    ),
                    modifier = Modifier.size(playSize)
                ) {
                    Icon(
                        modifier = Modifier.size(IconButtonDefaults.mediumIconSize),
                        imageVector = when {
                            state.playing -> Icons.Default.Pause
                            finished -> Icons.Default.Replay
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = when {
                            state.playing -> "一時停止"
                            finished -> "最初から再生"
                            else -> "再生"
                        }
                    )
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = frame?.let { timeFormat.format(Date(it.time)) } ?: "",
                        style = MaterialTheme.typography.titleLargeEmphasized
                    )
                    Text(
                        text = frame?.let { replayLabel(it.item) } ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // 速さは段階が多いので、押すたびに回すのではなく一覧から選ぶ
                Box {
                    var speedMenu by remember { mutableStateOf(false) }
                    TextButton(
                        onClick = { speedMenu = true },
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.semantics {
                            contentDescription = "再生の速さ"
                            stateDescription = "移動を${state.speed.label}で再生"
                        }
                    ) {
                        Text(state.speed.label)
                    }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        ReplaySpeed.entries.forEach { speed ->
                            DropdownMenuItem(
                                text = { Text(speed.label) },
                                onClick = {
                                    speedMenu = false
                                    onSpeedChange(speed)
                                },
                                leadingIcon = {
                                    if (speed == state.speed) Icon(Icons.Default.Check, contentDescription = "選択中")
                                    else Spacer(Modifier.size(24.dp))
                                }
                            )
                        }
                    }
                }
                // 再生専用画面では閉じるボタンを見出しに置くので、カードには出さない
                if (onClose != null) {
                    IconButton(onClick = onClose, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.Close, contentDescription = "リプレイを閉じる", modifier = Modifier.size(20.dp))
                    }
                }
            }
            frame?.let { ReplayStatsRow(stats.at(it.item, it.time), it.item) }
            val haptic = LocalHapticFeedback.current
            Slider(
                value = progress,
                onValueChange = { f ->
                    state.seeking = true
                    val before = state.time
                    val next = replay.timeAt(f.toDouble() * replay.totalPlayMs)
                    state.time = next
                    // 滞在・移動の境目をまたぐたびに軽く刻む（どこで区間が変わるか、指で分かる）
                    if (replay.crossesItem(before, next)) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                },
                onValueChangeFinished = { state.seeking = false },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = CARD_PADDING - CARD_PADDING_END)
                    .semantics {
                        contentDescription = "再生の位置"
                        frame?.let { stateDescription = "${timeFormat.format(Date(it.time))}・${replayLabel(it.item)}" }
                    }
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = CARD_PADDING - CARD_PADDING_END),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(timeFormat.format(Date(replay.startTime)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("滞在は早送り", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(timeFormat.format(Date(replay.endTime)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 操作カードの角の丸さ（Shapes.extraLargeIncreased と同じ段階）
 *
 * 中の部品と同心になるよう、カードの角の丸さ = 中の角の丸さ + 余白 にそろえる
 * （再生中の再生ボタンの角 [PLAYING_CORNER] は、カードの角から余白を引いたもの）
 */
private val CARD_CORNER = 32.dp

/** 操作カードの内側の余白（上・左・下） */
private val CARD_PADDING = 16.dp

/** 操作カードの内側の右の余白（速さのボタンが内側に余白を持つ分だけ狭い） */
private val CARD_PADDING_END = 8.dp

/** 再生中の再生ボタンの角の丸さ（カードの角と同心） */
private val PLAYING_CORNER = CARD_CORNER - CARD_PADDING

/** 再生ボタンを押している間の角の丸さ */
private val PRESSED_CORNER = 12.dp

/**
 * 地図に重ねる「この日を再生」ボタン
 *
 * 画面でいちばん押してほしいボタンなので、土の色（primary）で塗る。まわりの白い丸いボタン（全画面など）とは形と色で見分けられる。
 */
@Composable
fun DayReplayMapButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        elevation = ButtonDefaults.elevatedButtonElevation(),
        contentPadding = PaddingValues(start = 14.dp, end = 18.dp),
        modifier = modifier
            .padding(8.dp)
            .height(48.dp)
    ) {
        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(22.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("再生", style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { contentDescription = "この日を再生" })
    }
}

/** 今の区間の説明（滞在先の名前・移動の手段・記録なし。距離は下の数字の行に出す） */
internal fun replayLabel(item: TimelineItem): String = when (item.kind) {
    TimelineItem.Kind.VISIT -> item.placeName ?: "滞在"
    TimelineItem.Kind.TRIP -> "${item.tripTitle}で移動中"
    TimelineItem.Kind.GAP -> "記録なし"
}

/**
 * 再生中の数字の行（3つ並べる）
 *
 * - 移動中: 今の速さ・この移動で進んだ距離・今日ここまでに移動した距離
 * - 滞在中: 着いてからの時間・何か所目か・今日ここまでに移動した距離
 * - 記録なし: 今日ここまでに移動した距離だけ
 *
 * 数字は省略しない。幅の狭い画面・大きな文字で1行に収まらなければ、入らない分を次の行へ送る。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplayStatsRow(stats: ReplayStatsFrame, item: TimelineItem) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(end = CARD_PADDING - CARD_PADDING_END, top = 12.dp)
    ) {
        when (item.kind) {
            TimelineItem.Kind.TRIP -> {
                ReplayStat(
                    icon = Icons.Default.Speed,
                    value = stats.speedKmh?.let { "${it.roundToInt()} km/h" } ?: "—",
                    caption = "速さ"
                )
                ReplayStat(
                    icon = Icons.Default.Route,
                    value = progressText(stats.tripDoneMeters ?: 0.0, stats.tripTotalMeters ?: 0.0),
                    caption = "この移動"
                )
            }
            TimelineItem.Kind.VISIT -> {
                ReplayStat(
                    icon = Icons.Default.Schedule,
                    value = UiFormats.duration(stats.visitElapsedMs ?: 0L, underMinute = "0分"),
                    caption = "${UiFormats.duration(stats.visitTotalMs ?: 0L, underMinute = "1分未満")}中"
                )
                ReplayStat(
                    icon = Icons.Default.Place,
                    value = stats.visitIndex?.let { "${it}か所目" } ?: "—",
                    caption = "全${stats.visitCount}か所"
                )
            }
            TimelineItem.Kind.GAP -> Unit
        }
        ReplayStat(
            icon = Icons.Default.Today,
            value = progressText(stats.dayDoneMeters, stats.dayTotalMeters),
            // 過去の日を再生していても読み違えないよう「今日」とは書かない
            caption = "この日の移動"
        )
    }
}

/**
 * 進んだ距離と全体（例: 1.2 / 3.4km。全体が 1km 未満なら 350 / 800m）
 *
 * 分子は全体の表示と同じ丸め方にし、全体を超えないようにする（800.8m のとき「801 / 800m」にしない）
 */
internal fun progressText(done: Double, total: Double): String {
    val shown = done.coerceIn(0.0, total)
    if (total < 1000) return "${shown.toInt()} / ${UiFormats.distance(total)}"
    return String.format(Locale.US, "%.1f / %s", shown / 1000, UiFormats.distance(total))
}

/** 数字1つ（アイコン・値・説明）。値は省略せず、幅いっぱいなら折り返す */
@Composable
private fun ReplayStat(icon: ImageVector, value: String, caption: String, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.semantics(mergeDescendants = true) {}
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(end = 6.dp)
                .size(18.dp)
        )
        Column {
            Text(value, style = MaterialTheme.typography.titleSmall)
            Text(caption, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

