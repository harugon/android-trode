package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.diagnostics.QualityKind
import com.harugon.trode.i18n.txt
import com.harugon.trode.time.LocalAppClock
import com.harugon.trode.timeline.PlaceLookup
import com.harugon.trode.timeline.RailCheck
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.DetailQuestion
import com.harugon.trode.ui.PlaceCheck
import com.harugon.trode.ui.TimelineItem
import java.time.Instant
import java.time.ZoneId

/** 自動で決めた場所・移動手段・路線に「合っている」「修正する」と答える操作 */
internal class VerdictActions(
    val onPlaceCorrect: (TimelineItem) -> Unit = {},
    /** 修正する（本当の場所を選ぶ） */
    val onPlaceWrong: (TimelineItem) -> Unit = {},
    /** 修正する（場所・時刻・区切りのどこが違うかを選ぶ） */
    val onStayWrong: (TimelineItem) -> Unit = {},
    val onPlaceRestore: (TimelineItem, PlaceCheck.Denied) -> Unit = { _, _ -> },
    val onRailCorrect: (RailCheck) -> Unit = {},
    /** 修正する・決めきれない（本当に乗った路線を選ぶ） */
    val onRailFix: (RailCheck) -> Unit = {},
    val onRailReset: (RailCheck) -> Unit = {},
    /** 「記録の確認」でも聞いている判定（移動手段・場所を決めていない滞在など）で合っている */
    val onQuestionCorrect: (DetailQuestion) -> Unit = {},
    /** 修正する（本当の移動手段を選ぶ） */
    val onTripWrong: (TimelineItem) -> Unit = {},
    val onVehicle: (TimelineItem, VehicleKind) -> Unit = { _, _ -> },
    /** 今回は保留する */
    val onHold: (DetailQuestion) -> Unit = {}
)

/**
 * 滞在の場所の「合っている」「修正する」（ユーザーが選んだ場所には出さない）
 *
 * 場所を特定できていなければ、合っているかは聞かず、選べるようにだけする。
 * 滞在していたかを聞くとき（[QualityKind.VISIT]）は、「修正する」で場所だけでなく、時刻や区切りの直し方も選べる画面を開く。
 *
 * @param question 「記録の確認」でも聞いているもの（場所を決めていない滞在・自分で決めた場所の滞在でも、動きがおかしければ聞く）
 */
@Composable
internal fun PlaceVerdict(item: TimelineItem, check: PlaceCheck, actions: VerdictActions, question: DetailQuestion? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val placed = item.placeId != null && !item.isPlaceChosen
        val asksStay = question?.issue?.kind == QualityKind.VISIT
        val fix = { if (asksStay) actions.onStayWrong(item) else actions.onPlaceWrong(item) }
        @Composable
        fun Settled(text: String) = VerdictCard(text) {
            TextButton(onClick = fix) { Text(txt(R.string.edit)) }
        }
        when {
            asksStay && !question.confirmed && !check.confirmed ->
                VerdictCard(questionText(QualityKind.VISIT), question.issue.reasons.ifEmpty { check.reasons }, question.issue.reason) {
                    AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = fix)
                    HoldButton(question, actions)
                }
            // 住所しか分かっていない場所には、合っているかを聞かない（候補があって確かめたいときだけ、決めないままにもできる）
            placed && !check.named && item.isPlaceUnknown ->
                VerdictCard(
                    if (check.confirmed) txt(R.string.marked_as_checked_without_choosing_a) else lookupTitle(check.lookup),
                    note = unknownNote(check.lookup, question?.issue?.reason, LocalAppClock.current.zone()).takeIf { !check.confirmed }
                ) {
                    FilledTonalButton(onClick = fix) { Text(CHOOSE_PLACE) }
                    if (question != null && !check.confirmed) {
                        OutlinedButton(onClick = { actions.onPlaceCorrect(item) }) { Text(KEEP_UNKNOWN) }
                        HoldButton(question, actions)
                    }
                }
            placed && !check.named && !check.confirmed ->
                VerdictCard(txt(R.string.this_place_was_chosen_automatically_is), check.reasons, question?.issue?.reason) {
                    AnswerButtons(onCorrect = { actions.onPlaceCorrect(item) }, onFix = fix)
                    HoldButton(question, actions)
                }
            question?.confirmed == false && !check.confirmed -> VerdictCard(txt(R.string.is_this_stay_correct), question.issue.reasons, question.issue.reason) {
                AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = fix)
                HoldButton(question, actions)
            }
            placed -> Settled(if (check.named) txt(R.string.this_place_was_chosen_by_you) else txt(R.string.you_confirmed_this_place))
            question != null -> Settled(txt(R.string.you_confirmed_this_stay))
        }
        if (!item.isPlaceChosen) check.denied.forEach { denied ->
            VerdictCard(txt(R.string.noted_that_it_wasnt, denied.name)) {
                TextButton(onClick = { actions.onPlaceRestore(item, denied) }) { Text(txt(R.string.undo_2)) }
            }
        }
    }
}

/** 移動手段と、電車か車か（「記録の確認」でも聞いているときだけ出す。路線は [RailVerdictCard]） */
@Composable
internal fun TripVerdict(item: TimelineItem, question: DetailQuestion, actions: VerdictActions) {
    val issue = question.issue
    when (issue.kind) {
        QualityKind.MODE ->
            if (question.confirmed) VerdictCard(txt(R.string.you_confirmed, issue.title)) {
                TextButton(onClick = { actions.onTripWrong(item) }) { Text(txt(R.string.edit)) }
            } else VerdictCard(txt(R.string.was_chosen_automatically_is_it_correct, issue.title), issue.reasons, issue.reason) {
                AnswerButtons(onCorrect = { actions.onQuestionCorrect(question) }, onFix = { actions.onTripWrong(item) })
                HoldButton(question, actions)
            }
        QualityKind.VEHICLE -> VerdictCard(txt(R.string.couldnt_decide_between_car_and_train), issue.reasons, issue.reason) {
            VehicleKind.entries.forEach { kind -> OutlinedButton(onClick = { actions.onVehicle(item, kind) }) { Text(kind.label) } }
            HoldButton(question, actions)
        }
        else -> Unit
    }
}

/** 移動の路線の「合っている」「修正する」（[question] は「記録の確認」でも聞いているもの） */
@Composable
internal fun RailVerdictCard(check: RailCheck, actions: VerdictActions, question: DetailQuestion? = null) {
    val current = check.current
    when {
        current != null && check.confirmed -> VerdictCard(txt(R.string.you_confirmed_that_you_rode, current)) {
            TextButton(onClick = { actions.onRailFix(check) }) { Text(txt(R.string.edit)) }
            TextButton(onClick = { actions.onRailReset(check) }) { Text(txt(R.string.set_back_to_automatic_4)) }
        }
        current != null -> VerdictCard(txt(R.string.was_chosen_automatically_is_it_correct, current), check.reasons) {
            AnswerButtons(onCorrect = { actions.onRailCorrect(check) }, onFix = { actions.onRailFix(check) })
        }
        check.removed -> VerdictCard(txt(R.string.no_rail_line_is_attached_to_this_trip)) {
            TextButton(onClick = { actions.onRailReset(check) }) { Text(txt(R.string.undo_2)) }
        }
        else -> VerdictCard(
            if (check.wrong) txt(R.string.if_you_know_which_line_you_rode_you_can) else txt(R.string.couldnt_decide_which_line_you_rode),
            note = question?.issue?.reason
        ) {
            OutlinedButton(onClick = { actions.onRailFix(check) }) { Text(txt(R.string.choose_line)) }
            HoldButton(question, actions)
            if (check.wrong) TextButton(onClick = { actions.onRailReset(check) }) { Text(txt(R.string.undo_2)) }
        }
    }
}

/** 自動で決めたものに答えるボタン（タイムラインの詳細と「記録の確認」で同じものを使う。[spoken] は、読み上げでどれの答えか分かるようにする言葉） */
@Composable
internal fun AnswerButtons(spoken: String? = null, onCorrect: () -> Unit, onFix: () -> Unit) {
    fun described(label: String) = if (spoken == null) Modifier else Modifier.semantics { contentDescription = txt(R.string.name_and_summary, spoken, label) }
    FilledTonalButton(onClick = onCorrect, modifier = described(CORRECT)) { Text(CORRECT) }
    OutlinedButton(onClick = onFix, modifier = described(FIX)) { Text(FIX) }
}

/** 今回は答えずに、「記録の確認」の「保留」に移す */
@Composable
private fun HoldButton(question: DetailQuestion?, actions: VerdictActions) {
    if (question?.isOpen == true) TextButton(onClick = { actions.onHold(question) }) { Text(txt(R.string.put_off_for_now)) }
}

/** 名前の分からない場所の、施設名の調べ具合（まだなのか、決められなかったのか、調べないのかを見分けられるように言う） */
private fun lookupTitle(lookup: PlaceLookup?): String = when (lookup) {
    null -> UNKNOWN_PLACE
    PlaceLookup.AfterLeaving, is PlaceLookup.Waiting, PlaceLookup.Soon, PlaceLookup.NeedsRegionData -> txt(R.string.lookup_not_yet)
    is PlaceLookup.Undecided -> txt(R.string.lookup_undecided)
    PlaceLookup.NotFound -> txt(R.string.lookup_not_found)
    PlaceLookup.NoCountryData, PlaceLookup.MaybeHome, PlaceLookup.Imported, PlaceLookup.Dismissed, PlaceLookup.Off -> txt(R.string.lookup_never)
}

/** 調べ具合のわけや、次にいつ調べるか */
private fun lookupNote(lookup: PlaceLookup?, zone: ZoneId): String? = when (lookup) {
    null -> null
    PlaceLookup.AfterLeaving -> txt(R.string.lookup_after_leaving)
    is PlaceLookup.Waiting -> Instant.ofEpochMilli(lookup.until).atZone(zone).let {
        txt(R.string.lookup_waiting, dayFormat.format(it), "${it.hour}:${"%02d".format(it.minute)}")
    }
    PlaceLookup.Soon -> txt(R.string.lookup_soon)
    PlaceLookup.NeedsRegionData -> txt(R.string.lookup_needs_data)
    is PlaceLookup.Undecided -> txt(R.string.lookup_nearby, lookup.names.take(NEARBY_NAMES).joinToString(txt(R.string.list_separator)))
    PlaceLookup.NotFound -> txt(R.string.lookup_choose_yourself)
    PlaceLookup.NoCountryData -> txt(R.string.lookup_no_country_data)
    PlaceLookup.MaybeHome -> txt(R.string.lookup_maybe_home)
    PlaceLookup.Imported -> txt(R.string.lookup_imported)
    PlaceLookup.Dismissed -> txt(R.string.lookup_dismissed, txt(R.string.dont_use_the_automatic_venue_name))
    PlaceLookup.Off -> txt(R.string.lookup_off, txt(R.string.get_venue_names_automatically))
}

/** 調べ具合のわけに、「記録の確認」で聞くわけ [reason] を添える（近くの候補は [reason] にも挙がるので、重ねない） */
private fun unknownNote(lookup: PlaceLookup?, reason: String?, zone: ZoneId): String? =
    listOfNotNull(lookupNote(lookup, zone).takeUnless { lookup is PlaceLookup.Undecided && !reason.isNullOrEmpty() }, reason?.ifEmpty { null })
        .joinToString("\n").ifEmpty { null }

/** 近くの候補のうち、名前を挙げる数 */
private const val NEARBY_NAMES = 3

/** 特定できていない場所の言い方（タイムラインの詳細・「記録の確認」・「滞在先を変更」で同じものを使う） */
internal val UNKNOWN_PLACE: String get() = txt(R.string.where_you_were_isnt_known)
internal val CHOOSE_PLACE: String get() = txt(R.string.choose_place_2)
internal val KEEP_UNKNOWN: String get() = txt(R.string.leave_it_as_is)

private val CORRECT: String get() = txt(R.string.correct)
private val FIX: String get() = txt(R.string.edit)

/** 自動で決めた理由（1行に1つ） */
@Composable
internal fun ReasonLines(reasons: List<String>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        reasons.forEach { reason ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** @param note 確かめてほしいわけ */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VerdictCard(text: String, reasons: List<String> = emptyList(), note: String? = null, buttons: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (reasons.isNotEmpty()) ReasonLines(reasons, Modifier.padding(top = 6.dp, bottom = 2.dp))
            if (!note.isNullOrEmpty()) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
    }
}
