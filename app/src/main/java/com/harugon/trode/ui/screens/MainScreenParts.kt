package com.harugon.trode.ui.screens

import com.harugon.trode.service.RecordingPermissions
import com.harugon.trode.ui.components.AppLoadingIndicator
import com.harugon.trode.service.RecordingStatus
import com.harugon.trode.ui.components.icon
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.today
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// メイン画面の部品: 日付の切り替え・権限の案内・記録がないとき・位置取得の警告

/**
 * 日付の上に小さく出す言葉（今日・昨日・N日前。1週間より前は年）
 *
 * [today] は時計の今日。タイムゾーンが変わった直後などで、表示中の日が時計の今日より先になったときは年を出す。
 */
internal fun dateBarLabel(date: LocalDate, isToday: Boolean, today: LocalDate): String {
    if (isToday) return "今日"
    val days = java.time.temporal.ChronoUnit.DAYS.between(date, today)
    return when (days) {
        1L -> "昨日"
        in 2L..6L -> "${days}日前"
        else -> "${date.year}年"
    }
}

private val spokenDateFormat = DateTimeFormatter.ofPattern("yyyy年M月d日(E)", Locale.JAPANESE)

private val fullDateFormat = DateTimeFormatter.ofPattern("M月d日(E)", Locale.JAPANESE)
private val shortDateFormat = DateTimeFormatter.ofPattern("M/d(E)", Locale.JAPANESE)
private val dayOnlyFormat = DateTimeFormatter.ofPattern("M/d", Locale.JAPANESE)

/**
 * 日付を、幅 [room] に収まる書き方にする（12月22日(火) → 12/22(火) → 12/22）
 *
 * 長い書き方のために文字を小さくしすぎないよう、読みやすい大きさで入らなければ短い書き方にする。
 *
 * @param readable 読みやすい大きさ（titleMedium）での文字の幅
 * @param smallest いちばん小さくしたとき（titleSmall）の文字の幅
 */
internal fun dateBarText(date: LocalDate, room: Float, readable: (String) -> Float, smallest: (String) -> Float): String {
    val full = fullDateFormat.format(date)
    if (readable(full) <= room) return full
    val short = shortDateFormat.format(date)
    return if (smallest(short) <= room) short else dayOnlyFormat.format(date)
}

/** 日付の帯の高さ（どの日でも同じにする。文字を大きくしているときだけ、これより高くなる） */
private val DATE_BAR_HEIGHT = 64.dp

/** 日付の帯の角の丸さ（端が半円になる） */
private val DATE_BAR_RADIUS = DATE_BAR_HEIGHT / 2

/** 日付の帯の左右の外側の余白 */
private val DATE_BAR_MARGIN = 8.dp

/**
 * 地図に重ねるタイムラインのシートの、上の角の丸さ
 *
 * すぐ内側に日付の帯があるので、帯の丸さに間の余白を足す（カーブに沿った間隔が、角で詰まったり空いたりしない）
 */
internal val TIMELINE_SHEET_RADIUS = DATE_BAR_RADIUS + DATE_BAR_MARGIN

/** 日付の上の小さな言葉を、日付の行に寄せる量（どちらの行にも上下に空きがあるので、並べるだけでは離れて見える） */
private val DATE_LABEL_TUCK = 4.sp

/** 日付の帯の内側の余白（端の丸みが大きいので、角のカーブに文字やアイコンが近づかないように広く取る） */
private val DATE_BAR_START = 24.dp
private val DATE_BAR_END = 8.dp

/** 日付の部分を左右にスワイプして前後の日へ移る距離 */
private val DAY_SWIPE_THRESHOLD = 48.dp

/** 日付を払っている間の見た目の動き */
internal object DaySwipe {
    /** 移れる距離を越えた分は、この割合しか動かさない（ほかのボタンに重なるほど動かさない） */
    private const val OVERSHOOT = 0.3f

    /** 移れない向き（今日より先）は、この割合しか動かさない（引っぱれるが戻ってくる） */
    private const val BLOCKED = 0.2f

    /** 指の移動量 [dragged] から、日付を動かす量を決める */
    fun offsetFor(dragged: Float, threshold: Float, movable: Boolean): Float {
        if (!movable) return dragged * BLOCKED
        val distance = abs(dragged)
        val shown = if (distance <= threshold) distance else threshold + (distance - threshold) * OVERSHOOT
        return shown * sign(dragged)
    }
}

/**
 * 小さな言葉（「今日」など）と、その下の日付
 *
 * 日付の下にも言葉と同じ高さを空けて、日付の行を全体の上下の真ん中に置く（言葉の分だけ日付が下がって、横のボタンとずれないように）。
 * [content] は、言葉・日付の順に2つ置く。
 */
@Composable
private fun DateWithLabel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val (label, date) = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val above = label.height - DATE_LABEL_TUCK.roundToPx()
        val height = constraints.constrainHeight(date.height + above * 2)
        layout(constraints.constrainWidth(maxOf(label.width, date.width)), height) {
            val dateTop = (height - date.height) / 2
            label.placeRelative(0, dateTop - above)
            date.placeRelative(0, dateTop)
        }
    }
}

/**
 * 日付の切り替え（日付・前後の日・今日に戻る・検索・その他のメニュー）
 *
 * - 日付をタップするとカレンダー、左右にスワイプすると前後の日（左へ払うと翌日。ボタンと同じく今日より先へは進まない）
 * - 今日以外を表示しているときは「今日に戻る」ボタンを出す
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ModernDateSelector(
    selectedDate: LocalDate,
    isToday: Boolean,
    onPreviousDay: () -> Unit,
    onNextDay: () -> Unit,
    onOpenDatePicker: () -> Unit,
    onToday: () -> Unit,
    showMoreMenu: Boolean,
    onMoreMenuToggle: () -> Unit,
    onSearch: () -> Unit = {},
    // ほかの画面から開いた日のときの、その画面へ戻る操作（検索はメニューに移す）
    onBack: (() -> Unit)? = null,
    // この日を再生する（再生するものがなければ null）
    onReplay: (() -> Unit)? = null,
    // この日のメモを書く
    onDayNote: (() -> Unit)? = null,
    // この日の確認候補を見て、まとめて確かめる
    onReview: (() -> Unit)? = null,
    onEditHistory: (() -> Unit)? = null
) {
    // 日付（LocalDate）をそのまま書くので、タイムゾーンが変わっても表示する日付はずれない
    val clockToday = LocalAppClock.current.today()
    val swipeThreshold = with(LocalDensity.current) { DAY_SWIPE_THRESHOLD.toPx() }
    // スワイプの処理は isToday が変わるまで作り直さないので、最新の操作を読む
    val currentOnPreviousDay by rememberUpdatedState(onPreviousDay)
    val currentOnNextDay by rememberUpdatedState(onNextDay)
    // 日付を払っている間のずれ（px）
    val dragOffset = remember { Animatable(0f) }
    val releaseSpec = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val iconColors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)

    // 左に日付を大きく、右にボタン（どれも 48dp）を並べる。狭い画面だけ、検索をメニューへ移して日付の幅を取る
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = DATE_BAR_MARGIN, end = DATE_BAR_MARGIN, bottom = 4.dp)) {
        val scale = LocalDensity.current.fontScale
        // 前日・翌日・検索の3つに、過去日なら今日、メモ・再生があればその他が加わる。
        val hasMenu = onReplay != null || onDayNote != null || onReview != null || onEditHistory != null
        val buttons = 3 + (if (isToday) 0 else 1) + (if (hasMenu) 1 else 0) + (if (onBack != null) 1 else 0)
        val available = maxWidth - DATE_BAR_START - DATE_BAR_END - 48.dp * buttons
        // 曜日つきの短い日付（12/22(火)）も読みやすい大きさで入らないときだけ移す
        val searchInMenu = hasMenu && (onBack != null || available < (72 * scale).dp)
        val room = with(LocalDensity.current) { (if (searchInMenu) available + 48.dp else available).toPx() }
        val textMeasurer = rememberTextMeasurer()
        val typography = MaterialTheme.typography
        Surface(shape = RoundedCornerShape(DATE_BAR_RADIUS), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                // 日付の行もボタンも、帯の上下の真ん中にそろえる（「今日」などの言葉は日付の上に添える。DateWithLabel）
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = DATE_BAR_HEIGHT)
                    .padding(start = if (onBack == null) DATE_BAR_START else DATE_BAR_END, end = DATE_BAR_END, top = 2.dp, bottom = 2.dp)
            ) {
                if (onBack != null) {
                    IconButton(onClick = onBack, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "戻る")
                    }
                }
                // スワイプ中の日付を隣のボタンに重ねない。
                Box(Modifier.weight(1f).clipToBounds()) {
                    AnimatedContent(
                        targetState = selectedDate,
                        transitionSpec = {
                            val forward = targetState > initialState
                            (slideInHorizontally { if (forward) it / 3 else -it / 3 } + fadeIn()) togetherWith
                                    (slideOutHorizontally { if (forward) -it / 3 else it / 3 } + fadeOut())
                        },
                        contentKey = { it },
                        label = "date",
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            // 払っている間は日付が指について動き、移れる距離を越えたら手応えを返す。
                            // 離したら（移っても移らなくても）ばねで元の位置へ戻る（移るときは、新しい日付が同じ向きから入ってくる）
                            .graphicsLayer {
                                translationX = dragOffset.value
                                alpha = 1f - (abs(dragOffset.value) / (swipeThreshold * 4)).coerceIn(0f, 0.5f)
                            }
                            .pointerInput(isToday) {
                                var dragged = 0f
                                var armed = false
                                fun release() {
                                    scope.launch { dragOffset.animateTo(0f, releaseSpec) }
                                }
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        dragged = 0f
                                        armed = false
                                    },
                                    onDragEnd = {
                                        when {
                                            dragged > swipeThreshold -> currentOnPreviousDay()
                                            dragged < -swipeThreshold && !isToday -> currentOnNextDay()
                                        }
                                        release()
                                    },
                                    onDragCancel = { release() }
                                ) { change, amount ->
                                    change.consume()
                                    dragged += amount
                                    // 今日より先へは進めないので、その向きは重くして少しだけ動かす
                                    val movable = dragged > 0 || !isToday
                                    val shown = DaySwipe.offsetFor(dragged, swipeThreshold, movable)
                                    scope.launch { dragOffset.snapTo(shown) }
                                    val nowArmed = movable && abs(dragged) > swipeThreshold
                                    if (nowArmed && !armed) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    armed = nowArmed
                                }
                            }
                            .clickable(onClickLabel = "日付を選ぶ", role = androidx.compose.ui.semantics.Role.Button) { onOpenDatePicker() }
                    ) { date ->
                        val label = dateBarLabel(date, isToday && date == selectedDate, clockToday)
                        DateWithLabel(
                            // 高さは中身の側で確保する（AnimatedContent に付けると、文字が上端に寄って左右の矢印とずれる）
                            modifier = Modifier.heightIn(min = 48.dp).semantics {
                                contentDescription = spokenDateFormat.format(date)
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    label,
                                    style = typography.labelMedium,
                                    color = MaterialTheme.colorScheme.tertiary,
                                    // 端末の文字を大きくした狭い画面でも、「2026年」を2行に折り返さず「▼」も残す
                                    autoSize = TextAutoSize.StepBased(
                                        minFontSize = typography.labelMedium.fontSize * 0.7f,
                                        maxFontSize = typography.labelMedium.fontSize
                                    ),
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(16.dp))
                            }
                            Text(
                                text = remember(date, room, typography, scale) {
                                    fun width(text: String, style: TextStyle) =
                                        textMeasurer.measure(text, style, maxLines = 1).size.width.toFloat()
                                    dateBarText(date, room, { width(it, typography.titleMedium) }, { width(it, typography.titleSmall) })
                                },
                                style = typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                // ボタンが増えて幅が減ったときは、入る大きさまで縮める
                                autoSize = TextAutoSize.StepBased(
                                    minFontSize = typography.titleSmall.fontSize,
                                    maxFontSize = typography.titleLarge.fontSize
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
                // 今日に戻る（左端に出し入れするので、ほかのボタンは動かない）
                if (!isToday) {
                    IconButton(onClick = onToday, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.Today, contentDescription = "今日に戻る")
                    }
                }
                IconButton(onClick = onPreviousDay, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "前日")
                }
                IconButton(onClick = onNextDay, enabled = !isToday, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "翌日")
                }
                if (!searchInMenu) {
                    IconButton(onClick = onSearch, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.Search, contentDescription = "場所を検索")
                    }
                }
                if (hasMenu) Box {
                    IconButton(onClick = onMoreMenuToggle, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                        Icon(Icons.Default.MoreVert, contentDescription = "その他")
                    }
                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = onMoreMenuToggle) {
                        if (searchInMenu) {
                            DropdownMenuItem(
                                text = { Text("場所を検索") },
                                onClick = {
                                    onMoreMenuToggle()
                                    onSearch()
                                },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                            )
                        }
                        onDayNote?.let { edit ->
                            DropdownMenuItem(
                                text = { Text("この日のメモ") },
                                onClick = {
                                    onMoreMenuToggle()
                                    edit()
                                },
                                leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) }
                            )
                        }
                        onReview?.let { review ->
                            DropdownMenuItem(
                                text = { Text("この日の記録を確認") },
                                onClick = {
                                    onMoreMenuToggle()
                                    review()
                                },
                                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null) }
                            )
                        }
                        onEditHistory?.let { history ->
                            DropdownMenuItem(
                                text = { Text("編集の履歴") },
                                onClick = {
                                    onMoreMenuToggle()
                                    history()
                                },
                                leadingIcon = { Icon(Icons.Default.History, contentDescription = null) }
                            )
                        }
                        onReplay?.let { replay ->
                            DropdownMenuItem(
                                text = { Text("この日を再生") },
                                onClick = replay,
                                leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) }
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 記録を始められないとき（権限がない・止めている）の案内
 *
 * 自分で記録を保留した場合は通常色にし、記録中の権限喪失や開始失敗のみ警告色にする。
 */
@Composable
fun PermissionCard(
    hasLocationPermission: Boolean,
    hasActivityPermission: Boolean,
    isServiceRunning: Boolean,
    onRequestPermission: () -> Unit,
    onStartService: () -> Unit,
    openSettings: Boolean = false,
    failure: String? = null
) {
    val missingPermission = !hasLocationPermission || !hasActivityPermission
    if (!missingPermission && isServiceRunning) return
    val problem = isServiceRunning || failure != null
    val state = if (missingPermission && problem) RecordingStatus.NO_PERMISSION else RecordingStatus.STOPPED
    val container = if (problem) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer
    val content = if (problem) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    val needed = when {
        !hasLocationPermission && !hasActivityPermission -> "位置情報と身体活動"
        !hasLocationPermission -> "位置情報"
        else -> "身体活動"
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        shape = MaterialTheme.shapes.large
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = state.icon,
                    contentDescription = null,
                    tint = content
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isServiceRunning) state.label else "記録はオフです",
                    style = MaterialTheme.typography.titleSmall, color = content
                )
            }
            Text(
                text = when {
                    missingPermission -> "記録には" + needed + "の許可が必要です。"
                    failure != null -> failure
                    else -> "位置情報と身体活動を記録できます。"
                },
                style = MaterialTheme.typography.bodyMedium, color = content
            )
            // ここから位置情報の許可を求めるので、初回の案内を飛ばした人にも、先に同じ説明を出す
            if (!hasLocationPermission) {
                Spacer(Modifier.height(8.dp))
                Text(RecordingPermissions.LOCATION_DISCLOSURE, style = MaterialTheme.typography.bodyMedium, color = content)
            }
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = if (missingPermission) onRequestPermission else onStartService,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(when {
                    missingPermission && openSettings -> "端末の設定を開く"
                    missingPermission -> "権限を確認"
                    failure != null -> "再試行"
                    else -> "記録を始める"
                })
            }
        }
    }
}

/**
 * おおよその位置だけを許可しているときの案内（記録はできるので、権限が必要とは出さない）
 */
@Composable
fun PreciseLocationHint(onRequestPrecise: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        shape = MaterialTheme.shapes.large
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.LocationSearching,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "おおよその位置で記録しています。正確な位置を許可すると、滞在と経路が細かくなります",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRequestPrecise) { Text("許可") }
        }
    }
}

/** タイムラインを読み込んでいる間（「記録はありません」と見分ける） */
@Composable
fun TimelineLoading() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        AppLoadingIndicator()
    }
}

/** タイムラインを読めなかったとき（プル更新で読み直せる） */
@Composable
fun TimelineLoadFailed(isRefreshing: Boolean, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "この日の記録を読み込めませんでした",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            TextButton(enabled = !isRefreshing, onClick = onRetry) {
                Text(if (isRefreshing) "読み込み中…" else "もう一度読み込む")
            }
        }
    }
}

/**
 * 記録がない日（今日なら、記録が始まると並ぶことを、過去の日なら別の日を見られることを添える）
 *
 * アイコンは薄い円の中に置き、文字は補足の色（onSurfaceVariant）にする（半透明にするとコントラストが足りない）。
 *
 * @param isToday 今日を表示しているか
 * @param isRecording 記録しているか（今日で記録していないときは、権限・開始の案内が一覧の上に出ている）
 */
@Composable
fun EmptyTimeline(isToday: Boolean = false, isRecording: Boolean = true) {
    val (title, body) = emptyTimelineText(isToday, isRecording)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isToday) Icons.Default.Explore else Icons.Default.Timeline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** 記録がない日の見出しと説明 */
internal fun emptyTimelineText(isToday: Boolean, isRecording: Boolean): Pair<String, String> = when {
    isToday && isRecording -> "今日の記録はまだありません" to "移動したり、どこかに滞在したりすると、ここに並びます"
    isToday -> "今日の記録はありません" to "記録を始めると、滞在と移動がここに並びます"
    else -> "この日の記録はありません" to "日付を左右にスワイプするか、カレンダーから別の日を選べます"
}



