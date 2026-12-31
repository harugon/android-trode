package com.harugon.trode.ui.screens

import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.platform.LocalWindowInfo
import android.icu.text.SimpleDateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.i18n.txtCount
import com.harugon.trode.ui.components.pressScale
import com.harugon.trode.ui.components.PRESSED_SCALE_WIDE
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.LocalIndication
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harugon.trode.data.local.LocationEntity
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.timeline.AddressText
import com.harugon.trode.timeline.DaySummary
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.UiFormats
import com.harugon.trode.ui.track.TrackBar
import com.harugon.trode.ui.track.TrackPart
import com.harugon.trode.ui.track.TrackShape
import com.harugon.trode.ui.track.drawTrack
import com.harugon.trode.ui.theme.LocalActivityColors
import com.harugon.trode.ui.theme.NumberFontFamily
import com.harugon.trode.ui.theme.iconOn
import com.harugon.trode.ui.theme.rememberAnimationsDisabled
import java.util.Date
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalLocale
import java.util.Locale

// タイムラインの一覧とカード（滞在・移動・記録なし）、1日のサマリー

@Composable
fun TimelineList(
    items: List<TimelineItem>,
    // 滞在・移動のカードをタップしたとき（区間の詳細を開く。記録なしはタップできない）
    onOpenDetail: (TimelineItem) -> Unit = {},
    onPhotoClick: (com.harugon.trode.photos.LinkedPhoto) -> Unit = {},
    onNoteClick: (TimelineItem, NoteEntity) -> Unit = { _, _ -> },
    // 編集アイコンを押したとき（滞在は「滞在を編集」、記録なしは移動手段。null なら出さない）
    onEdit: ((TimelineItem) -> Unit)? = null,
    // まだ確かめていない区間と、確かめることを直接開く操作
    checks: Map<Pair<TimelineItem.Kind, Long>, QualityKind> = emptyMap(),
    onCheck: (TimelineItem, QualityKind) -> Unit = { _, _ -> },
    // 位置が新しく届いているか（記録の状態 RecordingStatus.locationIsCurrent）。届いていなければ、進行中の区間を
    // 「現在」「滞在中」「移動中」と言い切らない
    locationIsCurrent: Boolean = true,
    // 一覧のスクロール位置（詳細を開いて戻ったときに、元の位置に戻すため画面が持つ）
    state: LazyListState = rememberLazyListState(),
    // 詳細から戻ったときに、少しの間目立たせる区間（timelineKey）
    highlightedKey: String? = null,
    // 日を移って一覧ごと入れ替えている途中か（その間に届いた区間は、項目ごとには薄く出さない）
    switchingDay: Boolean = false,
    modifier: Modifier = Modifier,
    // 一覧の先頭に置く項目（警告・権限の案内・1日のサマリー）。固定せず、スクロールすると一覧と一緒に隠れる
    header: LazyListScope.() -> Unit = {}
) {
    // 国や時差が変わった所に、国の名前を挟む（ふだんの日は何も挟まない）
    val marks = remember(items) { countryMarks(items) }
    val card: @Composable (TimelineItem, Int, Modifier) -> Unit = { item, index, itemModifier ->
        ModernTimelineCard(
            item = item,
            above = items.getOrNull(index - 1),
            below = items.getOrNull(index + 1),
            onOpenDetail = onOpenDetail,
            onPhotoClick = onPhotoClick,
            onNoteClick = onNoteClick,
            locationIsCurrent = locationIsCurrent,
            highlighted = highlightedKey == timelineKey(item),
            onEdit = onEdit,
            check = checks[item.kind to item.startTime],
            onCheck = onCheck,
            modifier = itemModifier
        )
    }
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = state,
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        header()
        // 区間は時刻順に重ならずに並び、長さのない区間は最後（進行中）にしか残らないので、種類と開始時刻で一意になる。
        // 終了時刻は含めない（進行中の滞在が伸びても同じ項目のままにするため）
        itemsIndexed(items, key = { _, item -> timelineKey(item) }) { index, item ->
            val mark = marks[index]
            // 同じ日の中で区間が増減したときは、その区間だけふわっと出し入れする。
            // 日を移ったときは一覧ごと入れ替える（DaySwitchMotion）ので、項目ごとには薄く出し入れしない
            // （前の日の区間が薄く残ったまま、新しい日の区間に重なって見えるため）。
            // 国の名前は区間と同じ項目に入れる（一覧の番号と区間の番号がずれると、リプレイ・詳細から戻るときの位置が合わない）
            val motion = if (switchingDay) Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null) else Modifier.animateItem()
            if (mark != null) {
                Column(motion) {
                    mark.above?.let { CountryMarkRow(it) }
                    card(item, index, Modifier)
                    mark.below?.let { CountryMarkRow(it) }
                }
            } else {
                card(item, index, motion)
            }
        }
    }
}

@Composable
fun ModernTimelineCard(
    item: TimelineItem,
    modifier: Modifier = Modifier,
    onOpenDetail: (TimelineItem) -> Unit = {},
    onPhotoClick: (com.harugon.trode.photos.LinkedPhoto) -> Unit = {},
    onNoteClick: (TimelineItem, NoteEntity) -> Unit = { _, _ -> },
    locationIsCurrent: Boolean = true,
    // 詳細から戻ったときなどに、少しの間目立たせる
    highlighted: Boolean = false,
    // 編集アイコンを押したとき（null なら出さない。滞在と記録なしに出す）
    onEdit: ((TimelineItem) -> Unit)? = null,
    // まだ確かめていないこと（なければ null）
    check: QualityKind? = null,
    onCheck: (TimelineItem, QualityKind) -> Unit = { _, _ -> },
    // 一覧ですぐ上（次）と、すぐ下（前）に並ぶ区間。滞在の行に、つながる移動の跡をアイコンの手前まで延ばすのに使う
    above: TimelineItem? = null,
    below: TimelineItem? = null
) {
    // 進行中で、位置も新しく届いている（「現在」「滞在中」「移動中」と言い切ってよい）
    val live = item.isOngoing && locationIsCurrent
    // 進行中の扱いだが、位置が届いていない（記録を止めた・測位が遅れている）。終わりは分からない
    val unknownEnd = item.isOngoing && !locationIsCurrent
    // 目立たせるときは、行の後ろに角丸の薄い色を敷き、滞在はアイコンを輪で囲む
    // （UI の基準の「選択中などの小さな印」の色）。消すときはゆっくり戻す
    val highlightColor by animateColorAsState(
        targetValue = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (highlighted) HIGHLIGHT_ALPHA else 0f),
        animationSpec = tween(durationMillis = if (highlighted) 250 else 900),
        label = "highlight"
    )
    // 言語の設定を変えたら作り直す（Locale.getDefault() は Compose が変化を追えない）
    val locale = LocalLocale.current.platformLocale
    // 時刻は、その区間にいた所の現地時間で出す（飛行機は、出た時刻と着いた時刻でタイムゾーンが違う）
    val device = LocalAppClock.current.zone()
    val startZone = item.startZone(device)
    val endZone = item.endZone(device)
    val startFormat = remember(locale, startZone) { SimpleDateFormat("H:mm", locale).inZone(startZone) }
    val endFormat = remember(locale, endZone) { SimpleDateFormat("H:mm", locale).inZone(endZone) }
    val style = activityStyle(item)

    // 1分に満たない区間は時間を出さない
    val durationText = UiFormats.duration(item.dayDurationMs, underMinute = "")
        // 前後の日へ続く滞在の長さは、通しの長さと取り違えないようにする（通しの長さは詳細に出す）
        .let { if (item.continued != null && it.isNotEmpty()) txt(R.string.this_day_2, it) else it }

    val start = startFormat.format(Date(item.startTime))
    val end = endFormat.format(Date(item.endTime))
    // 日付の変わり目で切っただけの端は、来た・出た時刻のように「00:00」「23:59」とは出さない
    val openEnd = item.isOngoing || item.continuesToNextDay
    val timeText = when {
        item.continuesFromPreviousDay && item.continuesToNextDay -> txt(R.string.all_day)
        item.continuesFromPreviousDay && openEnd -> txt(R.string.from_the_day_before)
        item.continuesFromPreviousDay -> txt(R.string.until, end)
        openEnd -> txt(R.string.from, start)
        else -> "$start–$end"
    }

    // 読み上げでは、種類と時刻を先に伝えてから中身（場所名・移動手段・時間）を読む。
    // 行全体を1つの項目にし、タップの対象も行全体にする（左のアイコンと跡の列も含む）
    val spokenStart = if (item.continuesFromPreviousDay) txt(R.string.from_the_day_before) else txt(R.string.from_2, start)
    val spokenTime = spokenStart + when {
        live -> txt(R.string.until_now)
        unknownEnd -> txt(R.string.end_unknown)
        item.continuesToNextDay -> txt(R.string.continues_the_next_day)
        else -> txt(R.string.until_2, end)
    }
    val spokenKind = when (item.kind) {
        TimelineItem.Kind.VISIT -> txt(R.string.stay_3)
        TimelineItem.Kind.TRIP -> txt(R.string.trip_2)
        TimelineItem.Kind.GAP -> txt(R.string.no_records)
    }
    // タップで区間の詳細を開く（編集は詳細の編集ボタンから）。
    // 押している間は右側の中身を少し縮める（左の跡は縮めない。縮めると上下の行との続きが途切れて見える）
    val interactionSource = remember { MutableInteractionSource() }
    val indication = LocalIndication.current
    val clickModifier = when (item.kind) {
        TimelineItem.Kind.VISIT -> Modifier.clickable(interactionSource, indication, onClickLabel = txt(R.string.open_stay_details), role = Role.Button) { onOpenDetail(item) }
        TimelineItem.Kind.TRIP -> Modifier.clickable(interactionSource, indication, onClickLabel = txt(R.string.open_trip_details), role = Role.Button) { onOpenDetail(item) }
        TimelineItem.Kind.GAP -> Modifier.semantics(mergeDescendants = true) { }
    }

    // 移動は、左の列の上から下まで跡の形を描く。滞在は土の色の丸を置き、上下の移動の跡をその手前まで延ばす
    // （住所の折り返しや写真で滞在の行が高くなっても、滞在から滞在へ跡がつながって見えるようにする）
    val railWidth = railColumnWidth()
    val track = if (item.isVisit) null else railTrack(item)
    val trackAbove = above?.takeIf { item.isVisit && !it.isVisit }?.let { railTrack(it) }
    val trackBelow = below?.takeIf { item.isVisit && !it.isVisit }?.let { railTrack(it) }
    // アイコンのある段の高さ（アイコンはその真ん中。メモや写真はこの段の下に続く）
    var iconRowHeight by remember { mutableIntStateOf(0) }
    val time = @Composable { EntryTime(durationText, timeText, emphasized = !item.isGap) }
    // 鉛筆は滞在と「記録なし」に出す（移動は詳細の編集ボタンで直す。記録なしは詳細を開けないので、ここから飛行機・船などに直す）。
    // 時刻を右に置くときは、右端がどの行でもそろうように、鉛筆のない行も同じ幅を空ける
    val editable = onEdit != null && (item.isVisit || item.isGap)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(clickModifier)
            .drawBehind {
                if (highlightColor.alpha > 0f) {
                    val inset = 8.dp.toPx()
                    drawRoundRect(
                        color = highlightColor,
                        topLeft = Offset(inset, 0f),
                        size = Size(size.width - inset * 2, size.height),
                        cornerRadius = CornerRadius(16.dp.toPx())
                    )
                }
            }
            // 編集アイコンは押せる範囲（48dp）の中に余白を持つので、右の余白を詰めて名前の幅に回す
            .padding(start = 16.dp, end = if (onEdit != null) 4.dp else 16.dp)
            .drawBehind {
                val x = railWidth.toPx() / 2
                // 一覧は新しいものが上なので、跡も下から上へ進む
                fun draw(track: RailTrack, bottom: Float, top: Float, part: TrackPart) {
                    if (bottom > top) drawTrack(track.shape, Offset(x, bottom), Offset(x, top), track.color, TRACK_UNIT, part)
                }
                // 滞在の行へ続く端は、行の境で切らない
                val gap = TRACK_END_GAP.toPx()
                track?.let {
                    draw(it, size.height - if (below?.isVisit == true) 0f else gap, if (above?.isVisit == true) 0f else gap, TrackPart.MIDDLE)
                }
                val icon = iconRowHeight / 2f
                val clear = (ICON_SIZE / 2 + TRACK_ICON_GAP).toPx()
                trackAbove?.let { draw(it, icon - clear, 0f, TrackPart.START) }
                trackBelow?.let { draw(it, size.height, icon + clear, TrackPart.END) }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (item.isVisit) VISIT_MIN_HEIGHT else TRIP_MIN_HEIGHT)
                .onSizeChanged { iconRowHeight = it.height },
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左の列は、TalkBack では「種類、何時から何時まで」の1文として読む
            Box(
                modifier = Modifier
                    .width(railWidth)
                    .clearAndSetSemantics { text = AnnotatedString(txt(R.string.name_and_summary, spokenKind, spokenTime)) },
                contentAlignment = Alignment.Center
            ) {
                // 移動の途中なら、跡の上に今の手段のアイコンを置く（ふだんの移動のアイコンは、名前の横に出す）
                if (item.isVisit || live) {
                    TimelineIcon(icon = style.icon, color = style.color, ongoing = live, highlighted = highlighted)
                } else {
                    Spacer(modifier = Modifier.size(1.dp))
                }
            }
            Spacer(modifier = Modifier.width(RAIL_CONTENT_GAP))
            // 文字のまとまりと時間は、アイコンと縦の中心をそろえる
            Box(modifier = Modifier.weight(1f).padding(vertical = 8.dp).pressScale(interactionSource, PRESSED_SCALE_WIDE)) {
                when (item.kind) {
                    TimelineItem.Kind.VISIT -> VisitContent(item, live, time)
                    TimelineItem.Kind.TRIP -> TripContent(item, style, live, time)
                    TimelineItem.Kind.GAP -> GapContent(item.gapReason, time)
                }
            }
            if (onEdit != null && editable) {
                IconButton(onClick = { onEdit(item) }) {
                    Icon(
                        Icons.Outlined.Edit, contentDescription = txt(R.string.edit_2, detailTitle(item), spokenTime),
                        tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(20.dp)
                    )
                }
            } else if (onEdit != null) {
                Spacer(modifier = Modifier.width(if (isLargeText()) 12.dp else EDIT_ICON_WIDTH))
            }
        }
        // まだ確かめていないことは、確かめる画面を直接開けるようにする
        if (check != null) {
            AssistChip(
                onClick = { onCheck(item, check) },
                label = { Text(checkLabel(check, item.isPlaceUnknown)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                modifier = Modifier.padding(start = railWidth + RAIL_CONTENT_GAP, bottom = 4.dp).semantics { contentDescription = txt(
                    R.string.check_with_kind_and_time,
                    checkLabel(check, item.isPlaceUnknown),
                    spokenKind,
                    spokenTime,
                ) }
            )
        }

        // この区間に付けたメモと、撮った・追加した写真
        if (item.notes.isNotEmpty() || item.photos.isNotEmpty()) {
            Column(modifier = Modifier.padding(start = railWidth + RAIL_CONTENT_GAP, bottom = 12.dp)) {
                item.notes.forEachIndexed { i, note ->
                    if (i > 0) Spacer(modifier = Modifier.height(8.dp))
                    NoteBubble(note, onClick = { onNoteClick(item, note) }, maxLines = NOTE_LINES_IN_LIST)
                }
                PhotoStrip(item.photos, onClick = onPhotoClick)
            }
        }
    }
}

/** まだ確かめていない区間に出す、確かめることの名前（[placeUnknown] は、滞在先を特定できていないか） */
internal fun checkLabel(kind: QualityKind, placeUnknown: Boolean = false): String = when (kind) {
    QualityKind.VISIT -> txt(R.string.check_stay_2)
    QualityKind.PLACE -> if (placeUnknown) txt(R.string.choose_place) else txt(R.string.check_place_2)
    QualityKind.VEHICLE -> txt(R.string.check_car_or_train)
    QualityKind.RAIL -> txt(R.string.check_rail_line_2)
    else -> txt(R.string.check_travel_mode_2)
}

/** 目立たせるときの色の濃さ（中身の文字や移動時間の札が読める薄さにする） */
private const val HIGHLIGHT_ALPHA = 0.45f

/** 滞在・移動の行の最低の高さ（移動は、跡の形が手段ごとに見分けられる長さを取る） */
private val VISIT_MIN_HEIGHT = 64.dp
private val TRIP_MIN_HEIGHT = 72.dp

/** 滞在のアイコンの大きさ（丸と、中の絵） */
private val ICON_SIZE = 28.dp
private val ICON_GLYPH_SIZE = 16.dp

/** 編集アイコンの押せる範囲の幅（IconButton の大きさ） */
private val EDIT_ICON_WIDTH = 48.dp

/** 左の列と中身の間 */
private val RAIL_CONTENT_GAP = 12.dp

/** 跡の形の大きさ（[TrackShape] の単位1つ分）と、移動どうしが並ぶ行の境との間、滞在のアイコンとの間 */
private val TRACK_UNIT = 1.25.dp
private val TRACK_END_GAP = 2.dp
private val TRACK_ICON_GAP = 4.dp

/** 左の列に描く、移動・記録なしの跡の形と色 */
private data class RailTrack(val shape: TrackShape, val color: Color)

@Composable
@ReadOnlyComposable
private fun railTrack(item: TimelineItem) = RailTrack(trackShape(item), activityStyle(item).color)

/** 左の列の幅。文字を大きくした端末では少し広げる（右の内容を狭めすぎない範囲で） */
@Composable
private fun railColumnWidth(): Dp = 44.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.2f)

/** 平均速度の最小の大きさ（文字を大きくした端末で、幅に収めるとき） */
private val SPEED_MIN_SIZE = 10.sp

/** アニメーションを止めているときの、進行中の印の輪（広がる輪の途中の姿で止める） */
private const val STILL_RING_ALPHA = 0.5f
private const val STILL_RING_SCALE = 1.3f

/**
 * 滞在と、進行中の移動のアイコン（進行中は輪が広がって消える動きを繰り返し、記録中であることを伝える）
 */
@Composable
private fun TimelineIcon(icon: ImageVector, color: Color, ongoing: Boolean, highlighted: Boolean) {
    // 端末でアニメーションを止めているときは、広がる輪は止まって見えなくなるので、止まった輪で進行中を示す
    // （設定を見張るのは進行中の区間だけ。進行中は一覧に1つしかない）
    val still = ongoing && rememberAnimationsDisabled()
    val pulse = if (ongoing && !still) {
        rememberInfiniteTransition(label = "ongoing").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 1600, easing = LinearOutSlowInEasing)),
            label = "pulse"
        )
    } else null
    // 広がる輪は、道しるべのテープのピンク
    val pulseColor = MaterialTheme.colorScheme.primaryContainer
    val ringColor = MaterialTheme.colorScheme.tertiary
    Box(
        modifier = Modifier
            .size(ICON_SIZE)
            .drawBehind {
                // 目立たせるときは、アイコンの外側を輪で囲む（色だけでなく形でも分かるように）
                if (highlighted) {
                    drawCircle(
                        color = ringColor,
                        radius = size.minDimension / 2 + 3.dp.toPx(),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
                pulse?.let { p ->
                    drawCircle(
                        color = pulseColor.copy(alpha = 0.7f * (1f - p.value)),
                        radius = size.minDimension / 2 * (1f + 0.6f * p.value)
                    )
                }
                if (still) {
                    drawCircle(
                        color = pulseColor.copy(alpha = STILL_RING_ALPHA),
                        radius = size.minDimension / 2 * STILL_RING_SCALE
                    )
                }
            }
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = iconOn(color), modifier = Modifier.size(ICON_GLYPH_SIZE))
    }
}

/** 時間を、名前の右に置く文字の倍率の上限（これより大きいと名前を押しのけるので、下に置く） */
private const val DURATION_BESIDE_MAX_FONT_SCALE = 1.3f

/**
 * 行の中身の枠: 左に文字のまとまり、右に時間と時刻（縦の中心をそろえる）
 *
 * 文字を大きくしていて、横に並べると名前や住所を押しのける端末では、時間を下に置く。
 */
@Composable
private fun EntryContent(time: @Composable () -> Unit, text: @Composable ColumnScope.() -> Unit) {
    val below = isLargeText()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            text()
            if (below) {
                Spacer(modifier = Modifier.height(4.dp))
                time()
            }
        }
        if (!below) time()
    }
}

/** 時間を名前の右に置く、ウィンドウの幅の下限（これより狭いと、編集アイコンと時間で名前が読めなくなる） */
private val DURATION_BESIDE_MIN_WIDTH = 340.dp

/** 文字を大きくしている・画面が狭くて、横に並べると名前や住所を押しのける端末か */
@Composable
@ReadOnlyComposable
private fun isLargeText(): Boolean = LocalDensity.current.fontScale > DURATION_BESIDE_MAX_FONT_SCALE ||
        LocalWindowInfo.current.containerDpSize.width < DURATION_BESIDE_MIN_WIDTH

/** 区間の長さと時刻のまとまり（テストで位置を確かめる） */
internal const val ENTRY_TIME_TAG = "entry-time"

/** 区間の長さと、時刻の範囲 */
@Composable
private fun EntryTime(duration: String, time: String, emphasized: Boolean) {
    Column(modifier = Modifier.testTag(ENTRY_TIME_TAG), horizontalAlignment = if (isLargeText()) Alignment.Start else Alignment.End) {
        if (duration.isNotEmpty()) {
            Text(
                text = duration,
                style = if (emphasized) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                color = if (emphasized) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
        Text(
            text = time,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            // 時刻は左の列の1文で読むので、二重に読まない
            modifier = Modifier.clearAndSetSemantics { }
        )
    }
}

/** 場所の種類のラベル（色は移動手段のために空けておき、地の色にする） */
@Composable
private fun PlaceLabel(text: String) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

/** 名前の下に添える1〜2行（住所・経由・滞在中など） */
@Composable
private fun SupportingText(text: String) = Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis
)

/** 小さなアイコンを付けた注記（手で直した・名前が付いていない） */
@Composable
private fun EntryNote(icon: ImageVector, text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Spacer(modifier = Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(text = text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

/**
 * 滞在の行の中身: 場所名・種類のラベル・滞在中かどうか・住所
 */
@Composable
private fun VisitContent(item: TimelineItem, live: Boolean, time: @Composable () -> Unit) = EntryContent(time) {
    val fullTitle = item.placeName ?: item.addressShort ?: PlaceEntity.UNKNOWN_PLACE_NAME
    // 住所を名前の代わりに出すときは、下の住所と数字の書き方をそろえる
    val title = if (item.needsPlaceName) AddressText.narrow(fullTitle) else fullTitle
    val name = @Composable { modifier: Modifier ->
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier
        )
    }
    // 種類のラベルは名前の右に添え、名前と並べて入らなければ次の行へ送る（ラベルのために名前を縮めない）。
    // 文字を大きくした端末では、縦に並べる
    if (isLargeText()) {
        name(Modifier)
        item.placeLabel?.let { PlaceLabel(it) }
    } else {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            name(Modifier)
            item.placeLabel?.let { PlaceLabel(it) }
        }
    }
    if (live) SupportingText(txt(R.string.staying))
    // 住所はタイトルと重複しない場合のみ
    (item.address ?: item.addressShort)?.takeIf { it != fullTitle }?.let { SupportingText(AddressText.compact(it)) }

    if (item.isVisitCorrected) EntryNote(Icons.Default.EditCalendar, txt(R.string.stay_edited_by_you))
    // 未命名の場所には命名を促す
    if (item.needsPlaceName) EntryNote(Icons.Default.Edit, txt(R.string.no_name), MaterialTheme.colorScheme.tertiary)
}

/**
 * 移動の行の中身: 移動手段・経由・距離・平均速度
 */
@Composable
private fun TripContent(item: TimelineItem, style: ActivityStyle, live: Boolean, time: @Composable () -> Unit) = EntryContent(time) {
    val title = item.tripTitle
    // 電車は、乗った駅と降りた駅を手段の右に添え、並べて入らなければ次の行へ送る（種類のラベルと同じ）
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 進行中のアイコンは左の列に出しているので、二重に出さない
            if (!live) {
                Icon(imageVector = style.icon, contentDescription = null, tint = style.color, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
            }
            // 移動は滞在（場所名）より一段小さくし、場所を軸に1日をたどれるようにする
            Text(
                text = if (live) txt(R.string.moving, title) else title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        item.railSpan?.let {
            Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }

    // 経由した道路・路線（地図と照らし合わせて分かったとき）か、乗り物を推定したこと
    (item.routeVia ?: item.vehicleEstimate?.let { txt(R.string.estimated_from_trips_on_the_same_section) })?.let { SupportingText(it) }

    val distance = item.distanceMeters
    if (distance > 0) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SupportingText(tripDistance(item))
            val speed = item.averageSpeedKmh
            if (speed != null && speed >= 1.0 && item.getDurationMinutes() >= 1) {
                // 幅が足りないとき（文字を大きくした端末）は、「88km/」「h」と単位の途中で折り返さず、少し小さくして1行に収める
                Text(
                    text = txt(R.string.average_km_h, UiFormats.speed(speed)),
                    maxLines = 1,
                    softWrap = false,
                    autoSize = TextAutoSize.StepBased(minFontSize = SPEED_MIN_SIZE, maxFontSize = MaterialTheme.typography.bodySmall.fontSize),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (item.changesClock) SupportingText(txt(R.string.local_times))

    if (item.isModeCorrected) EntryNote(Icons.Default.Edit, txt(R.string.travel_mode_edited_by_you))
    if (item.hasFormerStay) EntryNote(Icons.Default.EditCalendar, txt(R.string.includes_a_stay_merged_into_the_trip))

    // 推定した移動の説明（推定の区間の距離は直線距離である旨も伝える。途中で測れた部分は実際の経路で測っている）。
    // 測った移動の一部だけ推定したとき（トンネルなど）はその長さを伝える
    inferenceNote(item)?.let {
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = it,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 移動の距離（飛行機・船は、位置の途切れた区間が最短の線の長さなので「約」を付ける） */
internal fun tripDistance(item: TimelineItem): String =
    if (item.carrier != null && item.inferredMs > 0) txt(
        R.string.about_distance,
        if (item.distanceMeters >= 10_000) UiFormats.wholeKilometers(item.distanceMeters / 1000) else UiFormats.distance(item.distanceMeters)
    )
    else UiFormats.distance(item.distanceMeters)

/** 推定した移動・途中で位置が取れなかった移動の説明（なければ null） */
internal fun inferenceNote(item: TimelineItem): String? {
    val inferredMinutes = item.inferredMs / 60_000
    return when {
        item.carrier != null -> listOfNotNull(
            item.inferenceDescription, txt(R.string.dotted_line_joins_where_there_was_no_location).takeIf { inferredMinutes >= 1 }
        ).joinToString(txt(R.string.sentence_separator)).ifEmpty { null }
        item.inferenceDescription != null -> txt(R.string.straight_line_distance_where_there_was, item.inferenceDescription)
        inferredMinutes >= 1 -> txt(R.string.for_about_min_there_was_no_location_so, inferredMinutes)
        else -> null
    }
}

/**
 * 記録なし区間の中身
 */
@Composable
private fun GapContent(reason: String?, time: @Composable () -> Unit) = EntryContent(time) {
    Text(
        text = txt(R.string.no_records),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    listOfNotNull(txt(R.string.location_wasnt_available_during_this), reason).forEach {
        Text(
            text = it,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** Wi-Fi も判定に使うことのお知らせ（オン・オフのどちらかを選ぶまで、一覧の上に出す。[onAnswer] に使い続けるかを渡す） */
@Composable
internal fun WifiNoticeCard(onAnswer: (keep: Boolean) -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            Text(txt(R.string.wi_fi_also_helps_tell_shops_and_stays), style = MaterialTheme.typography.titleSmall)
            Text(
                txt(R.string.trode_keeps_nearby_wi_fi_only_on_your),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onAnswer(false) }) { Text(txt(R.string.dont_use)) }
                TextButton(onClick = { onAnswer(true) }) { Text(txt(R.string.got_it)) }
            }
        }
    }
}

/** タイムラインで並べる確認候補の種類の数（これより多ければ「ほか○件」にまとめる） */
private const val QUALITY_KINDS_SHOWN = 2

/** 確認候補の種類ごとの件数（例: 確認したい移動 1件、確認したい場所 1件） */
internal fun qualitySummaryParts(counts: Map<QualityKind, Int>): List<String> {
    val kinds = QualityKind.entries.filter { (counts[it] ?: 0) > 0 }
    val shown = kinds.take(QUALITY_KINDS_SHOWN).map { txt(R.string.summary_count, it.summary, counts[it]) }
    val rest = kinds.drop(QUALITY_KINDS_SHOWN).sumOf { counts.getValue(it) }
    return shown + listOfNotNull(txt(R.string.more_2, rest).takeIf { rest > 0 })
}

/**
 * 記録の確認候補（サマリーの下に、候補がある日だけ出す。タップで、同じ日の「記録の確認」を開く）
 *
 * 何が何件あるかを書き、急ぐ操作ではないので、色とアイコンは一覧より控えめにする。
 */
@Composable
internal fun QualitySummaryRow(counts: Map<QualityKind, Int>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = txt(R.string.open_check_records), role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(Icons.AutoMirrored.Outlined.FactCheck, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        // 幅が足りなければ、「1件」の途中ではなく種類の間で折り返す
        FlowRow(modifier = Modifier.weight(1f)) {
            val parts = qualitySummaryParts(counts)
            parts.forEachIndexed { i, part ->
                Text(if (i < parts.lastIndex) txt(R.string.part_prefix, part) else part, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
    }
}

/**
 * 1日のサマリー（移動距離・移動時間・訪問場所数）
 *
 * タイムラインの一覧の先頭に置き、スクロールすると一覧と一緒に隠れる。
 * 縦向きでは、移動距離の下に移動手段ごとの距離の内訳（帯と凡例。地図の経路と同じ色）を添える。
 * 記録の途切れはここには出さない（途切れた区間は、タイムラインの一覧に理由つきで出る）。
 *
 * @param summary null なら何も出さない
 * @param items その日の区間（車/電車の距離を、分かっていれば電車と車に分けるために使う）
 * @param compact 横向きなど高さが足りないとき、大きな数字をやめて1行にする
 */
@Composable
fun DaySummaryCard(
    summary: DaySummary?,
    compact: Boolean,
    modifier: Modifier = Modifier,
    items: List<TimelineItem> = emptyList()
) {
    if (summary == null) return
    val movingText = UiFormats.duration(summary.movingMs, underMinute = txt(R.string.n0_min))

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.largeIncreased
    ) {
        Column {
            if (compact) {
                // 1行（入りきらなければ折り返す）: 距離・移動時間・訪問
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    CompactStat(Icons.Default.Route, txt(R.string.distance_traveled_2), UiFormats.distance(summary.distanceMeters), emphasized = true)
                    CompactStat(Icons.Default.Schedule, txt(R.string.travel_time), movingText)
                    CompactStat(Icons.Default.Place, txt(R.string.visits_2), txtCount(R.plurals.places_2, summary.placeCount, summary.placeCount))
                }
            } else {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        SummaryLabel(txt(R.string.distance_traveled_2))
                        // 1日の距離をカードでいちばん大きく見せる（display の段階）。
                        // 文字を大きくした端末や狭い幅では、1行に収まるまで小さくする（見出しの段階まで）
                        Text(
                            text = heroNumber(UiFormats.distance(summary.distanceMeters)),
                            style = MaterialTheme.typography.displayMediumEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                            autoSize = TextAutoSize.StepBased(
                                minFontSize = MaterialTheme.typography.headlineMedium.fontSize,
                                maxFontSize = MaterialTheme.typography.displayMedium.fontSize
                            )
                        )
                    }
                    Column(
                        horizontalAlignment = Alignment.End,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SummaryStat(label = txt(R.string.travel_time), value = movingText)
                        SummaryStat(label = txt(R.string.visits_2), value = txtCount(R.plurals.places_2, summary.placeCount, summary.placeCount))
                    }
                }
                ModeDistanceBreakdown(
                    summary = summary,
                    items = items,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                )
            }
        }
    }
}

/** 帯の区切りの間と、短い移動でも跡の形が見える最低の幅（幅の割合） */
private val TRACK_BAR_GAP = 8.dp
private const val TRACK_BAR_MIN_SHARE = 0.08f

/**
 * 移動手段ごとの距離の内訳（跡の形の帯と凡例）。移動の距離がない日は出さない
 *
 * 帯は地図の経路・タイムラインと同じ色と形の跡にする。凡例には手段の名前と距離を書く（読み上げは凡例の文字で伝え、帯は読まない）。
 */
@Composable
private fun ModeDistanceBreakdown(summary: DaySummary, items: List<TimelineItem>, modifier: Modifier = Modifier) {
    val colors = LocalActivityColors.current
    val shares = remember(summary, items) { trackShares(summary, items) }
    if (shares.isEmpty()) return
    val total = shares.sumOf { it.meters }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { },
            horizontalArrangement = Arrangement.spacedBy(TRACK_BAR_GAP)
        ) {
            shares.forEach { share ->
                TrackBar(
                    shape = share.shape,
                    color = vehicleStyle(share.mode, share.vehicleKind, null, colors).color,
                    modifier = Modifier.weight((share.meters / total).toFloat().coerceAtLeast(TRACK_BAR_MIN_SHARE))
                )
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            shares.forEach { share ->
                Text(
                    text = "${share.label} ${UiFormats.distance(share.meters)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}

/** 1日の距離の帯の1区切り（[vehicleKind] は、車か電車か分かっている分だけ） */
internal data class TrackShare(val mode: MovementMode, val vehicleKind: VehicleKind?, val label: String, val meters: Double) {
    val shape: TrackShape get() = TrackShape.of(mode, vehicleKind)
}

/**
 * 移動手段ごとの距離に、跡の形を付けたもの（距離の長い順）
 *
 * 「車/電車」は、地図で見分けた・手で直した分を電車と車に分け、残りは「車/電車」のままにする。
 */
internal fun trackShares(summary: DaySummary, items: List<TimelineItem>): List<TrackShare> =
    modeDistanceShares(summary).flatMap { (mode, meters) ->
        if (mode != MovementMode.VEHICLE) return@flatMap listOf(TrackShare(mode, null, mode.label, meters))
        val known = VehicleKind.entries.mapNotNull { kind ->
            val of = items.filter {
                if (it.carrier != null) kind == it.carrier
                else it.mode == mode && it.vehicleKind == kind && it.inferenceLabel == null && it.importedDetail == null
            }
                .sumOf { it.distanceMeters }
            if (of < 1.0) null else TrackShare(mode, kind, kind.label, of)
        }
        val rest = meters - known.sumOf { it.meters }
        if (rest < 1.0) known else known + TrackShare(mode, null, mode.label, rest)
    }.sortedByDescending { it.meters }

/** 移動手段ごとの距離（距離の長い順。距離のない手段は除く） */
internal fun modeDistanceShares(summary: DaySummary): List<Pair<MovementMode, Double>> =
    summary.byMode
        .filter { (_, total) -> total.distanceMeters >= 1.0 }
        .map { (mode, total) -> mode to total.distanceMeters }
        .sortedByDescending { it.second }

/** 1行のサマリーの値（アイコンと値。読み上げでは名前も添える） */
@Composable
private fun CompactStat(icon: ImageVector, label: String, value: String, emphasized: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "$label $value" }
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = value,
            style = if (emphasized) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

/**
 * 大きな数字の単位（km・m）を小さくする（単位の色は [unitColor]。カードの色に合わせて渡す）
 *
 * 数字と単位は大きな数字の書体（[NumberFontFamily]）で描く。日本語の単位なら、その文字は端末の書体になる。
 */
@Composable
internal fun heroNumber(text: String, unitColor: Color = MaterialTheme.colorScheme.onSurfaceVariant): AnnotatedString {
    val unitStart = text.indexOfFirst { !it.isDigit() && it != '.' && it != ',' }.takeIf { it > 0 } ?: text.length
    return buildAnnotatedString {
        pushStyle(SpanStyle(fontFamily = NumberFontFamily))
        append(text.substring(0, unitStart))
        withStyle(
            SpanStyle(
                fontSize = MaterialTheme.typography.titleMedium.fontSize,
                color = unitColor
            )
        ) { append(text.substring(unitStart)) }
    }
}

@Composable
private fun SummaryLabel(label: String) = Text(
    text = label,
    style = MaterialTheme.typography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant
)

@Composable
private fun SummaryStat(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SummaryLabel(label)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
fun LocationDetailItem(
    index: Int,
    location: LocationEntity,
    timeFormat: SimpleDateFormat
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = "$index.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(20.dp)
        )

        Column(modifier = Modifier.weight(1f)) {
            // 座標を表示（住所はEventGeocodeEntityで管理されるためここでは座標のみ）
            // 端末の言語によって小数点がカンマにならないよう Locale.US で書く
            val coordinateText = String.format(Locale.US, "(%.4f, %.4f)", location.latitude, location.longitude)

            Text(
                text = coordinateText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // 精度情報があれば表示
            if (location.accuracy != null) {
                Text(
                    text = txt(R.string.accuracy_m, location.accuracy.toInt()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Text(
            text = timeFormat.format(Date(location.fixTime)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

