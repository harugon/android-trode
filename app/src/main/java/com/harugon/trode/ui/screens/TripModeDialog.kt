package com.harugon.trode.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt
import com.harugon.trode.timeline.ChosenVehicle
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineItem
import com.harugon.trode.ui.theme.LocalActivityColors

/**
 * 移動手段を直すダイアログで選べる手段
 *
 * 乗り物は、車・バス・電車・飛行機・船のどれか（[vehicle]）まで選ぶ。「車/電車のどちらか」は選べるようにしない
 * （アプリの都合の分け方で、乗った本人の答えにならない。アプリに任せるときは「アプリの判定に戻す」を使う）。
 * 選んだ言葉は、そのまま一覧に出る（[TimelineItem.tripTitle]）。
 */
data class TripModeChoice(val mode: MovementMode, val vehicle: ChosenVehicle? = null) {
    constructor(mode: MovementMode, kind: VehicleKind) : this(mode, ChosenVehicle(kind))

    val label: String get() = vehicle?.label ?: mode.label

    companion object {
        val all: List<TripModeChoice> = MovementMode.entries.flatMap { mode ->
            if (mode == MovementMode.VEHICLE) ChosenVehicle.CHOICES.map { TripModeChoice(mode, it) } else listOf(TripModeChoice(mode))
        }

        /**
         * [item] を [choice] に直すときの直し方（何も変わらなければ null。[choice] が null なら自動判定に戻す）
         *
         * - 「電車」「車」を選んだときは、乗り物の手直しも同じ編集にする（「元に戻す」でどちらも戻る）
         * - もともと「車/電車」だった移動で乗り物だけを選んだときは、移動手段は直さない
         * - 推定した移動（「乗り物（推定）」）は、移動手段も直して推定を外す（推定のままでは乗り物を出さないため）
         * - 「飛行機（推定）」を「飛行機」に、「船（推定）」を「船」にするときは、合っていると答えたのと同じなので、判定は外さない
         */
        fun correctionFor(item: TimelineItem, choice: TripModeChoice?): TripCorrection? {
            val vehicle = choice?.vehicle
            val changeKind = vehicle != null || item.isVehicleKindCorrected
            val changeMode = if (choice == null) {
                item.isModeCorrected
            } else {
                vehicle == null || choice.mode != item.mode || (item.inferenceLabel != null && vehicle.kind != item.carrier)
            }
            if (!changeMode && !changeKind) return null
            return TripCorrection(mode = choice?.mode, changeMode = changeMode, vehicle = vehicle, changeKind = changeKind)
        }

        /**
         * 今の移動で選ばれている手段（一覧に出ている手段と同じ）
         *
         * 飛行機・船とみなした移動は「飛行機」「船」にする。車か電車か決めきれない移動と、
         * 取り込んだ移動で選べる手段にない種類（タクシー・地下鉄・車いすなど）は、何も選ばれていない（null）。
         */
        fun of(item: TimelineItem): TripModeChoice? {
            val mode = item.mode ?: return null
            if (item.carrier == null && item.tripDetail != null && item.tripDetail != ChosenVehicle.BUS.detail) return null
            if (mode != MovementMode.VEHICLE) return TripModeChoice(mode)
            val kind = item.carrier ?: item.vehicleKind.takeIf { item.inferenceLabel == null } ?: return null
            return TripModeChoice(mode, if (item.tripDetail == ChosenVehicle.BUS.detail) ChosenVehicle.BUS else ChosenVehicle(kind))
        }

        /** [item] を、もう手で [choice] に決めてあるか（同じ手段をもう一度保存しても、何も変わらない） */
        fun isDecided(item: TimelineItem, choice: TripModeChoice): Boolean =
            choice == of(item) && if (choice.vehicle != null) item.isVehicleKindCorrected else item.isModeCorrected
    }
}

/**
 * 移動手段を直すダイアログ
 *
 * 直した手段は時刻の範囲で保存し、タイムラインが組み直されても同じ移動に当てはめる。
 *
 * @param onSelect 選んだ手段（null なら修正を消して、アプリの判定に戻す）
 * @param onCorrect 自動判定の手段で合っている（まだ確かめていない移動だけ。それ以外は null）
 * @param onRestoreStay 移動の一部にした滞在を、自動判定の滞在に戻す（そういう滞在を含む移動だけ。それ以外は null）
 * @param onRelookup 電車か車かと経由を地図で調べ直す（調べられない移動・設定がオフなら null）
 */
@Composable
fun TripModeDialog(
    item: TimelineItem,
    onDismiss: () -> Unit,
    onSelect: (TripModeChoice?) -> Unit,
    onMakeStay: (() -> Unit)? = null,
    onRelookup: (() -> Unit)? = null,
    onCorrect: (() -> Unit)? = null,
    onRestoreStay: (() -> Unit)? = null
) {
    var selected by remember(item.startTime) { mutableStateOf(TripModeChoice.of(item)) }
    val isCorrected = item.isModeCorrected || item.isVehicleKindCorrected

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(txt(R.string.how_did_you_travel)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (onCorrect != null) {
                    FilledTonalButton(onClick = onCorrect, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) { Text(txt(R.string.is_correct, item.tripTitle)) }
                }
                ModeTiles(selected, onSelect = { selected = it })
                val note = if (item.vehicleEstimate != null) {
                    txt(R.string.this_is_estimated_as_from_trips_on_the, item.tripTitle)
                } else if (item.isGap) {
                    txt(R.string.pick_how_you_travelled_without_records)
                } else {
                    null
                }
                if (note != null) {
                    Text(
                        note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
                if (isCorrected || onRelookup != null || onMakeStay != null || onRestoreStay != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                }
                if (isCorrected) {
                    DialogAction(Icons.Default.Restore, txt(R.string.use_the_apps_result), txt(R.string.this_is_the_mode_you_chose)) { onSelect(null) }
                }
                if (onRelookup != null) DialogAction(Icons.Default.Refresh, txt(R.string.check_car_or_train_and_the_route_on_the), onClick = onRelookup)
                if (onRestoreStay != null) DialogAction(Icons.Default.LocationOn, txt(R.string.turn_back_into_a_stay_automatic), onClick = onRestoreStay)
                if (onMakeStay != null) DialogAction(Icons.Default.Link, txt(R.string.this_wasnt_a_trip_join_with_the_stays), onClick = onMakeStay)
            }
        },
        confirmButton = {
            TextButton(onClick = { selected?.let(onSelect) }, enabled = selected?.let { !TripModeChoice.isDecided(item, it) } == true) {
                Text(txt(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) } }
    )
}

/** 手段のボタンの並び（絵と色はタイムラインの一覧と同じ。文字を大きくした端末・狭い画面では2列にする） */
@Composable
private fun ModeTiles(selected: TripModeChoice?, onSelect: (TripModeChoice) -> Unit) {
    val columns = if (isLargeText()) 2 else 3
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TripModeChoice.all.chunked(columns).forEach { row ->
            // 名前が折り返しても、同じ段のボタンの高さをそろえる
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { ModeTile(it, it == selected, { onSelect(it) }, Modifier.weight(1f).fillMaxHeight()) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 手段1つのボタン（選んだものは、面の色のほかに枠と太字でも分かるようにする） */
@Composable
private fun ModeTile(choice: TripModeChoice, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val style = vehicleStyle(choice.mode, choice.vehicle?.kind, choice.vehicle?.detail, LocalActivityColors.current)
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier = modifier
            .heightIn(min = 80.dp)
            .clip(shape)
            .background(if (selected) scheme.secondaryContainer else scheme.surface)
            .then(if (selected) Modifier.border(2.dp, scheme.primary, shape) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)
    ) {
        Icon(style.icon, contentDescription = null, tint = if (selected) scheme.onSecondaryContainer else style.color, modifier = Modifier.size(28.dp))
        Text(
            choice.label, style = MaterialTheme.typography.labelLarge, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) scheme.onSecondaryContainer else scheme.onSurface, textAlign = TextAlign.Center
        )
    }
}

/** 手段を選ぶほかにできること（押すとすぐ行い、ダイアログを閉じる） */
@Composable
private fun DialogAction(icon: ImageVector, text: String, supporting: String? = null, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            supporting?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
