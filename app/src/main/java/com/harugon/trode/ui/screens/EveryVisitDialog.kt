package com.harugon.trode.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/**
 * 前にも来ている場所を別の場所にするとき、ほかの訪問も変えるかを聞く
 *
 * どちらも同じくらい選ばれるので、同じ重さのボタンで並べる。やめれば、選んだものを残したまま元の画面に戻る。
 *
 * @param from 今の場所の名前
 * @param to 変えた後の名前（空なら、名前を付けずに登録する）
 * @param count ほかに来た回数（1以上）
 * @param onAnswer ほかの訪問も変えるなら true、今回だけなら false
 */
@Composable
internal fun EveryVisitDialog(from: String, to: String, count: Int, onDismiss: () -> Unit, onAnswer: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(if (to.isBlank()) txt(R.string.change_the_other_visits_too, count) else txt(R.string.were_the_other_visits_at_too, count, to)) },
    text = { Text(txt(R.string.you_have_been_to_other_times, from, count)) },
    confirmButton = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((every, label) in listOf(true to R.string.yes_change_all, false to R.string.no_only_this_time)) {
                FilledTonalButton(onClick = { onAnswer(every) }, modifier = Modifier.fillMaxWidth()) { Text(txt(label), textAlign = TextAlign.Center) }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(txt(R.string.cancel_2)) }
        }
    }
)
