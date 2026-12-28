package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/**
 * 移動の路線が正しくないとき・決めきれないときに、本当に乗った路線を選ぶダイアログ
 *
 * @param current 今の路線（決めきれていなければ null）
 * @param choices 並んで走る、ほかの路線（ありそうな順）
 * @param onPick 乗った路線（[choices] の番号）
 * @param onUnknown 今の路線ではないが、どの路線かは分からない
 * @param onNotRail 鉄道ではない（この移動だけを外す）
 */
@Composable
internal fun RailFixDialog(
    current: String?,
    choices: List<String>,
    onPick: (Int) -> Unit,
    onUnknown: () -> Unit,
    onNotRail: () -> Unit,
    onDismiss: () -> Unit
) {
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Train, contentDescription = null) },
        title = { Text("どの路線に乗りましたか？") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (if (current != null) "「$current」は正しくない路線として覚え、" else "") + "次に同じ区間を通ったときの選び方に生かします",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                choices.forEachIndexed { i, label -> ChoiceRow(selected == i, label, null) { selected = i } }
                if (current != null) ChoiceRow(selected == UNKNOWN, "分からない", if (choices.isEmpty()) "この路線ではなかった" else "上のどれでもない・はっきりしない") { selected = UNKNOWN }
                ChoiceRow(selected == NOT_RAIL, "鉄道ではない", "この移動だけを外す") { selected = NOT_RAIL }
            }
        },
        confirmButton = {
            TextButton(
                enabled = selected != null,
                onClick = {
                    when (val i = selected) {
                        null -> Unit
                        UNKNOWN -> onUnknown()
                        NOT_RAIL -> onNotRail()
                        else -> onPick(i)
                    }
                }
            ) { Text("決定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("キャンセル") } }
    )
}

private const val UNKNOWN = -1
private const val NOT_RAIL = -2
