package com.harugon.trode.ui.screens

import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.HorizontalAlignmentLine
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

// メイン画面の部品: 日付の切り替え・権限の案内・記録がないとき・位置取得の警告

/**
 * 日付の上に小さく出す言葉（今日・昨日・N日前。1週間より前は年）
 *
 * [today] は時計の今日。タイムゾーンが変わった直後などで、表示中の日が時計の今日より先になったときは年を出す。
 */
internal fun dateBarLabel(date: LocalDate, isToday: Boolean, today: LocalDate): String {
    if (isToday) return txt(R.string.today)
    val days = java.time.temporal.ChronoUnit.DAYS.between(date, today)
    return when (days) {
        1L -> txt(R.string.yesterday)
        in 2L..6L -> txt(R.string.days_ago, days)
        else -> txt(R.string.year_number, date.year)
    }
}

private val spokenDateFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d_yyyy), textLocale()) }

private val fullDateFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }
private val shortDateFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_eee_mmm_d), textLocale()) }
private val dayOnlyFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.date_format_mmm_d), textLocale()) }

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
private val DATE_BAR_HEIGHT = 56.dp

/** 日付の行の上下の中心（右のボタンをそろえる線） */
private val DateLineCenter = HorizontalAlignmentLine(::maxOf)

/** 日付の上の小さな言葉を、日付の行に寄せる量（どちらの行にも上下に空きがあるので、並べるだけでは離れて見える） */
private val DATE_LABEL_TUCK = 4.sp

/** 日付の帯の左右の余白。日付の左端も、右端のアイコンの絵（触れる範囲の内側 12dp）も、下のカードの端（16dp）にそろう */
private val DATE_BAR_START = 16.dp
private val DATE_BAR_END = 4.dp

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
 * 右のボタンを日付の行にそろえられるよう、日付の上下の中心を [DateLineCenter] で知らせる。
 * [content] は、言葉・日付の順に2つ置く。
 */
@Composable
private fun DateWithLabel(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val (label, date) = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val above = label.height - DATE_LABEL_TUCK.roundToPx()
        val height = constraints.constrainHeight(date.height + above)
        val dateTop = above + (height - date.height - above) / 2
        layout(constraints.constrainWidth(maxOf(label.width, date.width)), height, mapOf(DateLineCenter to dateTop + date.height / 2)) {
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
    // 面は塗らない（丸いシートの中に丸い帯を重ねると、箱が二重になって重く見える）
    BoxWithConstraints(Modifier.fillMaxWidth()) {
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
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = DATE_BAR_HEIGHT)
                .padding(start = if (onBack == null) DATE_BAR_START else DATE_BAR_END, end = DATE_BAR_END)
        ) {
            // ボタンの中心は、上の小さな言葉を含めた2行の真ん中ではなく、日付の行にそろえる
            val onDateLine = Modifier.alignBy { it.measuredHeight / 2 }
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = onDateLine, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = txt(R.string.back))
                }
            }
            // スワイプ中の日付を隣のボタンに重ねない。
            Box(Modifier.weight(1f).clipToBounds().alignBy(DateLineCenter)) {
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
                        .clickable(onClickLabel = txt(R.string.choose_a_date), role = androidx.compose.ui.semantics.Role.Button) { onOpenDatePicker() }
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
                IconButton(onClick = onToday, modifier = onDateLine, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Default.Today, contentDescription = txt(R.string.back_to_today))
                }
            }
            IconButton(onClick = onPreviousDay, modifier = onDateLine, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = txt(R.string.previous_day_2))
            }
            IconButton(onClick = onNextDay, modifier = onDateLine, enabled = !isToday, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = txt(R.string.next_day_2))
            }
            if (!searchInMenu) {
                IconButton(onClick = onSearch, modifier = onDateLine, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Default.Search, contentDescription = txt(R.string.search_places))
                }
            }
            if (hasMenu) Box(onDateLine) {
                IconButton(onClick = onMoreMenuToggle, colors = iconColors, shapes = IconButtonDefaults.shapes()) {
                    Icon(Icons.Default.MoreVert, contentDescription = txt(R.string.other))
                }
                DropdownMenu(expanded = showMoreMenu, onDismissRequest = onMoreMenuToggle) {
                    if (searchInMenu) {
                        DropdownMenuItem(
                            text = { Text(txt(R.string.search_places)) },
                            onClick = {
                                onMoreMenuToggle()
                                onSearch()
                            },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) }
                        )
                    }
                    onDayNote?.let { edit ->
                        DropdownMenuItem(
                            text = { Text(txt(R.string.note_for_this_day)) },
                            onClick = {
                                onMoreMenuToggle()
                                edit()
                            },
                            leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) }
                        )
                    }
                    onReview?.let { review ->
                        DropdownMenuItem(
                            text = { Text(txt(R.string.check_this_days_records)) },
                            onClick = {
                                onMoreMenuToggle()
                                review()
                            },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null) }
                        )
                    }
                    onEditHistory?.let { history ->
                        DropdownMenuItem(
                            text = { Text(txt(R.string.edit_history)) },
                            onClick = {
                                onMoreMenuToggle()
                                history()
                            },
                            leadingIcon = { Icon(Icons.Default.History, contentDescription = null) }
                        )
                    }
                    onReplay?.let { replay ->
                        DropdownMenuItem(
                            text = { Text(txt(R.string.replay_this_day)) },
                            onClick = replay,
                            leadingIcon = { Icon(Icons.Default.PlayArrow, contentDescription = null) }
                        )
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
        !hasLocationPermission && !hasActivityPermission -> txt(R.string.location_and_physical_activity)
        !hasLocationPermission -> txt(R.string.location)
        else -> txt(R.string.physical_activity)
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
                    text = if (isServiceRunning) state.label else txt(R.string.recording_is_off_2),
                    style = MaterialTheme.typography.titleSmall, color = content
                )
            }
            Text(
                text = when {
                    missingPermission -> txt(R.string.recording_needs_these_permissions) + needed + txt(R.string.permission_needed_suffix)
                    failure != null -> failure
                    else -> txt(R.string.you_can_record_your_location_and)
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
                    missingPermission && openSettings -> txt(R.string.open_device_settings)
                    missingPermission -> txt(R.string.check_permissions)
                    failure != null -> txt(R.string.retry)
                    else -> txt(R.string.start_recording)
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
                text = txt(R.string.recording_with_approximate_location),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRequestPrecise) { Text(txt(R.string.allow)) }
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
                text = txt(R.string.couldnt_load_this_days_records),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            TextButton(enabled = !isRefreshing, onClick = onRetry) {
                Text(if (isRefreshing) txt(R.string.loading_2) else txt(R.string.load_again))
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
    isToday && isRecording -> txt(R.string.no_records_yet_today) to txt(R.string.trips_and_stays_appear_here_as_you_move)
    isToday -> txt(R.string.no_records_today) to txt(R.string.when_you_start_recording_your_stays_and)
    else -> txt(R.string.no_records_for_this_day) to txt(R.string.swipe_the_date_left_or_right_or_choose)
}



