package com.harugon.trode.ui.screens.replay

import com.harugon.trode.R
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.ui.theme.rememberAnimationsDisabled
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.TurnLeft
import androidx.compose.material.icons.filled.TurnRight
import androidx.compose.material.icons.filled.UTurnRight
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.trode.ui.DayReplay
import com.harugon.trode.ui.ReplaySpeed
import com.harugon.trode.ui.components.MAP_CONTROL_HEIGHT
import com.harugon.trode.ui.components.mapControlButtonColors
import com.harugon.trode.ui.components.mapControlButtonElevation
import com.harugon.trode.ui.components.mapControlContainerColor
import com.harugon.trode.ui.replay.DayReplayState
import com.harugon.trode.ui.replay.ReplayGuidance
import com.harugon.trode.ui.replay.ReplayGuide
import com.harugon.trode.ui.replay.ReplayRouteStyle
import com.harugon.trode.ui.replay.ReplayViewMode
import com.harugon.trode.ui.screens.DayReplayControls
import com.harugon.trode.ui.theme.AppMotion
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 1日のリプレイの再生専用画面で、全画面の地図に重ねるもの
 *
 * - 上: 1行に［×］［日付］……［見せ方 ▾］（全体・2D・ナビ・シネマ）［⋯］（線を描いていく・自動ズーム）
 * - 右上: 指で地図を動かしたあとの「追尾に戻る」（全体の見せ方では「全体に戻る」、縮尺だけなら「自動ズームに戻る」）
 * - 下: 再生の操作カード（再生に要るものだけ）
 *
 * 上と下で地図が隠れる高さを測って [onInsetsChanged] で知らせる（カメラは隠れていない部分に印を置く）。
 *
 * @param topPadding ステータスバーの高さ
 * @param bottomPadding ナビゲーションバーの高さ
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ReplayMapContent(
    state: DayReplayState,
    replay: DayReplay,
    date: LocalDate?,
    topPadding: Dp,
    bottomPadding: Dp,
    onClose: () -> Unit,
    onSelectMode: (ReplayViewMode) -> Unit,
    onAutoZoomChange: (Boolean) -> Unit,
    onInsetsChanged: (top: Dp, bottom: Dp) -> Unit,
    modifier: Modifier = Modifier,
    onSpeedChange: (ReplaySpeed) -> Unit = { state.speed = it },
    onRouteStyleChange: (ReplayRouteStyle) -> Unit = { state.routeStyle = it }
) {
    val density = LocalDensity.current
    // 端末でアニメーションを止めていたら、シネマの演出を控える（リプレイそのものは使える）
    val animationsOff = rememberAnimationsDisabled()
    LaunchedEffect(animationsOff) { state.reduceMotion = animationsOff }
    // 開いたときに、上と下から少しだけ滑らせて出す
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    val enter = fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
        slideInVertically(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { -it / AppMotion.SLIDE_FRACTION }
    val enterBottom = fadeIn(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) +
        slideInVertically(tween(AppMotion.ENTER_MS, easing = AppMotion.EaseOut)) { it / AppMotion.SLIDE_FRACTION }
    // 上と下の隠れる高さ（片方が変わったときも、もう片方と一緒に知らせる）
    val insets = remember { MeasuredInsets() }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
        ) {
            // 見出しの高さだけを測る（「追尾に戻る」を出し入れしても、印の位置は動かさない）
            HeaderArea(
                shown = shown,
                enter = enter,
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged {
                        insets.top = with(density) { it.height.toDp() }
                        onInsetsChanged(insets.top, insets.bottom)
                    }
                    .padding(top = topPadding)
            ) {
                ReplayHeader(
                    date = date,
                    mode = state.viewMode,
                    onClose = onClose,
                    onSelectMode = onSelectMode,
                    options = {
                        ReplayOptionsMenu(
                            routeStyle = state.routeStyle,
                            cinematic = state.viewMode == ReplayViewMode.CINEMATIC,
                            onRouteStyleChange = onRouteStyleChange,
                            // 自動ズームは追う見せ方のときだけ
                            autoZoom = if (state.viewMode.follows) state.autoZoom else null,
                            manualZoom = state.manualZoom,
                            onAutoZoomChange = onAutoZoomChange
                        )
                    }
                )
            }
            // ナビで追っている間は、次の曲がり角か着く場所までの距離を出す
            if (state.viewMode == ReplayViewMode.NAVIGATION && state.following) GuidanceChip(state, replay)
            // 指で地図を動かしたら、追尾（全体）に戻すボタンを出す
            // 指で縮尺だけを変えたときも（自動ズームのまま追っているなら）、自動の縮尺に戻すボタンを出す
            val zoomedByHand = state.viewMode.follows && state.autoZoom && state.manualZoom
            ReturnToFollowArea(
                visible = !state.following || zoomedByHand,
                mode = state.viewMode,
                zoomOnly = state.following && zoomedByHand,
                onClick = state::returnToFollow
            )
        }

        AnimatedVisibility(
            visibleState = shown,
            enter = enterBottom,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged {
                    insets.bottom = with(density) { it.height.toDp() }
                    onInsetsChanged(insets.top, insets.bottom)
                }
        ) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            DayReplayControls(
                state = state,
                replay = replay,
                onClose = null,
                onSpeedChange = onSpeedChange,
                // 横に広い画面でも、操作カードは読みやすい幅にとどめる
                modifier = Modifier
                    .padding(bottom = bottomPadding)
                    .wrapCardWidth()
            )
            }
        }
    }
}

/**
 * 見出しの枠（Column の中で AnimatedVisibility を Column 用のものと取り違えないよう、関数に分ける）
 */
@Composable
private fun HeaderArea(
    shown: MutableTransitionState<Boolean>,
    enter: EnterTransition,
    modifier: Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier = modifier) {
        AnimatedVisibility(visibleState = shown, enter = enter) { content() }
    }
}

/**
 * ナビの案内（次の曲がり角・着く場所までの距離。移動中だけ）
 *
 * 時刻は毎フレーム変わるので、出す文が変わったときだけ組み立て直す。
 */
@Composable
private fun GuidanceChip(state: DayReplayState, replay: DayReplay) {
    val guide = remember(replay) { ReplayGuide(replay.items) }
    val guidance by remember(state, replay, guide) {
        derivedStateOf { if (state.isEnded(replay)) null else state.frame(replay)?.let(guide::at) }
    }
    val g = guidance ?: return
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = CircleShape,
        shadowElevation = HEADER_ELEVATION,
        modifier = Modifier.padding(horizontal = 12.dp).testTag(REPLAY_GUIDANCE_TAG)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
        ) {
            Icon(g.kind.icon, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(8.dp))
            Text(g.text, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val ReplayGuidance.Kind.icon: ImageVector
    get() = when (this) {
        ReplayGuidance.Kind.LEFT -> Icons.Default.TurnLeft
        ReplayGuidance.Kind.RIGHT -> Icons.Default.TurnRight
        ReplayGuidance.Kind.U_TURN -> Icons.Default.UTurnRight
        ReplayGuidance.Kind.ARRIVE -> Icons.Default.Place
    }

internal const val REPLAY_GUIDANCE_TAG = "replay_guidance"

/** 「追尾に戻る」を右上に出し入れする枠 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReturnToFollowArea(visible: Boolean, mode: ReplayViewMode, zoomOnly: Boolean, onClick: () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = visible,
            enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 8.dp)
        ) {
            ReturnToFollowButton(mode = mode, zoomOnly = zoomOnly, onClick = onClick)
        }
    }
}

/** 測った隠れる高さ（組み立て直しても保つ。描き直しには使わないので状態にしない） */
private class MeasuredInsets {
    var top: Dp = 0.dp
    var bottom: Dp = 0.dp
}

/** 操作カードの幅の上限（タブレットや横向きで横に伸びすぎない） */
private fun Modifier.wrapCardWidth(): Modifier = this.then(Modifier.widthIn(max = CONTROLS_MAX_WIDTH))

private val CONTROLS_MAX_WIDTH = 560.dp

/**
 * 再生専用画面の見出し: ［×］［日付］ …… ［見せ方 ▾］［⋯］
 *
 * 部品はすべて同じ高さ・同じ面（白い面＋薄い影・丸い端）にして1行に並べる。
 * 見せ方は4つを並べず、今の見せ方だけをチップで見せ、押すと説明つきの一覧から選ぶ。
 * 狭い画面・大きな文字では、日付を短い書き方（12/8(火)）にして1行に収める。
 */
@Composable
private fun ReplayHeader(
    date: LocalDate?,
    mode: ReplayViewMode,
    onClose: () -> Unit,
    onSelectMode: (ReplayViewMode) -> Unit,
    options: @Composable () -> Unit
) {
    val dateText = remember(date) { date?.format(DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale())) }
    // 入りきらない（狭い画面・大きな文字）ときは「12/8(火)」の短い書き方にする（それでも入らなければ省略する）
    val shortDateText = remember(date) { date?.format(DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d), textLocale())) }
    var compactDate by remember(date) { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HEADER_GAP),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // 左の組（閉じる・日付）が残りの幅をすべて使い、右の組（見せ方・⋯）を右端に寄せる
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(HEADER_GAP),
            modifier = Modifier.weight(1f)
        ) {
            HeaderIconButton(icon = Icons.Default.Close, description = txt(R.string.close_replay), onClick = onClose)
            if (dateText != null) {
                HeaderSurface(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = if (compactDate) shortDateText ?: dateText else dateText,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        onTextLayout = { if (it.hasVisualOverflow && !compactDate) compactDate = true },
                        modifier = Modifier
                            .padding(horizontal = 14.dp)
                            .semantics { heading(); contentDescription = txt(R.string.replay_of, dateText) }
                    )
                }
            }
        }
        ReplayModeSelector(mode = mode, onSelectMode = onSelectMode)
        options()
    }
}

/** 見出しの部品の面（高さをそろえ、端は丸く。押せるものは [onClick] を渡す） */
@Composable
private fun HeaderSurface(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val inner: @Composable () -> Unit = {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.height(MAP_CONTROL_HEIGHT)) { content() }
    }
    if (onClick != null) {
        Surface(
            onClick = onClick,
            color = mapControlContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = CircleShape,
            shadowElevation = HEADER_ELEVATION,
            modifier = modifier,
            content = inner
        )
    } else {
        Surface(
            color = mapControlContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = CircleShape,
            shadowElevation = HEADER_ELEVATION,
            modifier = modifier,
            content = inner
        )
    }
}

/** 見出しの丸いアイコンのボタン（閉じる・⋯） */
@Composable
private fun HeaderIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    HeaderSurface(onClick = onClick, modifier = Modifier.size(MAP_CONTROL_HEIGHT)) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(20.dp))
    }
}

/**
 * 見せ方の切り替え（全体・2D・ナビ・シネマ）: 今の見せ方を出すチップと、説明つきの一覧
 */
@Composable
private fun ReplayModeSelector(mode: ReplayViewMode, onSelectMode: (ReplayViewMode) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderSurface(
            onClick = { open = true },
            modifier = Modifier
                .testTag(REPLAY_MODE_SELECTOR_TAG)
                .semantics { contentDescription = txt(R.string.view); stateDescription = mode.label }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp, end = 8.dp)
            ) {
                Icon(mode.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(mode.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ReplayViewMode.entries.forEach { m ->
                DropdownMenuItem(
                    leadingIcon = { Icon(m.icon, contentDescription = null) },
                    text = {
                        Column {
                            Text(m.label, style = MaterialTheme.typography.bodyMedium)
                            Text(m.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    trailingIcon = {
                        if (m == mode) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    onClick = {
                        open = false
                        onSelectMode(m)
                    },
                    modifier = Modifier
                        .widthIn(min = 240.dp)
                        .semantics {
                            contentDescription = txt(R.string.label_colon_description, m.label, m.description)
                            selected = m == mode
                        }
                )
            }
        }
    }
}

/** 見せ方のアイコン */
private val ReplayViewMode.icon: ImageVector
    get() = when (this) {
        ReplayViewMode.OVERVIEW -> Icons.Default.ZoomOutMap
        ReplayViewMode.FOLLOW_2D -> Icons.Default.MyLocation
        ReplayViewMode.NAVIGATION -> Icons.Default.Navigation
        ReplayViewMode.CINEMATIC -> Icons.Default.Movie
    }

/** 見出しの部品どうしの間 */
private val HEADER_GAP = 8.dp

/** 見出しの部品の影（地図の上でうっすら浮かせる程度） */
private val HEADER_ELEVATION = 2.dp

/** UI テストで見せ方の切り替えを見つける印 */
internal const val REPLAY_MODE_SELECTOR_TAG = "replay_mode_selector"

/**
 * 指で地図を動かしたあと、印の追尾（全体の見せ方では全体）に戻すボタン
 *
 * @param zoomOnly 追尾はしたまま縮尺だけを指で変えたとき（「自動ズームに戻る」にする）
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReturnToFollowButton(mode: ReplayViewMode, zoomOnly: Boolean, onClick: () -> Unit) {
    val label = when {
        zoomOnly -> txt(R.string.back_to_auto_zoom)
        mode.follows -> txt(R.string.back_to_following)
        else -> txt(R.string.back_to_the_whole_day)
    }
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        colors = mapControlButtonColors(),
        elevation = mapControlButtonElevation(),
        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.ExtraSmallContainerHeight, hasStartIcon = true),
        modifier = Modifier.heightIn(min = MAP_CONTROL_HEIGHT)
    ) {
        Icon(
            imageVector = if (mode.follows) Icons.Default.MyLocation else Icons.Default.ZoomOutMap,
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.ExtraSmallIconSize)
        )
        Spacer(modifier = Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.ExtraSmallContainerHeight)))
        Text(text = label, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * 「⋯」の再生オプション（経路の描き方・自動ズーム）
 *
 * 一度決めればしばらく触らないものなので、再生の操作カードには置かずメニューにしまう（選んだものは覚えておく）。
 * 押しても閉じず、その場でスイッチが切り替わるのを見せる。
 *
 * @param cinematic シネマで見ているか（シネマは描き方によらず、通った経路を明るく、これから進む経路を薄く描くので、
 *   「線を描いていく」は効かない。選べないようにして、そのことを添える）
 * @param autoZoom 自動ズームのオン・オフ（追う見せ方でないときは null で、項目を出さない）
 * @param manualZoom 指で縮尺を変えて、自動ズームを止めているか
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReplayOptionsMenu(
    routeStyle: ReplayRouteStyle,
    cinematic: Boolean,
    onRouteStyleChange: (ReplayRouteStyle) -> Unit,
    autoZoom: Boolean?,
    manualZoom: Boolean,
    onAutoZoomChange: (Boolean) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderIconButton(icon = Icons.Default.MoreVert, description = txt(R.string.playback_options), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // オフは「先を明るく」（1日の経路をすべて出し、これから進む先を明るく）、オンは通った経路だけを描いていく
            val trail = routeStyle == ReplayRouteStyle.TRAIL
            OptionSwitchItem(
                label = txt(R.string.draw_the_line_as_you_go),
                supporting = if (cinematic) txt(R.string.in_cinema_the_route_already_taken_is) else null,
                // 説明は読み上げにだけ添える（画面に出すと、オフのときの描き方をスイッチの意味と取り違えやすい）。
                // シネマでは描き方が効かないので、今の描き方の説明は読まない（画面の説明を読む）
                stateText = if (cinematic) null else (if (trail) ReplayRouteStyle.TRAIL else ReplayRouteStyle.AHEAD).description,
                checked = trail,
                enabled = !cinematic,
                onChange = { onRouteStyleChange(if (it) ReplayRouteStyle.TRAIL else ReplayRouteStyle.AHEAD) }
            )
            if (autoZoom != null) {
                val effective = autoZoom && !manualZoom
                OptionSwitchItem(
                    label = txt(R.string.auto_zoom),
                    supporting = if (autoZoom && manualZoom) txt(R.string.zoomed_by_hand) else null,
                    checked = effective,
                    onChange = onAutoZoomChange
                )
            }
        }
    }
}

/** メニューの中のスイッチ1つ（行のどこを押しても切り替わり、読み上げでは1つのスイッチとして読む） */
@Composable
private fun OptionSwitchItem(
    label: String,
    supporting: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    stateText: String? = null,
    enabled: Boolean = true
) {
    DropdownMenuItem(
        enabled = enabled,
        text = {
            Column {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                if (supporting != null) {
                    Text(supporting, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        trailingIcon = { Switch(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.scale(0.8f)) },
        onClick = { onChange(!checked) },
        modifier = Modifier
            .widthIn(min = 240.dp)
            .semantics {
                role = Role.Switch
                toggleableState = ToggleableState(checked)
                if (stateText != null) stateDescription = stateText
            }
    )
}
