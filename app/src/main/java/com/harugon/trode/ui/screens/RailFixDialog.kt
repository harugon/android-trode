package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Train
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 移動の路線が違うとき・決めきれないときに、本当に乗った路線を選ぶダイアログ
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
        title = { Text(txt(R.string.which_line_did_you_ride)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text(
                    (if (current != null) txt(R.string.records_that_it_wasnt_and, current) else "") + txt(R.string.uses_your_answer_the_next_time_you_pass),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                choices.forEachIndexed { i, label -> ChoiceRow(selected == i, label, null) { selected = i } }
                if (current != null) ChoiceRow(selected == UNKNOWN, txt(R.string.i_dont_know), if (choices.isEmpty()) txt(R.string.it_wasnt_this_line) else txt(R.string.none_of_the_above_or_not_sure)) { selected = UNKNOWN }
                ChoiceRow(selected == NOT_RAIL, txt(R.string.not_by_rail), txt(R.string.removes_only_this_trip)) { selected = NOT_RAIL }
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
            ) { Text(txt(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(txt(R.string.cancel_2)) } }
    )
}

private const val UNKNOWN = -1
private const val NOT_RAIL = -2

/** 1つを選ぶ行（行のどこを押しても選べる） */
@Composable
private fun ChoiceRow(selected: Boolean, title: String, detail: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected, role = Role.RadioButton, onClick = onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (detail != null) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
