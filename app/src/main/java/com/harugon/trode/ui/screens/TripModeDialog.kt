package com.harugon.trode.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.harugon.trode.timeline.MovementMode
import com.harugon.trode.timeline.TripCorrection
import com.harugon.trode.timeline.VehicleKind
import com.harugon.trode.ui.TimelineItem

/**
 * 移動手段を直すダイアログで選べる手段
 *
 * 「車/電車」は、電車か車かも選べる（[vehicleKind] が null なら、地図との照合で見分けたものを使う）。
 */
data class TripModeChoice(val mode: MovementMode, val vehicleKind: VehicleKind? = null) {
    val label: String
        get() = when {
            vehicleKind != null -> vehicleKind.label
            mode == MovementMode.VEHICLE -> "${mode.label}（どちらか自動で見分ける）"
            else -> mode.label
        }

    companion object {
        val all: List<TripModeChoice> = MovementMode.entries.flatMap { mode ->
            if (mode == MovementMode.VEHICLE) {
                listOf(TripModeChoice(mode)) + VehicleKind.entries.reversed().map { TripModeChoice(mode, it) }
            } else {
                listOf(TripModeChoice(mode))
            }
        }

        /**
         * [item] を [choice] に直すときの直し方（何も変わらなければ null。[choice] が null なら自動判定に戻す）
         *
         * - 「電車」「車」を選んだときは、乗り物の手直しも同じ編集にする（「元に戻す」でどちらも戻る）
         * - もともと「車/電車」だった移動で乗り物だけを選んだときは、移動手段は直さない
         * - 推定した移動（「乗り物（推定）」）は、移動手段も直して推定を外す（推定のままでは乗り物を出さないため）
         */
        fun correctionFor(item: TimelineItem, choice: TripModeChoice?): TripCorrection? {
            val kind = choice?.vehicleKind
            val changeKind = kind != null || item.isVehicleKindCorrected
            val changeMode = if (choice == null) {
                item.isModeCorrected
            } else {
                kind == null || choice.mode != item.mode || item.inferenceLabel != null
            }
            if (!changeMode && !changeKind) return null
            return TripCorrection(mode = choice?.mode, changeMode = changeMode, vehicleKind = kind, changeKind = changeKind)
        }

        /** 今の移動で選ばれている手段（乗り物は手で直したときだけ） */
        fun of(item: TimelineItem): TripModeChoice? = item.mode?.let { mode ->
            TripModeChoice(mode, item.vehicleKind.takeIf { mode == MovementMode.VEHICLE && item.isVehicleKindCorrected })
        }
    }
}

/**
 * 移動手段を直すダイアログ
 *
 * 直した手段は時刻の範囲で保存し、タイムラインが組み直されても同じ移動に当てはめる。
 *
 * @param onSelect 選んだ手段（null なら修正を消して自動判定に戻す）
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
    val current = TripModeChoice.of(item)
    var selected by remember(item.startTime) { mutableStateOf(current) }
    val isCorrected = item.isModeCorrected || item.isVehicleKindCorrected

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Route, contentDescription = null) },
        title = { Text("移動手段を直す") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onCorrect != null) {
                    FilledTonalButton(onClick = onCorrect, modifier = Modifier.fillMaxWidth()) { Text("「${item.tripTitle}」で合っている") }
                }
                TripModeChoice.all.forEach { choice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = choice }
                            .padding(vertical = 2.dp, horizontal = if (choice.vehicleKind != null) 24.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected == choice, onClick = { selected = choice })
                        Text(choice.label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(
                    text = if (isCorrected) {
                        "手で直した手段です。「自動判定に戻す」で速度と行動認識・地図による判定に戻せます"
                    } else if (item.vehicleEstimate != null) {
                        "いまは同じ区間の移動から「${item.tripTitle}」と推定しています。直した手段はこの移動の時間帯に保存され、同じ区間の次の推定にも使います"
                    } else {
                        "直した手段はこの移動の時間帯に保存され、タイムラインを計算し直しても残ります"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
                if (onRelookup != null || onMakeStay != null || onRestoreStay != null) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
                if (onRelookup != null) {
                    TextButton(onClick = onRelookup, contentPadding = PaddingValues(0.dp)) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("電車か車かと経由を地図で調べ直す")
                    }
                }
                if (onRestoreStay != null) {
                    TextButton(onClick = onRestoreStay, contentPadding = PaddingValues(0.dp)) {
                        Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("滞在に戻す（自動判定）")
                    }
                }
                if (onMakeStay != null) {
                    TextButton(onClick = onMakeStay, contentPadding = PaddingValues(0.dp)) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("移動ではなかった（前後の滞在と結合）")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { selected?.let(onSelect) },
                enabled = selected != null && (selected != current || !isCorrected)
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            Row {
                if (isCorrected) {
                    TextButton(onClick = { onSelect(null) }) { Text("自動判定に戻す") }
                }
                TextButton(onClick = onDismiss) { Text("キャンセル") }
            }
        }
    )
}
