package com.harugon.trode.ui.screens

import com.harugon.trode.timeline.LocalPlace
import com.harugon.trode.R
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.monthText
import com.harugon.trode.i18n.textLocale
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.ContinuedStay
import com.harugon.trode.timeline.SectionEstimate
import com.harugon.trode.timeline.TripRoute
import com.harugon.trode.ui.components.AppLoadingIndicator
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.trode.data.local.NoteEntity
import com.harugon.trode.data.local.PressureSampleEntity
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.diagnostics.TripStepCount
import com.harugon.trode.photos.LinkedPhoto
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.time.inZone
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.ui.DetailQuestion
import com.harugon.trode.ui.PlaceCheck
import com.harugon.trode.ui.TimelineDetail
import com.harugon.trode.ui.TimelineFocus
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.ProfilePoint
import com.harugon.trode.ui.TripProfile
import com.harugon.trode.ui.TripProfiles
import com.harugon.trode.ui.UiFormats
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// タイムラインの区間（滞在・移動）の詳細。一覧の代わりに同じ場所に出し、地図はその区間に寄せる

/**
 * 区間の詳細（見出しと中身）
 *
 * @param onBack 一覧（ほかの画面から開いたときは、その画面）に戻る
 * @param onShowDay この日の一覧を見る（ほかの画面から開いて、戻る先が一覧ではないときだけ）
 * @param onEdit 編集（滞在の操作・移動手段の修正）。直せない区間なら null
 * @param onNamePlace 名前の付いていない場所に名前を付ける
 * @param onOpenPlace 場所の詳細（訪問履歴）を開く
 * @param onRetry その日のタイムラインを読めなかったときに読み直す
 * @param tripCursor 移動のグラフで選んでいる時刻（地図の印と共有する。区間を開き直したら選び直す）
 */
@Composable
internal fun TimelineItemDetail(
    detail: TimelineDetail,
    onBack: () -> Unit,
    onEdit: ((TimelineItem) -> Unit)?,
    onNamePlace: (TimelineItem) -> Unit,
    onOpenPlace: (Long) -> Unit,
    onPhotoClick: (LinkedPhoto) -> Unit,
    locationIsCurrent: Boolean = true,
    // その日を読めなかったときに読み直す
    onRetry: () -> Unit = {},
    tripCursor: TripCursor = remember(detail.focus) { TripCursor() },
    // 移動の間の気圧（高度のグラフをならす。なければ GPS の高さだけ）
    pressure: List<PressureSampleEntity> = emptyList(),
    // この訪問・移動のメモを書く・直す（メモが null なら新しく書く。書けなければ null）
    onEditNote: ((TimelineItem, NoteEntity?) -> Unit)? = null,
    // 滞在した場所のメモ（同じ場所のすべての訪問に共通）
    placeNote: NoteEntity? = null,
    onEditPlaceNote: (NoteEntity) -> Unit = {},
    // 自動で決めた場所・路線の「合っている」「修正する」（場所は、付けた印を読み終えるまで null）
    placeCheck: PlaceCheck? = null,
    // 「記録の確認」でも聞いていること（あれば、いちばん上で聞く）
    question: DetailQuestion? = null,
    verdicts: VerdictActions? = null,
    onShowDay: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val focus = detail.focus
    val item = (detail as? TimelineDetail.Shown)?.item
    // 時刻は一覧と同じ現地時間で出す（飛行機の途中のグラフなどは、出た所の時刻にそろえる）
    val zone = LocalAppClock.current.zone().let { item?.startZone(it) ?: it }
    // 位置の記録の一覧を出しているか（別の区間を開いたら詳細に戻す）
    var showPoints by rememberSaveable(focus) { mutableStateOf(false) }
    val measured = item?.measuredLocations.orEmpty()
    val profile = remember(measured, pressure) { TripProfiles.of(measured, pressure) }

    Column(modifier = modifier.fillMaxSize()) {
        DetailHeader(
            item = item,
            focus = focus,
            locationIsCurrent = locationIsCurrent,
            showPoints = showPoints,
            onBack = onBack,
            onShowDay = onShowDay,
            onTogglePoints = if (item != null && item.locations.isNotEmpty()) { { showPoints = !showPoints } } else null,
            onEdit = item?.let { current -> onEdit?.let { edit -> { edit(current) } } }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        when (detail) {
            is TimelineDetail.Shown -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)
            ) {
                if (showPoints) {
                    pointItems(detail.item, zone)
                } else if (detail.item.isVisit) {
                    visitItems(detail.item, onNamePlace, onOpenPlace, onPhotoClick, zone, question != null, { placeCheck?.let { check -> verdicts?.let { PlaceVerdict(detail.item, check, it, question) } } }) {
                        noteItems(detail.item, onEditNote, placeNote, onEditPlaceNote)
                    }
                } else {
                    tripItems(detail.item, profile, zone, onPhotoClick, tripCursor, question, verdicts) { noteItems(detail.item, onEditNote, null, onEditPlaceNote) }
                }
                if (!showPoints && detail.item.isImported) importedNote()
            }
            is TimelineDetail.Missing -> MissingDetail(detail.focus, onShowDay ?: onBack)
            is TimelineDetail.Failed -> FailedDetail(onRetry, onShowDay ?: onBack)
            is TimelineDetail.Loading, TimelineDetail.Hidden -> Box(
                modifier = Modifier.fillMaxWidth().padding(32.dp),
                contentAlignment = Alignment.Center
            ) { AppLoadingIndicator() }
        }
    }
}

/**
 * 見出し: 戻る・区間の名前と時刻・位置の記録・編集
 */
@Composable
private fun DetailHeader(
    item: TimelineItem?,
    focus: TimelineFocus?,
    locationIsCurrent: Boolean,
    showPoints: Boolean,
    onBack: () -> Unit,
    onShowDay: (() -> Unit)?,
    onTogglePoints: (() -> Unit)?,
    onEdit: (() -> Unit)?
) {
    val device = LocalAppClock.current.zone()
    val zone = item?.startZone(device) ?: device
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = if (onShowDay == null) txt(R.string.back_to_timeline) else txt(R.string.back))
        }
        Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                text = item?.let { detailTitle(it) } ?: if (focus?.kind == TimelineItem.Kind.TRIP) txt(R.string.trip_2) else txt(R.string.stay_3),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() }
            )
            val start = item?.startTime ?: focus?.start
            val end = item?.endTime ?: focus?.end
            if (start != null && end != null) {
                Text(
                    text = detailSubtitle(start, end, live = item?.isOngoing == true && locationIsCurrent, zone = zone, continued = item?.continued, endZone = item?.endZone(device) ?: device),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onShowDay != null) {
            IconButton(onClick = onShowDay) { Icon(Icons.Default.CalendarMonth, contentDescription = txt(R.string.see_this_days_timeline)) }
        }
        if (onTogglePoints != null) {
            IconButton(onClick = onTogglePoints) {
                Icon(
                    imageVector = if (showPoints) Icons.Default.Insights else Icons.AutoMirrored.Filled.List,
                    contentDescription = if (showPoints) txt(R.string.back_to_details) else txt(R.string.see_location_records)
                )
            }
        }
        if (onEdit != null && item != null) {
            IconButton(onClick = onEdit) {
                Icon(Icons.Default.Edit, contentDescription = if (item.isVisit) txt(R.string.edit_stay) else txt(R.string.edit_travel_mode))
            }
        }
    }
}

/** 見出しの名前（一覧のカードと同じ） */
internal fun detailTitle(item: TimelineItem): String = when (item.kind) {
    TimelineItem.Kind.VISIT -> item.placeName ?: item.addressShort ?: PlaceEntity.UNKNOWN_PLACE_NAME
    TimelineItem.Kind.TRIP -> item.tripTitle
    TimelineItem.Kind.GAP -> txt(R.string.no_records)
}

internal val dayFormat by localized { DateTimeFormatter.ofPattern(txt(R.string.eee_mmm_d), textLocale()) }

/** 見出しの日付と時刻（例: 10月3日(金) 17:34〜17:45・10分、続きのある滞在は 10月3日(金) 19:55〜翌日へ。長さは下の項目に出す） */
internal fun detailSubtitle(start: Long, end: Long, live: Boolean, zone: ZoneId, continued: ContinuedStay? = null, endZone: ZoneId = zone): String {
    val time = SimpleDateFormat("H:mm", textLocale()).inZone(zone)
    val endTime = SimpleDateFormat("H:mm", textLocale()).inZone(endZone)
    val day = Instant.ofEpochMilli(start).atZone(zone)
    val since = if (continued?.from != null) txt(R.string.from_the_day_before) else time.format(java.util.Date(start))
    val until = if (live) txt(R.string.now) else if (continued?.to != null) txt(R.string.next_day_3) else endTime.format(java.util.Date(end))
    val range = txt(R.string.mode_time_range, dayFormat.format(day), since, until)
        // 出た所と着いた所で時差があれば、長さと時刻の差が合わないので、現地時間だと断る
        .let { if (LocalPlace.offsetOf(zone, start) == LocalPlace.offsetOf(endZone, end)) it else txt(R.string.range_in_local_time, it) }
    return if (continued != null) range else txt(R.string.pack_and_size, range, detailDuration(end - start))
}

/** 長さ（例: 1時間5分、10分、1分未満） */
internal fun detailDuration(ms: Long): String = UiFormats.duration(ms)

/** 速度（例: 61 km/h、9.5 km/h。目盛りの0は 0 km/h） */
internal fun formatSpeed(kmh: Double): String = if (kmh == 0.0) "0 km/h" else "${UiFormats.speed(kmh)} km/h"

/** 高度（例: 12 m） */
internal fun formatAltitude(meters: Double): String = "${Math.round(meters)} m"

/** 高さと、そこにいた時刻（例: 1024 m（8:12）） */
private fun heightAt(point: ProfilePoint, zone: ZoneId): String {
    val time = Instant.ofEpochMilli(point.time).atZone(zone)
    return txt(R.string.altitude_at_time, formatAltitude(point.value), time.hour, "%02d".format(time.minute))
}

private fun LazyListScope.section(title: String) {
    item(key = "section:$title") {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .padding(top = 16.dp, bottom = 4.dp)
                .semantics { heading() }
        )
    }
}

/** 項目名と値の1行（読み上げでは1つにまとめて読む） */
@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 項目名は縮めず、長い値（住所など）は残りの幅で右寄せに折り返す（項目名と値が重ならないように）
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

private fun LazyListScope.rows(key: String, rows: List<Pair<String, String>>) {
    rows.forEach { (label, value) ->
        item(key = "$key:$label") { DetailRow(label, value) }
    }
}

/** 滞在の詳細: 時間・住所・場所の操作・写真 */
private fun LazyListScope.visitItems(
    item: TimelineItem,
    onNamePlace: (TimelineItem) -> Unit,
    onOpenPlace: (Long) -> Unit,
    onPhotoClick: (LinkedPhoto) -> Unit,
    zone: ZoneId,
    asking: Boolean,
    verdict: @Composable () -> Unit,
    notes: LazyListScope.() -> Unit
) {
    if (asking) item(key = "visit:verdict") { verdict() }
    // 場所の画像（出典つき）。自分の写真があれば下に出すので、重ねて出さない
    item.placeImage?.takeIf { item.photos.isEmpty() }?.let { image ->
        item(key = "visit:image") { PlaceImageBanner(image, Modifier.padding(top = 8.dp)) }
    }
    section(txt(R.string.stay_details))
    val time = SimpleDateFormat("H:mm", textLocale()).inZone(zone)
    val continued = item.continued
    // 前後の日へ続く滞在は、日付の変わり目ではなく本当の到着・出発を、日付を添えて出す
    val dateTime = if (continued == null) time else SimpleDateFormat(txt(R.string.date_format_mmm_d_h_mm), textLocale()).inZone(zone)
    val arrival = continued?.from ?: item.startTime
    val departure = continued?.to ?: item.endTime
    // 続きの終わりがまだ決まっていなければ、分かっているところまでの長さを「以上」とし、出発は出さない
    val endKnown = continued?.isEndKnown != false
    rows(
        "visit",
        listOfNotNull(
            (if (continued == null) txt(R.string.time_stayed) else txt(R.string.stay_on_this_day)) to detailDuration(item.dayDurationMs),
            continued?.let { txt(R.string.whole_stay) to detailDuration(departure - arrival) + if (endKnown) "" else txt(R.string.or_more) },
            txt(R.string.arrival) to dateTime.format(java.util.Date(arrival)),
            if (item.isOngoing || !endKnown) null else txt(R.string.departure) to dateTime.format(java.util.Date(departure)),
            item.placeCategory?.let { PlaceEntity.categoryLabel(it) }?.let { txt(R.string.type) to it },
            (item.address ?: item.addressShort)?.let { txt(R.string.address) to it },
            if (item.isVisitCorrected) txt(R.string.edit_3) to txt(R.string.stay_edited_by_you) else null
        )
    )
    if (!asking) item(key = "visit:verdict") { verdict() }
    val placeId = item.placeId
    if (placeId != null) {
        item(key = "visit:actions") {
            // 狭い画面や大きな文字でボタンが収まらなければ、次の行に折り返す
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!item.isPlaceNamed) {
                    FilledTonalButton(onClick = { onNamePlace(item) }) {
                        Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(txt(R.string.give_it_a_name))
                    }
                }
                OutlinedButton(onClick = { onOpenPlace(placeId) }) {
                    Icon(Icons.Default.Place, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(txt(R.string.visit_history_of_this_place))
                }
            }
        }
    }
    notes()
    photoItems(item, onPhotoClick)
}

/**
 * この区間のメモと、場所のメモ（どちらに付いたメモかが分かるように、場所のメモには見出しを添える）
 */
private fun LazyListScope.noteItems(
    item: TimelineItem,
    onEditNote: ((TimelineItem, NoteEntity?) -> Unit)?,
    placeNote: NoteEntity?,
    onEditPlaceNote: (NoteEntity) -> Unit
) {
    if (onEditNote == null && item.notes.isEmpty() && placeNote == null) return
    section(txt(R.string.note))
    items(item.notes, key = { "note:${it.noteId}" }) { note ->
        NoteBubble(note, onClick = { onEditNote?.invoke(item, note) }, modifier = Modifier.padding(vertical = 4.dp))
    }
    placeNote?.let { note ->
        item(key = "note:place") {
            NoteBubble(
                note,
                onClick = { onEditPlaceNote(note) },
                heading = txt(R.string.note_for_this_place_shared_by_all_visits),
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
    }
    if (item.notes.isEmpty() && onEditNote != null) {
        item(key = "note:add") {
            OutlinedButton(onClick = { onEditNote(item, null) }, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Default.EditNote, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (item.isVisit) txt(R.string.note_for_this_visit) else txt(R.string.note_for_this_trip))
            }
        }
    }
}

/**
 * 移動の詳細: 時間・距離・歩数・速度と、速度・高度のグラフ
 *
 * グラフをタップする・なぞると時刻を選べる（[cursor] を地図の印と共有し、その時刻にいた地点を地図に示す）
 */
private fun LazyListScope.tripItems(
    item: TimelineItem,
    profile: TripProfile,
    zone: ZoneId,
    onPhotoClick: (LinkedPhoto) -> Unit,
    cursor: TripCursor,
    question: DetailQuestion?,
    verdicts: VerdictActions?,
    notes: LazyListScope.() -> Unit
) {
    fun rail(asked: DetailQuestion?) = item.rail?.let { check -> verdicts?.let { item(key = "trip:rail") { RailVerdictCard(check, it, asked) } } }
    val askingRail = question?.issue?.kind == QualityKind.RAIL
    if (askingRail) rail(question) else if (question != null && verdicts != null) item(key = "trip:verdict") { TripVerdict(item, question, verdicts) }
    section(txt(R.string.trip_details))
    rows(
        "trip",
        listOfNotNull(
            txt(R.string.time_label) to detailDuration(item.endTime - item.startTime),
            if (item.distanceMeters > 0) txt(R.string.distance) to tripDistance(item) else null,
            item.railSpan?.let { txt(R.string.rail_section) to it },
            item.routeVia?.let { txt(R.string.via_3) to TripRoute.viaNames(it) },
            item.routeUndecidedReason?.let { txt(R.string.car_or_train_2) to txt(R.string.not_decided_from_the_map) },
            item.vehicleEstimate?.let { txt(R.string.car_or_train_2) to txt(R.string.estimated_from_trips_on_the_same_section) },
            if (item.isCarLinked) txt(R.string.car_or_train_2) to txt(R.string.car_from_the_android_auto_connection) else null,
            item.steps?.let { txt(R.string.steps_2) to formatTripSteps(it) },
            item.averageSpeedKmh?.takeIf { it > 0 }?.let { txt(R.string.average_speed) to formatSpeed(it) },
            profile.maxSpeedKmh?.let { txt(R.string.top_speed) to formatSpeed(it) },
            profile.modalSpeedKmh?.let { txt(R.string.most_common_speed) to formatSpeed(it) },
            profile.climb?.let { txt(R.string.total_climb_and_descent) to txt(R.string.up_down, formatAltitude(it.up), formatAltitude(it.down)) },
            profile.climb?.let { txt(R.string.highest_point) to heightAt(it.highest, zone) },
            profile.climb?.let { txt(R.string.lowest_point) to heightAt(it.lowest, zone) },
            if (item.isModeCorrected) txt(R.string.travel_mode) to txt(R.string.edited_by_you, item.mode?.label.orEmpty()) else null,
            if (item.hasFormerStay) txt(R.string.edit_3) to txt(R.string.includes_a_stay_merged_into_the_trip_2) else null
        )
    )
    if (!askingRail) rail(null)
    val note = inferenceNote(item)
    // 地図で見分けた乗り物・経由は、OpenStreetMap の線路と道路から求めたもの
    if (!item.isImported && item.vehicleEstimate == null && item.carrier == null && (item.vehicleKind != null && !item.isCarLinked || item.routeVia != null)) {
        item(key = "trip:route-note") {
            Text(
                text = if (item.rail?.current != null) txt(R.string.the_vehicle_is_found_from_railways_and)
                else if (item.isCarLinked) txt(R.string.the_route_taken_is_found_by_comparing)
                else txt(R.string.the_vehicle_and_route_taken_are_found_by),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
    item.vehicleEstimate?.let { estimate ->
        item(key = "trip:route-estimate") {
            Text(
                text = estimateNote(estimate, zone),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
    item.routeUndecidedReason?.let { reason ->
        item(key = "trip:route-undecided") {
            Text(
                text = txt(R.string.car_or_train_3, reason),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
    note?.let {
        item(key = "trip:note") {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
    notes()
    if (profile.hasSpeed) {
        item(key = "trip:speed") {
            TripProfileChart(
                title = txt(R.string.speed_2),
                segments = profile.speed,
                start = item.startTime,
                end = item.endTime,
                color = activityStyle(item).color,
                format = ::formatSpeed,
                floorAtZero = true,
                average = item.averageSpeedKmh?.takeIf { it > 0 },
                cursor = cursor,
                modifier = Modifier.padding(top = 24.dp)
            )
        }
    }
    if (profile.hasAltitude) {
        item(key = "trip:altitude") {
            TripProfileChart(
                title = txt(R.string.altitude),
                segments = profile.altitude,
                start = item.startTime,
                end = item.endTime,
                color = MaterialTheme.colorScheme.tertiary,
                format = ::formatAltitude,
                floorAtZero = false,
                cursor = cursor,
                modifier = Modifier.padding(top = 24.dp)
            )
        }
    }
    // なぞる操作は見ただけでは分からないので添える（読み上げでは、グラフの操作から時刻を選ぶので読まない）
    if (profile.hasSpeed || profile.hasAltitude) {
        item(key = "trip:chartHint") {
            Text(
                text = CHART_HINT,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp).clearAndSetSemantics {}
            )
        }
    }
    photoItems(item, onPhotoClick)
}

/**
 * 乗り物を同じ区間の移動から推定したわけと、違うときの直し方
 *
 * 例: 同じ区間の移動（12月11日など3回。うち1回は手で直した）が電車だったため、電車と推定しています。違うときは…
 */
internal fun estimateNote(estimate: SectionEstimate, zone: ZoneId): String {
    val date = Instant.ofEpochMilli(estimate.evidenceStart).atZone(zone).toLocalDate()
    val times = txt(R.string.month_day, monthText(date.monthValue), date.dayOfMonth) + if (estimate.count > 1) txt(R.string.and_others_times, estimate.count) else ""
    val source = when (estimate.corrected) {
        0 -> txt(R.string.told_apart_on_the_map)
        estimate.count -> txt(R.string.edited_by_you_2)
        else -> txt(R.string.of_them_edited_by_you, estimate.corrected)
    }
    val kind = estimate.kind.label
    return txt(R.string.trips_on_the_same_section_were_by_so, times, source, kind)
}

/** 移動のグラフの操作の案内 */
private val CHART_HINT: String get() = txt(R.string.tap_the_graph_or_drag_along_it_to_see)

/**
 * 移動の歩数（例: 1,234歩）
 *
 * 途中に歩数を記録していなかった時間があれば、その間の歩数が入っていないことを添える。
 */
private fun formatTripSteps(count: TripStepCount): String =
    String.format(Locale.getDefault(), txt(R.string.d_steps), count.steps) + if (count.partial) txt(R.string.except_while_recording_was_interrupted) else ""

/** 取り込んだ区間の注記（時刻・位置・移動手段の出どころ） */
private fun LazyListScope.importedNote() {
    item(key = "imported-note") {
        Text(
            text = txt(R.string.imported_from_google_timeline_times),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

private fun LazyListScope.photoItems(item: TimelineItem, onPhotoClick: (LinkedPhoto) -> Unit) {
    if (item.photos.isEmpty()) return
    section(txt(R.string.photos))
    item(key = "photos") { PhotoStrip(item.photos, onClick = onPhotoClick) }
}

/** 位置の記録の一覧（区間の点を時刻順に） */
private fun LazyListScope.pointItems(item: TimelineItem, zone: ZoneId) {
    section(txt(R.string.location_records_points, item.measuredLocations.size))
    itemsIndexed(item.measuredLocations, key = { index, _ -> "point:$index" }) { index, location ->
        val timeFormat = remember(zone) { android.icu.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault()).inZone(zone) }
        LocationDetailItem(index = index + 1, location = location, timeFormat = timeFormat)
    }
}

/**
 * 区間が見つからない（記録が直された・削除された）。近い区間を推測して見せず、一覧に戻ってもらう
 */
@Composable
private fun MissingDetail(focus: TimelineFocus, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = if (focus.kind == TimelineItem.Kind.VISIT) txt(R.string.this_stay_wasnt_found) else txt(R.string.this_trip_wasnt_found),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = txt(R.string.the_record_may_have_been_edited_or),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        TextButton(onClick = onBack) { Text(txt(R.string.see_this_days_timeline)) }
    }
}

/**
 * その日のタイムラインを読めなかった（区間がなくなったとは限らないので、読み直してもらう）
 */
@Composable
private fun FailedDetail(onRetry: () -> Unit, onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = txt(R.string.couldnt_load_the_timeline), style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = txt(R.string.this_may_be_temporary_load_it_again),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = onRetry) { Text(txt(R.string.reload)) }
            TextButton(onClick = onBack) { Text(txt(R.string.back_to_list)) }
        }
    }
}
