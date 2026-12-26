package com.harugon.trode.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.style.TextOverflow

/**
 * 1行の入力欄（singleLine）のプレースホルダー
 *
 * Material 3 の入力欄は、空のときはプレースホルダーの高さに合わせて広がる。長いプレースホルダーが折り返すと
 * 欄が2行分の高さになり、1文字入力した瞬間にプレースホルダーが消えて欄が縮み、画面がずれていた。
 * 1行に収め、入りきらない分は「…」で省略する。
 */
@Composable
fun SingleLinePlaceholder(text: String) {
    Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
